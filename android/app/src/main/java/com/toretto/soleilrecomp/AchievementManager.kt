package com.toretto.soleilrecomp

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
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
    PLATINUM("Platino", "#A78BFA", "#E9D5FF", "👑")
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
    LIGHT_CRUSADER("light", "Light Crusader", "Light", "#3B82F6", GameSlot.LIGHT_CRUSADER),
    TRILOGY("trilogy", "La Trinidad Dorada", "Trilogía", "#D4AF37", null);

    companion object {
        fun fromSlot(slot: GameSlot): AchievementGame = when (slot) {
            GameSlot.SOLEIL -> SOLEIL
            GameSlot.STORY_OF_THOR -> STORY_OF_THOR
            GameSlot.LIGHT_CRUSADER -> LIGHT_CRUSADER
        }
    }
}

data class AchievementDef(
    val id: String,
    val game: AchievementGame,
    val title: String,
    val description: String,
    val points: Int,
    val tier: AchievementTier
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

    fun hasCustomHandle(): Boolean = telegramHandle.trim().isNotEmpty()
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
 * Sistema propio de logros offline «La Trinidad Dorada» (Opción C Híbrida + capturas automáticas).
 * Evalúa telemetría estrictamente de solo lectura sin afectar al rendimiento de 60 fps.
 */
class AchievementManager(private val context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val lock = Any()
    private val unlockedMap = LinkedHashMap<String, Long>()

    @Volatile
    private var graceFramesRemaining = 0

    @Volatile
    private var cheatsTaintedSession = false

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

    init {
        loadProgressFromDisk()
    }

    fun setOnAchievementUnlockedListener(listener: ((AchievementDef, AchievementUnlock) -> Unit)?) {
        onAchievementUnlockedListener = listener
    }

    fun onSessionStartOrLoad(graceFrames: Int = 90) {
        graceFramesRemaining = graceFrames
    }

    fun resetCheatTaint() {
        cheatsTaintedSession = false
    }

    fun markCheatUsedInSession() {
        cheatsTaintedSession = true
    }

    fun isSessionCheatsTainted(): Boolean = cheatsTaintedSession

    // --- Perfil @usuario de Telegram ---

    fun getProfile(): PlayerProfile {
        val handle = prefs.getString(KEY_TELEGRAM_HANDLE, "") ?: ""
        val fav = prefs.getString(KEY_FAVORITE_SLOT, "TRILOGY") ?: "TRILOGY"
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

    // --- Evaluación en vivo desde telemetría C++ (solo lectura) ---

    fun evaluateTelemetry(
        slot: GameSlot,
        t: IntArray,
        cheatsActiveNow: Boolean,
        captureScreenshot: () -> Bitmap?
    ) {
        if (graceFramesRemaining > 0) {
            graceFramesRemaining = (graceFramesRemaining - 15).coerceAtLeast(0)
            return
        }
        if (cheatsActiveNow) {
            cheatsTaintedSession = true
            return
        }
        if (cheatsTaintedSession) {
            return
        }
        if (t.size < 16 || t[0] != 1) {
            return
        }

        val gameId = t[1]
        val roomId = t[2]
        val curHp = t[4]
        val maxHp = t[5]
        val aux1 = t[6]
        val aux2 = t[7]
        val aux3 = t[8]
        val aux4 = t[9]

        val toUnlock = ArrayList<String>(4)

        when {
            slot == GameSlot.SOLEIL && gameId == 1 -> {
                val gold = aux1
                val animalsMask = aux2
                val animalCount = Integer.bitCount(animalsMask and 0x7FFF)
                val flags = aux3

                if (maxHp >= 8 && curHp > 0) toUnlock.add("sol_first_step")
                if (animalCount >= 1) toUnlock.add("sol_first_animal")
                if (animalCount >= 5) toUnlock.add("sol_five_animals")
                if (animalCount >= 10) toUnlock.add("sol_ten_animals")
                if (animalCount >= 15) toUnlock.add("sol_all_animals")
                if (maxHp >= 0x40) toUnlock.add("sol_max_apples")
                if (gold >= 500) toUnlock.add("sol_rich")
                if ((flags and (1 shl 2)) != 0) toUnlock.add("sol_time_travel")
                if ((flags and (1 shl 0)) != 0) toUnlock.add("sol_patoso")
                if ((flags and (1 shl 1)) != 0) toUnlock.add("sol_marioneta")
                if (roomId == 0x27) toUnlock.add("sol_sky_palace")
                if (roomId == 0x7F || roomId == 0x81) toUnlock.add("sol_final_boss")
            }

            slot == GameSlot.STORY_OF_THOR && gameId == 2 -> {
                val spiritsMask = aux2
                val totalGems = aux3
                val weaponsCount = aux4

                if (maxHp >= 0x40 && curHp > 0) toUnlock.add("thor_first_step")
                if ((spiritsMask and 0x01) != 0) toUnlock.add("thor_dytto")
                if ((spiritsMask and 0x02) != 0) toUnlock.add("thor_efreet")
                if ((spiritsMask and 0x04) != 0) toUnlock.add("thor_shade")
                if ((spiritsMask and 0x08) != 0) toUnlock.add("thor_bow")
                if ((spiritsMask and 0x0F) == 0x0F) toUnlock.add("thor_all_spirits")
                if (roomId == 0x0704) toUnlock.add("thor_serpent")
                if (roomId == 0x050A || roomId == 0x0A00) toUnlock.add("thor_golem")
                if (weaponsCount >= 5) toUnlock.add("thor_arsenal")
                if (totalGems >= 15) toUnlock.add("thor_gems")
                if (roomId == 0x0C15) toUnlock.add("thor_agito")
                if (roomId == 0x0B0F) toUnlock.add("thor_final")
            }

            slot == GameSlot.LIGHT_CRUSADER && gameId == 3 -> {
                val gold = aux1
                val magicMask = aux2
                val equipMask = aux3
                val floor = aux4
                val swordsCount = Integer.bitCount(equipMask and 0xFF)
                val armorsCount = Integer.bitCount((equipMask ushr 8) and 0x1F)
                val gauntletsCount = Integer.bitCount((equipMask ushr 16) and 0x1F)

                if (maxHp >= 100 && curHp > 0) toUnlock.add("lc_first_step")
                if (floor >= 1) toUnlock.add("lc_first_dungeon")
                if ((magicMask and 0x0F) == 0x0F) toUnlock.add("lc_all_magic")
                if (floor >= 3) toUnlock.add("lc_floor3")
                if (roomId == 0x042C) toUnlock.add("lc_floor4_scorpion")
                if (floor >= 5) toUnlock.add("lc_floor5")
                if (roomId == 0x0531) toUnlock.add("lc_dragon")
                if (floor >= 6) toUnlock.add("lc_floor6")
                if (swordsCount >= 4) toUnlock.add("lc_arsenal_swords")
                if (armorsCount >= 3 && gauntletsCount >= 3) toUnlock.add("lc_full_gear")
                if (gold >= 1000) toUnlock.add("lc_rich")
                if (maxHp >= 300) toUnlock.add("lc_vitality")
            }
        }

        if (toUnlock.isEmpty()) return

        var sharedShot: Bitmap? = null
        var anyUnlocked = false
        for (id in toUnlock) {
            if (!isUnlocked(id)) {
                if (sharedShot == null) {
                    sharedShot = captureScreenshot()
                }
                if (unlockInternal(id, sharedShot)) {
                    anyUnlocked = true
                }
            }
        }
        if (anyUnlocked) {
            checkTrilogyMetaAchievements(sharedShot)
        }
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
        checkTrilogyMetaAchievements(shot)
        return candidate
    }

    fun resetAllProgress() {
        synchronized(lock) {
            unlockedMap.clear()
        }
        ioExecutor.execute {
            try {
                if (progressFile.exists()) progressFile.delete()
                shotsDir.listFiles()?.forEach { it.delete() }
            } catch (_: Throwable) {
                // Ignorar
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

    private fun checkTrilogyMetaAchievements(screenshot: Bitmap?) {
        val solCount = getSummary(AchievementGame.SOLEIL).unlockedCount
        val thorCount = getSummary(AchievementGame.STORY_OF_THOR).unlockedCount
        val lcCount = getSummary(AchievementGame.LIGHT_CRUSADER).unlockedCount
        val gamesTotal = solCount + thorCount + lcCount

        if (solCount >= 1 && thorCount >= 1 && lcCount >= 1) {
            unlockInternal("trilogy_trio", screenshot)
        }
        if (gamesTotal >= 18) {
            unlockInternal("trilogy_half", screenshot)
        }
        if (gamesTotal >= 30) {
            unlockInternal("trilogy_master", screenshot)
        }
        if (gamesTotal >= 36) {
            unlockInternal("trilogy_platinum", screenshot)
        }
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
                // Ignorar error puntual de disco
            } finally {
                try {
                    copy.recycle()
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun saveProgressAsync() {
        val snapshot = synchronized(lock) { LinkedHashMap(unlockedMap) }
        ioExecutor.execute {
            try {
                val root = JSONObject()
                root.put("version", 1)
                val unlocksJson = JSONObject()
                for ((k, v) in snapshot) {
                    unlocksJson.put(k, v)
                }
                root.put("unlocks", unlocksJson)
                val tmp = File(rootDir, "progress.json.tmp")
                tmp.writeText(root.toString(2))
                if (progressFile.exists()) progressFile.delete()
                if (!tmp.renameTo(progressFile)) {
                    progressFile.writeText(root.toString(2))
                    tmp.delete()
                }
            } catch (_: Throwable) {
                // Ignorar error puntual de disco
            }
        }
    }

    private fun loadProgressFromDisk() {
        if (!progressFile.exists()) return
        try {
            val raw = progressFile.readText()
            val root = JSONObject(raw)
            val unlocksJson = root.optJSONObject("unlocks") ?: return
            synchronized(lock) {
                unlockedMap.clear()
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
        } catch (_: Throwable) {
            // Si el JSON está dañado, no bloquear el arranque
        }
    }

    private fun computeRankTitle(points: Int, unlocked: Int, total: Int): String = when {
        total > 0 && unlocked >= total -> "La Trinidad Dorada"
        points >= 750 -> "Leyenda de 16 Bits"
        points >= 500 -> "Guardián del Grimorio"
        points >= 250 -> "Caballero de Oasis"
        points >= 100 -> "Héroe del Sol"
        points > 0 -> "Aventurero"
        else -> "Aprendiz"
    }

    companion object {
        private const val PREFS_NAME = "soleil_achievements_profile_v1"
        private const val KEY_TELEGRAM_HANDLE = "telegram_handle"
        private const val KEY_FAVORITE_SLOT = "favorite_slot"

        val CATALOG: List<AchievementDef> = listOf(
            // --- SOLEIL (12 logros · 300 pts) ---
            AchievementDef(
                "sol_first_step", AchievementGame.SOLEIL,
                "El Despertar de Corona",
                "Inicia tu aventura en el Reino de Soleil.",
                10, AchievementTier.BRONZE
            ),
            AchievementDef(
                "sol_first_animal", AchievementGame.SOLEIL,
                "Vínculo Salvaje",
                "Recluta a tu primer compañero animal.",
                15, AchievementTier.BRONZE
            ),
            AchievementDef(
                "sol_five_animals", AchievementGame.SOLEIL,
                "Manada Leal",
                "Reúne al menos 5 compañeros animales.",
                25, AchievementTier.SILVER
            ),
            AchievementDef(
                "sol_ten_animals", AchievementGame.SOLEIL,
                "Maestro de las Bestias",
                "Reúne 10 compañeros animales en tu viaje.",
                35, AchievementTier.GOLD
            ),
            AchievementDef(
                "sol_all_animals", AchievementGame.SOLEIL,
                "Arca de Soleil",
                "Consigue los 15 compañeros animales del juego.",
                50, AchievementTier.GOLD
            ),
            AchievementDef(
                "sol_max_apples", AchievementGame.SOLEIL,
                "Vitalidad Dorada",
                "Alcanza el máximo de 8 Manzanas de vida.",
                35, AchievementTier.GOLD
            ),
            AchievementDef(
                "sol_rich", AchievementGame.SOLEIL,
                "Bolsa de Malis",
                "Acumula 500 Malis o más en tu bolsa.",
                20, AchievementTier.BRONZE
            ),
            AchievementDef(
                "sol_time_travel", AchievementGame.SOLEIL,
                "Ecos del Pasado",
                "Viaja al pasado del mundo de Soleil.",
                25, AchievementTier.SILVER
            ),
            AchievementDef(
                "sol_patoso", AchievementGame.SOLEIL,
                "Fin de la Función",
                "Derrota a Patoso y las Marionetas.",
                20, AchievementTier.SILVER
            ),
            AchievementDef(
                "sol_marioneta", AchievementGame.SOLEIL,
                "Cuerdas Cortadas",
                "Derrota al Maestro Marioneta.",
                25, AchievementTier.SILVER
            ),
            AchievementDef(
                "sol_sky_palace", AchievementGame.SOLEIL,
                "Sobre las Nubes",
                "Alcanza el Palacio del Cielo.",
                15, AchievementTier.BRONZE
            ),
            AchievementDef(
                "sol_final_boss", AchievementGame.SOLEIL,
                "Héroe del Sol",
                "Alcanza el enfrentamiento definitivo de Soleil.",
                25, AchievementTier.GOLD
            ),

            // --- THE STORY OF THOR (12 logros · 300 pts) ---
            AchievementDef(
                "thor_first_step", AchievementGame.STORY_OF_THOR,
                "El Brazalete de Oro",
                "Comienza la leyenda del Príncipe Ali en Oasis.",
                10, AchievementTier.BRONZE
            ),
            AchievementDef(
                "thor_dytto", AchievementGame.STORY_OF_THOR,
                "Espíritu del Agua",
                "Libera y vincula al espíritu Dytto.",
                15, AchievementTier.BRONZE
            ),
            AchievementDef(
                "thor_efreet", AchievementGame.STORY_OF_THOR,
                "Espíritu del Fuego",
                "Libera y vincula al espíritu Efreet.",
                20, AchievementTier.SILVER
            ),
            AchievementDef(
                "thor_shade", AchievementGame.STORY_OF_THOR,
                "Espíritu de la Sombra",
                "Libera y vincula al espíritu Shade.",
                25, AchievementTier.SILVER
            ),
            AchievementDef(
                "thor_bow", AchievementGame.STORY_OF_THOR,
                "Espíritu de la Planta",
                "Libera y vincula al espíritu Bow.",
                25, AchievementTier.SILVER
            ),
            AchievementDef(
                "thor_all_spirits", AchievementGame.STORY_OF_THOR,
                "Señor de los Elementos",
                "Reúne a los 4 Espíritus del Brazalete de Oro.",
                45, AchievementTier.GOLD
            ),
            AchievementDef(
                "thor_serpent", AchievementGame.STORY_OF_THOR,
                "Fauces de Piedra",
                "Enfréntate a la Serpiente de Piedra gigante.",
                20, AchievementTier.SILVER
            ),
            AchievementDef(
                "thor_golem", AchievementGame.STORY_OF_THOR,
                "Coloso de Roca",
                "Enfréntate al Golem de Piedra en la fortaleza.",
                20, AchievementTier.SILVER
            ),
            AchievementDef(
                "thor_arsenal", AchievementGame.STORY_OF_THOR,
                "Arsenal Real",
                "Porta al menos 5 armas simultáneamente.",
                25, AchievementTier.SILVER
            ),
            AchievementDef(
                "thor_gems", AchievementGame.STORY_OF_THOR,
                "Cazador de Gemas",
                "Consigue 15 o más gemas de poder.",
                35, AchievementTier.GOLD
            ),
            AchievementDef(
                "thor_agito", AchievementGame.STORY_OF_THOR,
                "Caída de Agito",
                "Alcanza el duelo contra el Príncipe Agito.",
                25, AchievementTier.SILVER
            ),
            AchievementDef(
                "thor_final", AchievementGame.STORY_OF_THOR,
                "Leyenda de Oasis",
                "Alcanza la cámara del Jefe Final.",
                35, AchievementTier.GOLD
            ),

            // --- LIGHT CRUSADER (12 logros · 300 pts) ---
            AchievementDef(
                "lc_first_step", AchievementGame.LIGHT_CRUSADER,
                "Caballero de Green Row",
                "Inicia la misión de Sir David en Green Row.",
                10, AchievementTier.BRONZE
            ),
            AchievementDef(
                "lc_first_dungeon", AchievementGame.LIGHT_CRUSADER,
                "Descenso a la Mazmorra",
                "Adéntrate en el primer nivel subterráneo (P1).",
                15, AchievementTier.BRONZE
            ),
            AchievementDef(
                "lc_all_magic", AchievementGame.LIGHT_CRUSADER,
                "Mago de Cuatro Elementos",
                "Posee magia de Tierra, Agua, Fuego y Aire a la vez.",
                25, AchievementTier.SILVER
            ),
            AchievementDef(
                "lc_floor3", AchievementGame.LIGHT_CRUSADER,
                "Profundidades de la Fortaleza",
                "Alcanza el Piso 3 de la mazmorra.",
                20, AchievementTier.BRONZE
            ),
            AchievementDef(
                "lc_floor4_scorpion", AchievementGame.LIGHT_CRUSADER,
                "Aguijón Letal",
                "Enfréntate al Escorpión gigante en el Piso 4.",
                25, AchievementTier.SILVER
            ),
            AchievementDef(
                "lc_floor5", AchievementGame.LIGHT_CRUSADER,
                "El Abismo de Hierro",
                "Alcanza el Piso 5 de la mazmorra.",
                25, AchievementTier.SILVER
            ),
            AchievementDef(
                "lc_dragon", AchievementGame.LIGHT_CRUSADER,
                "Matadragones",
                "Enfréntate al Dragón del Piso 5.",
                30, AchievementTier.GOLD
            ),
            AchievementDef(
                "lc_floor6", AchievementGame.LIGHT_CRUSADER,
                "Santuario de Ramiah",
                "Alcanza el sexto y último nivel (P6).",
                35, AchievementTier.GOLD
            ),
            AchievementDef(
                "lc_arsenal_swords", AchievementGame.LIGHT_CRUSADER,
                "Coleccionista de Espadas",
                "Consigue 4 o más espadas distintas.",
                30, AchievementTier.SILVER
            ),
            AchievementDef(
                "lc_full_gear", AchievementGame.LIGHT_CRUSADER,
                "Armadura de Leyenda",
                "Reúne al menos 3 armaduras y 3 guanteletes.",
                35, AchievementTier.GOLD
            ),
            AchievementDef(
                "lc_rich", AchievementGame.LIGHT_CRUSADER,
                "Tesoro del Cruzado",
                "Acumula 1.000 monedas de oro o más.",
                20, AchievementTier.BRONZE
            ),
            AchievementDef(
                "lc_vitality", AchievementGame.LIGHT_CRUSADER,
                "Corazón Inquebrantable",
                "Supera los 300 puntos de vida máxima.",
                30, AchievementTier.SILVER
            ),

            // --- LA TRINIDAD DORADA — METAS DE TRILOGÍA (4 logros · 100 pts) ---
            AchievementDef(
                "trilogy_trio", AchievementGame.TRILOGY,
                "Viajero de Tres Mundos",
                "Desbloquea al menos 1 logro en cada uno de los 3 juegos.",
                20, AchievementTier.SILVER
            ),
            AchievementDef(
                "trilogy_half", AchievementGame.TRILOGY,
                "Cronista del Grimorio",
                "Desbloquea 18 logros entre los 3 juegos.",
                25, AchievementTier.SILVER
            ),
            AchievementDef(
                "trilogy_master", AchievementGame.TRILOGY,
                "Guardián de la Trinidad",
                "Desbloquea 30 logros entre los 3 juegos.",
                25, AchievementTier.GOLD
            ),
            AchievementDef(
                "trilogy_platinum", AchievementGame.TRILOGY,
                "La Trinidad Dorada",
                "Completa los 36 logros de toda la trilogía.",
                30, AchievementTier.PLATINUM
            )
        )

        private val CATALOG_BY_ID: Map<String, AchievementDef> = CATALOG.associateBy { it.id }
    }
}
