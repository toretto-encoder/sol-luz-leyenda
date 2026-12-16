package com.toretto.soleilrecomp

import android.graphics.Bitmap

enum class AspectMode(val id: Int, val label: String) {
    RATIO_4_3(0, "4:3"),
    RATIO_16_9(1, "16:9"),
    RATIO_8_7(2, "8:7"),
    RATIO_1_1(3, "1:1"),
    RATIO_16_10(4, "16:10")
}

enum class GameSlot(
    val gameId: Int,
    val title: String,
    val shortTitle: String,
    val subtitle: String,
    val romFileName: String,
    val sramFileName: String,
    val accentHex: String
) {
    SOLEIL(
        gameId = 1,
        title = "Soleil",
        shortTitle = "Soleil",
        subtitle = "Nextech · 1994",
        romFileName = "soleil_local_rom.bin",
        sramFileName = "soleil_save.srm",
        accentHex = "#F59E0B"
    ),
    STORY_OF_THOR(
        gameId = 2,
        title = "The Story of Thor",
        shortTitle = "The Story of Thor",
        subtitle = "Ancient · 1994",
        romFileName = "thor_local_rom.bin",
        sramFileName = "thor_save.srm",
        accentHex = "#EF4444"
    ),
    LIGHT_CRUSADER(
        gameId = 3,
        title = "Light Crusader",
        shortTitle = "Light Crusader",
        subtitle = "Treasure · 1995",
        romFileName = "lightcrusader_local_rom.bin",
        sramFileName = "lightcrusader_save.srm",
        accentHex = "#3B82F6"
    )
}

object PadBits {
    const val UP = 1 shl 0
    const val DOWN = 1 shl 1
    const val LEFT = 1 shl 2
    const val RIGHT = 1 shl 3
    const val B = 1 shl 4
    const val C = 1 shl 5
    const val A = 1 shl 6
    const val START = 1 shl 7
    const val Z = 1 shl 8
    const val Y = 1 shl 9
    const val X = 1 shl 10
    const val MODE = 1 shl 11
}

class NativeEngine {

    private var nativeHandle: Long = nativeCreate()

    fun loadRom(romBytes: ByteArray): String? {
        if (nativeHandle == 0L) {
            return "Motor inactivo."
        }
        val error = nativeLoadRom(nativeHandle, romBytes)
        return if (error.isEmpty()) null else error
    }

    fun resetGame() {
        if (nativeHandle != 0L) {
            nativeResetGame(nativeHandle)
        }
    }

    fun isRomLoaded(): Boolean =
        if (nativeHandle != 0L) nativeIsRomLoaded(nativeHandle) else false

    fun getGameId(): Int =
        if (nativeHandle != 0L) nativeGetGameId(nativeHandle) else 0

    fun hasSixButton(): Boolean =
        if (nativeHandle != 0L) nativeHasSixButton(nativeHandle) else false

    fun setOverclock68k(enabled: Boolean) {
        if (nativeHandle != 0L) {
            nativeSetOverclock68k(nativeHandle, enabled)
        }
    }

    fun isOverclock68k(): Boolean =
        if (nativeHandle != 0L) nativeIsOverclock68k(nativeHandle) else true

    fun setDebugGodMode(enabled: Boolean) {
        if (nativeHandle != 0L) {
            nativeSetDebugGodMode(nativeHandle, enabled)
        }
    }

    fun isDebugGodMode(): Boolean =
        if (nativeHandle != 0L) nativeIsDebugGodMode(nativeHandle) else false

    fun setDebugDoubleJump(enabled: Boolean) {
        if (nativeHandle != 0L) {
            nativeSetDebugDoubleJump(nativeHandle, enabled)
        }
    }

    fun isDebugDoubleJump(): Boolean =
        if (nativeHandle != 0L) nativeIsDebugDoubleJump(nativeHandle) else false

    fun setDebugNoWind(enabled: Boolean) {
        if (nativeHandle != 0L) {
            nativeSetDebugNoWind(nativeHandle, enabled)
        }
    }

    fun isDebugNoWind(): Boolean =
        if (nativeHandle != 0L) nativeIsDebugNoWind(nativeHandle) else false

    fun setDebugNoIce(enabled: Boolean) {
        if (nativeHandle != 0L) {
            nativeSetDebugNoIce(nativeHandle, enabled)
        }
    }

    fun isDebugNoIce(): Boolean =
        if (nativeHandle != 0L) nativeIsDebugNoIce(nativeHandle) else false

    fun setDebugOpenDoors(enabled: Boolean) {
        if (nativeHandle != 0L) {
            nativeSetDebugOpenDoors(nativeHandle, enabled)
        }
    }

    fun isDebugOpenDoors(): Boolean =
        if (nativeHandle != 0L) nativeIsDebugOpenDoors(nativeHandle) else false

    fun setDebugOneShot(enabled: Boolean) {
        if (nativeHandle != 0L) {
            nativeSetDebugOneShot(nativeHandle, enabled)
        }
    }

    fun isDebugOneShot(): Boolean =
        if (nativeHandle != 0L) nativeIsDebugOneShot(nativeHandle) else false

    fun debugUnlockAll() {
        if (nativeHandle != 0L) {
            nativeDebugUnlockAll(nativeHandle)
        }
    }

    fun debugWarpRoom(roomId: Int): Boolean =
        if (nativeHandle != 0L) nativeDebugWarpRoom(nativeHandle, roomId) else false

    fun getDebugCurrentRoom(): Int =
        if (nativeHandle != 0L) nativeGetDebugCurrentRoom(nativeHandle) else -1

    fun getDebugZoneIds(): IntArray =
        if (nativeHandle != 0L) nativeGetDebugZoneIds(nativeHandle) else IntArray(0)

    fun getDebugZoneLabels(): Array<String> =
        if (nativeHandle != 0L) nativeGetDebugZoneLabels(nativeHandle) else emptyArray()

    fun getTargetFps(): Float =
        if (nativeHandle != 0L) nativeGetTargetFps(nativeHandle) else 60.0f

    fun setPad1State(buttonsMask: Int) {
        if (nativeHandle != 0L) {
            nativeSetPad1State(nativeHandle, buttonsMask)
        }
    }

    fun importSram(bytes: ByteArray) {
        if (nativeHandle != 0L) {
            nativeImportSram(nativeHandle, bytes)
        }
    }

    fun exportSram(): ByteArray? =
        if (nativeHandle != 0L) nativeExportSram(nativeHandle) else null

    fun isSramDirty(): Boolean =
        if (nativeHandle != 0L) nativeIsSramDirty(nativeHandle) else false

    fun clearSramDirty() {
        if (nativeHandle != 0L) {
            nativeClearSramDirty(nativeHandle)
        }
    }

    fun getSramDirtySlotMask(): Int =
        if (nativeHandle != 0L) nativeGetSramDirtySlotMask(nativeHandle) else 0

    fun getActiveNativeSaveSlot(): Int =
        if (nativeHandle != 0L) nativeGetActiveNativeSaveSlot(nativeHandle) else -1

    fun getOccupiedNativeSlotMask(): Int =
        if (nativeHandle != 0L) nativeGetOccupiedNativeSlotMask(nativeHandle) else 0

    fun saveState(): ByteArray? =
        if (nativeHandle != 0L) nativeSaveState(nativeHandle) else null

    fun loadState(stateBytes: ByteArray): Boolean =
        if (nativeHandle != 0L) nativeLoadState(nativeHandle, stateBytes) else false

    fun drainAudioPcm(outBuffer: ShortArray): Int =
        if (nativeHandle != 0L) nativeDrainAudioPcm(nativeHandle, outBuffer) else 0

    fun setBgmMuted(muted: Boolean) {
        if (nativeHandle != 0L) {
            nativeSetBgmMuted(nativeHandle, muted)
        }
    }

    fun getCurrentBgmId(): Int =
        if (nativeHandle != 0L) nativeGetCurrentBgmId(nativeHandle) else 0

    fun getBgmChangeSeq(): Int =
        if (nativeHandle != 0L) nativeGetBgmChangeSeq(nativeHandle) else 0

    fun isBgmPaused(): Boolean =
        if (nativeHandle != 0L) nativeIsBgmPaused(nativeHandle) else false

    fun getBgmFadeGain(): Float =
        if (nativeHandle != 0L) nativeGetBgmFadeGain(nativeHandle) else 1.0f

    fun getInGameMenuHintMode(): Int =
        if (nativeHandle != 0L) nativeGetInGameMenuHintMode(nativeHandle) else 0

    fun getHapticTelemetry(): Long =
        if (nativeHandle != 0L) nativeGetHapticTelemetry(nativeHandle) else 0L

    fun getAchievementTelemetry(out: IntArray): Boolean =
        if (nativeHandle != 0L && out.size >= 16) {
            nativeGetAchievementTelemetry(nativeHandle, out)
        } else {
            false
        }

    fun resetAchievementsSession(graceFrames: Int = 90) {
        if (nativeHandle != 0L) {
            nativeResetAchievementsSession(nativeHandle, graceFrames)
        }
    }

    fun markAchievementsCheatsTainted() {
        if (nativeHandle != 0L) {
            nativeMarkAchievementsCheatsTainted(nativeHandle)
        }
    }

    fun setTaintedSramSlotMask(mask: Int) {
        if (nativeHandle != 0L) {
            nativeSetTaintedSramSlotMask(nativeHandle, mask)
        }
    }

    fun setUnlockedAchievementIds(ids: IntArray) {
        if (nativeHandle != 0L) {
            nativeSetUnlockedAchievementIds(nativeHandle, ids)
        }
    }

    fun drainUnlockedAchievements(): IntArray =
        if (nativeHandle != 0L) nativeDrainUnlockedAchievements(nativeHandle) ?: EMPTY_INT_ARRAY else EMPTY_INT_ARRAY

    fun debugTriggerBgm(trackId: Int) {
        if (nativeHandle != 0L) {
            nativeDebugTriggerBgm(nativeHandle, trackId)
        }
    }

    fun setAspectMode(mode: AspectMode) {
        if (nativeHandle != 0L) {
            nativeSetAspectRatio(nativeHandle, mode.id)
        }
    }

    fun getFrameWidth(): Int =
        if (nativeHandle != 0L) nativeGetFrameWidth(nativeHandle) else 0

    fun getFrameHeight(): Int =
        if (nativeHandle != 0L) nativeGetFrameHeight(nativeHandle) else 0

    fun getDisplayAspectRatio(): Float =
        if (nativeHandle != 0L) nativeGetDisplayAspectRatio(nativeHandle) else (4.0f / 3.0f)

    fun getStatusSummary(): String =
        if (nativeHandle != 0L) nativeGetStatusSummary(nativeHandle) else "Motor inactivo"

    fun stepFrame() {
        if (nativeHandle != 0L) {
            nativeStepFrame(nativeHandle)
        }
    }

    fun copyFramebuffer(bitmap: Bitmap): Boolean =
        if (nativeHandle != 0L) nativeCopyFramebuffer(nativeHandle, bitmap) else false

    fun fitViewport(surfaceWidth: Int, surfaceHeight: Int, displayAspectRatio: Float): IntArray =
        nativeFitViewport(surfaceWidth, surfaceHeight, displayAspectRatio)

    fun destroy() {
        if (nativeHandle != 0L) {
            nativeDestroy(nativeHandle)
            nativeHandle = 0L
        }
    }

    private external fun nativeCreate(): Long
    private external fun nativeDestroy(handle: Long)
    private external fun nativeLoadRom(handle: Long, romBytes: ByteArray): String
    private external fun nativeResetGame(handle: Long)
    private external fun nativeIsRomLoaded(handle: Long): Boolean
    private external fun nativeGetGameId(handle: Long): Int
    private external fun nativeHasSixButton(handle: Long): Boolean
    private external fun nativeSetOverclock68k(handle: Long, enabled: Boolean)
    private external fun nativeIsOverclock68k(handle: Long): Boolean
    private external fun nativeSetDebugGodMode(handle: Long, enabled: Boolean)
    private external fun nativeIsDebugGodMode(handle: Long): Boolean
    private external fun nativeSetDebugDoubleJump(handle: Long, enabled: Boolean)
    private external fun nativeIsDebugDoubleJump(handle: Long): Boolean
    private external fun nativeSetDebugNoWind(handle: Long, enabled: Boolean)
    private external fun nativeIsDebugNoWind(handle: Long): Boolean
    private external fun nativeSetDebugNoIce(handle: Long, enabled: Boolean)
    private external fun nativeIsDebugNoIce(handle: Long): Boolean
    private external fun nativeSetDebugOpenDoors(handle: Long, enabled: Boolean)
    private external fun nativeIsDebugOpenDoors(handle: Long): Boolean
    private external fun nativeSetDebugOneShot(handle: Long, enabled: Boolean)
    private external fun nativeIsDebugOneShot(handle: Long): Boolean
    private external fun nativeDebugUnlockAll(handle: Long)
    private external fun nativeDebugWarpRoom(handle: Long, roomId: Int): Boolean
    private external fun nativeGetDebugCurrentRoom(handle: Long): Int
    private external fun nativeGetDebugZoneIds(handle: Long): IntArray
    private external fun nativeGetDebugZoneLabels(handle: Long): Array<String>
    private external fun nativeGetTargetFps(handle: Long): Float
    private external fun nativeSetPad1State(handle: Long, buttonsMask: Int)
    private external fun nativeImportSram(handle: Long, sramBytes: ByteArray)
    private external fun nativeExportSram(handle: Long): ByteArray?
    private external fun nativeIsSramDirty(handle: Long): Boolean
    private external fun nativeClearSramDirty(handle: Long)
    private external fun nativeGetSramDirtySlotMask(handle: Long): Int
    private external fun nativeGetActiveNativeSaveSlot(handle: Long): Int
    private external fun nativeGetOccupiedNativeSlotMask(handle: Long): Int
    private external fun nativeSaveState(handle: Long): ByteArray?
    private external fun nativeLoadState(handle: Long, stateBytes: ByteArray): Boolean
    private external fun nativeDrainAudioPcm(handle: Long, outBuffer: ShortArray): Int
    private external fun nativeSetBgmMuted(handle: Long, muted: Boolean)
    private external fun nativeGetCurrentBgmId(handle: Long): Int
    private external fun nativeGetBgmChangeSeq(handle: Long): Int
    private external fun nativeIsBgmPaused(handle: Long): Boolean
    private external fun nativeGetBgmFadeGain(handle: Long): Float
    private external fun nativeGetInGameMenuHintMode(handle: Long): Int
    private external fun nativeGetHapticTelemetry(handle: Long): Long
    private external fun nativeGetAchievementTelemetry(handle: Long, out: IntArray): Boolean
    private external fun nativeResetAchievementsSession(handle: Long, graceFrames: Int)
    private external fun nativeMarkAchievementsCheatsTainted(handle: Long)
    private external fun nativeSetTaintedSramSlotMask(handle: Long, mask: Int)
    private external fun nativeSetUnlockedAchievementIds(handle: Long, ids: IntArray)
    private external fun nativeDrainUnlockedAchievements(handle: Long): IntArray?
    private external fun nativeDebugTriggerBgm(handle: Long, trackId: Int)
    private external fun nativeSetAspectRatio(handle: Long, mode: Int)
    private external fun nativeGetFrameWidth(handle: Long): Int
    private external fun nativeGetFrameHeight(handle: Long): Int
    private external fun nativeGetDisplayAspectRatio(handle: Long): Float
    private external fun nativeGetStatusSummary(handle: Long): String
    private external fun nativeStepFrame(handle: Long)
    private external fun nativeCopyFramebuffer(handle: Long, bitmap: Bitmap): Boolean
    private external fun nativeFitViewport(
        surfaceWidth: Int,
        surfaceHeight: Int,
        displayAspectRatio: Float
    ): IntArray

    companion object {
        private val EMPTY_INT_ARRAY = IntArray(0)

        init {
            System.loadLibrary("soleil_android")
        }
    }
}
