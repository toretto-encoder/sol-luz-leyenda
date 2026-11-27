package com.toretto.soleilrecomp

import android.graphics.Bitmap

enum class AspectMode(val id: Int, val label: String) {
    RATIO_4_3(0, "4:3"),
    RATIO_16_9(1, "16:9"),
    RATIO_8_7(2, "8:7"),
    RATIO_1_1(3, "1:1")
}

class NativeEngine {

    private var nativeHandle: Long = nativeCreate()

    // Devuelve null si la ROM se cargo bien, o el mensaje de error si fallo.
    fun loadRom(romBytes: ByteArray): String? {
        if (nativeHandle == 0L) {
            return "Motor inactivo."
        }
        val error = nativeLoadRom(nativeHandle, romBytes)
        return if (error.isEmpty()) null else error
    }

    fun isRomLoaded(): Boolean =
        if (nativeHandle != 0L) nativeIsRomLoaded(nativeHandle) else false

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

    fun renderToBitmap(bitmap: Bitmap): Boolean =
        if (nativeHandle != 0L) nativeRenderToBitmap(nativeHandle, bitmap) else false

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
    private external fun nativeIsRomLoaded(handle: Long): Boolean
    private external fun nativeSetAspectRatio(handle: Long, mode: Int)
    private external fun nativeGetFrameWidth(handle: Long): Int
    private external fun nativeGetFrameHeight(handle: Long): Int
    private external fun nativeGetDisplayAspectRatio(handle: Long): Float
    private external fun nativeGetStatusSummary(handle: Long): String
    private external fun nativeRenderToBitmap(handle: Long, bitmap: Bitmap): Boolean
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
