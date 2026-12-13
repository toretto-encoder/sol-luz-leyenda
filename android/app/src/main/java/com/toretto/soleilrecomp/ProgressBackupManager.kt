package com.toretto.soleilrecomp

import android.content.Context
import android.content.Intent
import android.net.Uri
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class BackupSummary(
    val handle: String,
    val createdAtMs: Long,
    val sramCount: Int,
    val saveStateCount: Int,
    val achievementCount: Int,
    val shotCount: Int,
    val hasAvatar: Boolean
) {
    fun formattedDate(): String {
        if (createdAtMs <= 0L) return "Desconocida"
        val fmt = SimpleDateFormat("dd/MM/yyyy · HH:mm", Locale.getDefault())
        return fmt.format(Date(createdAtMs))
    }
}

data class BackupImportResult(
    val ok: Boolean,
    val message: String,
    val sramsImported: Int = 0,
    val saveStatesImported: Int = 0,
    val achievementsTotal: Int = 0,
    val achievementsAdded: Int = 0
)

/**
 * Fase 9P — Gestor de copias de seguridad portables (.sllbackup) entre consolas Android.
 * Empaqueta SRAM de los 3 juegos, Save States (.sllstate/.png/.meta), perfil @usuario + avatar
 * y logros + capturas automáticas en un único archivo ZIP estándar sin incluir ROMs ni BSO.
 */
object ProgressBackupManager {

    private const val BACKUP_FORMAT_VERSION = 1

    private val ALLOWED_SRAM_FILES = setOf(
        GameSlot.SOLEIL.sramFileName,
        GameSlot.STORY_OF_THOR.sramFileName,
        GameSlot.LIGHT_CRUSADER.sramFileName
    )

    private val ALLOWED_GAME_DIRS = setOf(
        GameSlot.SOLEIL.name.lowercase(Locale.ROOT),
        GameSlot.STORY_OF_THOR.name.lowercase(Locale.ROOT),
        GameSlot.LIGHT_CRUSADER.name.lowercase(Locale.ROOT)
    )

    fun suggestedFileName(): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
        return "SolLuzYLeyenda_Progreso_$stamp.sllbackup"
    }

    fun getLocalSummary(context: Context, achievementManager: AchievementManager): BackupSummary {
        var sramCount = 0
        for (slot in GameSlot.values()) {
            val f = File(context.filesDir, slot.sramFileName)
            if (f.exists() && f.length() > 0L) sramCount++
        }

        val stateMgr = SaveStateManager(context)
        var stateCount = 0
        for (slot in GameSlot.values()) {
            stateCount += stateMgr.listSlots(slot).count { it.exists }
        }

        val achSummary = achievementManager.getSummary(null)
        val shotsDir = File(File(context.filesDir, "achievements"), "shots")
        val shotCount = shotsDir.listFiles()?.count { it.isFile && (it.name.endsWith(".png") || it.name.endsWith(".jpg")) } ?: 0

        return BackupSummary(
            handle = achievementManager.getProfile().displayHandle(),
            createdAtMs = System.currentTimeMillis(),
            sramCount = sramCount,
            saveStateCount = stateCount,
            achievementCount = achSummary.unlockedCount,
            shotCount = shotCount,
            hasAvatar = achievementManager.hasAvatar()
        )
    }

    fun exportToUri(context: Context, achievementManager: AchievementManager, uri: Uri): Boolean {
        return try {
            context.contentResolver.openOutputStream(uri, "w")?.use { os ->
                exportToOutputStream(context, achievementManager, os)
            } ?: false
        } catch (_: Throwable) {
            false
        }
    }

    fun buildShareBackupIntent(context: Context, achievementManager: AchievementManager): Intent? {
        return try {
            val dir = File(context.filesDir, "cards").apply { if (!exists()) mkdirs() }
            // Limpiar backups temporales anteriores para no ocupar espacio innecesario
            dir.listFiles()?.forEach { f ->
                if (f.isFile && f.name.endsWith(".sllbackup", ignoreCase = true)) {
                    f.delete()
                }
            }
            val fileName = suggestedFileName()
            val outFile = File(dir, fileName)
            val ok = FileOutputStream(outFile).use { fos ->
                exportToOutputStream(context, achievementManager, fos)
            }
            if (!ok || !outFile.exists() || outFile.length() == 0L) return null

            val uri = ShareCardProvider.uriForCardFile(fileName)
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "application/octet-stream"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "Backup de progreso · Sol, Luz y Leyenda")
                putExtra(
                    Intent.EXTRA_TEXT,
                    "Copia de progreso (.sllbackup) de ${achievementManager.getProfile().displayHandle()} — Sol, Luz y Leyenda"
                )
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            Intent.createChooser(sendIntent, "Compartir progreso (.sllbackup)")
        } catch (_: Throwable) {
            null
        }
    }

    private fun exportToOutputStream(
        context: Context,
        achievementManager: AchievementManager,
        outputStream: OutputStream
    ): Boolean {
        return try {
            val summary = getLocalSummary(context, achievementManager)
            val profile = achievementManager.getProfile()

            ZipOutputStream(outputStream.buffered()).use { zos ->
                // 1. manifest.json
                val manifest = JSONObject().apply {
                    put("app", "SolLuzYLeyenda")
                    put("formatVersion", BACKUP_FORMAT_VERSION)
                    put("createdAtMs", summary.createdAtMs)
                    put("handle", summary.handle)
                    put("sramCount", summary.sramCount)
                    put("saveStateCount", summary.saveStateCount)
                    put("achievementCount", summary.achievementCount)
                    put("shotCount", summary.shotCount)
                    put("hasAvatar", summary.hasAvatar)
                }
                putTextEntry(zos, "manifest.json", manifest.toString(2))

                // 2. profile.json
                val profileJson = JSONObject().apply {
                    put("telegramHandle", profile.telegramHandle)
                    put("favoriteSlotName", profile.favoriteSlotName)
                }
                putTextEntry(zos, "profile.json", profileJson.toString(2))

                // 3. SRAM de los 3 juegos
                for (slot in GameSlot.values()) {
                    val sramFile = File(context.filesDir, slot.sramFileName)
                    if (sramFile.exists() && sramFile.isFile && sramFile.length() > 0L) {
                        putFileEntry(zos, "sram/${slot.sramFileName}", sramFile)
                    }
                }

                // 4. Save States (.sllstate, .png, .meta)
                val saveStatesRoot = File(context.filesDir, "savestates")
                if (saveStatesRoot.exists() && saveStatesRoot.isDirectory) {
                    for (gameDirName in ALLOWED_GAME_DIRS) {
                        val gDir = File(saveStatesRoot, gameDirName)
                        if (!gDir.exists() || !gDir.isDirectory) continue
                        gDir.listFiles()?.forEach { f ->
                            if (f.isFile && isAllowedSaveStateFileName(f.name) && f.length() > 0L) {
                                putFileEntry(zos, "savestates/$gameDirName/${f.name}", f)
                            }
                        }
                    }
                }

                // 5. Logros, avatar y capturas
                val achDir = File(context.filesDir, "achievements")
                val progressFile = File(achDir, "progress.json")
                if (progressFile.exists() && progressFile.isFile && progressFile.length() > 0L) {
                    putFileEntry(zos, "achievements/progress.json", progressFile)
                }
                val avatarFile = File(achDir, "avatar.jpg")
                if (avatarFile.exists() && avatarFile.isFile && avatarFile.length() >= 64L) {
                    putFileEntry(zos, "achievements/avatar.jpg", avatarFile)
                }
                val shotsDir = File(achDir, "shots")
                if (shotsDir.exists() && shotsDir.isDirectory) {
                    shotsDir.listFiles()?.forEach { f ->
                        if (f.isFile && (f.name.endsWith(".png") || f.name.endsWith(".jpg")) && f.length() > 0L) {
                            putFileEntry(zos, "achievements/shots/${f.name}", f)
                        }
                    }
                }
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun inspectBackupUri(context: Context, uri: Uri): BackupSummary? {
        return try {
            var manifestJson: JSONObject? = null
            var validEntries = 0
            var fallbackSrams = 0
            var fallbackStates = 0
            var fallbackHasAvatar = false
            var fallbackShots = 0

            context.contentResolver.openInputStream(uri)?.use { input ->
                ZipInputStream(input.buffered()).use { zis ->
                    while (true) {
                        val entry = zis.nextEntry ?: break
                        val name = entry.name
                        if (!isSafeEntryName(name) || entry.isDirectory) {
                            zis.closeEntry()
                            continue
                        }
                        when {
                            name == "manifest.json" -> {
                                val text = readStreamBytes(zis).toString(Charsets.UTF_8)
                                manifestJson = JSONObject(text)
                                validEntries++
                            }
                            name.startsWith("sram/") && ALLOWED_SRAM_FILES.contains(name.removePrefix("sram/")) -> {
                                fallbackSrams++
                                validEntries++
                            }
                            name.startsWith("savestates/") && name.endsWith(".sllstate") -> {
                                fallbackStates++
                                validEntries++
                            }
                            name == "achievements/progress.json" || name == "profile.json" -> {
                                validEntries++
                            }
                            name == "achievements/avatar.jpg" -> {
                                fallbackHasAvatar = true
                                validEntries++
                            }
                            name.startsWith("achievements/shots/") -> {
                                fallbackShots++
                                validEntries++
                            }
                        }
                        zis.closeEntry()
                    }
                }
            } ?: return null

            if (validEntries == 0) return null

            val m = manifestJson
            if (m != null && m.optString("app") == "SolLuzYLeyenda") {
                BackupSummary(
                    handle = m.optString("handle", "@Aventurero"),
                    createdAtMs = m.optLong("createdAtMs", 0L),
                    sramCount = m.optInt("sramCount", fallbackSrams),
                    saveStateCount = m.optInt("saveStateCount", fallbackStates),
                    achievementCount = m.optInt("achievementCount", 0),
                    shotCount = m.optInt("shotCount", fallbackShots),
                    hasAvatar = m.optBoolean("hasAvatar", fallbackHasAvatar)
                )
            } else {
                BackupSummary(
                    handle = "@Aventurero",
                    createdAtMs = 0L,
                    sramCount = fallbackSrams,
                    saveStateCount = fallbackStates,
                    achievementCount = 0,
                    shotCount = fallbackShots,
                    hasAvatar = fallbackHasAvatar
                )
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun importFromUri(
        context: Context,
        achievementManager: AchievementManager,
        uri: Uri,
        mergeMode: Boolean
    ): BackupImportResult {
        return try {
            // Validar primero la integridad del ZIP antes de borrar datos locales
            val precheck = inspectBackupUri(context, uri)
                ?: return BackupImportResult(false, "El archivo .sllbackup no es válido o está dañado.")

            val achDir = File(context.filesDir, "achievements").apply { if (!exists()) mkdirs() }
            val shotsDir = File(achDir, "shots").apply { if (!exists()) mkdirs() }
            val saveStatesRoot = File(context.filesDir, "savestates").apply { if (!exists()) mkdirs() }

            // En modo Restaurar todo, limpiamos los archivos previos solo tras validar el ZIP
            if (!mergeMode) {
                for (slot in GameSlot.values()) {
                    File(context.filesDir, slot.sramFileName).delete()
                }
                for (gameDirName in ALLOWED_GAME_DIRS) {
                    val gDir = File(saveStatesRoot, gameDirName)
                    gDir.listFiles()?.forEach { it.delete() }
                }
                File(achDir, "progress.json").delete()
                File(achDir, "avatar.jpg").delete()
                shotsDir.listFiles()?.forEach { it.delete() }
            }

            var sramsImported = 0
            var saveStatesImported = 0
            var achievementsAdded = 0
            var sawAnyValidEntry = false

            context.contentResolver.openInputStream(uri)?.use { input ->
                ZipInputStream(input.buffered()).use { zis ->
                    while (true) {
                        val entry = zis.nextEntry ?: break
                        val name = entry.name
                        if (!isSafeEntryName(name) || entry.isDirectory) {
                            zis.closeEntry()
                            continue
                        }

                        when {
                            name == "manifest.json" -> {
                                sawAnyValidEntry = true
                            }
                            name == "profile.json" -> {
                                sawAnyValidEntry = true
                                val text = readStreamBytes(zis).toString(Charsets.UTF_8)
                                val pJson = JSONObject(text)
                                val inHandle = pJson.optString("telegramHandle", "")
                                val inFav = pJson.optString("favoriteSlotName", "SOLEIL")
                                val cur = achievementManager.getProfile()
                                if (!mergeMode || cur.telegramHandle.isBlank()) {
                                    if (inHandle.isNotBlank() || !mergeMode) {
                                        achievementManager.saveProfile(inHandle, inFav)
                                    }
                                }
                            }
                            name.startsWith("sram/") -> {
                                val fileName = name.removePrefix("sram/")
                                if (ALLOWED_SRAM_FILES.contains(fileName)) {
                                    val bytes = readStreamBytes(zis)
                                    if (bytes.isNotEmpty()) {
                                        writeFileAtomic(File(context.filesDir, fileName), bytes)
                                        sramsImported++
                                        sawAnyValidEntry = true
                                    }
                                }
                            }
                            name.startsWith("savestates/") -> {
                                val parts = name.removePrefix("savestates/").split("/")
                                if (parts.size == 2 &&
                                    ALLOWED_GAME_DIRS.contains(parts[0]) &&
                                    isAllowedSaveStateFileName(parts[1])
                                ) {
                                    val bytes = readStreamBytes(zis)
                                    if (bytes.isNotEmpty()) {
                                        val gDir = File(saveStatesRoot, parts[0]).apply { if (!exists()) mkdirs() }
                                        writeFileAtomic(File(gDir, parts[1]), bytes)
                                        if (parts[1].endsWith(".sllstate")) {
                                            saveStatesImported++
                                        }
                                        sawAnyValidEntry = true
                                    }
                                }
                            }
                            name == "achievements/progress.json" -> {
                                val text = readStreamBytes(zis).toString(Charsets.UTF_8)
                                if (mergeMode) {
                                    achievementsAdded = achievementManager.mergeProgressJson(text)
                                } else {
                                    writeFileAtomic(File(achDir, "progress.json"), text.toByteArray(Charsets.UTF_8))
                                }
                                sawAnyValidEntry = true
                            }
                            name == "achievements/avatar.jpg" -> {
                                val bytes = readStreamBytes(zis)
                                if (bytes.size >= 64) {
                                    val target = File(achDir, "avatar.jpg")
                                    if (!mergeMode || !target.exists() || target.length() < 64L) {
                                        writeFileAtomic(target, bytes)
                                    }
                                    sawAnyValidEntry = true
                                }
                            }
                            name.startsWith("achievements/shots/") -> {
                                val shotName = name.removePrefix("achievements/shots/")
                                if (shotName.isNotEmpty() &&
                                    !shotName.contains("/") &&
                                    (shotName.endsWith(".png") || shotName.endsWith(".jpg"))
                                ) {
                                    val bytes = readStreamBytes(zis)
                                    if (bytes.isNotEmpty()) {
                                        val target = File(shotsDir, shotName)
                                        if (!mergeMode || !target.exists()) {
                                            writeFileAtomic(target, bytes)
                                        }
                                        sawAnyValidEntry = true
                                    }
                                }
                            }
                        }
                        zis.closeEntry()
                    }
                }
            } ?: return BackupImportResult(false, "No se pudo abrir el archivo seleccionado.")

            if (!sawAnyValidEntry) {
                return BackupImportResult(false, "El archivo no es un backup válido de Sol, Luz y Leyenda.")
            }

            if (!mergeMode) {
                achievementManager.reloadFromDisk()
            }
            val totalAch = achievementManager.getSummary(null).unlockedCount
            val modeTxt = if (mergeMode) "Progreso fusionado" else "Backup restaurado"
            val achTxt = if (mergeMode && achievementsAdded > 0) {
                "+$achievementsAdded logros nuevos ($totalAch en total)"
            } else {
                "$totalAch logros"
            }
            BackupImportResult(
                ok = true,
                message = "$modeTxt: $sramsImported SRAM · $saveStatesImported Save States · $achTxt.",
                sramsImported = sramsImported,
                saveStatesImported = saveStatesImported,
                achievementsTotal = totalAch,
                achievementsAdded = achievementsAdded
            )
        } catch (_: Throwable) {
            BackupImportResult(false, "Error al importar el archivo .sllbackup.")
        }
    }

    private fun isSafeEntryName(name: String): Boolean =
        name.isNotBlank() && !name.startsWith("/") && !name.contains("..") && !name.contains("\\")

    private val saveStateFileRegex = Regex("""^slot_[1-5]\.(sllstate|png|meta)$""")
    private val maxZipEntryBytes = 32 * 1024 * 1024 // 32 MB limite de seguridad por entrada

    private fun isAllowedSaveStateFileName(name: String): Boolean = saveStateFileRegex.matches(name)

    private fun putTextEntry(zos: ZipOutputStream, entryName: String, content: String) {
        zos.putNextEntry(ZipEntry(entryName))
        zos.write(content.toByteArray(Charsets.UTF_8))
        zos.closeEntry()
    }

    private fun putFileEntry(zos: ZipOutputStream, entryName: String, file: File) {
        zos.putNextEntry(ZipEntry(entryName))
        FileInputStream(file).use { fis ->
            val buf = ByteArray(8192)
            while (true) {
                val n = fis.read(buf)
                if (n <= 0) break
                zos.write(buf, 0, n)
            }
        }
        zos.closeEntry()
    }

    private fun readStreamBytes(zis: ZipInputStream): ByteArray {
        val baos = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = zis.read(buf)
            if (n <= 0) break
            total += n
            if (total > maxZipEntryBytes) {
                throw IllegalStateException("Entrada ZIP demasiado grande")
            }
            baos.write(buf, 0, n)
        }
        return baos.toByteArray()
    }

    private fun writeFileAtomic(target: File, bytes: ByteArray) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeBytes(bytes)
        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) {
            target.writeBytes(bytes)
            tmp.delete()
        }
    }
}
