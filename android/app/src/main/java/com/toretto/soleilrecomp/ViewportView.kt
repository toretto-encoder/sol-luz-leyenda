package com.toretto.soleilrecomp

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.view.Choreographer
import android.view.View

class ViewportView(
    context: Context,
    private val engine: NativeEngine
) : View(context), Choreographer.FrameCallback {

    private val pixelPaint = Paint().apply {
        isFilterBitmap = false
        isAntiAlias = false
    }

    private val destRect = Rect()
    private var frameBitmap: Bitmap? = null
    private var isRunning = false

    fun startRendering() {
        if (!isRunning) {
            isRunning = true
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    fun stopRendering() {
        if (isRunning) {
            isRunning = false
            Choreographer.getInstance().removeFrameCallback(this)
        }
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!isRunning) {
            return
        }
        invalidate()
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(Color.BLACK)

        val frameW = engine.getFrameWidth()
        val frameH = engine.getFrameHeight()
        if (frameW <= 0 || frameH <= 0 || width <= 0 || height <= 0) {
            return
        }

        val bmp = ensureBitmap(frameW, frameH)
        if (!engine.renderToBitmap(bmp)) {
            return
        }

        val viewport = engine.fitViewport(width, height, engine.getDisplayAspectRatio())
        if (viewport.size == 4 && viewport[2] > 0 && viewport[3] > 0) {
            destRect.set(
                viewport[0],
                viewport[1],
                viewport[0] + viewport[2],
                viewport[1] + viewport[3]
            )
            canvas.drawBitmap(bmp, null, destRect, pixelPaint)
        }
    }

    override fun onDetachedFromWindow() {
        stopRendering()
        frameBitmap?.recycle()
        frameBitmap = null
        super.onDetachedFromWindow()
    }

    private fun ensureBitmap(frameW: Int, frameH: Int): Bitmap {
        val current = frameBitmap
        if (current != null && !current.isRecycled && current.width == frameW && current.height == frameH) {
            return current
        }
        current?.recycle()
        val created = Bitmap.createBitmap(frameW, frameH, Bitmap.Config.ARGB_8888)
        frameBitmap = created
        return created
    }
}
