package com.toretto.soleilrecomp

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.os.Process
import android.view.Choreographer
import android.view.View
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.LockSupport
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot

enum class VisualFilterMode(
    val id: String,
    val shortLabel: String,
    val title: String,
    val description: String
) {
    NONE(
        id = "none",
        shortLabel = "Nítido",
        title = "Nítido (Original)",
        description = "Píxel perfecto sin filtros"
    ),
    SCANLINES(
        id = "scanlines",
        shortLabel = "Scanlines",
        title = "Scanlines suaves",
        description = "Líneas de barrido horizontales alineadas sin moiré"
    ),
    CRT(
        id = "crt",
        shortLabel = "CRT",
        title = "CRT Clásico (TV / PVM)",
        description = "Scanlines + rejilla fósforo + viñeta sutil"
    ),
    LCD(
        id = "lcd",
        shortLabel = "LCD",
        title = "Matriz LCD retro",
        description = "Rejilla fina de píxeles estilo portátil"
    ),
    SMOOTH(
        id = "smooth",
        shortLabel = "Suave",
        title = "Suavizado bilineal",
        description = "Escalado suave sin líneas de barrido"
    );

    companion object {
        fun fromId(id: String?): VisualFilterMode =
            values().firstOrNull { it.id == id } ?: NONE
    }
}

class ViewportView(
    context: Context,
    private val engine: NativeEngine,
    private val audioOutput: AudioOutput,
    private val onAfterFrame: (frameWidth: Int) -> Unit
) : View(context) {

    private val pixelPaint = Paint().apply {
        isFilterBitmap = false
        isAntiAlias = false
    }
    private val overlayPaint = Paint().apply {
        isFilterBitmap = false
        isAntiAlias = false
    }
    private val vignettePaint = Paint().apply {
        style = Paint.Style.FILL
        isAntiAlias = false
    }

    private val scanlineColorFilter = ColorMatrixColorFilter(
        ColorMatrix(
            floatArrayOf(
                1.07f, 0f, 0f, 0f, 0f,
                0f, 1.07f, 0f, 0f, 0f,
                0f, 0f, 1.07f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
            )
        )
    )
    private val crtColorFilter = ColorMatrixColorFilter(
        ColorMatrix(
            floatArrayOf(
                1.14f, 0f, 0f, 0f, 0f,
                0f, 1.12f, 0f, 0f, 0f,
                0f, 0f, 1.09f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
            )
        )
    )
    private val lcdColorFilter = ColorMatrixColorFilter(
        ColorMatrix(
            floatArrayOf(
                1.05f, 0f, 0f, 0f, 0f,
                0f, 1.06f, 0f, 0f, 0f,
                0f, 0f, 1.03f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
            )
        )
    )

    @Volatile
    private var visualFilterMode: VisualFilterMode = VisualFilterMode.NONE
    private var cachedFilterMode: VisualFilterMode = VisualFilterMode.NONE
    private var cachedFilterDestW = -1
    private var cachedFilterDestH = -1
    private var cachedFilterSrcW = -1
    private var cachedFilterSrcH = -1
    private var cachedFilterLeft = Int.MIN_VALUE
    private var cachedFilterTop = Int.MIN_VALUE
    private var horizontalOverlayStrip: Bitmap? = null
    private var verticalOverlayStrip: Bitmap? = null

    private val engineLock = Any()
    private val bitmapLock = Any()
    private val vsyncSemaphore = Semaphore(0)
    private val pendingPadMask = AtomicInteger(0)

    private val destRect = Rect()
    private var cachedViewW = -1
    private var cachedViewH = -1
    private var cachedAspect = -1f

    private val pcmBuffer = ShortArray(4096)
    private var frontBitmap: Bitmap? = null
    private var backBitmap: Bitmap? = null
    private var frontAspectRatio: Float = 4f / 3f
    private var isDetached = false

    @Volatile
    private var isRunning = false

    @Volatile
    private var timingResetRequested = false

    @Volatile
    private var useVsyncLock = true

    @Volatile
    var fastForwardMultiplier: Int = 1

    private var emuThread: Thread? = null

    private val vsyncCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!isRunning) {
                return
            }
            useVsyncLock = isDisplayNear60Hz()
            if (useVsyncLock && vsyncSemaphore.availablePermits() == 0) {
                // Maximo 1 permiso pendiente: acoplamiento exacto 1:1 a VSync sin rafagas de frames
                vsyncSemaphore.release()
            }
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    fun <T> withEngineLock(block: () -> T): T = synchronized(engineLock) { block() }

    fun captureThumbnailBitmap(maxWidth: Int = 240): Bitmap? {
        synchronized(bitmapLock) {
            val src = frontBitmap ?: return null
            if (src.isRecycled || src.width <= 0 || src.height <= 0) return null
            val scale = if (src.width > maxWidth) maxWidth.toFloat() / src.width.toFloat() else 1f
            val dstW = (src.width * scale).toInt().coerceAtLeast(1)
            val dstH = (src.height * scale).toInt().coerceAtLeast(1)
            return Bitmap.createScaledBitmap(src, dstW, dstH, true)
        }
    }

    fun setPad1State(buttonsMask: Int) {
        pendingPadMask.set(buttonsMask)
    }

    fun setVisualFilterMode(mode: VisualFilterMode) {
        if (visualFilterMode != mode) {
            visualFilterMode = mode
            postInvalidate()
        }
    }

    fun getVisualFilterMode(): VisualFilterMode = visualFilterMode

    private fun isDisplayNear60Hz(): Boolean {
        val rate = try {
            display?.refreshRate ?: 60f
        } catch (_: Throwable) {
            60f
        }
        return rate in 57.5f..62.5f
    }

    fun startRendering() {
        if (isRunning) {
            return
        }
        synchronized(bitmapLock) {
            isDetached = false
        }
        vsyncSemaphore.drainPermits()
        vsyncSemaphore.release()
        useVsyncLock = isDisplayNear60Hz()
        isRunning = true
        timingResetRequested = true

        Choreographer.getInstance().removeFrameCallback(vsyncCallback)
        Choreographer.getInstance().postFrameCallback(vsyncCallback)

        val thread = Thread({ runEmulationLoop() }, "SoleilEmuThread")
        emuThread = thread
        thread.start()
    }

    fun stopRendering() {
        isRunning = false
        Choreographer.getInstance().removeFrameCallback(vsyncCallback)
        vsyncSemaphore.release()
        val thread = emuThread
        emuThread = null
        if (thread != null && thread !== Thread.currentThread()) {
            thread.interrupt()
            try {
                thread.join(500)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }

    fun resetTiming() {
        timingResetRequested = true
        if (vsyncSemaphore.availablePermits() == 0) {
            vsyncSemaphore.release()
        }
        postInvalidate()
    }

    private fun runEmulationLoop() {
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY)
        } catch (_: Throwable) {
            // Si el dispositivo restringe prioridad de hilo, continuar con prioridad normal
        }

        val baseFrameNs = 16_666_667L // 60.00 Hz exactos
        var nextDeadlineNs = System.nanoTime()

        while (isRunning) {
            if (timingResetRequested) {
                timingResetRequested = false
                nextDeadlineNs = System.nanoTime()
            }

            if (useVsyncLock) {
                // Esperar la senal VSync del hardware (el hilo UI solo libera el semaforo, 0 carga ahi):
                // mantiene fase exacta 1:1 con pantallas de 60 Hz eliminando cualquier micro-tiron.
                try {
                    vsyncSemaphore.tryAcquire(25L, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    if (!isRunning) {
                        break
                    }
                }
            }

            if (!isRunning) {
                break
            }

            var audioCount = 0
            var frameW = 0
            var aspect = 4f / 3f
            var copiedOk = false

            val steps = fastForwardMultiplier.coerceIn(1, 4)
            synchronized(engineLock) {
                if (!isRunning) {
                    return@synchronized
                }
                engine.setPad1State(pendingPadMask.get())
                for (i in 0 until steps) {
                    engine.stepFrame()
                    val drained = engine.drainAudioPcm(pcmBuffer)
                    if (steps == 1) {
                        audioCount = drained
                    }
                }
                frameW = engine.getFrameWidth()
                val frameH = engine.getFrameHeight()
                aspect = engine.getDisplayAspectRatio()

                if (frameW > 0 && frameH > 0) {
                    val back = ensureBackBitmap(frameW, frameH)
                    copiedOk = engine.copyFramebuffer(back)
                }
            }

            if (!isRunning) {
                break
            }

            if (copiedOk) {
                synchronized(bitmapLock) {
                    if (!isDetached) {
                        val oldFront = frontBitmap
                        frontBitmap = backBitmap
                        backBitmap = oldFront
                        frontAspectRatio = aspect
                    }
                }
                postInvalidate()
            }

            if (audioCount > 0) {
                audioOutput.writeSamples(pcmBuffer, audioCount)
            }

            if (frameW > 0) {
                onAfterFrame(frameW)
            }

            if (!useVsyncLock) {
                // Pantallas de >60 Hz (90/120 Hz): reloj preciso a 60.00 Hz con ajuste muy suave
                // (+/-0.15 ms) acoplado al buffer de audio para evitar saltos visibles.
                val bufferedFrames = audioOutput.getBufferedFrames()
                val adjustNs = when {
                    bufferedFrames < 0L -> 0L
                    bufferedFrames < 1470L -> -150_000L
                    bufferedFrames > 3100L -> 150_000L
                    else -> 0L
                }
                nextDeadlineNs += baseFrameNs + adjustNs

                val nowNs = System.nanoTime()
                var remainingNs = nextDeadlineNs - nowNs
                if (remainingNs < -50_000_000L) {
                    nextDeadlineNs = nowNs
                    remainingNs = 0L
                }

                while (isRunning && !useVsyncLock && remainingNs > 300_000L) {
                    LockSupport.parkNanos(remainingNs - 250_000L)
                    if (Thread.interrupted() && !isRunning) {
                        break
                    }
                    remainingNs = nextDeadlineNs - System.nanoTime()
                }
                while (isRunning && !useVsyncLock && System.nanoTime() < nextDeadlineNs) {
                    Thread.yield()
                }
            } else {
                nextDeadlineNs = System.nanoTime()
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(Color.BLACK)

        if (width <= 0 || height <= 0) {
            return
        }

        synchronized(bitmapLock) {
            val bmp = frontBitmap
            if (bmp == null || bmp.isRecycled) {
                return
            }
            val aspect = frontAspectRatio
            if (width != cachedViewW || height != cachedViewH || aspect != cachedAspect) {
                val viewport = engine.fitViewport(width, height, aspect)
                if (viewport.size == 4 && viewport[2] > 0 && viewport[3] > 0) {
                    destRect.set(
                        viewport[0],
                        viewport[1],
                        viewport[0] + viewport[2],
                        viewport[1] + viewport[3]
                    )
                    cachedViewW = width
                    cachedViewH = height
                    cachedAspect = aspect
                } else {
                    return
                }
            }
            if (!destRect.isEmpty) {
                val filterMode = visualFilterMode
                pixelPaint.isFilterBitmap = (filterMode == VisualFilterMode.CRT || filterMode == VisualFilterMode.SMOOTH)
                pixelPaint.colorFilter = when (filterMode) {
                    VisualFilterMode.SCANLINES -> scanlineColorFilter
                    VisualFilterMode.CRT -> crtColorFilter
                    VisualFilterMode.LCD -> lcdColorFilter
                    VisualFilterMode.NONE, VisualFilterMode.SMOOTH -> null
                }
                canvas.drawBitmap(bmp, null, destRect, pixelPaint)

                if (filterMode != VisualFilterMode.NONE && filterMode != VisualFilterMode.SMOOTH) {
                    ensureFilterOverlays(filterMode, destRect, bmp.width, bmp.height)
                    horizontalOverlayStrip?.let { strip ->
                        if (!strip.isRecycled) {
                            canvas.drawBitmap(strip, null, destRect, overlayPaint)
                        }
                    }
                    verticalOverlayStrip?.let { strip ->
                        if (!strip.isRecycled) {
                            canvas.drawBitmap(strip, null, destRect, overlayPaint)
                        }
                    }
                    if (filterMode == VisualFilterMode.CRT && vignettePaint.shader != null) {
                        canvas.drawRect(destRect, vignettePaint)
                    }
                }
            }
        }
    }

    override fun onDetachedFromWindow() {
        stopRendering()
        synchronized(bitmapLock) {
            isDetached = true
            frontBitmap?.recycle()
            frontBitmap = null
            backBitmap?.recycle()
            backBitmap = null
        }
        releaseFilterOverlays()
        super.onDetachedFromWindow()
    }

    private fun releaseFilterOverlays() {
        horizontalOverlayStrip?.recycle()
        horizontalOverlayStrip = null
        verticalOverlayStrip?.recycle()
        verticalOverlayStrip = null
        vignettePaint.shader = null
        cachedFilterDestW = -1
        cachedFilterDestH = -1
        cachedFilterSrcW = -1
        cachedFilterSrcH = -1
        cachedFilterLeft = Int.MIN_VALUE
        cachedFilterTop = Int.MIN_VALUE
    }

    private fun ensureFilterOverlays(mode: VisualFilterMode, rect: Rect, srcW: Int, srcH: Int) {
        val dstW = rect.width()
        val dstH = rect.height()
        if (dstW <= 0 || dstH <= 0 || srcW <= 0 || srcH <= 0) {
            return
        }
        if (cachedFilterMode == mode &&
            cachedFilterDestW == dstW &&
            cachedFilterDestH == dstH &&
            cachedFilterSrcW == srcW &&
            cachedFilterSrcH == srcH &&
            cachedFilterLeft == rect.left &&
            cachedFilterTop == rect.top
        ) {
            return
        }

        releaseFilterOverlays()
        cachedFilterMode = mode
        cachedFilterDestW = dstW
        cachedFilterDestH = dstH
        cachedFilterSrcW = srcW
        cachedFilterSrcH = srcH
        cachedFilterLeft = rect.left
        cachedFilterTop = rect.top

        // 1) Tira horizontal (1 x dstH) alineada en coma flotante a cada linea nativa del juego: cero moire
        val hPixels = IntArray(dstH)
        for (y in 0 until dstH) {
            val gameY = (y + 0.5f) * srcH.toFloat() / dstH.toFloat()
            val frac = gameY - floor(gameY)
            val dist = abs(frac - 0.5f) * 2f
            val alpha = when (mode) {
                VisualFilterMode.SCANLINES -> (dist * dist * 72f).toInt().coerceIn(0, 255)
                VisualFilterMode.CRT -> (dist * dist * 108f).toInt().coerceIn(0, 255)
                VisualFilterMode.LCD -> if (dist > 0.72f) {
                    (((dist - 0.72f) / 0.28f) * 70f).toInt().coerceIn(0, 255)
                } else {
                    0
                }
                else -> 0
            }
            hPixels[y] = if (alpha > 0) Color.argb(alpha, 0, 0, 0) else 0
        }
        horizontalOverlayStrip = Bitmap.createBitmap(1, dstH, Bitmap.Config.ARGB_8888).apply {
            setPixels(hPixels, 0, 1, 0, 0, 1, dstH)
        }

        // 2) Tira vertical (dstW x 1): rejilla de pixeles en LCD o mascara aperture grille sutil en CRT
        if (mode == VisualFilterMode.LCD || mode == VisualFilterMode.CRT) {
            val vPixels = IntArray(dstW)
            for (x in 0 until dstW) {
                val alpha = if (mode == VisualFilterMode.LCD) {
                    val gameX = (x + 0.5f) * srcW.toFloat() / dstW.toFloat()
                    val frac = gameX - floor(gameX)
                    val dist = abs(frac - 0.5f) * 2f
                    if (dist > 0.72f) {
                        (((dist - 0.72f) / 0.28f) * 64f).toInt().coerceIn(0, 255)
                    } else {
                        0
                    }
                } else {
                    if (x % 3 == 2) 30 else 0
                }
                vPixels[x] = if (alpha > 0) Color.argb(alpha, 0, 0, 0) else 0
            }
            verticalOverlayStrip = Bitmap.createBitmap(dstW, 1, Bitmap.Config.ARGB_8888).apply {
                setPixels(vPixels, 0, dstW, 0, 0, dstW, 1)
            }
        }

        // 3) Viñeta sutil de tubo CRT que preserva negros puros AMOLED
        if (mode == VisualFilterMode.CRT) {
            val cx = rect.exactCenterX()
            val cy = rect.exactCenterY()
            val radius = hypot(dstW * 0.5f, dstH * 0.5f) * 1.04f
            vignettePaint.shader = RadialGradient(
                cx,
                cy,
                radius.coerceAtLeast(1f),
                intArrayOf(
                    Color.argb(0, 0, 0, 0),
                    Color.argb(0, 0, 0, 0),
                    Color.argb(56, 0, 0, 0),
                    Color.argb(122, 0, 0, 0)
                ),
                floatArrayOf(0f, 0.74f, 0.92f, 1f),
                Shader.TileMode.CLAMP
            )
        }
    }

    private fun ensureBackBitmap(frameW: Int, frameH: Int): Bitmap {
        val current = backBitmap
        if (current != null && !current.isRecycled && current.width == frameW && current.height == frameH) {
            return current
        }
        current?.recycle()
        val created = Bitmap.createBitmap(frameW, frameH, Bitmap.Config.ARGB_8888)
        backBitmap = created
        return created
    }
}
