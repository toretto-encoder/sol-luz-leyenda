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
    private val engine: NativeEngine,
    private val audioOutput: AudioOutput,
    private val onAfterFrame: () -> Unit
) : View(context), Choreographer.FrameCallback {

    private val pixelPaint = Paint().apply {
        isFilterBitmap = false
        isAntiAlias = false
    }

    private val destRect = Rect()
    private val pcmBuffer = ShortArray(4096)
    private var frameBitmap: Bitmap? = null
    private var isRunning = false
    private var lastFrameNanos = 0L
    private var accumulatorSeconds = 0.0
    private var hasRenderedOnce = false

    fun startRendering() {
        if (!isRunning) {
            isRunning = true
            lastFrameNanos = 0L
            accumulatorSeconds = 0.0
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    fun stopRendering() {
        if (isRunning) {
            isRunning = false
            Choreographer.getInstance().removeFrameCallback(this)
        }
    }

    fun resetTiming() {
        lastFrameNanos = 0L
        accumulatorSeconds = 0.0
        hasRenderedOnce = false
        invalidate()
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!isRunning) {
            return
        }

        val targetFps = engine.getTargetFps().toDouble().coerceIn(30.0, 120.0)
        val stepSeconds = 1.0 / targetFps

        if (lastFrameNanos == 0L) {
            lastFrameNanos = frameTimeNanos
            if (!hasRenderedOnce) {
                stepOneFrame()
                hasRenderedOnce = true
            }
        } else {
            val dt = ((frameTimeNanos - lastFrameNanos) / 1_000_000_000.0).coerceIn(0.0, 0.1)
            lastFrameNanos = frameTimeNanos

            // Sincronizacion exacta 1:1 en pantallas de 60 Hz cuando el juego corre a 60 Hz
            // (evita saltos y tirones por pequenas variaciones de VSync como 16.5ms vs 16.67ms)
            if (targetFps >= 59.0 && dt in 0.0135..0.0195) {
                stepOneFrame()
                accumulatorSeconds = 0.0
                hasRenderedOnce = true
            } else {
                accumulatorSeconds += dt

                var steps = 0
                while (accumulatorSeconds + 0.001 >= stepSeconds && steps < 2) {
                    stepOneFrame()
                    accumulatorSeconds = (accumulatorSeconds - stepSeconds).coerceAtLeast(0.0)
                    hasRenderedOnce = true
                    steps++
                }
                if (steps == 2 && accumulatorSeconds > stepSeconds) {
                    accumulatorSeconds = 0.0
                }
            }
        }

        invalidate()
        Choreographer.getInstance().postFrameCallback(this)
    }

    private fun stepOneFrame() {
        engine.stepFrame()
        val count = engine.drainAudioPcm(pcmBuffer)
        if (count > 0) {
            audioOutput.writeSamples(pcmBuffer, count)
        }
        onAfterFrame()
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
        if (!engine.copyFramebuffer(bmp)) {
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
