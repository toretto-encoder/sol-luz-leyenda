package com.toretto.soleilrecomp

import android.graphics.Bitmap

enum class AspectMode(val id: Int, val label: String) {
    RATIO_4_3(0, "4:3"),
    RATIO_16_9(1, "16:9"),
    RATIO_8_7(2, "8:7"),
    RATIO_1_1(3, "1:1")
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

    fun getTargetFps(): Float =
        if (nativeHandle != 0L) nativeGetTargetFps(nativeHandle) else 60.0f

    fun setForce60Hz(enabled: Boolean) {
        if (nativeHandle != 0L) {
            nativeSetForce60Hz(nativeHandle, enabled)
        }
    }

    fun isForce60Hz(): Boolean =
        if (nativeHandle != 0L) nativeIsForce60Hz(nativeHandle) else true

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

    fun drainAudioPcm(outBuffer: ShortArray): Int =
        if (nativeHandle != 0L) nativeDrainAudioPcm(nativeHandle, outBuffer) else 0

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
    private external fun nativeGetTargetFps(handle: Long): Float
    private external fun nativeSetForce60Hz(handle: Long, enabled: Boolean)
    private external fun nativeIsForce60Hz(handle: Long): Boolean
    private external fun nativeSetPad1State(handle: Long, buttonsMask: Int)
    private external fun nativeImportSram(handle: Long, sramBytes: ByteArray)
    private external fun nativeExportSram(handle: Long): ByteArray?
    private external fun nativeIsSramDirty(handle: Long): Boolean
    private external fun nativeClearSramDirty(handle: Long)
    private external fun nativeDrainAudioPcm(handle: Long, outBuffer: ShortArray): Int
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
        init {
            System.loadLibrary("soleil_android")
        }
    }
}
