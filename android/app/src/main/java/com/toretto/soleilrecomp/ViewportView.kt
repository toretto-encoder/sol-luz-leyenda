package com.toretto.soleilrecomp

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.os.Process
import android.view.Choreographer
import android.view.View
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.LockSupport
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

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
    SMOOTH(
        id = "smooth",
        shortLabel = "Suave",
        title = "Suavizado bilineal",
        description = "Escalado suave sin líneas de barrido"
    ),
    SCANLINES(
        id = "scanlines",
        shortLabel = "Scanlines",
        title = "Scanlines clásicas",
        description = "Líneas horizontales marcadas y uniformes sin moiré"
    ),
    LCD(
        id = "lcd",
        shortLabel = "LCD",
        title = "Matriz LCD retro",
        description = "Rejilla de píxeles bien definida sin moiré"
    ),
    CRT(
        id = "crt",
        shortLabel = "CRT",
        title = "CRT Plano (PVM / Trinitron)",
        description = "Scanlines marcadas + fósforo RGB + viñeta"
    ),
    CRT_CURVED(
        id = "crt_curved",
        shortLabel = "CRT Curvo",
        title = "CRT Curvo (TV de tubo)",
        description = "Tubo curvo con esquinas redondeadas, scanlines y bisel"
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
    private val bezelFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.BLACK
    }
    private val bezelRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
        color = Color.argb(105, 165, 180, 205)
    }

    private val scanlineColorFilter = ColorMatrixColorFilter(
        ColorMatrix(
            floatArrayOf(
                1.18f, 0f, 0f, 0f, 0f,
                0f, 1.18f, 0f, 0f, 0f,
                0f, 0f, 1.18f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
            )
        )
    )
    private val crtColorFilter = ColorMatrixColorFilter(
        ColorMatrix(
            floatArrayOf(
                1.30f, 0f, 0f, 0f, 0f,
                0f, 1.26f, 0f, 0f, 0f,
                0f, 0f, 1.22f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
            )
        )
    )
    private val lcdColorFilter = ColorMatrixColorFilter(
        ColorMatrix(
            floatArrayOf(
                1.15f, 0f, 0f, 0f, 0f,
                0f, 1.18f, 0f, 0f, 0f,
                0f, 0f, 1.11f, 0f, 0f,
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
    private var crtMeshVerts: FloatArray? = null
    private val crtTubePath = Path()
    private val crtBezelMaskPath = Path()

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
                val isCrt = (filterMode == VisualFilterMode.CRT || filterMode == VisualFilterMode.CRT_CURVED)
                pixelPaint.isFilterBitmap = (isCrt || filterMode == VisualFilterMode.SMOOTH)
                pixelPaint.colorFilter = when (filterMode) {
                    VisualFilterMode.SCANLINES -> scanlineColorFilter
                    VisualFilterMode.CRT, VisualFilterMode.CRT_CURVED -> crtColorFilter
                    VisualFilterMode.LCD -> lcdColorFilter
                    VisualFilterMode.NONE, VisualFilterMode.SMOOTH -> null
                }

                if (filterMode == VisualFilterMode.CRT_CURVED) {
                    ensureFilterOverlays(filterMode, destRect, bmp.width, bmp.height)
                    val verts = crtMeshVerts
                    if (verts != null) {
                        canvas.drawBitmapMesh(bmp, CRT_MESH_COLS, CRT_MESH_ROWS, verts, 0, null, 0, pixelPaint)
                        horizontalOverlayStrip?.let { strip ->
                            if (!strip.isRecycled) {
                                canvas.drawBitmapMesh(strip, CRT_MESH_COLS, CRT_MESH_ROWS, verts, 0, null, 0, overlayPaint)
                            }
                        }
                        verticalOverlayStrip?.let { strip ->
                            if (!strip.isRecycled) {
                                canvas.drawBitmapMesh(strip, CRT_MESH_COLS, CRT_MESH_ROWS, verts, 0, null, 0, overlayPaint)
                            }
                        }
                    } else {
                        canvas.drawBitmap(bmp, null, destRect, pixelPaint)
                    }
                    if (vignettePaint.shader != null) {
                        canvas.drawRect(destRect, vignettePaint)
                    }
                    // Marco exterior de tele de tubo con esquinas curvas y fino bisel de cristal
                    canvas.drawPath(crtBezelMaskPath, bezelFillPaint)
                    canvas.drawPath(crtTubePath, bezelRimPaint)
                } else {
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
        crtMeshVerts = null
        crtTubePath.reset()
        crtBezelMaskPath.reset()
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

        val isCrt = (mode == VisualFilterMode.CRT || mode == VisualFilterMode.CRT_CURVED)

        // 1) Tira horizontal (1 x dstH) con periodo ENTERO exacto: cero moire garantizado en cualquier resolucion
        val hPixels = IntArray(dstH)
        if (mode == VisualFilterMode.LCD) {
            // Celdas LCD cuadradas enteras y bien legibles (4..8 px) sin moire
            val cell = (dstH.toFloat() / 180f).roundToInt().coerceIn(4, 8)
            for (y in 0 until dstH) {
                val pos = y % cell
                val alpha = when (pos) {
                    cell - 1 -> 148
                    0 -> 34
                    else -> 0
                }
                hPixels[y] = if (alpha > 0) Color.argb(alpha, 0, 0, 0) else 0
            }
        } else {
            val period = (dstH.toFloat() / srcH.toFloat()).roundToInt().coerceIn(3, 6)
            val pattern = if (isCrt) {
                when (period) {
                    3 -> intArrayOf(0, 48, 188)
                    4 -> intArrayOf(0, 16, 110, 194)
                    5 -> intArrayOf(0, 0, 52, 160, 200)
                    else -> intArrayOf(0, 0, 34, 132, 200, 172)
                }
            } else {
                // Scanlines clasicas bien visibles pero limpias
                when (period) {
                    3 -> intArrayOf(0, 32, 155)
                    4 -> intArrayOf(0, 0, 76, 166)
                    5 -> intArrayOf(0, 0, 28, 132, 174)
                    else -> intArrayOf(0, 0, 18, 96, 174, 146)
                }
            }
            for (y in 0 until dstH) {
                val alpha = pattern[y % pattern.size]
                hPixels[y] = if (alpha > 0) Color.argb(alpha, 0, 0, 0) else 0
            }
        }
        horizontalOverlayStrip = Bitmap.createBitmap(1, dstH, Bitmap.Config.ARGB_8888).apply {
            setPixels(hPixels, 0, 1, 0, 0, 1, dstH)
        }

        // 2) Tira vertical (dstW x 1): cuadricula LCD entera o rejilla fosforo CRT (Aperture Grille)
        if (mode == VisualFilterMode.LCD || isCrt) {
            val vPixels = IntArray(dstW)
            if (mode == VisualFilterMode.LCD) {
                val cell = (dstH.toFloat() / 180f).roundToInt().coerceIn(4, 8)
                for (x in 0 until dstW) {
                    val pos = x % cell
                    val alpha = when (pos) {
                        cell - 1 -> 136
                        0 -> 28
                        else -> 0
                    }
                    vPixels[x] = if (alpha > 0) Color.argb(alpha, 0, 0, 0) else 0
                }
            } else {
                for (x in 0 until dstW) {
                    val alpha = when (x % 3) {
                        2 -> 74
                        1 -> 24
                        else -> 0
                    }
                    vPixels[x] = if (alpha > 0) Color.argb(alpha, 0, 0, 0) else 0
                }
            }
            verticalOverlayStrip = Bitmap.createBitmap(dstW, 1, Bitmap.Config.ARGB_8888).apply {
                setPixels(vPixels, 0, dstW, 0, 0, dstW, 1)
            }
        }

        // 3) Viñeta CRT (preservando negros puros AMOLED)
        if (isCrt) {
            val cx = rect.exactCenterX()
            val cy = rect.exactCenterY()
            val radius = hypot(dstW * 0.5f, dstH * 0.5f) * 1.02f
            val edgeAlpha = if (mode == VisualFilterMode.CRT_CURVED) 178 else 136
            val midAlpha = if (mode == VisualFilterMode.CRT_CURVED) 82 else 58
            vignettePaint.shader = RadialGradient(
                cx,
                cy,
                radius.coerceAtLeast(1f),
                intArrayOf(
                    Color.argb(0, 0, 0, 0),
                    Color.argb(0, 0, 0, 0),
                    Color.argb(midAlpha, 0, 0, 0),
                    Color.argb(edgeAlpha, 0, 0, 0)
                ),
                floatArrayOf(0f, 0.68f, 0.89f, 1f),
                Shader.TileMode.CLAMP
            )
        }

        // 4) Geometria curva real de televisor de tubo (malla 20x16 + mascara de esquinas curvas)
        if (mode == VisualFilterMode.CRT_CURVED) {
            val verts = FloatArray((CRT_MESH_COLS + 1) * (CRT_MESH_ROWS + 1) * 2)
            val cx = rect.exactCenterX()
            val cy = rect.exactCenterY()
            val halfW = dstW * 0.492f
            val halfH = dstH * 0.492f
            val barrelK = 0.055f

            var idx = 0
            for (row in 0..CRT_MESH_ROWS) {
                val ny = (row.toFloat() / CRT_MESH_ROWS.toFloat()) * 2f - 1f
                for (col in 0..CRT_MESH_COLS) {
                    val nx = (col.toFloat() / CRT_MESH_COLS.toFloat()) * 2f - 1f
                    val sx = nx * (1f - barrelK * ny * ny)
                    val sy = ny * (1f - barrelK * nx * nx)
                    verts[idx++] = cx + sx * halfW
                    verts[idx++] = cy + sy * halfH
                }
            }
            crtMeshVerts = verts

            // Contorno de tubo curvo con esquinas redondeadas limpias
            val insetX = dstW * 0.018f
            val insetY = dstH * 0.018f
            val tubeRect = RectF(
                rect.left + insetX,
                rect.top + insetY,
                rect.right - insetX,
                rect.bottom - insetY
            )
            val cornerR = min(dstW, dstH) * 0.088f
            crtTubePath.reset()
            crtTubePath.addRoundRect(tubeRect, cornerR, cornerR, Path.Direction.CW)

            crtBezelMaskPath.reset()
            crtBezelMaskPath.fillType = Path.FillType.EVEN_ODD
            crtBezelMaskPath.addRect(
                rect.left.toFloat() - 2f,
                rect.top.toFloat() - 2f,
                rect.right.toFloat() + 2f,
                rect.bottom.toFloat() + 2f,
                Path.Direction.CW
            )
            crtBezelMaskPath.addRoundRect(tubeRect, cornerR, cornerR, Path.Direction.CW)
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

    companion object {
        private const val CRT_MESH_COLS = 20
        private const val CRT_MESH_ROWS = 16
    }
}
