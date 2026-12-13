package com.toretto.soleilrecomp

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.SystemClock
import android.provider.DocumentsContract
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipInputStream
import kotlin.math.abs

class BsoPlayer(private val context: Context) {

    data class TrackSpec(
        val id: Int,
        val canonicalName: String,
        val loop: Boolean = true,
        val aliases: List<String> = emptyList()
    )

    private data class LoopMetadata(
        val sampleRate: Int,
        val loopStartSample: Long,
        val loopEndSample: Long
    )

    private sealed class TrackSource {
        data class DocumentUri(val uri: Uri) : TrackSource()
        data class ZipEntrySource(val zipUri: Uri, val entryName: String) : TrackSource()
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val playbackLock = Object()

    // Mapa lock-free de trackId -> fuente (.ogg directo o entrada dentro de .zip) para el juego activo
    private val matchedSources = ConcurrentHashMap<Int, TrackSource>()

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
    var isZipSource: Boolean = false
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

    @Volatile
    private var activeStream: OggLoopStream? = null

    // Reloj de continuidad de pista para sincronizar cambios Original (MD) <-> Remasterizada (.ogg)
    private var trackAccumulatedMs: Long = 0L
    private var trackClockStartMs: Long = -1L
    private var pendingRestoreTrackId: Int = 0
    private var pendingRestoreElapsedMs: Long = 0L

    data class FolderSelectionResult(
        val accepted: Boolean,
        val matchedCount: Int,
        val totalCount: Int,
        val detectedOtherSlot: GameSlot? = null
    )

    fun isSlotSupported(slot: GameSlot): Boolean =
        slot == GameSlot.SOLEIL || slot == GameSlot.STORY_OF_THOR || slot == GameSlot.LIGHT_CRUSADER

    fun hasFolderConfigured(slot: GameSlot): Boolean =
        !prefs.getString(prefKeyFolder(slot), null).isNullOrBlank()

    fun isRemasteredEnabledFor(slot: GameSlot): Boolean =
        hasFolderConfigured(slot) && prefs.getBoolean(prefKeyEnabled(slot), false)

    fun totalTracksFor(slot: GameSlot): Int = when (slot) {
        GameSlot.SOLEIL -> SOLEIL_TRACKS.size
        GameSlot.STORY_OF_THOR -> THOR_TRACKS.size
        GameSlot.LIGHT_CRUSADER -> LIGHT_CRUSADER_TRACKS.size
    }

    fun loadForSlot(slot: GameSlot) {
        activeSlot = slot
        totalTrackCount = totalTracksFor(slot)
        remasteredEnabled = prefs.getBoolean(prefKeyEnabled(slot), false)
        volumePercent = prefs.getInt(prefKeyVolume(slot), defaultVolumeFor(slot)).coerceIn(0, 100)
        folderUriString = prefs.getString(prefKeyFolder(slot), null)
        isZipSource = prefs.getString(prefKeySourceType(slot), SOURCE_FOLDER) == SOURCE_ZIP
        currentTrackId = 0
        currentChangeSeq = -1
        currentGamePaused = false
        currentFadeGain = 1.0f
        synchronized(playbackLock) {
            resetTrackClockLocked(0)
        }

        matchedSources.clear()
        matchedTrackCount = 0

        if (isSlotSupported(slot) && !folderUriString.isNullOrBlank()) {
            val uri = Uri.parse(folderUriString)
            if (isZipSource) {
                rescanZipSync(slot, uri)
            } else {
                rescanFolderSync(slot, uri)
            }
        }
        stopActiveStream()
    }

    fun validateAndSetFolderUri(slot: GameSlot, treeUri: Uri): FolderSelectionResult {
        val total = totalTracksFor(slot)
        val foundFiles = mutableMapOf<String, Uri>()
        try {
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            scanDirectoryDocuments(treeUri, rootDocId, foundFiles, allowSubdirs = true)
        } catch (_: Throwable) {
            return FolderSelectionResult(accepted = false, matchedCount = 0, totalCount = total)
        }

        val targetMatches = countMatchesForSlot(slot, foundFiles.keys)
        var bestOtherSlot: GameSlot? = null
        var bestOtherMatches = 0
        for (other in GameSlot.values()) {
            if (other == slot) continue
            val m = countMatchesForSlot(other, foundFiles.keys)
            if (m > bestOtherMatches) {
                bestOtherMatches = m
                bestOtherSlot = other
            }
        }

        // Rechazar si no hay pistas válidas del juego elegido o si claramente pertenece a otro juego de la trilogía
        if (targetMatches == 0 || (bestOtherMatches > targetMatches && bestOtherMatches >= 2)) {
            return FolderSelectionResult(
                accepted = false,
                matchedCount = targetMatches,
                totalCount = total,
                detectedOtherSlot = if (bestOtherMatches >= 2) bestOtherSlot else null
            )
        }

        try {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(treeUri, flags)
        } catch (_: SecurityException) {
            // Algunos proveedores no soportan permisos persistentes; aun asi intentamos leer.
        }
        val uriStr = treeUri.toString()
        prefs.edit()
            .putString(prefKeyFolder(slot), uriStr)
            .putString(prefKeySourceType(slot), SOURCE_FOLDER)
            .putBoolean(prefKeyEnabled(slot), true)
            .apply()

        if (slot == activeSlot) {
            folderUriString = uriStr
            isZipSource = false
            val count = populateMatchesForSlot(slot, foundFiles.mapValues { TrackSource.DocumentUri(it.value) })
            remasteredEnabled = true
            refreshPlaybackState()
            return FolderSelectionResult(accepted = true, matchedCount = count, totalCount = total)
        }
        return FolderSelectionResult(accepted = true, matchedCount = targetMatches, totalCount = total)
    }

    fun validateAndSetZipUri(
        slot: GameSlot,
        zipUri: Uri,
        takePersistablePermission: Boolean = true
    ): FolderSelectionResult {
        val total = totalTracksFor(slot)
        val foundEntries = scanZipOggEntries(zipUri)
        if (foundEntries.isEmpty()) {
            return FolderSelectionResult(accepted = false, matchedCount = 0, totalCount = total)
        }

        val targetMatches = countMatchesForSlot(slot, foundEntries.keys)
        var bestOtherSlot: GameSlot? = null
        var bestOtherMatches = 0
        for (other in GameSlot.values()) {
            if (other == slot) continue
            val m = countMatchesForSlot(other, foundEntries.keys)
            if (m > bestOtherMatches) {
                bestOtherMatches = m
                bestOtherSlot = other
            }
        }

        if (targetMatches == 0 || (bestOtherMatches > targetMatches && bestOtherMatches >= 2)) {
            return FolderSelectionResult(
                accepted = false,
                matchedCount = targetMatches,
                totalCount = total,
                detectedOtherSlot = if (bestOtherMatches >= 2) bestOtherSlot else null
            )
        }

        if (takePersistablePermission) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    zipUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: SecurityException) {
                // Si viene de un treeUri ya persistido, hereda el permiso del arbol padre.
            }
        }

        val uriStr = zipUri.toString()
        prefs.edit()
            .putString(prefKeyFolder(slot), uriStr)
            .putString(prefKeySourceType(slot), SOURCE_ZIP)
            .putBoolean(prefKeyEnabled(slot), true)
            .apply()

        if (slot == activeSlot) {
            folderUriString = uriStr
            isZipSource = true
            val count = populateMatchesForSlot(
                slot,
                foundEntries.mapValues { TrackSource.ZipEntrySource(zipUri, it.value) }
            )
            remasteredEnabled = true
            refreshPlaybackState()
            return FolderSelectionResult(accepted = true, matchedCount = count, totalCount = total)
        }
        return FolderSelectionResult(accepted = true, matchedCount = targetMatches, totalCount = total)
    }

    fun detectBestSlotForZipUri(zipUri: Uri): Pair<GameSlot, Int>? {
        val foundEntries = scanZipOggEntries(zipUri)
        if (foundEntries.isEmpty()) return null
        return pickBestSlotFromKeys(foundEntries.keys)
    }

    fun detectBestSlotForSubdir(treeUri: Uri, subdirDocId: String): Pair<GameSlot, Int>? {
        val foundFiles = mutableMapOf<String, Uri>()
        try {
            scanDirectoryDocuments(treeUri, subdirDocId, foundFiles, allowSubdirs = false)
        } catch (_: Throwable) {
            return null
        }
        if (foundFiles.isEmpty()) return null
        return pickBestSlotFromKeys(foundFiles.keys)
    }

    fun setSubdirFromParentTree(slot: GameSlot, treeUri: Uri, subdirDocId: String): FolderSelectionResult {
        val total = totalTracksFor(slot)
        val foundFiles = mutableMapOf<String, Uri>()
        try {
            scanDirectoryDocuments(treeUri, subdirDocId, foundFiles, allowSubdirs = false)
        } catch (_: Throwable) {
            return FolderSelectionResult(accepted = false, matchedCount = 0, totalCount = total)
        }
        val targetMatches = countMatchesForSlot(slot, foundFiles.keys)
        if (targetMatches == 0) {
            return FolderSelectionResult(accepted = false, matchedCount = 0, totalCount = total)
        }
        // Guardamos treeUri padre + docId del subdirectorio para heredar el permiso persistente del árbol padre.
        val uriStr = "${treeUri}##SUBDOC##${subdirDocId}"
        prefs.edit()
            .putString(prefKeyFolder(slot), uriStr)
            .putString(prefKeySourceType(slot), SOURCE_FOLDER)
            .putBoolean(prefKeyEnabled(slot), true)
            .apply()
        if (slot == activeSlot) {
            folderUriString = uriStr
            isZipSource = false
            val count = populateMatchesForSlot(slot, foundFiles.mapValues { TrackSource.DocumentUri(it.value) })
            remasteredEnabled = true
            refreshPlaybackState()
            return FolderSelectionResult(accepted = true, matchedCount = count, totalCount = total)
        }
        return FolderSelectionResult(accepted = true, matchedCount = targetMatches, totalCount = total)
    }

    private fun pickBestSlotFromKeys(keys: Set<String>): Pair<GameSlot, Int>? {
        var bestSlot: GameSlot? = null
        var bestMatches = 0
        var secondMatches = 0
        for (slot in GameSlot.values()) {
            val m = countMatchesForSlot(slot, keys)
            if (m > bestMatches) {
                secondMatches = bestMatches
                bestMatches = m
                bestSlot = slot
            } else if (m > secondMatches) {
                secondMatches = m
            }
        }
        if (bestSlot == null || bestMatches < 2 || bestMatches <= secondMatches) return null
        return bestSlot to bestMatches
    }

    fun clearFolder(slot: GameSlot) {
        prefs.edit()
            .remove(prefKeyFolder(slot))
            .remove(prefKeySourceType(slot))
            .putBoolean(prefKeyEnabled(slot), false)
            .apply()
        if (slot == activeSlot) {
            folderUriString = null
            isZipSource = false
            remasteredEnabled = false
            matchedSources.clear()
            matchedTrackCount = 0
            stopActiveStream()
        }
    }

    fun setRemasteredEnabled(enabled: Boolean) {
        remasteredEnabled = enabled
        prefs.edit().putBoolean(prefKeyEnabled(activeSlot), enabled).apply()
        if (!enabled) {
            stopActiveStream()
        } else {
            refreshPlaybackState()
        }
    }

    fun setVolumePercent(percent: Int) {
        val clamped = percent.coerceIn(0, 100)
        volumePercent = clamped
        prefs.edit().putInt(prefKeyVolume(activeSlot), clamped).apply()
        updateStreamVolumeAndPause()
    }

    fun setGlobalMuted(muted: Boolean) {
        globalMuted = muted
        updateStreamVolumeAndPause()
    }

    fun setAppPaused(paused: Boolean) {
        appPaused = paused
        synchronized(playbackLock) {
            updateTrackClockStateLocked()
        }
        updateStreamVolumeAndPause()
    }

    fun stopPlayback() {
        currentTrackId = 0
        currentChangeSeq = -1
        currentGamePaused = false
        currentFadeGain = 1.0f
        synchronized(playbackLock) {
            pendingRestoreTrackId = 0
            pendingRestoreElapsedMs = 0L
            resetTrackClockLocked(0)
            stopActiveStreamLocked()
        }
    }

    fun getCurrentTrackElapsedMs(): Long {
        synchronized(playbackLock) {
            return getCurrentTrackElapsedMsLocked()
        }
    }

    fun prepareRestoreTrackPosition(trackId: Int, elapsedMs: Long) {
        currentTrackId = 0
        currentChangeSeq = -1
        currentGamePaused = false
        currentFadeGain = 1.0f
        synchronized(playbackLock) {
            pendingRestoreTrackId = if (trackId > 0) trackId else 0
            pendingRestoreElapsedMs = elapsedMs.coerceAtLeast(0L)
            resetTrackClockLocked(0)
            stopActiveStreamLocked()
        }
    }

    fun hasMatchedTrack(trackId: Int): Boolean =
        isSlotSupported(activeSlot) && trackId > 0 && matchedSources.containsKey(trackId)

    fun shouldMuteOriginalBgm(trackId: Int): Boolean =
        remasteredEnabled && hasMatchedTrack(trackId)

    fun getTrackDisplayName(trackId: Int): String {
        if (trackId <= 0) return "Silencio"
        val spec = trackSpecFor(activeSlot, trackId)
        val hexFmt = if (activeSlot == GameSlot.STORY_OF_THOR) "0x%04X" else "0x%02X"
        return if (spec != null) {
            String.format(Locale.US, "$hexFmt — %s", trackId, spec.canonicalName)
        } else {
            String.format(Locale.US, "$hexFmt — Pista desconocida", trackId)
        }
    }

    fun getShortTrackName(trackId: Int): String? {
        if (trackId <= 0) return null
        val spec = trackSpecFor(activeSlot, trackId)
        if (spec != null) return spec.canonicalName
        val hexFmt = if (activeSlot == GameSlot.STORY_OF_THOR) "0x%04X" else "0x%02X"
        return String.format(Locale.US, hexFmt, trackId)
    }

    private fun trackSpecFor(slot: GameSlot, trackId: Int): TrackSpec? = when (slot) {
        GameSlot.SOLEIL -> SOLEIL_TRACK_BY_ID[trackId]
        GameSlot.STORY_OF_THOR -> THOR_ALL_TRACK_BY_ID[trackId]
        GameSlot.LIGHT_CRUSADER -> LIGHT_CRUSADER_ALL_TRACK_BY_ID[trackId]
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

            synchronized(playbackLock) {
                if (trackChanged) {
                    if (pendingRestoreTrackId > 0 && pendingRestoreTrackId == trackId) {
                        trackAccumulatedMs = pendingRestoreElapsedMs
                        val shouldRun = trackId > 0 && !appPaused && !currentGamePaused && currentFadeGain > 0.001f
                        trackClockStartMs = if (shouldRun) SystemClock.elapsedRealtime() else -1L
                        pendingRestoreTrackId = 0
                        pendingRestoreElapsedMs = 0L
                    } else {
                        pendingRestoreTrackId = 0
                        pendingRestoreElapsedMs = 0L
                        resetTrackClockLocked(trackId)
                    }
                } else {
                    updateTrackClockStateLocked()
                }
            }

            if (remasteredEnabled && isSlotSupported(activeSlot)) {
                if (trackChanged) {
                    startOrStopStreamFor(trackId, changeSeq)
                } else {
                    updateStreamVolumeAndPause()
                }
            }
        }
        return wantMuteOriginal
    }

    fun release() {
        appPaused = true
        stopActiveStream()
    }

    private fun effectiveVolume(): Float {
        if (globalMuted) return 0f
        return (volumePercent / 100f) * currentFadeGain.coerceIn(0f, 1f)
    }

    private fun shouldBePaused(): Boolean =
        appPaused || globalMuted || currentGamePaused || currentFadeGain <= 0.001f

    private fun refreshPlaybackState() {
        if (!remasteredEnabled || !isSlotSupported(activeSlot)) {
            stopActiveStream()
            return
        }
        startOrStopStreamFor(currentTrackId, currentChangeSeq)
    }

    private fun resetTrackClockLocked(trackId: Int) {
        trackAccumulatedMs = 0L
        val shouldRun = trackId > 0 && !appPaused && !currentGamePaused && currentFadeGain > 0.001f
        trackClockStartMs = if (shouldRun) SystemClock.elapsedRealtime() else -1L
    }

    private fun updateTrackClockStateLocked() {
        val shouldRun = currentTrackId > 0 && !appPaused && !currentGamePaused && currentFadeGain > 0.001f
        val now = SystemClock.elapsedRealtime()
        if (shouldRun && trackClockStartMs < 0L) {
            trackClockStartMs = now
        } else if (!shouldRun && trackClockStartMs >= 0L) {
            trackAccumulatedMs += (now - trackClockStartMs).coerceAtLeast(0L)
            trackClockStartMs = -1L
        }
    }

    private fun getCurrentTrackElapsedMsLocked(): Long {
        var total = trackAccumulatedMs
        if (trackClockStartMs >= 0L) {
            total += (SystemClock.elapsedRealtime() - trackClockStartMs).coerceAtLeast(0L)
        }
        return total.coerceAtLeast(0L)
    }

    private fun startOrStopStreamFor(trackId: Int, changeSeq: Int) {
        synchronized(playbackLock) {
            if (!remasteredEnabled || !isSlotSupported(activeSlot) || trackId <= 0) {
                stopActiveStreamLocked()
                return
            }
            val source = matchedSources[trackId]
            if (source == null) {
                stopActiveStreamLocked()
                return
            }
            val existing = activeStream
            if (existing != null &&
                existing.trackId == trackId &&
                existing.changeSeq == changeSeq &&
                existing.source == source &&
                existing.isAlive()
            ) {
                existing.setVolume(effectiveVolume())
                existing.setPaused(shouldBePaused())
                return
            }

            stopActiveStreamLocked()
            val spec = trackSpecFor(activeSlot, trackId)
            val defaultLoop = spec?.loop ?: true
            val resumeMs = getCurrentTrackElapsedMsLocked()
            val stream = OggLoopStream(
                context = context,
                trackId = trackId,
                changeSeq = changeSeq,
                source = source,
                defaultLoop = defaultLoop,
                initialElapsedMs = resumeMs,
                initialVolume = effectiveVolume(),
                initialPaused = shouldBePaused()
            )
            activeStream = stream
            stream.start()
        }
    }

    private fun updateStreamVolumeAndPause() {
        val stream = activeStream ?: return
        stream.setVolume(effectiveVolume())
        stream.setPaused(shouldBePaused())
    }

    private fun stopActiveStream() {
        synchronized(playbackLock) {
            stopActiveStreamLocked()
        }
    }

    private fun stopActiveStreamLocked() {
        val prev = activeStream
        activeStream = null
        prev?.stopAsync()
    }

    private class ByteArrayMediaDataSource(private val data: ByteArray) : MediaDataSource() {
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (position < 0L || position >= data.size) return -1
            val remaining = (data.size - position).toInt()
            val toRead = minOf(size, remaining)
            System.arraycopy(data, position.toInt(), buffer, offset, toRead)
            return toRead
        }

        override fun getSize(): Long = data.size.toLong()

        override fun close() {}
    }

    // Reproductor nativo OGG en streaming (MediaExtractor + MediaCodec + AudioTrack)
    // con soporte exacto al sample para etiquetas Vorbis LOOPSTART / LOOPLENGTH / LOOPEND,
    // tanto desde archivo .ogg directo como desde entrada dentro de un .zip.
    private class OggLoopStream(
        private val context: Context,
        val trackId: Int,
        val changeSeq: Int,
        val source: TrackSource,
        private val defaultLoop: Boolean,
        private val initialElapsedMs: Long,
        initialVolume: Float,
        initialPaused: Boolean
    ) {
        private val stateLock = Object()
        @Volatile
        private var stopRequested = false
        @Volatile
        private var paused = initialPaused
        @Volatile
        private var targetVolume = initialVolume
        @Volatile
        private var running = false
        @Volatile
        private var activeAudioTrack: AudioTrack? = null
        private var thread: Thread? = null

        fun isAlive(): Boolean = running && !stopRequested

        fun start() {
            running = true
            val t = Thread({ runDecodeLoop() }, "SoleilBsoStream-$trackId").apply {
                isDaemon = true
            }
            thread = t
            t.start()
        }

        fun setPaused(isPaused: Boolean) {
            synchronized(stateLock) {
                paused = isPaused
                stateLock.notifyAll()
            }
        }

        fun setVolume(vol: Float) {
            targetVolume = vol.coerceIn(0f, 1f)
        }

        fun stopAsync() {
            synchronized(stateLock) {
                stopRequested = true
                stateLock.notifyAll()
            }
            val t = activeAudioTrack
            if (t != null) {
                try {
                    t.pause()
                    t.flush()
                } catch (_: Throwable) {
                }
            }
            thread?.interrupt()
        }

        private fun runDecodeLoop() {
            var extractor: MediaExtractor? = null
            var codec: MediaCodec? = null
            var audioTrack: AudioTrack? = null

            try {
                val ex = MediaExtractor()
                val loopMeta: LoopMetadata? = when (source) {
                    is TrackSource.DocumentUri -> {
                        val meta = readVorbisLoopMetadataFromUri(context, source.uri)
                        if (stopRequested) return
                        ex.setDataSource(context, source.uri, null)
                        meta
                    }
                    is TrackSource.ZipEntrySource -> {
                        val entryBytes = readZipEntryBytes(context, source.zipUri, source.entryName)
                        if (entryBytes == null || entryBytes.isEmpty() || stopRequested) {
                            ex.release()
                            return
                        }
                        val meta = readVorbisLoopMetadataFromBytes(entryBytes, minOf(entryBytes.size, 16384))
                        ex.setDataSource(ByteArrayMediaDataSource(entryBytes))
                        meta
                    }
                }
                extractor = ex

                var trackIdx = -1
                var format: MediaFormat? = null
                var mime: String? = null
                for (i in 0 until ex.trackCount) {
                    val f = ex.getTrackFormat(i)
                    val m = f.getString(MediaFormat.KEY_MIME) ?: continue
                    if (m.startsWith("audio/")) {
                        trackIdx = i
                        format = f
                        mime = m
                        break
                    }
                }
                if (trackIdx < 0 || format == null || mime == null || stopRequested) {
                    return
                }
                ex.selectTrack(trackIdx)

                val dec = MediaCodec.createDecoderByType(mime)
                dec.configure(format, null, null, 0)
                dec.start()
                codec = dec

                var sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                    format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                } else {
                    loopMeta?.sampleRate ?: 44100
                }
                var channelCount = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                    format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                } else {
                    2
                }

                val hasExplicitLoop = loopMeta != null && loopMeta.loopStartSample >= 0L &&
                    loopMeta.loopEndSample > loopMeta.loopStartSample
                val shouldLoop = hasExplicitLoop || defaultLoop
                val loopStartSample = if (hasExplicitLoop) loopMeta!!.loopStartSample else 0L
                val loopEndSample = if (hasExplicitLoop) loopMeta!!.loopEndSample else Long.MAX_VALUE
                val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                    format.getLong(MediaFormat.KEY_DURATION)
                } else {
                    -1L
                }

                // Continuidad al alternar Original (MD) -> Remasterizada (.ogg) a mitad de cancion
                val startSample: Long = if (initialElapsedMs >= 150L) {
                    val rawSample = (initialElapsedMs * sampleRate.toLong()) / 1000L
                    if (hasExplicitLoop) {
                        val loopLen = (loopEndSample - loopStartSample).coerceAtLeast(1L)
                        if (rawSample >= loopEndSample) {
                            loopStartSample + ((rawSample - loopStartSample) % loopLen)
                        } else {
                            rawSample
                        }
                    } else if (shouldLoop) {
                        if (durationUs > 0L) {
                            val totalSamples = (durationUs * sampleRate.toLong()) / 1_000_000L
                            if (totalSamples > 0L) rawSample % totalSamples else 0L
                        } else {
                            0L
                        }
                    } else {
                        if (durationUs > 0L && initialElapsedMs * 1000L >= durationUs) {
                            return
                        }
                        rawSample
                    }
                } else {
                    0L
                }

                fun buildAudioTrack(sr: Int, ch: Int): AudioTrack {
                    val chMask = if (ch <= 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
                    val minBuf = AudioTrack.getMinBufferSize(sr, chMask, AudioFormat.ENCODING_PCM_16BIT)
                        .coerceAtLeast(4096)
                    val bufBytes = maxOf(minBuf * 2, sr * ch * 2 / 5) // ~200 ms de colchon
                    val attrs = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                    val fmt = AudioFormat.Builder()
                        .setSampleRate(sr)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(chMask)
                        .build()
                    val t = AudioTrack.Builder()
                        .setAudioAttributes(attrs)
                        .setAudioFormat(fmt)
                        .setBufferSizeInBytes(bufBytes)
                        .setTransferMode(AudioTrack.MODE_STREAM)
                        .build()
                    t.setVolume(targetVolume)
                    if (!paused) {
                        t.play()
                    }
                    return t
                }

                audioTrack = buildAudioTrack(sampleRate, channelCount)
                activeAudioTrack = audioTrack
                var lastAppliedVol = targetVolume
                var trackIsPlaying = !paused

                val bufInfo = MediaCodec.BufferInfo()
                var inputEos = false
                var currentSamplePos = 0L
                var skipUntilSample = -1L
                var pcmScratch = ByteArray(16384)

                fun seekToSample(targetSample: Long) {
                    val clamped = targetSample.coerceAtLeast(0L)
                    val targetUs = (clamped * 1_000_000L) / sampleRate.coerceAtLeast(1)
                    ex.seekTo(targetUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                    dec.flush()
                    inputEos = false
                    skipUntilSample = clamped
                    currentSamplePos = clamped
                }

                fun seekToLoopStart() {
                    seekToSample(loopStartSample)
                }

                if (startSample > 0L) {
                    seekToSample(startSample)
                }

                while (!stopRequested) {
                    // Gestion de pausa sin consumir CPU
                    if (paused) {
                        if (trackIsPlaying) {
                            try {
                                audioTrack?.pause()
                            } catch (_: Throwable) {
                            }
                            trackIsPlaying = false
                        }
                        synchronized(stateLock) {
                            while (paused && !stopRequested) {
                                try {
                                    stateLock.wait()
                                } catch (_: InterruptedException) {
                                    if (stopRequested) break
                                }
                            }
                        }
                        if (stopRequested) break
                        if (!trackIsPlaying) {
                            try {
                                audioTrack?.play()
                            } catch (_: Throwable) {
                            }
                            trackIsPlaying = true
                        }
                    }

                    val wantVol = targetVolume
                    if (abs(wantVol - lastAppliedVol) >= 0.01f) {
                        lastAppliedVol = wantVol
                        try {
                            audioTrack?.setVolume(wantVol)
                        } catch (_: Throwable) {
                        }
                    }

                    // Alimentar entrada al decodificador
                    if (!inputEos) {
                        val inIdx = dec.dequeueInputBuffer(5000L)
                        if (inIdx >= 0) {
                            val inBuf = dec.getInputBuffer(inIdx)
                            if (inBuf != null) {
                                val sampleSize = ex.readSampleData(inBuf, 0)
                                if (sampleSize < 0) {
                                    dec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                    inputEos = true
                                } else {
                                    val pts = ex.sampleTime.coerceAtLeast(0L)
                                    dec.queueInputBuffer(inIdx, 0, sampleSize, pts, 0)
                                    ex.advance()
                                }
                            }
                        }
                    }

                    // Drenar salida PCM
                    val outIdx = dec.dequeueOutputBuffer(bufInfo, 10000L)
                    if (outIdx >= 0) {
                        val outBuf = dec.getOutputBuffer(outIdx)
                        val bytesPerFrame = (channelCount * 2).coerceAtLeast(2)
                        var didLoopSeek = false

                        if (outBuf != null && bufInfo.size > 0) {
                            outBuf.position(bufInfo.offset)
                            outBuf.limit(bufInfo.offset + bufInfo.size)

                            val totalFrames = bufInfo.size / bytesPerFrame
                            var startFrame = 0
                            var framesToWrite = totalFrames

                            // Tras un salto de bucle, descartar las muestras anteriores al sample exacto LOOPSTART
                            if (skipUntilSample >= 0L) {
                                val bufStartSample = (bufInfo.presentationTimeUs * sampleRate + 500_000L) / 1_000_000L
                                val bufEndSample = bufStartSample + totalFrames
                                if (bufEndSample <= skipUntilSample) {
                                    framesToWrite = 0
                                } else {
                                    if (bufStartSample < skipUntilSample) {
                                        startFrame = (skipUntilSample - bufStartSample).toInt()
                                            .coerceIn(0, totalFrames)
                                        framesToWrite = totalFrames - startFrame
                                    }
                                    currentSamplePos = skipUntilSample
                                    skipUntilSample = -1L
                                }
                            }

                            // Cortar exactamente en LOOPSTART + LOOPLENGTH para bucle sin costuras
                            if (framesToWrite > 0 && shouldLoop && loopEndSample < Long.MAX_VALUE) {
                                val remainingUntilLoop = loopEndSample - currentSamplePos
                                if (remainingUntilLoop <= 0L) {
                                    framesToWrite = 0
                                    didLoopSeek = true
                                } else if (framesToWrite > remainingUntilLoop) {
                                    framesToWrite = remainingUntilLoop.toInt()
                                    didLoopSeek = true
                                }
                            }

                            if (framesToWrite > 0 && !stopRequested) {
                                val byteCount = framesToWrite * bytesPerFrame
                                if (pcmScratch.size < byteCount) {
                                    pcmScratch = ByteArray(byteCount)
                                }
                                outBuf.position(bufInfo.offset + startFrame * bytesPerFrame)
                                outBuf.get(pcmScratch, 0, byteCount)
                                var offset = 0
                                while (offset < byteCount && !stopRequested && !paused) {
                                    val written = audioTrack?.write(
                                        pcmScratch,
                                        offset,
                                        byteCount - offset,
                                        AudioTrack.WRITE_BLOCKING
                                    ) ?: break
                                    if (written <= 0) break
                                    offset += written
                                }
                                currentSamplePos += framesToWrite
                            }
                        }

                        val isEos = (bufInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        dec.releaseOutputBuffer(outIdx, false)

                        if (didLoopSeek) {
                            seekToLoopStart()
                        } else if (isEos) {
                            if (shouldLoop) {
                                seekToLoopStart()
                            } else {
                                // Pista sin bucle (ej. Game Over): esperar a que termine de sonar
                                break
                            }
                        }
                    } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val newFmt = dec.outputFormat
                        val newSr = if (newFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            newFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        } else {
                            sampleRate
                        }
                        val newCh = if (newFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            newFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        } else {
                            channelCount
                        }
                        if (newSr != sampleRate || newCh != channelCount) {
                            sampleRate = newSr
                            channelCount = newCh
                            try {
                                audioTrack?.pause()
                                audioTrack?.flush()
                                audioTrack?.release()
                            } catch (_: Throwable) {
                            }
                            audioTrack = buildAudioTrack(sampleRate, channelCount)
                activeAudioTrack = audioTrack
                            lastAppliedVol = targetVolume
                            trackIsPlaying = !paused
                        }
                    }
                }
            } catch (_: Throwable) {
                // Si el archivo falla o se interrumpe al cambiar de sala, salir limpiamente
            } finally {
                running = false
                activeAudioTrack = null
                try {
                    audioTrack?.pause()
                    audioTrack?.flush()
                    audioTrack?.release()
                } catch (_: Throwable) {
                }
                try {
                    codec?.stop()
                    codec?.release()
                } catch (_: Throwable) {
                }
                try {
                    extractor?.release()
                } catch (_: Throwable) {
                }
            }
        }

        private fun readZipEntryBytes(context: Context, zipUri: Uri, targetEntryName: String): ByteArray? {
            return try {
                context.contentResolver.openInputStream(zipUri)?.use { raw ->
                    ZipInputStream(raw.buffered(32768)).use { zis ->
                        var entry = zis.nextEntry
                        while (entry != null && !stopRequested) {
                            if (!entry.isDirectory && entry.name == targetEntryName) {
                                val out = ByteArrayOutputStream(
                                    if (entry.size in 1L..32_000_000L) entry.size.toInt() else 65536
                                )
                                val buf = ByteArray(16384)
                                while (!stopRequested) {
                                    val n = zis.read(buf)
                                    if (n <= 0) break
                                    out.write(buf, 0, n)
                                }
                                return if (stopRequested) null else out.toByteArray()
                            }
                            zis.closeEntry()
                            entry = zis.nextEntry
                        }
                    }
                }
                null
            } catch (_: Throwable) {
                null
            }
        }

        private fun readVorbisLoopMetadataFromUri(context: Context, uri: Uri): LoopMetadata? {
            val headerBytes = ByteArray(16384)
            var totalRead = 0
            try {
                context.contentResolver.openInputStream(uri)?.use { ins ->
                    while (totalRead < headerBytes.size) {
                        val n = ins.read(headerBytes, totalRead, headerBytes.size - totalRead)
                        if (n <= 0) break
                        totalRead += n
                    }
                }
            } catch (_: Throwable) {
                return null
            }
            return readVorbisLoopMetadataFromBytes(headerBytes, totalRead)
        }

        private fun readVorbisLoopMetadataFromBytes(headerBytes: ByteArray, totalRead: Int): LoopMetadata? {
            if (totalRead < 64) return null

            // 1) Identificacion Vorbis: 0x01 "vorbis" -> sampleRate en offset +12 (uint32 LE)
            var sampleRate = 44100
            val idIdx = findPattern(headerBytes, totalRead, VORBIS_ID_MAGIC)
            if (idIdx >= 0 && idIdx + 16 <= totalRead) {
                sampleRate = readUInt32LE(headerBytes, idIdx + 12).toInt().coerceIn(8000, 192000)
            }

            // 2) Comentarios Vorbis: 0x03 "vorbis" -> etiquetas LOOPSTART, LOOPLENGTH, LOOPEND
            val comIdx = findPattern(headerBytes, totalRead, VORBIS_COMMENT_MAGIC)
            if (comIdx < 0) return null

            var p = comIdx + VORBIS_COMMENT_MAGIC.size
            if (p + 4 > totalRead) return null
            val vendorLen = readUInt32LE(headerBytes, p).toInt()
            p += 4
            if (vendorLen < 0 || p + vendorLen + 4 > totalRead) return null
            p += vendorLen

            val commentCount = readUInt32LE(headerBytes, p).toInt().coerceIn(0, 64)
            p += 4

            var loopStart = -1L
            var loopLength = -1L
            var loopEnd = -1L

            for (i in 0 until commentCount) {
                if (p + 4 > totalRead) break
                val len = readUInt32LE(headerBytes, p).toInt()
                p += 4
                if (len < 0 || p + len > totalRead) break
                val tag = String(headerBytes, p, len, Charsets.UTF_8)
                p += len
                val eq = tag.indexOf('=')
                if (eq > 0) {
                    val key = tag.substring(0, eq).trim().uppercase(Locale.US)
                    val value = tag.substring(eq + 1).trim().toLongOrNull() ?: continue
                    when (key) {
                        "LOOPSTART" -> loopStart = value
                        "LOOPLENGTH" -> loopLength = value
                        "LOOPEND" -> loopEnd = value
                    }
                }
            }

            if (loopStart < 0L) return null
            val resolvedEnd = when {
                loopLength > 0L -> loopStart + loopLength
                loopEnd > loopStart -> loopEnd
                else -> Long.MAX_VALUE
            }
            return LoopMetadata(sampleRate, loopStart, resolvedEnd)
        }

        private fun findPattern(buf: ByteArray, length: Int, pat: ByteArray): Int {
            val limit = length - pat.size
            outer@ for (i in 0..limit) {
                for (j in pat.indices) {
                    if (buf[i + j] != pat[j]) continue@outer
                }
                return i
            }
            return -1
        }

        private fun readUInt32LE(buf: ByteArray, offset: Int): Long {
            return ByteBuffer.wrap(buf, offset, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFF_FFFFL
        }
    }

    private fun specsForSlot(slot: GameSlot): List<TrackSpec> = when (slot) {
        GameSlot.SOLEIL -> SOLEIL_TRACKS
        GameSlot.STORY_OF_THOR -> THOR_TRACKS
        GameSlot.LIGHT_CRUSADER -> LIGHT_CRUSADER_TRACKS
    }

    private fun countMatchesForSlot(slot: GameSlot, foundKeys: Set<String>): Int {
        var count = 0
        for (spec in specsForSlot(slot)) {
            var matched = foundKeys.contains(normalizeTrackName(spec.canonicalName))
            if (!matched) {
                for (alias in spec.aliases) {
                    if (foundKeys.contains(normalizeTrackName(alias))) {
                        matched = true
                        break
                    }
                }
            }
            if (matched) count++
        }
        return count
    }

    private fun populateMatchesForSlot(slot: GameSlot, foundSources: Map<String, TrackSource>): Int {
        matchedSources.clear()
        var count = 0
        for (spec in specsForSlot(slot)) {
            var src = foundSources[normalizeTrackName(spec.canonicalName)]
            if (src == null) {
                for (alias in spec.aliases) {
                    src = foundSources[normalizeTrackName(alias)]
                    if (src != null) break
                }
            }
            if (src != null) {
                matchedSources[spec.id] = src
                count++
            }
        }
        matchedTrackCount = count
        return count
    }

    private fun rescanZipSync(slot: GameSlot, zipUri: Uri): Int {
        matchedSources.clear()
        matchedTrackCount = 0
        val foundEntries = scanZipOggEntries(zipUri)
        if (foundEntries.isEmpty()) return 0
        return populateMatchesForSlot(
            slot,
            foundEntries.mapValues { TrackSource.ZipEntrySource(zipUri, it.value) }
        )
    }

    private fun scanZipOggEntries(zipUri: Uri): Map<String, String> {
        val out = mutableMapOf<String, String>()
        try {
            context.contentResolver.openInputStream(zipUri)?.use { raw ->
                ZipInputStream(raw.buffered(32768)).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        if (!entry.isDirectory) {
                            val fullName = entry.name
                            val slashIdx = maxOf(fullName.lastIndexOf('/'), fullName.lastIndexOf('\\'))
                            val baseName = if (slashIdx >= 0) fullName.substring(slashIdx + 1) else fullName
                            if (!baseName.startsWith("._") && baseName.lowercase(Locale.US).endsWith(".ogg")) {
                                val stem = baseName.substring(0, baseName.length - 4)
                                val norm = normalizeTrackName(stem)
                                if (!out.containsKey(norm)) {
                                    out[norm] = fullName
                                }
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            }
        } catch (_: Throwable) {
        }
        return out
    }

    private fun rescanFolderSync(slot: GameSlot, rawUriOrSubdoc: Uri): Int {
        matchedSources.clear()
        matchedTrackCount = 0

        val foundFiles = mutableMapOf<String, Uri>()
        val rawStr = rawUriOrSubdoc.toString()
        try {
            val subMarker = "##SUBDOC##"
            val markerIdx = rawStr.indexOf(subMarker)
            if (markerIdx > 0) {
                val parentTreeUri = Uri.parse(rawStr.substring(0, markerIdx))
                val subDocId = rawStr.substring(markerIdx + subMarker.length)
                scanDirectoryDocuments(parentTreeUri, subDocId, foundFiles, allowSubdirs = false)
            } else {
                val rootDocId = DocumentsContract.getTreeDocumentId(rawUriOrSubdoc)
                scanDirectoryDocuments(rawUriOrSubdoc, rootDocId, foundFiles, allowSubdirs = true)
            }
        } catch (_: Throwable) {
            return 0
        }

        return populateMatchesForSlot(slot, foundFiles.mapValues { TrackSource.DocumentUri(it.value) })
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
        s = s.replace(REGEX_TRACK_PREFIX, "")
        // Dejar solo letras y digitos para tolerar guiones, espacios o tildes simples
        s = s.replace(REGEX_NON_ALNUM, "")
        return s
    }

    private fun defaultVolumeFor(slot: GameSlot): Int = when (slot) {
        GameSlot.STORY_OF_THOR -> DEFAULT_THOR_VOLUME_PERCENT
        else -> DEFAULT_VOLUME_PERCENT
    }

    private fun prefKeyEnabled(slot: GameSlot): String = "bso_enabled_${slot.gameId}"
    private fun prefKeyVolume(slot: GameSlot): String =
        if (slot == GameSlot.STORY_OF_THOR) "bso_volume_v3_${slot.gameId}" else "bso_volume_v2_${slot.gameId}"
    private fun prefKeyFolder(slot: GameSlot): String = "bso_folder_${slot.gameId}"
    private fun prefKeySourceType(slot: GameSlot): String = "bso_source_type_${slot.gameId}"

    companion object {
        private const val PREFS_NAME = "soleil_prefs"
        private const val SOURCE_FOLDER = "folder"
        private const val SOURCE_ZIP = "zip"
        private const val DEFAULT_VOLUME_PERCENT = 40
        private const val DEFAULT_THOR_VOLUME_PERCENT = 35
        private val REGEX_TRACK_PREFIX = Regex("^\\d{1,2}\\s*[-._)]\\s*")
        private val REGEX_NON_ALNUM = Regex("[^a-z0-9]+")
        private val VORBIS_ID_MAGIC = byteArrayOf(0x01, 'v'.code.toByte(), 'o'.code.toByte(), 'r'.code.toByte(), 'b'.code.toByte(), 'i'.code.toByte(), 's'.code.toByte())
        private val VORBIS_COMMENT_MAGIC = byteArrayOf(0x03, 'v'.code.toByte(), 'o'.code.toByte(), 'r'.code.toByte(), 'b'.code.toByte(), 'i'.code.toByte(), 's'.code.toByte())

        // Tabla exacta de las 26 pistas BGM del driver Z80 de Soleil (0x01..0x11 en banco 7, 0x21..0x29 en banco 6)
        // Verificada 1:1 por huella acustica chroma (Z80 vs .ogg) y tabla oficial de zonas de la ROM.
        val SOLEIL_TRACKS: List<TrackSpec> = listOf(
            TrackSpec(0x01, "Town"),
            TrackSpec(0x02, "Battle Theme 2"),
            TrackSpec(0x03, "Soleil Plaza"),
            TrackSpec(0x04, "Anemone Beach"),
            TrackSpec(0x05, "Root Temple"),
            TrackSpec(0x06, "Dahlia Valley"),
            TrackSpec(0x07, "Rafflesia Training Grounds"),
            TrackSpec(0x08, "Overworld Map"),
            TrackSpec(0x09, "Battle Theme 1"),
            TrackSpec(0x0A, "Animal Town"),
            TrackSpec(0x0B, "Monster Area"),
            TrackSpec(0x0C, "Castle Freesia"),
            TrackSpec(0x0D, "Camellia Desert"),
            TrackSpec(0x0E, "Mother Monster"),
            TrackSpec(0x0F, "Place of Peace"),
            TrackSpec(0x10, "Tower of Babel"),
            TrackSpec(0x11, "Burn Daisy"),
            TrackSpec(0x21, "Battle Theme 3"),
            TrackSpec(0x22, "Water Lily"),
            TrackSpec(0x23, "Fortuneteller"),
            TrackSpec(0x24, "Data Select"),
            TrackSpec(0x25, "Game Over", loop = false),
            TrackSpec(0x26, "Desert Palace"),
            TrackSpec(0x27, "Opening"),
            TrackSpec(0x28, "Ending"),
            TrackSpec(0x29, "Dark Night")
        )

        val SOLEIL_TRACK_BY_ID: Map<Int, TrackSpec> = SOLEIL_TRACKS.associateBy { it.id }

        // Tabla exacta de las 30 pistas BGM remasterizadas de The Story of Thor (driver Ancient 68K 0x060000)
        // Extraida directamente de la tabla oficial Sound Test de la ROM (0x03EEFA..0x03F1B0).
        val THOR_TRACKS: List<TrackSpec> = listOf(
            TrackSpec(0x0115, "Intro", aliases = listOf("Introduction")),
            TrackSpec(0x0113, "Awakening"),
            TrackSpec(0x011C, "To Begin"),
            TrackSpec(0x0100, "Battle"),
            TrackSpec(0x0106, "Peaceful"),
            TrackSpec(0x0104, "The Story of Thor"),
            TrackSpec(0x010F, "Holiness"),
            TrackSpec(0x010C, "Aqua"),
            TrackSpec(0x010E, "Burning Cave"),
            TrackSpec(0x0110, "Fortress"),
            TrackSpec(0x010B, "Vessel"),
            TrackSpec(0x0101, "Indication"),
            TrackSpec(0x0111, "Stone Place"),
            TrackSpec(0x0109, "Boundless Cliff"),
            TrackSpec(0x0118, "Raging Wind"),
            TrackSpec(0x0105, "Abyss"),
            TrackSpec(0x0112, "Mysterious Green"),
            TrackSpec(0x0116, "Chaos"),
            TrackSpec(0x0119, "Evil Territory"),
            TrackSpec(0x0107, "Water Cave"),
            TrackSpec(0x0102, "The Huge Creature"),
            TrackSpec(0x0117, "Voice from Darkside"),
            TrackSpec(0x011D, "Last Battle"),
            TrackSpec(0x010A, "Encounter"),
            TrackSpec(0x011F, "Concentration"),
            TrackSpec(0x011E, "Fireball", aliases = listOf("Fire Ball")),
            TrackSpec(0x0120, "Deep Hole"),
            TrackSpec(0x011A, "Confession"),
            TrackSpec(0x011B, "Ending"),
            TrackSpec(0x0121, "Master Mind")
        )

        // Las 4 fanfarrias cortas que se mantienen siempre en audio original Mega Drive
        val THOR_ORIGINAL_ONLY_TRACKS: List<TrackSpec> = listOf(
            TrackSpec(0x0103, "Triumph", loop = false),
            TrackSpec(0x0108, "Item get!", loop = false),
            TrackSpec(0x010D, "Magic jewel", loop = false),
            TrackSpec(0x0114, "Requiem", loop = false)
        )

        // Las 34 pistas completas en orden oficial del Sound Test de The Story of Thor
        val THOR_ALL_TRACKS: List<TrackSpec> = THOR_TRACKS + THOR_ORIGINAL_ONLY_TRACKS
        val THOR_ALL_TRACK_BY_ID: Map<Int, TrackSpec> = THOR_ALL_TRACKS.associateBy { it.id }

        // Tabla exacta de las 28 pistas BGM remasterizadas de Light Crusader (driver SMPS-68K 0x0673CE,
        // tabla de punteros 0x06A00A, IDs 0x81..0xA0), verificadas 1:1 por huella acustica chroma y tabla de salas.
        val LIGHT_CRUSADER_TRACKS: List<TrackSpec> = listOf(
            TrackSpec(0x91, "Title"),
            TrackSpec(0x89, "This Land of Green Row"),
            TrackSpec(0x96, "King Weeden's Castle"),
            TrackSpec(0x93, "Green Row Pub"),
            TrackSpec(0x82, "The Merchant", aliases = listOf("The Merchan")),
            TrackSpec(0x81, "Magic Fountain"),
            TrackSpec(0x86, "Status Screen"),
            TrackSpec(0x9F, "Cemetery"),
            TrackSpec(0x84, "Grave Matters"),
            TrackSpec(0x9D, "What Lies Ahead"),
            TrackSpec(0x8A, "Orbs of Power"),
            TrackSpec(0x8D, "Goblin City"),
            TrackSpec(0x92, "Creepy Corridors"),
            TrackSpec(0x90, "Terror!"),
            TrackSpec(0x9C, "Wizard's Guild"),
            TrackSpec(0x8B, "Lair of the Magi"),
            TrackSpec(0x94, "Realms of Mind's Chaos"),
            TrackSpec(0x95, "Test Our Strength"),
            TrackSpec(0x98, "Ninja City"),
            TrackSpec(0x9A, "Zombie City"),
            TrackSpec(0x9B, "Future"),
            TrackSpec(0xA0, "Meow!"),
            TrackSpec(0x85, "Guardian's Watch"),
            TrackSpec(0x83, "Beat Them!"),
            TrackSpec(0x87, "Fight for the Light"),
            TrackSpec(0x88, "Boss"),
            TrackSpec(0x8C, "Battle with Ramiah"),
            TrackSpec(0x97, "Ending & Staff Roll")
        )

        // Las 4 pistas sin .ogg en bso_lc/ se mantienen siempre con el audio original Mega Drive
        val LIGHT_CRUSADER_ORIGINAL_ONLY_TRACKS: List<TrackSpec> = listOf(
            TrackSpec(0x99, "Pista extra 2 (MD)"),
            TrackSpec(0x8F, "Evento / Fanfarria 1 (MD)", loop = false),
            TrackSpec(0x9E, "Evento / Fanfarria 2 (MD)", loop = false),
            TrackSpec(0x8E, "Pista extra (MD)")
        )

        val LIGHT_CRUSADER_ALL_TRACKS: List<TrackSpec> =
            LIGHT_CRUSADER_TRACKS + LIGHT_CRUSADER_ORIGINAL_ONLY_TRACKS
        val LIGHT_CRUSADER_ALL_TRACK_BY_ID: Map<Int, TrackSpec> =
            LIGHT_CRUSADER_ALL_TRACKS.associateBy { it.id }
    }
}
