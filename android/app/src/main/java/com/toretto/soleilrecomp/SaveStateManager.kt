package com.toretto.soleilrecomp

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SaveSlotInfo(
    val slotIndex: Int,
    val exists: Boolean,
    val timestampMs: Long,
    val stateFile: File,
    val thumbFile: File,
    val cheatsTainted: Boolean = false
) {
    fun formattedDate(): String {
        if (!exists || timestampMs <= 0L) return "Ranura libre"
        val fmt = SimpleDateFormat("dd/MM/yyyy · HH:mm", Locale.getDefault())
        return fmt.format(Date(timestampMs))
    }
}

class SaveStateManager(private val context: Context) {

    companion object {
        const val SLOT_COUNT = 5
    }

    private fun gameDir(gameSlot: GameSlot): File {
        val root = File(context.filesDir, "savestates")
        val dir = File(root, gameSlot.name.lowercase(Locale.ROOT))
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }

    private fun stateFile(gameSlot: GameSlot, slotIndex: Int): File =
        File(gameDir(gameSlot), "slot_${slotIndex}.sllstate")

    private fun thumbFile(gameSlot: GameSlot, slotIndex: Int): File =
        File(gameDir(gameSlot), "slot_${slotIndex}.png")

    private fun metaFile(gameSlot: GameSlot, slotIndex: Int): File =
        File(gameDir(gameSlot), "slot_${slotIndex}.meta")

    fun listSlots(gameSlot: GameSlot): List<SaveSlotInfo> {
        return (1..SLOT_COUNT).map { idx ->
            val sf = stateFile(gameSlot, idx)
            val tf = thumbFile(gameSlot, idx)
            val exists = sf.exists() && sf.length() > 24L
            SaveSlotInfo(
                slotIndex = idx,
                exists = exists,
                timestampMs = if (exists) sf.lastModified() else 0L,
                stateFile = sf,
                thumbFile = tf,
                cheatsTainted = if (exists) readSlotCheatsTainted(gameSlot, idx) else false
            )
        }
    }

    fun saveSlot(
        gameSlot: GameSlot,
        slotIndex: Int,
        stateBytes: ByteArray,
        thumbnail: Bitmap?,
        bsoTrackId: Int = 0,
        bsoElapsedMs: Long = 0L,
        cheatsTainted: Boolean = false
    ): Boolean {
        if (slotIndex !in 1..SLOT_COUNT || stateBytes.isEmpty()) return false
        return try {
            val sf = stateFile(gameSlot, slotIndex)
            val sfTmp = File(sf.parentFile, "${sf.name}.tmp")
            sfTmp.writeBytes(stateBytes)
            if (sf.exists()) sf.delete()
            if (!sfTmp.renameTo(sf)) {
                sf.writeBytes(stateBytes)
                sfTmp.delete()
            }

            val tf = thumbFile(gameSlot, slotIndex)
            if (thumbnail != null && !thumbnail.isRecycled) {
                val tfTmp = File(tf.parentFile, "${tf.name}.tmp")
                FileOutputStream(tfTmp).use { fos ->
                    thumbnail.compress(Bitmap.CompressFormat.PNG, 90, fos)
                }
                if (tf.exists()) tf.delete()
                if (!tfTmp.renameTo(tf)) {
                    tfTmp.copyTo(tf, overwrite = true)
                    tfTmp.delete()
                }
            }

            val mf = metaFile(gameSlot, slotIndex)
            val taintFlag = if (cheatsTainted) 1 else 0
            val metaText = "$bsoTrackId\n${bsoElapsedMs.coerceAtLeast(0L)}\n$taintFlag\n"
            mf.writeText(metaText)
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun readSlotBsoPosition(gameSlot: GameSlot, slotIndex: Int): Pair<Int, Long> {
        if (slotIndex !in 1..SLOT_COUNT) return 0 to 0L
        val mf = metaFile(gameSlot, slotIndex)
        if (!mf.exists()) return 0 to 0L
        return try {
            val lines = mf.readLines()
            val trackId = lines.getOrNull(0)?.trim()?.toIntOrNull() ?: 0
            val elapsedMs = lines.getOrNull(1)?.trim()?.toLongOrNull() ?: 0L
            trackId to elapsedMs.coerceAtLeast(0L)
        } catch (_: Throwable) {
            0 to 0L
        }
    }

    fun readSlotCheatsTainted(gameSlot: GameSlot, slotIndex: Int): Boolean {
        if (slotIndex !in 1..SLOT_COUNT) return false
        val mf = metaFile(gameSlot, slotIndex)
        if (!mf.exists()) return false
        return try {
            val lines = mf.readLines()
            lines.getOrNull(2)?.trim() == "1"
        } catch (_: Throwable) {
            false
        }
    }

    fun readSlotBytes(gameSlot: GameSlot, slotIndex: Int): ByteArray? {
        if (slotIndex !in 1..SLOT_COUNT) return null
        val sf = stateFile(gameSlot, slotIndex)
        if (!sf.exists() || sf.length() <= 24L) return null
        return try {
            sf.readBytes()
        } catch (_: Throwable) {
            null
        }
    }

    fun loadThumbnail(info: SaveSlotInfo): Bitmap? {
        if (!info.exists || !info.thumbFile.exists()) return null
        return try {
            BitmapFactory.decodeFile(info.thumbFile.absolutePath)
        } catch (_: Throwable) {
            null
        }
    }

    fun deleteSlot(gameSlot: GameSlot, slotIndex: Int): Boolean {
        if (slotIndex !in 1..SLOT_COUNT) return false
        val sf = stateFile(gameSlot, slotIndex)
        val tf = thumbFile(gameSlot, slotIndex)
        val mf = metaFile(gameSlot, slotIndex)
        val ok1 = !sf.exists() || sf.delete()
        val ok2 = !tf.exists() || tf.delete()
        val ok3 = !mf.exists() || mf.delete()
        return ok1 && ok2 && ok3
    }
}
