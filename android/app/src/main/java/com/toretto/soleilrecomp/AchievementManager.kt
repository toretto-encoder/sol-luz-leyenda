package com.toretto.soleilrecomp

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

enum class AchievementTier(
    val label: String,
    val colorHex: String,
    val borderHex: String,
    val icon: String
) {
    BRONZE("Bronce", "#CD7F32", "#E8A664", "🥉"),
    SILVER("Plata", "#C0C8D4", "#E2E8F0", "🥈"),
    GOLD("Oro", "#F5D06B", "#FFF0B3", "🥇"),
    PLATINUM("Platino", "#A78BFA", "#E9D5FF", "👑");

    companion object {
        fun fromPoints(points: Int): AchievementTier = when {
            points >= 50 -> PLATINUM
            points >= 25 -> GOLD
            points >= 10 -> SILVER
            else -> BRONZE
        }
    }
}

enum class AchievementGame(
    val id: String,
    val label: String,
    val shortLabel: String,
    val accentHex: String,
    val gameSlot: GameSlot?
) {
    SOLEIL("soleil", "Soleil", "Soleil", "#F59E0B", GameSlot.SOLEIL),
    STORY_OF_THOR("thor", "The Story of Thor", "Thor", "#EF4444", GameSlot.STORY_OF_THOR),
    LIGHT_CRUSADER("light", "Light Crusader", "Light", "#3B82F6", GameSlot.LIGHT_CRUSADER);

    companion object {
        fun fromSlot(slot: GameSlot): AchievementGame = when (slot) {
            GameSlot.SOLEIL -> SOLEIL
            GameSlot.STORY_OF_THOR -> STORY_OF_THOR
            GameSlot.LIGHT_CRUSADER -> LIGHT_CRUSADER
        }
    }
}

data class AchievementDef(
    val numericId: Int,
    val id: String,
    val game: AchievementGame,
    val title: String,
    val description: String,
    val points: Int,
    val tier: AchievementTier = AchievementTier.fromPoints(points)
)

data class AchievementUnlock(
    val id: String,
    val unlockedAtMs: Long,
    val screenshotFile: File
) {
    fun formattedDate(): String {
        if (unlockedAtMs <= 0L) return ""
        return SimpleDateFormat("dd/MM/yyyy · HH:mm", Locale.getDefault()).format(Date(unlockedAtMs))
    }
}

data class PlayerProfile(
    val telegramHandle: String,
    val favoriteSlotName: String
) {
    fun displayHandle(): String {
        val clean = telegramHandle.trim()
        return if (clean.isEmpty()) "@aventurero" else if (clean.startsWith("@")) clean else "@$clean"
    }
}

data class AchievementSummary(
    val unlockedCount: Int,
    val totalCount: Int,
    val earnedPoints: Int,
    val totalPoints: Int,
    val rankTitle: String
) {
    val percent: Int
        get() = if (totalCount <= 0) 0 else ((unlockedCount * 100) / totalCount).coerceIn(0, 100)
}

/**
 * Gestor offline de los 156 logros oficiales de RetroAchievements (traducidos al castellano):
 * - Soleil (Crusader of Centy): 79 logros · 452 pts (IDs 101..179)
 * - The Story of Thor (Beyond Oasis): 33 logros · 405 pts (IDs 201..233)
 * - Light Crusader: 44 logros · 290 pts (IDs 301..344)
 * Total: 156 logros · 1.147 pts + capturas automáticas + perfil @usuario de Telegram.
 */
class AchievementManager(private val context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val ioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "SoleilAchIO").apply { isDaemon = true }
    }
    private val thumbCache = object : android.util.LruCache<String, Bitmap>(6 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }
    private val lock = Any()
    private val unlockedMap = LinkedHashMap<String, Long>()
    private val taintedSramSlots = LinkedHashSet<String>()

    @Volatile
    private var cheatsTaintedSession = false

    @Volatile
    private var activeNativeSlotTainted = false

    @Volatile
    private var onAchievementUnlockedListener: ((AchievementDef, AchievementUnlock) -> Unit)? = null

    private val rootDir: File by lazy {
        File(context.filesDir, "achievements").apply { if (!exists()) mkdirs() }
    }

    private val shotsDir: File by lazy {
        File(rootDir, "shots").apply { if (!exists()) mkdirs() }
    }

    private val progressFile: File by lazy {
        File(rootDir, "progress.json")
    }

    private val avatarFile: File by lazy {
        File(rootDir, "avatar.jpg")
    }

    init {
        loadProgressFromDisk()
    }

    fun shutdown() {
        thumbCache.evictAll()
        ioExecutor.shutdown()
    }

    fun setOnAchievementUnlockedListener(listener: ((AchievementDef, AchievementUnlock) -> Unit)?) {
        onAchievementUnlockedListener = listener
    }

    fun resetCheatTaint() {
        cheatsTaintedSession = false
        activeNativeSlotTainted = false
    }

    fun markCheatUsedInSession() {
        cheatsTaintedSession = true
    }

    fun setActiveNativeSlotTainted(tainted: Boolean) {
        activeNativeSlotTainted = tainted
    }

    fun isSessionCheatsTainted(): Boolean = cheatsTaintedSession || activeNativeSlotTainted

    private fun slotKey(slot: GameSlot, nativeSlot: Int): String = "${slot.name}:$nativeSlot"

    fun markSramSlotTainted(slot: GameSlot, nativeSlot: Int) {
        if (nativeSlot !in 0..3) return
        val changed = synchronized(lock) {
            taintedSramSlots.add(slotKey(slot, nativeSlot))
        }
        if (changed) {
            saveProgressAsync()
        }
    }

    fun clearSramSlotTainted(slot: GameSlot, nativeSlot: Int) {
        if (nativeSlot !in 0..3) return
        val changed = synchronized(lock) {
            taintedSramSlots.remove(slotKey(slot, nativeSlot))
        }
        if (changed) {
            saveProgressAsync()
        }
    }

    fun isSramSlotTainted(slot: GameSlot, nativeSlot: Int): Boolean {
        if (nativeSlot !in 0..3) return false
        return synchronized(lock) {
            taintedSramSlots.contains(slotKey(slot, nativeSlot))
        }
    }

    fun getTaintedSramSlotMask(slot: GameSlot): Int = synchronized(lock) {
        var mask = 0
        for (i in 0..3) {
            if (taintedSramSlots.contains(slotKey(slot, i))) {
                mask = mask or (1 shl i)
            }
        }
        mask
    }

    fun getTaintedSramSlotList(slot: GameSlot): List<Int> = synchronized(lock) {
        (0..3).filter { taintedSramSlots.contains(slotKey(slot, it)) }
    }

    fun getUnlockedNumericIds(): IntArray = synchronized(lock) {
        val list = ArrayList<Int>(unlockedMap.size)
        for (key in unlockedMap.keys) {
            CATALOG_BY_ID[key]?.let { list.add(it.numericId) }
        }
        list.toIntArray()
    }

    // --- Perfil @usuario de Telegram ---

    fun getProfile(): PlayerProfile {
        val handle = prefs.getString(KEY_TELEGRAM_HANDLE, "") ?: ""
        val fav = prefs.getString(KEY_FAVORITE_SLOT, "SOLEIL") ?: "SOLEIL"
        return PlayerProfile(telegramHandle = handle, favoriteSlotName = fav)
    }

    fun saveProfile(rawHandle: String, favoriteSlotName: String = getProfile().favoriteSlotName) {
        val cleaned = rawHandle.trim()
            .replace(" ", "")
            .replace("\n", "")
            .replace("\r", "")
            .take(33)
        val normalized = when {
            cleaned.isEmpty() -> ""
            cleaned.startsWith("@") -> cleaned
            else -> "@$cleaned"
        }
        prefs.edit()
            .putString(KEY_TELEGRAM_HANDLE, normalized)
            .putString(KEY_FAVORITE_SLOT, favoriteSlotName)
            .apply()
    }

    fun hasAvatar(): Boolean = avatarFile.exists() && avatarFile.length() >= 64L

    fun loadAvatarBitmap(): Bitmap? {
        if (!avatarFile.exists() || avatarFile.length() < 64L) return null
        return try {
            BitmapFactory.decodeFile(avatarFile.absolutePath)
        } catch (_: Throwable) {
            null
        }
    }

    fun saveAvatarFromUri(uri: Uri): Boolean {
        return try {
            val raw = decodeSampledUri(uri, 512, 512) ?: return false
            val ok = writeScaledAvatar(raw)
            raw.recycle()
            ok
        } catch (_: Throwable) {
            false
        }
    }

    fun saveAvatarFromUriAsync(uri: Uri, onDone: (Boolean) -> Unit) {
        ioExecutor.execute {
            val ok = saveAvatarFromUri(uri)
            onDone(ok)
        }
    }

    private fun decodeSampledUri(uri: Uri, reqW: Int, reqH: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        } ?: return null
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val opts = BitmapFactory.Options().apply {
            inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, reqW, reqH)
        }
        return context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, opts)
        }
    }

    private fun computeInSampleSize(srcW: Int, srcH: Int, reqW: Int, reqH: Int): Int {
        var sample = 1
        if (srcH > reqH || srcW > reqW) {
            val halfH = srcH / 2
            val halfW = srcW / 2
            while ((halfH / sample) >= reqH && (halfW / sample) >= reqW) {
                sample *= 2
            }
        }
        return sample.coerceAtLeast(1)
    }

    fun syncTelegramAvatarAsync(
        rawHandle: String,
        onDone: (ok: Boolean, message: String) -> Unit
    ) {
        val username = rawHandle.trim().removePrefix("@").replace(" ", "")
        if (username.length < 3) {
            onDone(false, "Escribe un @usuario válido (mínimo 3 caracteres).")
            return
        }
        ioExecutor.execute {
            var conn: HttpURLConnection? = null
            var imgConn: HttpURLConnection? = null
            try {
                val url = URL("https://t.me/$username")
                conn = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 7000
                    readTimeout = 7000
                    setRequestProperty("User-Agent", "Mozilla/5.0 (Android) SolLuzYLeyenda")
                }
                val htmlText = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                conn.disconnect()
                conn = null

                val match = REGEX_OG_IMAGE.find(htmlText)
                val imgUrlStr = match?.groupValues?.getOrNull(1)?.replace("&amp;", "&")
                if (imgUrlStr.isNullOrBlank() || imgUrlStr.contains("t_logo", ignoreCase = true)) {
                    onDone(false, "Tu foto de Telegram es privada o no existe. Puedes elegir una foto de la Galería.")
                    return@execute
                }

                imgConn = (URL(imgUrlStr).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 7000
                    readTimeout = 7000
                    setRequestProperty("User-Agent", "Mozilla/5.0 (Android) SolLuzYLeyenda")
                }
                val imgBytes = imgConn.inputStream.use { it.readBytes() }
                imgConn.disconnect()
                imgConn = null

                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(imgBytes, 0, imgBytes.size, bounds)
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, 512, 512)
                }
                val bmp = BitmapFactory.decodeByteArray(imgBytes, 0, imgBytes.size, opts)
                if (bmp == null) {
                    onDone(false, "No se pudo descargar el avatar de Telegram.")
                    return@execute
                }
                val saved = writeScaledAvatar(bmp)
                bmp.recycle()
                if (saved) {
                    onDone(true, "Avatar de @$username sincronizado correctamente.")
                } else {
                    onDone(false, "No se pudo guardar el avatar en disco.")
                }
            } catch (_: Throwable) {
                onDone(false, "Sin conexión a Telegram. Perfil guardado en modo offline.")
            } finally {
                try { conn?.disconnect() } catch (_: Throwable) {}
                try { imgConn?.disconnect() } catch (_: Throwable) {}
            }
        }
    }

    private fun writeScaledAvatar(src: Bitmap): Boolean {
        return try {
            val side = minOf(src.width, src.height).coerceAtLeast(1)
            val x = (src.width - side) / 2
            val y = (src.height - side) / 2
            val square = Bitmap.createBitmap(src, x, y, side, side)
            val scaled = Bitmap.createScaledBitmap(square, 256, 256, true)
            if (square !== src) square.recycle()
            val tmp = File(rootDir, "avatar.jpg.tmp")
            FileOutputStream(tmp).use { fos ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 90, fos)
            }
            if (scaled !== square && scaled !== src) scaled.recycle()
            if (avatarFile.exists()) avatarFile.delete()
            if (!tmp.renameTo(avatarFile)) {
                tmp.copyTo(avatarFile, overwrite = true)
                tmp.delete()
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    // --- Consultas de progreso ---

    fun getAllDefs(): List<AchievementDef> = CATALOG

    fun getDefsForGame(game: AchievementGame): List<AchievementDef> =
        CATALOG.filter { it.game == game }

    fun isUnlocked(id: String): Boolean = synchronized(lock) {
        unlockedMap.containsKey(id)
    }

    fun getUnlock(id: String): AchievementUnlock? = synchronized(lock) {
        val ts = unlockedMap[id] ?: return null
        AchievementUnlock(id = id, unlockedAtMs = ts, screenshotFile = screenshotFile(id))
    }

    fun screenshotFile(id: String): File = File(shotsDir, "$id.png")

    fun loadScreenshotBitmap(id: String): Bitmap? {
        val f = screenshotFile(id)
        if (!f.exists() || f.length() < 64L) return null
        return try {
            BitmapFactory.decodeFile(f.absolutePath)
        } catch (_: Throwable) {
            null
        }
    }

    fun getCachedScreenshotThumbnail(id: String): Bitmap? {
        val cached = thumbCache.get(id)
        return if (cached != null && !cached.isRecycled) cached else null
    }

    fun loadScreenshotThumbnailAsync(id: String, reqW: Int, reqH: Int, onLoaded: (Bitmap?) -> Unit) {
        val cached = getCachedScreenshotThumbnail(id)
        if (cached != null) {
            onLoaded(cached)
            return
        }
        ioExecutor.execute {
            val f = screenshotFile(id)
            if (!f.exists() || f.length() < 64L) {
                onLoaded(null)
                return@execute
            }
            val bmp = try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(f.absolutePath, bounds)
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, reqW, reqH)
                }
                BitmapFactory.decodeFile(f.absolutePath, opts)
            } catch (_: Throwable) {
                null
            }
            if (bmp != null) {
                thumbCache.put(id, bmp)
            }
            onLoaded(bmp)
        }
    }

    fun clearThumbnailCache() {
        thumbCache.evictAll()
    }

    fun getSummary(game: AchievementGame? = null): AchievementSummary {
        val defs = if (game == null) CATALOG else CATALOG.filter { it.game == game }
        var unlocked = 0
        var earnedPts = 0
        var totalPts = 0
        synchronized(lock) {
            for (d in defs) {
                totalPts += d.points
                if (unlockedMap.containsKey(d.id)) {
                    unlocked++
                    earnedPts += d.points
                }
            }
        }
        val rank = computeRankTitle(earnedPts, unlocked, defs.size)
        return AchievementSummary(
            unlockedCount = unlocked,
            totalCount = defs.size,
            earnedPoints = earnedPts,
            totalPoints = totalPts,
            rankTitle = rank
        )
    }

    fun getRecentUnlocks(limit: Int = 4): List<Pair<AchievementDef, AchievementUnlock>> {
        val entries = synchronized(lock) {
            unlockedMap.entries
                .sortedByDescending { it.value }
                .take(limit)
                .map { it.key to it.value }
        }
        val out = ArrayList<Pair<AchievementDef, AchievementUnlock>>(entries.size)
        for ((id, ts) in entries) {
            val def = CATALOG_BY_ID[id] ?: continue
            out.add(def to AchievementUnlock(id, ts, screenshotFile(id)))
        }
        return out
    }

    /**
     * Comprueba si un fotograma está prácticamente en negro (fundido/transición)
     * para evitar guardar capturas negras en los logros.
     */
    fun isBitmapMostlyBlack(bmp: Bitmap?): Boolean {
        if (bmp == null || bmp.isRecycled || bmp.width <= 0 || bmp.height <= 0) return true
        val stepX = (bmp.width / 12).coerceAtLeast(1)
        val stepY = (bmp.height / 10).coerceAtLeast(1)
        var nonBlack = 0
        var total = 0
        var y = stepY / 2
        while (y < bmp.height) {
            var x = stepX / 2
            while (x < bmp.width) {
                val p = bmp.getPixel(x, y)
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                if (r + g + b > 36) {
                    nonBlack++
                }
                total++
                x += stepX
            }
            y += stepY
        }
        return total == 0 || (nonBlack * 100 / total) < 6
    }

    /**
     * Recibe los IDs numéricos recién desbloqueados por el evaluador C++ (60 Hz),
     * toma una captura inicial (si el fotograma no está en negro) y devuelve los IDs
     * realmente desbloqueados para que la Activity pueda refinar la captura unos instantes después.
     */
    fun onNativeUnlockedIds(ids: IntArray, captureScreenshot: () -> Bitmap?): List<String> {
        if (ids.isEmpty() || isSessionCheatsTainted()) return emptyList()
        var sharedShot: Bitmap? = null
        var shotChecked = false
        val unlockedIds = mutableListOf<String>()
        for (numId in ids) {
            val def = CATALOG_BY_NUM[numId] ?: continue
            if (!isUnlocked(def.id)) {
                if (!shotChecked) {
                    shotChecked = true
                    val candidate = captureScreenshot()
                    if (candidate != null && !isBitmapMostlyBlack(candidate)) {
                        sharedShot = candidate
                    }
                }
                if (unlockInternal(def.id, sharedShot)) {
                    unlockedIds.add(def.id)
                }
            }
        }
        return unlockedIds
    }

    /**
     * Actualiza la captura de logros recién desbloqueados tras el retardo de transición de sala/animación,
     * capturando el momento exacto ya visible en pantalla (nunca sobrescribe con negro).
     */
    fun updateScreenshotsForIds(ids: List<String>, bitmap: Bitmap?): Boolean {
        if (ids.isEmpty() || bitmap == null || bitmap.isRecycled || isBitmapMostlyBlack(bitmap)) {
            return false
        }
        for (id in ids) {
            saveScreenshotAsync(id, bitmap)
        }
        return true
    }

    /**
     * Herramienta de prueba temporal (Debug) para verificar al instante el desbloqueo,
     * el banner Grimorio, la captura automática y la tarjeta PNG compartible.
     */
    fun debugUnlockNextForGame(slot: GameSlot, captureScreenshot: () -> Bitmap?): AchievementDef? {
        val game = AchievementGame.fromSlot(slot)
        val candidate = getDefsForGame(game).firstOrNull { !isUnlocked(it.id) }
            ?: getDefsForGame(game).firstOrNull()
            ?: return null
        val shot = captureScreenshot()
        val now = System.currentTimeMillis()
        synchronized(lock) {
            unlockedMap[candidate.id] = now
        }
        saveProgressAsync()
        if (shot != null && !shot.isRecycled) {
            saveScreenshotAsync(candidate.id, shot)
        }
        val unlock = AchievementUnlock(candidate.id, now, screenshotFile(candidate.id))
        onAchievementUnlockedListener?.invoke(candidate, unlock)
        return candidate
    }

    fun resetGameProgress(game: AchievementGame) {
        val idsToRemove = CATALOG.filter { it.game == game }.map { it.id }.toSet()
        idsToRemove.forEach { thumbCache.remove(it) }
        val (snapshot, taintedSnapshot) = synchronized(lock) {
            idsToRemove.forEach { unlockedMap.remove(it) }
            LinkedHashMap(unlockedMap) to LinkedHashSet(taintedSramSlots)
        }
        ioExecutor.execute {
            try {
                idsToRemove.forEach { id ->
                    val shot = screenshotFile(id)
                    if (shot.exists()) shot.delete()
                }
                if (snapshot.isEmpty() && taintedSnapshot.isEmpty()) {
                    if (progressFile.exists()) progressFile.delete()
                } else {
                    writeProgressSync(snapshot, taintedSnapshot)
                }
            } catch (_: Throwable) {
            }
        }
    }

    fun resetAllProgress() {
        thumbCache.evictAll()
        val taintedSnapshot = synchronized(lock) {
            unlockedMap.clear()
            LinkedHashSet(taintedSramSlots)
        }
        ioExecutor.execute {
            try {
                shotsDir.listFiles()?.forEach { it.delete() }
                if (taintedSnapshot.isEmpty()) {
                    if (progressFile.exists()) progressFile.delete()
                } else {
                    writeProgressSync(emptyMap(), taintedSnapshot)
                }
            } catch (_: Throwable) {
            }
        }
    }

    private fun unlockInternal(id: String, screenshot: Bitmap?): Boolean {
        val def = CATALOG_BY_ID[id] ?: return false
        val now = System.currentTimeMillis()
        val newlyUnlocked = synchronized(lock) {
            if (unlockedMap.containsKey(id)) {
                false
            } else {
                unlockedMap[id] = now
                true
            }
        }
        if (!newlyUnlocked) return false

        saveProgressAsync()
        if (screenshot != null && !screenshot.isRecycled) {
            saveScreenshotAsync(id, screenshot)
        }
        val unlock = AchievementUnlock(id, now, screenshotFile(id))
        onAchievementUnlockedListener?.invoke(def, unlock)
        return true
    }

    private fun saveScreenshotAsync(id: String, src: Bitmap) {
        val copy = try {
            src.copy(Bitmap.Config.ARGB_8888, false)
        } catch (_: Throwable) {
            null
        } ?: return

        ioExecutor.execute {
            try {
                val target = screenshotFile(id)
                val tmp = File(shotsDir, "$id.png.tmp")
                FileOutputStream(tmp).use { fos ->
                    copy.compress(Bitmap.CompressFormat.PNG, 92, fos)
                }
                if (target.exists()) target.delete()
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
            } catch (_: Throwable) {
            } finally {
                try {
                    copy.recycle()
                } catch (_: Throwable) {
                }
            }
        }
    }

    fun reloadFromDisk() {
        synchronized(lock) {
            unlockedMap.clear()
            taintedSramSlots.clear()
        }
        loadProgressFromDisk()
    }

    /**
     * Fusiona logros desde un JSON de backup sin perder ningún logro ya desbloqueado localmente.
     * Conserva siempre la marca de tiempo más antigua para logros presentes en ambos lados.
     * Devuelve cuántos logros nuevos se añadieron.
     */
    fun mergeProgressJson(incomingJsonText: String): Int {
        return try {
            val root = JSONObject(incomingJsonText)
            val unlocksJson = root.optJSONObject("unlocks")
            val taintedSlotsArr = root.optJSONArray("taintedSramSlots")
            val legacyTaintedGamesArr = root.optJSONArray("taintedSramGames")
            var added = 0
            val (snapshot, taintedSnap) = synchronized(lock) {
                if (unlocksJson != null) {
                    val keys = unlocksJson.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        if (!CATALOG_BY_ID.containsKey(key)) continue
                        val inTs = unlocksJson.optLong(key, 0L)
                        if (inTs <= 0L) continue
                        val existing = unlockedMap[key]
                        if (existing == null) {
                            unlockedMap[key] = inTs
                            added++
                        } else if (inTs < existing) {
                            unlockedMap[key] = inTs
                        }
                    }
                }
                if (taintedSlotsArr != null) {
                    for (i in 0 until taintedSlotsArr.length()) {
                        val key = taintedSlotsArr.optString(i, "").trim()
                        if (key.contains(":")) {
                            taintedSramSlots.add(key)
                        }
                    }
                }
                if (legacyTaintedGamesArr != null) {
                    for (i in 0 until legacyTaintedGamesArr.length()) {
                        val gameName = legacyTaintedGamesArr.optString(i, "").trim()
                        if (gameName.isNotEmpty()) {
                            for (s in 0..3) taintedSramSlots.add("$gameName:$s")
                        }
                    }
                }
                LinkedHashMap(unlockedMap) to LinkedHashSet(taintedSramSlots)
            }
            writeProgressSync(snapshot, taintedSnap)
            added
        } catch (_: Throwable) {
            0
        }
    }

    private fun writeProgressSync(snapshot: Map<String, Long>, taintedSnap: Set<String>) {
        try {
            val root = JSONObject()
            root.put("version", 4)
            val unlocksJson = JSONObject()
            for ((k, v) in snapshot) {
                unlocksJson.put(k, v)
            }
            root.put("unlocks", unlocksJson)
            val taintedJson = org.json.JSONArray()
            for (slotKey in taintedSnap) {
                taintedJson.put(slotKey)
            }
            root.put("taintedSramSlots", taintedJson)
            val tmp = File(rootDir, "progress.json.tmp")
            tmp.writeText(root.toString(2))
            if (progressFile.exists()) progressFile.delete()
            if (!tmp.renameTo(progressFile)) {
                progressFile.writeText(root.toString(2))
                tmp.delete()
            }
        } catch (_: Throwable) {
        }
    }

    private fun saveProgressAsync() {
        val (snapshot, taintedSnap) = synchronized(lock) {
            LinkedHashMap(unlockedMap) to LinkedHashSet(taintedSramSlots)
        }
        ioExecutor.execute {
            writeProgressSync(snapshot, taintedSnap)
        }
    }

    private fun loadProgressFromDisk() {
        if (!progressFile.exists()) return
        try {
            val raw = progressFile.readText()
            val root = JSONObject(raw)
            val unlocksJson = root.optJSONObject("unlocks")
            val taintedSlotsArr = root.optJSONArray("taintedSramSlots")
            val legacyTaintedGamesArr = root.optJSONArray("taintedSramGames")
            synchronized(lock) {
                unlockedMap.clear()
                taintedSramSlots.clear()
                if (unlocksJson != null) {
                    val keys = unlocksJson.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        if (CATALOG_BY_ID.containsKey(key)) {
                            val ts = unlocksJson.optLong(key, 0L)
                            if (ts > 0L) {
                                unlockedMap[key] = ts
                            }
                        }
                    }
                }
                if (taintedSlotsArr != null) {
                    for (i in 0 until taintedSlotsArr.length()) {
                        val key = taintedSlotsArr.optString(i, "").trim()
                        if (key.contains(":")) {
                            taintedSramSlots.add(key)
                        }
                    }
                }
                if (legacyTaintedGamesArr != null) {
                    for (i in 0 until legacyTaintedGamesArr.length()) {
                        val gameName = legacyTaintedGamesArr.optString(i, "").trim()
                        if (gameName.isNotEmpty()) {
                            for (s in 0..3) taintedSramSlots.add("$gameName:$s")
                        }
                    }
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun computeRankTitle(points: Int, unlocked: Int, total: Int): String = when {
        total > 0 && unlocked >= total -> "La Trinidad Dorada"
        points >= 850 -> "Leyenda de 16 Bits"
        points >= 550 -> "Guardián del Grimorio"
        points >= 300 -> "Caballero de Oasis"
        points >= 120 -> "Héroe del Sol"
        points > 0 -> "Aventurero"
        else -> "Aprendiz"
    }

    companion object {
        private const val PREFS_NAME = "soleil_achievements_profile_v1"
        private const val KEY_TELEGRAM_HANDLE = "telegram_handle"
        private const val KEY_FAVORITE_SLOT = "favorite_slot"
        private val REGEX_OG_IMAGE = Regex("""<meta\s+property="og:image"\s+content="([^"]+)"""")

        // =====================================================================
        // CATÁLOGO COMPLETO RETROACHIEVEMENTS (156 LOGROS · 1.147 PUNTOS)
        // =====================================================================
        val CATALOG: List<AchievementDef> = listOf(
            // =================================================================
            // SOLEIL — 79 logros oficiales · 452 pts
            // =================================================================
            AchievementDef(101, "ra_sol_01", AchievementGame.SOLEIL, "Link no puede hacer eso", "Aprende la habilidad de lanzar tu espada.", 5),
            AchievementDef(102, "ra_sol_02", AchievementGame.SOLEIL, "Muévete como Mario", "Aprende la habilidad de saltar.", 5),
            AchievementDef(103, "ra_sol_03", AchievementGame.SOLEIL, "Hecho de oro", "Reúne 1.000 Malines.", 5),
            AchievementDef(104, "ra_sol_04", AchievementGame.SOLEIL, "¿Quién soltó a los perros?", "Recluta a Tintín el Perro en tu equipo.", 5),
            AchievementDef(105, "ra_sol_05", AchievementGame.SOLEIL, "Lobo en el redil", "Derrota al monstruo Lobo sin perder manzanas de vida.", 5),
            AchievementDef(106, "ra_sol_06", AchievementGame.SOLEIL, "El jardín del pulpo", "Derrota al Pulpo sin perder manzanas de vida ni saltar.", 5),
            AchievementDef(107, "ra_sol_07", AchievementGame.SOLEIL, "A paso cambiado", "Derrota a Patoso sin perder manzanas de vida.", 5),
            AchievementDef(108, "ra_sol_08", AchievementGame.SOLEIL, "Roxie en la cuerda floja", "Derrota a Roxie sin perder manzanas de vida (sin Huevo Bomba ni Murciélago equipados y sin lanzar la espada).", 10),
            AchievementDef(109, "ra_sol_09", AchievementGame.SOLEIL, "Frío y calor", "Derrota a Georama sin perder manzanas de vida (sin animal en Ranura B).", 10),
            AchievementDef(110, "ra_sol_10", AchievementGame.SOLEIL, "Hijo heroico", "Derrota al Leviatán sin perder manzanas de vida ni dejar que golpeen a tu madre (sin animales equipados ni lanzar la espada).", 10),
            AchievementDef(111, "ra_sol_11", AchievementGame.SOLEIL, "Guerrero de los cielos", "Libera y derrota a Maldra sin perder manzanas de vida (Tintín equipado en Ranura A, sin animal en Ranura B).", 25),
            AchievementDef(112, "ra_sol_12", AchievementGame.SOLEIL, "Velocista principiante", "Completa el Circuito Principiante y obtén la Medalla de Bronce en 1 min 25 s (sin animales, sin saltar ni lanzar espada).", 5),
            AchievementDef(113, "ra_sol_13", AchievementGame.SOLEIL, "Corredor intermedio", "Supera el Circuito Intermedio y consigue la Medalla de Plata en una sesión sin animales equipados.", 5),
            AchievementDef(114, "ra_sol_14", AchievementGame.SOLEIL, "Explorador experto", "Supera el Circuito Experto y consigue la Medalla de Oro en una sesión sin perder manzanas de vida (sin Mariposa equipada).", 10),
            AchievementDef(115, "ra_sol_15", AchievementGame.SOLEIL, "Karma Camaleón", "Derrota al Camaleón sin perder manzanas de vida (sin animales equipados ni saltar).", 5),
            AchievementDef(116, "ra_sol_16", AchievementGame.SOLEIL, "¡Serás mi marioneta!", "Derrota al Maestro Marioneta sin perder manzanas de vida (sin animal en Ranura B ni saltar).", 5),
            AchievementDef(117, "ra_sol_17", AchievementGame.SOLEIL, "Pies de fuego", "Recluta al León sin usar la habilidad de lanzar la espada para liberarlo.", 10),
            AchievementDef(118, "ra_sol_18", AchievementGame.SOLEIL, "Ayuda cuando hace falta", "Resuelve todos los puzles de la Torre de Babel y planta la semilla gigante arriba en una sesión (Ardilla en Ranura A, sin Ranura B).", 10),
            AchievementDef(119, "ra_sol_19", AchievementGame.SOLEIL, "En las entrañas de la bestia", "Atraviesa el interior del monstruo del Valle Dahlia hasta su corazón sin perder manzanas de vida (sin Dinosaurio, Guepardo, Leviatán ni Ardilla).", 10),
            AchievementDef(120, "ra_sol_20", AchievementGame.SOLEIL, "Espadaquinesis", "Consigue la manzana dorada en Noche Negra usando solo tu espada (sin pulsar interruptores).", 10),
            AchievementDef(121, "ra_sol_21", AchievementGame.SOLEIL, "Cuida tus pasos", "Derrota al Sentido del Olfato sin perder manzanas de vida.", 5),
            AchievementDef(122, "ra_sol_22", AchievementGame.SOLEIL, "El silencio es oro", "Derrota al Sentido del Oído sin perder manzanas de vida (sin Dinosaurio, Murciélago ni Huevo Bomba; sin animal en Ranura B).", 5),
            AchievementDef(123, "ra_sol_23", AchievementGame.SOLEIL, "Ojo que todo lo ve", "Derrota al Sentido de la Vista sin perder manzanas de vida (sin animales equipados).", 5),
            AchievementDef(124, "ra_sol_24", AchievementGame.SOLEIL, "Manos inquietas", "Derrota al Sentido del Tacto sin perder manzanas de vida (sin Mapache, Murciélago ni Huevo Bomba; sin animal en Ranura B).", 5),
            AchievementDef(125, "ra_sol_25", AchievementGame.SOLEIL, "Pac-Man", "Recoge todas las manzanas del minijuego de Noche Negra sin perder vida (sin animales ni saltar; empieza al recoger la primera).", 10),
            AchievementDef(126, "ra_sol_26", AchievementGame.SOLEIL, "Genki-Dama", "Derrota a la Energía Espiritual sin perder manzanas de vida (sin animal en Ranura B).", 10),
            AchievementDef(127, "ra_sol_27", AchievementGame.SOLEIL, "Un verdadero Barón", "Derrota a Barón sin perder manzanas de vida (sin Murciélago ni Huevo Bomba).", 10),
            AchievementDef(128, "ra_sol_28", AchievementGame.SOLEIL, "Medalla de Bronce", "Completa el circuito de entrenamiento principiante.", 5),
            AchievementDef(129, "ra_sol_29", AchievementGame.SOLEIL, "Medalla de Plata", "Completa el circuito de entrenamiento intermedio.", 5),
            AchievementDef(130, "ra_sol_30", AchievementGame.SOLEIL, "Medalla de Oro", "Completa el circuito de entrenamiento experto.", 10),
            AchievementDef(131, "ra_sol_31", AchievementGame.SOLEIL, "Espada Sagrada", "Recibe del rey tu recompensa por el entrenamiento.", 10),
            AchievementDef(132, "ra_sol_32", AchievementGame.SOLEIL, "Una manzana oculta", "Consigue la manzana dorada en Pueblo Soleil.", 2),
            AchievementDef(133, "ra_sol_33", AchievementGame.SOLEIL, "Una manzana cara", "Compra la manzana dorada en el parque de Pueblo Soleil.", 5),
            AchievementDef(134, "ra_sol_34", AchievementGame.SOLEIL, "El árbol que escondía la manzana", "Consigue la manzana dorada del parque de Pueblo Soleil.", 2),
            AchievementDef(135, "ra_sol_35", AchievementGame.SOLEIL, "Juguete de baño", "Consigue la manzana dorada en el Castillo de Soleil.", 2),
            AchievementDef(136, "ra_sol_36", AchievementGame.SOLEIL, "Manzana abandonada", "Consigue la manzana dorada en Rafresa.", 2),
            AchievementDef(137, "ra_sol_37", AchievementGame.SOLEIL, "Manzana fuera de alcance", "Consigue la manzana dorada en Playa Anémona.", 2),
            AchievementDef(138, "ra_sol_38", AchievementGame.SOLEIL, "Manzana salada", "Consigue la manzana dorada en el acantilado ventoso de Playa Anémona.", 2),
            AchievementDef(139, "ra_sol_39", AchievementGame.SOLEIL, "Manzana a la parrilla", "Consigue la manzana dorada en Margarita Ardiente.", 2),
            AchievementDef(140, "ra_sol_40", AchievementGame.SOLEIL, "Manzana horneada", "Consigue la manzana dorada en Iris Ardiente.", 2),
            AchievementDef(141, "ra_sol_41", AchievementGame.SOLEIL, "La manzana de la ardilla", "Consigue la manzana dorada en la cueva de la ardilla.", 2),
            AchievementDef(142, "ra_sol_42", AchievementGame.SOLEIL, "Amarillo sobre amarillo", "Consigue la manzana dorada en el Desierto Camelia.", 2),
            AchievementDef(143, "ra_sol_43", AchievementGame.SOLEIL, "Reflejos dorados", "Consigue la manzana dorada en el Templo Raíz.", 3),
            AchievementDef(144, "ra_sol_44", AchievementGame.SOLEIL, "Las flores danzantes", "Consigue la manzana dorada en el Cielo.", 2),
            AchievementDef(145, "ra_sol_45", AchievementGame.SOLEIL, "Una manzana voladora", "Consigue la manzana dorada en Noche Negra.", 2),
            AchievementDef(146, "ra_sol_46", AchievementGame.SOLEIL, "Héroe lleno de vida", "Consigue todas las manzanas doradas del juego.", 10),
            AchievementDef(147, "ra_sol_47", AchievementGame.SOLEIL, "Bolsas ocultas", "Consigue las 4 bolsas de Malines en Pueblo Soleil y el parque.", 3),
            AchievementDef(148, "ra_sol_48", AchievementGame.SOLEIL, "Perdida entrenando", "Consigue la bolsa de Malines en Rafresa.", 2),
            AchievementDef(149, "ra_sol_49", AchievementGame.SOLEIL, "No es un huevo", "Consigue la bolsa de Malines en el Valle Dahlia.", 2),
            AchievementDef(150, "ra_sol_50", AchievementGame.SOLEIL, "Bolsas saladas", "Consigue las 3 bolsas de Malines en Playa Anémona.", 3),
            AchievementDef(151, "ra_sol_51", AchievementGame.SOLEIL, "Entre serpientes de fuego", "Consigue las 2 bolsas de Malines en Margarita Ardiente.", 2),
            AchievementDef(152, "ra_sol_52", AchievementGame.SOLEIL, "Malines hirviendo", "Consigue las 2 bolsas de Malines en Margarita Calcinada.", 2),
            AchievementDef(153, "ra_sol_53", AchievementGame.SOLEIL, "A la sombra de los árboles", "Consigue las 2 bolsas de Malines en Iris.", 2),
            AchievementDef(154, "ra_sol_54", AchievementGame.SOLEIL, "Detrás del cactus", "Consigue las 3 bolsas de Malines en el Desierto Camelia.", 3),
            AchievementDef(155, "ra_sol_55", AchievementGame.SOLEIL, "Malines helados", "Consigue la bolsa de Malines en Fresia.", 2),
            AchievementDef(156, "ra_sol_56", AchievementGame.SOLEIL, "Malines mojados", "Consigue la bolsa de Malines en el Templo Raíz.", 2),
            AchievementDef(157, "ra_sol_57", AchievementGame.SOLEIL, "Al pie de la torre", "Consigue la bolsa de Malines en la Torre de Babel.", 2),
            AchievementDef(158, "ra_sol_58", AchievementGame.SOLEIL, "Uno de los pecados capitales", "Consigue las 3 bolsas de Malines en el Cielo.", 3),
            AchievementDef(159, "ra_sol_59", AchievementGame.SOLEIL, "Riqueza del desierto", "Consigue las 4 bolsas de Malines en el Templo Camelia.", 3),
            AchievementDef(160, "ra_sol_60", AchievementGame.SOLEIL, "Chico codicioso", "Consigue todas las bolsas de Malines del juego.", 10),
            AchievementDef(161, "ra_sol_61", AchievementGame.SOLEIL, "Huevo explosivo", "Recluta a Huevo Bomba.", 2),
            AchievementDef(162, "ra_sol_62", AchievementGame.SOLEIL, "Minino", "Recluta al Gato.", 2),
            AchievementDef(163, "ra_sol_63", AchievementGame.SOLEIL, "Alado nocturno", "Recluta al Murciélago.", 2),
            AchievementDef(164, "ra_sol_64", AchievementGame.SOLEIL, "Ladrón enmascarado", "Recluta al Mapache.", 3),
            AchievementDef(165, "ra_sol_65", AchievementGame.SOLEIL, "El Arca de Noé", "Recluta a todos los animales del juego.", 10),
            AchievementDef(166, "ra_sol_66", AchievementGame.SOLEIL, "Fuerza de titán", "Aprende a levantar y cargar objetos.", 5),
            AchievementDef(167, "ra_sol_67", AchievementGame.SOLEIL, "Arma helada", "Recluta al Pingüino.", 5),
            AchievementDef(168, "ra_sol_68", AchievementGame.SOLEIL, "Rebote veloz", "Recluta a la Ardilla.", 5),
            AchievementDef(169, "ra_sol_69", AchievementGame.SOLEIL, "Gusano inspirador", "Recluta a la Oruga.", 5),
            AchievementDef(170, "ra_sol_70", AchievementGame.SOLEIL, "Mente despejada", "Consigue el Polvo del Despertar.", 5),
            AchievementDef(171, "ra_sol_71", AchievementGame.SOLEIL, "Lago Ness", "Recluta al Dinosaurio.", 5),
            AchievementDef(172, "ra_sol_72", AchievementGame.SOLEIL, "Crecer más allá", "Consigue la Semilla de Planta Gigante y derrota a su guardián.", 5),
            AchievementDef(173, "ra_sol_73", AchievementGame.SOLEIL, "Criatura de los mares", "Recluta al Leviatán.", 5),
            AchievementDef(174, "ra_sol_74", AchievementGame.SOLEIL, "Metamorfosis completa", "Recluta a la Mariposa.", 5),
            AchievementDef(175, "ra_sol_75", AchievementGame.SOLEIL, "Calzado temporal", "Consigue las Botas Mágicas.", 5),
            AchievementDef(176, "ra_sol_76", AchievementGame.SOLEIL, "Cuerno de Grendel", "Consigue el Cuerno de Monstruo.", 5),
            AchievementDef(177, "ra_sol_77", AchievementGame.SOLEIL, "Bienvenido a un nuevo mundo", "Completa el juego.", 25),
            AchievementDef(178, "ra_sol_78", AchievementGame.SOLEIL, "Super Soleil Kart", "Gana la carrera contra el Guepardo sin haberlo sobornado (evita las zonas de sombra).", 10),
            AchievementDef(179, "ra_sol_79", AchievementGame.SOLEIL, "Manzana dorada escondida", "Consigue la segunda manzana dorada en Margarita Ardiente al final del juego.", 5),

            // =================================================================
            // THE STORY OF THOR — 33 logros oficiales · 405 pts
            // =================================================================
            AchievementDef(201, "ra_thor_01", AchievementGame.STORY_OF_THOR, "Hada del Agua", "Desbloquea a Dytto, el Espíritu del Agua.", 5),
            AchievementDef(202, "ra_thor_02", AchievementGame.STORY_OF_THOR, "Genio del Fuego", "Desbloquea a Efreet, el Espíritu del Fuego.", 5),
            AchievementDef(203, "ra_thor_03", AchievementGame.STORY_OF_THOR, "Sombras acechantes", "Desbloquea a Shade, el Espíritu de la Sombra.", 5),
            AchievementDef(204, "ra_thor_04", AchievementGame.STORY_OF_THOR, "Planta carnívora", "Desbloquea a Bow, el Espíritu de la Planta.", 5),
            AchievementDef(205, "ra_thor_05", AchievementGame.STORY_OF_THOR, "Recuerdo de una hermana mayor", "Obtén el Colgante de Gwyn.", 5),
            AchievementDef(206, "ra_thor_06", AchievementGame.STORY_OF_THOR, "Zona de teletransporte", "Obtén la Llave de Teletransporte.", 5),
            AchievementDef(207, "ra_thor_07", AchievementGame.STORY_OF_THOR, "Otro recuerdo de hermana mayor", "Obtén el Anillo Espiritual.", 5),
            AchievementDef(208, "ra_thor_08", AchievementGame.STORY_OF_THOR, "Caja de Pandora", "Obtén el Gran Cubo.", 5),
            AchievementDef(209, "ra_thor_09", AchievementGame.STORY_OF_THOR, "Amuleto de hermana menor", "Obtén el Amuleto Encantado.", 5),
            AchievementDef(210, "ra_thor_10", AchievementGame.STORY_OF_THOR, "El Salvador de Oasis", "Completa el juego.", 25),
            AchievementDef(211, "ra_thor_11", AchievementGame.STORY_OF_THOR, "¡Paso al Príncipe Ali!", "Derrota a los 15 enemigos durante el asalto a la aldea sin recibir daño.", 10),
            AchievementDef(212, "ra_thor_12", AchievementGame.STORY_OF_THOR, "Pastel de cangrejo", "Derrota al Cangrejo Gigante sin recibir daño.", 10),
            AchievementDef(213, "ra_thor_13", AchievementGame.STORY_OF_THOR, "Rompecráneos", "Derrota a Cráneo Negro sin invocar espíritus ni recibir daño.", 10),
            AchievementDef(214, "ra_thor_14", AchievementGame.STORY_OF_THOR, "Duro como la roca", "Derrota al Golem de Piedra sin invocar espíritus ni recibir daño.", 10),
            AchievementDef(215, "ra_thor_15", AchievementGame.STORY_OF_THOR, "Serpientes gemelas", "Derrota a la Serpiente Gigante sin invocar espíritus ni recibir daño.", 10),
            AchievementDef(216, "ra_thor_16", AchievementGame.STORY_OF_THOR, "El camino del dragón", "Derrota al Dragón Rojo sin invocar espíritus ni recibir daño.", 25),
            AchievementDef(217, "ra_thor_17", AchievementGame.STORY_OF_THOR, "Antimagia", "Derrota al Gran Mago usando solo la daga, sin invocar espíritus ni recibir daño.", 10),
            AchievementDef(218, "ra_thor_18", AchievementGame.STORY_OF_THOR, "Entidad paranormal", "Derrota a la No-Entidad usando solo la daga, sin invocar espíritus ni recibir daño.", 25),
            AchievementDef(219, "ra_thor_19", AchievementGame.STORY_OF_THOR, "Choque de rivales", "Derrota al portador del Brazalete de Plata usando solo la daga, sin invocar espíritus ni recibir daño.", 25),
            AchievementDef(220, "ra_thor_20", AchievementGame.STORY_OF_THOR, "Batalla final", "Derrota a Agito usando solo la daga, sin invocar espíritus ni recibir daño.", 25),
            AchievementDef(221, "ra_thor_21", AchievementGame.STORY_OF_THOR, "Insignia de Zafiro", "Encuentra las 15 gemas azules.", 10),
            AchievementDef(222, "ra_thor_22", AchievementGame.STORY_OF_THOR, "Insignia de Topacio", "Encuentra las 15 gemas rojas.", 10),
            AchievementDef(223, "ra_thor_23", AchievementGame.STORY_OF_THOR, "Insignia de Obsidiana", "Encuentra las 15 gemas negras.", 10),
            AchievementDef(224, "ra_thor_24", AchievementGame.STORY_OF_THOR, "Insignia de Esmeralda", "Encuentra las 15 gemas verdes.", 10),
            AchievementDef(225, "ra_thor_25", AchievementGame.STORY_OF_THOR, "Jinete fantasma", "Termina 1.º en el circuito secreto y obtén el Arco de Fuego Infinito.", 10),
            AchievementDef(226, "ra_thor_26", AchievementGame.STORY_OF_THOR, "Al borde del abismo", "Supera los Acantilados Secretos y obtén la Hiperbomba Infinita.", 25),
            AchievementDef(227, "ra_thor_27", AchievementGame.STORY_OF_THOR, "Grand Line", "Supera las Islas Secretas y obtén el Arco Atómico Infinito.", 25),
            AchievementDef(228, "ra_thor_28", AchievementGame.STORY_OF_THOR, "Tras la cascada", "Supera la Cascada Secreta y obtén el Arco de Metal Infinito.", 5),
            AchievementDef(229, "ra_thor_29", AchievementGame.STORY_OF_THOR, "Palacio Sangriento", "Supera los Fosos Secretos y obtén la Espada Omega Infinita.", 25),
            AchievementDef(230, "ra_thor_30", AchievementGame.STORY_OF_THOR, "Maestría en armas", "Realiza todos los ataques distintos con daga, patada, espada, arco y bomba en una sesión.", 5),
            AchievementDef(231, "ra_thor_31", AchievementGame.STORY_OF_THOR, "Banquete real", "Llena todo el inventario con carnes asadas.", 10),
            AchievementDef(232, "ra_thor_32", AchievementGame.STORY_OF_THOR, "Las mil y una batallas", "Derrota a 1.001 enemigos.", 10),
            AchievementDef(233, "ra_thor_33", AchievementGame.STORY_OF_THOR, "Rango máximo", "Completa el juego con Rango 1 y sin muertes.", 50),

            // =================================================================
            // LIGHT CRUSADER — 44 logros oficiales · 290 pts
            // =================================================================
            AchievementDef(301, "ra_lc_01", AchievementGame.LIGHT_CRUSADER, "Piso 1", "Alcanza el primer piso de la mazmorra.", 5),
            AchievementDef(302, "ra_lc_02", AchievementGame.LIGHT_CRUSADER, "Vaina Madre", "Derrota a la Vaina Madre.", 5),
            AchievementDef(303, "ra_lc_03", AchievementGame.LIGHT_CRUSADER, "Dragón Rojo", "Derrota al Dragón Rojo.", 5),
            AchievementDef(304, "ra_lc_04", AchievementGame.LIGHT_CRUSADER, "Piso 2", "Alcanza el segundo piso de la mazmorra.", 5),
            AchievementDef(305, "ra_lc_05", AchievementGame.LIGHT_CRUSADER, "Devorahombres", "Derrota al Devorahombres.", 5),
            AchievementDef(306, "ra_lc_06", AchievementGame.LIGHT_CRUSADER, "Orbe Rojo", "Resuelve el puzle y obtén el Orbe Rojo.", 5),
            AchievementDef(307, "ra_lc_07", AchievementGame.LIGHT_CRUSADER, "Orbe Verde", "Resuelve el puzle y obtén el Orbe Verde.", 5),
            AchievementDef(308, "ra_lc_08", AchievementGame.LIGHT_CRUSADER, "Orbe Azul", "Resuelve el puzle y obtén el Orbe Azul.", 5),
            AchievementDef(309, "ra_lc_09", AchievementGame.LIGHT_CRUSADER, "Orbe Amarillo", "Resuelve el puzle y obtén el Orbe Amarillo.", 5),
            AchievementDef(310, "ra_lc_10", AchievementGame.LIGHT_CRUSADER, "Genio", "Derrota al Genio.", 5),
            AchievementDef(311, "ra_lc_11", AchievementGame.LIGHT_CRUSADER, "Jinete del Dragón de Agua", "Derrota al Jinete del Dragón de Agua.", 10),
            AchievementDef(312, "ra_lc_12", AchievementGame.LIGHT_CRUSADER, "Piso 3", "Alcanza el tercer piso de la mazmorra.", 5),
            AchievementDef(313, "ra_lc_13", AchievementGame.LIGHT_CRUSADER, "Araña Gigante", "Derrota a la Araña Gigante.", 5),
            AchievementDef(314, "ra_lc_14", AchievementGame.LIGHT_CRUSADER, "Piso 4", "Alcanza el cuarto piso de la mazmorra.", 5),
            AchievementDef(315, "ra_lc_15", AchievementGame.LIGHT_CRUSADER, "Escorpión Gigante", "Derrota al Escorpión Gigante.", 10),
            AchievementDef(316, "ra_lc_16", AchievementGame.LIGHT_CRUSADER, "Rey Garriott", "Derrota al Rey Garriott y consigue la espada Light Crusader.", 10),
            AchievementDef(317, "ra_lc_17", AchievementGame.LIGHT_CRUSADER, "Piso 5", "Alcanza el quinto piso de la mazmorra.", 5),
            AchievementDef(318, "ra_lc_18", AchievementGame.LIGHT_CRUSADER, "Gusano Gigante", "Derrota al Gusano Gigante.", 10),
            AchievementDef(319, "ra_lc_19", AchievementGame.LIGHT_CRUSADER, "Dragón Rojo II", "Derrota al segundo Dragón Rojo.", 10),
            AchievementDef(320, "ra_lc_20", AchievementGame.LIGHT_CRUSADER, "Tanque", "Derrota al Tanque.", 10),
            AchievementDef(321, "ra_lc_21", AchievementGame.LIGHT_CRUSADER, "Limo Gigante", "Derrota al Limo Gigante.", 10),
            AchievementDef(322, "ra_lc_22", AchievementGame.LIGHT_CRUSADER, "Piso 6", "Alcanza el sexto piso de la mazmorra.", 5),
            AchievementDef(323, "ra_lc_23", AchievementGame.LIGHT_CRUSADER, "Nigromante", "Derrota al Nigromante.", 10),
            AchievementDef(324, "ra_lc_24", AchievementGame.LIGHT_CRUSADER, "Rey de las Hadas", "Derrota al Rey de las Hadas.", 10),
            AchievementDef(325, "ra_lc_25", AchievementGame.LIGHT_CRUSADER, "Ramiah", "Derrota a Ramiah y contempla el final.", 25),
            AchievementDef(326, "ra_lc_26", AchievementGame.LIGHT_CRUSADER, "Vida Máxima", "Alcanza la barra de vida al máximo y ten la salud llena.", 5),
            AchievementDef(327, "ra_lc_27", AchievementGame.LIGHT_CRUSADER, "Estoque", "Encuentra y equipa el Estoque.", 5),
            AchievementDef(328, "ra_lc_28", AchievementGame.LIGHT_CRUSADER, "Espada Trueno", "Encuentra y equipa la espada Trueno.", 5),
            AchievementDef(329, "ra_lc_29", AchievementGame.LIGHT_CRUSADER, "Espada Rayo", "Encuentra y equipa la espada Rayo.", 5),
            AchievementDef(330, "ra_lc_30", AchievementGame.LIGHT_CRUSADER, "Espada Relayer", "Encuentra y equipa la espada Relayer.", 5),
            AchievementDef(331, "ra_lc_31", AchievementGame.LIGHT_CRUSADER, "Espada de Cristal", "Encuentra y equipa la espada de Cristal.", 5),
            AchievementDef(332, "ra_lc_32", AchievementGame.LIGHT_CRUSADER, "Espada Sagrada", "Encuentra y equipa la Espada Sagrada.", 5),
            AchievementDef(333, "ra_lc_33", AchievementGame.LIGHT_CRUSADER, "Espada Light Crusader", "Encuentra y equipa la espada Light Crusader.", 5),
            AchievementDef(334, "ra_lc_34", AchievementGame.LIGHT_CRUSADER, "Cota de Malla", "Encuentra y equipa la Cota de Malla.", 5),
            AchievementDef(335, "ra_lc_35", AchievementGame.LIGHT_CRUSADER, "Armadura de Bronce", "Encuentra y equipa la armadura de Bronce.", 5),
            AchievementDef(336, "ra_lc_36", AchievementGame.LIGHT_CRUSADER, "Armadura Dragón", "Encuentra y equipa la armadura Dragón.", 5),
            AchievementDef(337, "ra_lc_37", AchievementGame.LIGHT_CRUSADER, "Armadura Pidge", "Encuentra y equipa la armadura Pidge.", 5),
            AchievementDef(338, "ra_lc_38", AchievementGame.LIGHT_CRUSADER, "Guanteletes", "Encuentra y equipa los Guanteletes.", 5),
            AchievementDef(339, "ra_lc_39", AchievementGame.LIGHT_CRUSADER, "Guanteletes de Poder", "Encuentra y equipa los guanteletes de Poder.", 5),
            AchievementDef(340, "ra_lc_40", AchievementGame.LIGHT_CRUSADER, "Guanteletes Kaiser", "Encuentra y equipa los guanteletes Kaiser.", 5),
            AchievementDef(341, "ra_lc_41", AchievementGame.LIGHT_CRUSADER, "Guantes de Hierro", "Encuentra y equipa los Guantes de Hierro.", 5),
            AchievementDef(342, "ra_lc_42", AchievementGame.LIGHT_CRUSADER, "Torneo Goblin", "Gana el Torneo Goblin.", 5),
            AchievementDef(343, "ra_lc_43", AchievementGame.LIGHT_CRUSADER, "Sextante", "Encuentra el Sextante.", 5),
            AchievementDef(344, "ra_lc_44", AchievementGame.LIGHT_CRUSADER, "Cucharón", "Encuentra el Cucharón.", 5)
        )

        private val CATALOG_BY_ID: Map<String, AchievementDef> = CATALOG.associateBy { it.id }
        private val CATALOG_BY_NUM: Map<Int, AchievementDef> = CATALOG.associateBy { it.numericId }
    }
}
