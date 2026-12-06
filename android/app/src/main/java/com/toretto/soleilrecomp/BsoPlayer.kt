package com.toretto.soleilrecomp

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.provider.DocumentsContract
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.abs

class BsoPlayer(private val context: Context) {

    data class TrackSpec(
        val id: Int,
        val canonicalName: String,
        val loop: Boolean = true
    )

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "SoleilBsoThread").apply { isDaemon = true }
    }

    // Mapa lock-free de trackId -> Uri del archivo .ogg emparejado para el juego activo
    private val matchedUris = ConcurrentHashMap<Int, Uri>()

    @Volatile
    var activeSlot: GameSlot = GameSlot.SOLEIL
        private set

    @Volatile
    var remasteredEnabled: Boolean = false
        private set

    @Volatile
    var volumePercent: Int = DEFAULT_VOLUME_PERCENT
        private set

    @Volatile
    var folderUriString: String? = null
        private set

    @Volatile
    var matchedTrackCount: Int = 0
        private set

    @Volatile
    var totalTrackCount: Int = SOLEIL_TRACKS.size
        private set

    @Volatile
    private var globalMuted: Boolean = false

    @Volatile
    private var appPaused: Boolean = true

    @Volatile
    private var currentTrackId: Int = 0

    @Volatile
    private var currentChangeSeq: Int = -1

    @Volatile
    private var currentGamePaused: Boolean = false

    @Volatile
    private var currentFadeGain: Float = 1.0f

    // Estado interno solo tocado desde SoleilBsoThread
    private var mediaPlayer: MediaPlayer? = null
    private var playingTrackId: Int = 0
    private var playingChangeSeq: Int = -1
    private var playingUri: Uri? = null
    private var lastAppliedVolume: Float = -1f

    fun isSlotSupported(slot: GameSlot): Boolean = slot == GameSlot.SOLEIL

    fun loadForSlot(slot: GameSlot) {
        activeSlot = slot
        totalTrackCount = if (slot == GameSlot.SOLEIL) SOLEIL_TRACKS.size else 0
        remasteredEnabled = prefs.getBoolean(prefKeyEnabled(slot), false)
        volumePercent = prefs.getInt(prefKeyVolume(slot), DEFAULT_VOLUME_PERCENT).coerceIn(0, 100)
        folderUriString = prefs.getString(prefKeyFolder(slot), null)
        currentTrackId = 0
        currentChangeSeq = -1
        currentGamePaused = false
        currentFadeGain = 1.0f

        matchedUris.clear()
        matchedTrackCount = 0

        if (isSlotSupported(slot) && !folderUriString.isNullOrBlank()) {
            val uri = Uri.parse(folderUriString)
            rescanFolderSync(slot, uri)
        }
        executor.execute { stopAndReleaseLocked() }
    }

    fun setFolderUri(slot: GameSlot, treeUri: Uri): Int {
        try {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(treeUri, flags)
        } catch (_: SecurityException) {
            // Algunos proveedores no soportan permisos persistentes; aun asi intentamos leer.
        }
        val uriStr = treeUri.toString()
        prefs.edit()
            .putString(prefKeyFolder(slot), uriStr)
            .apply()

        if (slot == activeSlot) {
            folderUriString = uriStr
            val count = rescanFolderSync(slot, treeUri)
            if (count > 0 && !remasteredEnabled) {
                setRemasteredEnabled(true)
            } else {
                requestPlaybackRefresh()
            }
            return count
        }
        return 0
    }

    fun clearFolder(slot: GameSlot) {
        prefs.edit()
            .remove(prefKeyFolder(slot))
            .putBoolean(prefKeyEnabled(slot), false)
            .apply()
        if (slot == activeSlot) {
            folderUriString = null
            remasteredEnabled = false
            matchedUris.clear()
            matchedTrackCount = 0
            executor.execute { stopAndReleaseLocked() }
        }
    }

    fun setRemasteredEnabled(enabled: Boolean) {
        remasteredEnabled = enabled
        prefs.edit().putBoolean(prefKeyEnabled(activeSlot), enabled).apply()
        if (!enabled) {
            executor.execute { stopAndReleaseLocked() }
        } else {
            requestPlaybackRefresh()
        }
    }

    fun setVolumePercent(percent: Int) {
        val clamped = percent.coerceIn(0, 100)
        volumePercent = clamped
        prefs.edit().putInt(prefKeyVolume(activeSlot), clamped).apply()
        executor.execute { applyEffectiveVolumeLocked() }
    }

    fun setGlobalMuted(muted: Boolean) {
        globalMuted = muted
        executor.execute {
            if (muted) {
                pausePlayerLocked()
            } else {
                resumeOrRefreshLocked()
            }
        }
    }

    fun setAppPaused(paused: Boolean) {
        appPaused = paused
        executor.execute {
            if (paused) {
                pausePlayerLocked()
            } else {
                resumeOrRefreshLocked()
            }
        }
    }

    fun stopPlayback() {
        currentTrackId = 0
        currentChangeSeq = -1
        currentGamePaused = false
        currentFadeGain = 1.0f
        executor.execute { stopAndReleaseLocked() }
    }

    fun hasMatchedTrack(trackId: Int): Boolean =
        isSlotSupported(activeSlot) && trackId > 0 && matchedUris.containsKey(trackId)

    fun shouldMuteOriginalBgm(trackId: Int): Boolean =
        remasteredEnabled && hasMatchedTrack(trackId)

    fun getTrackDisplayName(trackId: Int): String {
        if (trackId <= 0) return "Silencio"
        val spec = SOLEIL_TRACK_BY_ID[trackId]
        return if (spec != null) {
            String.format(Locale.US, "0x%02X — %s", trackId, spec.canonicalName)
        } else {
            String.format(Locale.US, "0x%02X — Pista desconocida", trackId)
        }
    }

    // Llamado desde el hilo de emulacion (rapido y sin bloqueos) tras cada frame
    fun syncFromEngine(trackId: Int, changeSeq: Int, gamePaused: Boolean, fadeGain: Float): Boolean {
        val wantMuteOriginal = shouldMuteOriginalBgm(trackId)
        val clampedGain = fadeGain.coerceIn(0f, 1f)

        val trackChanged = (trackId != currentTrackId) || (changeSeq != currentChangeSeq)
        val pauseChanged = (gamePaused != currentGamePaused)
        val gainChanged = abs(clampedGain - currentFadeGain) >= 0.025f ||
            (clampedGain == 0f && currentFadeGain > 0f) ||
            (clampedGain == 1f && currentFadeGain < 1f)

        if (trackChanged || pauseChanged || gainChanged) {
            currentTrackId = trackId
            currentChangeSeq = changeSeq
            currentGamePaused = gamePaused
            currentFadeGain = clampedGain

            if (remasteredEnabled && isSlotSupported(activeSlot)) {
                executor.execute {
                    syncPlaybackLocked(trackId, changeSeq, gamePaused, clampedGain)
                }
            }
        }
        return wantMuteOriginal
    }

    fun release() {
        appPaused = true
        executor.execute { stopAndReleaseLocked() }
        executor.shutdown()
    }

    private fun requestPlaybackRefresh() {
        val tid = currentTrackId
        val seq = currentChangeSeq
        val paused = currentGamePaused
        val gain = currentFadeGain
        executor.execute {
            if (!remasteredEnabled || !isSlotSupported(activeSlot)) {
                stopAndReleaseLocked()
            } else {
                syncPlaybackLocked(tid, seq, paused, gain)
            }
        }
    }

    private fun syncPlaybackLocked(trackId: Int, changeSeq: Int, gamePaused: Boolean, fadeGain: Float) {
        if (!remasteredEnabled || !isSlotSupported(activeSlot)) {
            stopAndReleaseLocked()
            return
        }
        if (trackId <= 0) {
            stopAndReleaseLocked()
            return
        }
        val uri = matchedUris[trackId]
        if (uri == null) {
            stopAndReleaseLocked()
            return
        }

        val needsNewPlayer = (mediaPlayer == null) ||
            (playingTrackId != trackId) ||
            (playingChangeSeq != changeSeq) ||
            (playingUri != uri)

        if (needsNewPlayer) {
            stopAndReleaseLocked()
            val spec = SOLEIL_TRACK_BY_ID[trackId]
            val loop = spec?.loop ?: true
            try {
                val mp = MediaPlayer()
                mp.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                mp.setDataSource(context, uri)
                mp.isLooping = loop
                mp.prepare()
                mediaPlayer = mp
                playingTrackId = trackId
                playingChangeSeq = changeSeq
                playingUri = uri
                lastAppliedVolume = -1f
                applyEffectiveVolumeLocked(fadeGain)
                if (!appPaused && !globalMuted && !gamePaused) {
                    mp.start()
                }
            } catch (_: Throwable) {
                stopAndReleaseLocked()
            }
            return
        }

        applyEffectiveVolumeLocked(fadeGain)
        val mp = mediaPlayer ?: return
        if (appPaused || globalMuted || gamePaused) {
            if (mp.isPlaying) {
                try {
                    mp.pause()
                } catch (_: Throwable) {
                }
            }
        } else {
            if (!mp.isPlaying && fadeGain > 0.001f) {
                try {
                    mp.start()
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun pausePlayerLocked() {
        val mp = mediaPlayer ?: return
        try {
            if (mp.isPlaying) {
                mp.pause()
            }
        } catch (_: Throwable) {
        }
    }

    private fun resumeOrRefreshLocked() {
        if (!remasteredEnabled || !isSlotSupported(activeSlot)) {
            stopAndReleaseLocked()
            return
        }
        syncPlaybackLocked(currentTrackId, currentChangeSeq, currentGamePaused, currentFadeGain)
    }

    private fun applyEffectiveVolumeLocked(fadeGain: Float = currentFadeGain) {
        val mp = mediaPlayer ?: return
        val effective = if (globalMuted) 0f else (volumePercent / 100f) * fadeGain.coerceIn(0f, 1f)
        if (abs(effective - lastAppliedVolume) >= 0.01f) {
            lastAppliedVolume = effective
            try {
                mp.setVolume(effective, effective)
            } catch (_: Throwable) {
            }
        }
    }

    private fun stopAndReleaseLocked() {
        val mp = mediaPlayer
        mediaPlayer = null
        playingTrackId = 0
        playingChangeSeq = -1
        playingUri = null
        lastAppliedVolume = -1f
        if (mp != null) {
            try {
                if (mp.isPlaying) {
                    mp.stop()
                }
            } catch (_: Throwable) {
            }
            try {
                mp.release()
            } catch (_: Throwable) {
            }
        }
    }

    private fun rescanFolderSync(slot: GameSlot, treeUri: Uri): Int {
        matchedUris.clear()
        matchedTrackCount = 0
        if (slot != GameSlot.SOLEIL) {
            return 0
        }

        val foundFiles = mutableMapOf<String, Uri>()
        try {
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            scanDirectoryDocuments(treeUri, rootDocId, foundFiles, allowSubdirs = true)
        } catch (_: Throwable) {
            return 0
        }

        var count = 0
        for (spec in SOLEIL_TRACKS) {
            val key = normalizeTrackName(spec.canonicalName)
            val uri = foundFiles[key]
            if (uri != null) {
                matchedUris[spec.id] = uri
                count++
            }
        }
        matchedTrackCount = count
        return count
    }

    private fun scanDirectoryDocuments(
        treeUri: Uri,
        parentDocId: String,
        outNormalizedMap: MutableMap<String, Uri>,
        allowSubdirs: Boolean
    ) {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        val subdirs = mutableListOf<String>()
        context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            while (cursor.moveToNext()) {
                val docId = if (idCol >= 0) cursor.getString(idCol) else null
                val name = if (nameCol >= 0) cursor.getString(nameCol) else null
                val mime = if (mimeCol >= 0) cursor.getString(mimeCol) else null
                if (docId.isNullOrEmpty() || name.isNullOrEmpty()) continue

                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    if (allowSubdirs) {
                        subdirs.add(docId)
                    }
                    continue
                }
                if (name.lowercase(Locale.US).endsWith(".ogg")) {
                    val base = name.substring(0, name.length - 4)
                    val norm = normalizeTrackName(base)
                    val fileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                    if (!outNormalizedMap.containsKey(norm)) {
                        outNormalizedMap[norm] = fileUri
                    }
                }
            }
        }
        // Si no se encontro ningun .ogg en el nivel superior, buscar 1 nivel dentro de subcarpetas (ej. /bso/)
        if (allowSubdirs && outNormalizedMap.isEmpty()) {
            for (subId in subdirs) {
                scanDirectoryDocuments(treeUri, subId, outNormalizedMap, allowSubdirs = false)
            }
        }
    }

    private fun normalizeTrackName(raw: String): String {
        var s = raw.trim().lowercase(Locale.US)
        // Quitar prefijo numerico opcional tipo "01 - ", "01. ", "01_"
        s = s.replace(Regex("^\\d{1,2}\\s*[-._)]\\s*"), "")
        // Dejar solo letras y digitos para tolerar guiones, espacios o tildes simples
        s = s.replace(Regex("[^a-z0-9]+"), "")
        return s
    }

    private fun prefKeyEnabled(slot: GameSlot): String = "bso_enabled_${slot.gameId}"
    private fun prefKeyVolume(slot: GameSlot): String = "bso_volume_v2_${slot.gameId}"
    private fun prefKeyFolder(slot: GameSlot): String = "bso_folder_${slot.gameId}"

    companion object {
        private const val PREFS_NAME = "soleil_prefs"
        private const val DEFAULT_VOLUME_PERCENT = 40

        // Tabla exacta de las 26 pistas BGM del driver Z80 de Soleil (0x01..0x11 en banco 7, 0x21..0x29 en banco 6)
        val SOLEIL_TRACKS: List<TrackSpec> = listOf(
            TrackSpec(0x01, "Town"),
            TrackSpec(0x02, "Soleil Plaza"),
            TrackSpec(0x03, "Water Lily"),
            TrackSpec(0x04, "Anemone Beach"),
            TrackSpec(0x05, "Root Temple"),
            TrackSpec(0x06, "Dahlia Valley"),
            TrackSpec(0x07, "Rafflesia Training Grounds"),
            TrackSpec(0x08, "Opening"),
            TrackSpec(0x09, "Battle Theme 1"),
            TrackSpec(0x0A, "Animal Town"),
            TrackSpec(0x0B, "Burn Daisy"),
            TrackSpec(0x0C, "Castle Freesia"),
            TrackSpec(0x0D, "Camellia Desert"),
            TrackSpec(0x0E, "Mother Monster"),
            TrackSpec(0x0F, "Place of Peace"),
            TrackSpec(0x10, "Tower of Babel"),
            TrackSpec(0x11, "Fortuneteller"),
            TrackSpec(0x21, "Battle Theme 3"),
            TrackSpec(0x22, "Battle Theme 2"),
            TrackSpec(0x23, "Monster Area"),
            TrackSpec(0x24, "Data Select"),
            TrackSpec(0x25, "Game Over", loop = false),
            TrackSpec(0x26, "Desert Palace"),
            TrackSpec(0x27, "Overworld Map"),
            TrackSpec(0x28, "Ending", loop = false),
            TrackSpec(0x29, "Dark Night")
        )

        val SOLEIL_TRACK_BY_ID: Map<Int, TrackSpec> = SOLEIL_TRACKS.associateBy { it.id }
    }
}
