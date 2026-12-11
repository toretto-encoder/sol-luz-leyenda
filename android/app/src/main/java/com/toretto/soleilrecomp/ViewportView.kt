package com.toretto.soleilrecomp

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.os.Process
import android.view.Choreographer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.EnumMap
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.LockSupport
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

enum class VisualFilterMode(
    val id: String,
    val shortLabel: String,
    val title: String
) {
    NONE(
        id = "none",
        shortLabel = "NÍTIDO",
        title = "NÍTIDO"
    ),
    SMOOTH(
        id = "smooth",
        shortLabel = "SUAVIZADO",
        title = "SUAVIZADO"
    ),
    SCANLINES(
        id = "scanlines",
        shortLabel = "SCANLINES",
        title = "SCANLINES"
    ),
    LCD(
        id = "lcd",
        shortLabel = "LCD GRID",
        title = "LCD GRID"
    ),
    CRT(
        id = "crt",
        shortLabel = "CRT",
        title = "CRT"
    ),
    CRT_CURVED(
        id = "crt_curved",
        shortLabel = "CRT CURVO",
        title = "CRT CURVO"
    ),
    CRT_CURVED_BEZEL(
        id = "crt_curved_bezel",
        shortLabel = "CRT MARCO",
        title = "CRT CURVO CON MARCO"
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
) : GLSurfaceView(context), GLSurfaceView.Renderer {

    private class CompiledProgram(
        val programId: Int,
        val aPosLoc: Int,
        val aTexLoc: Int,
        val uTextureLoc: Int,
        val uTexSizeLoc: Int,
        val uOutSizeLoc: Int
    )

    private val quadBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(QUAD_VERTS.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(QUAD_VERTS)
            position(0)
        }

    private val programs = EnumMap<VisualFilterMode, CompiledProgram>(VisualFilterMode::class.java)
    private var textureId = 0
    private var uploadedTexW = -1
    private var uploadedTexH = -1
    private var lastAppliedGlFilter = -1
    private var surfaceW = 0
    private var surfaceH = 0
    private var cachedSurfaceW = -1
    private var cachedSurfaceH = -1
    private var cachedAspect = -1f
    private var destX = 0
    private var destY = 0
    private var destW = 0
    private var destH = 0

    @Volatile
    private var visualFilterMode: VisualFilterMode = VisualFilterMode.NONE

    private val engineLock = Any()
    private val bitmapLock = Any()
    private val vsyncSemaphore = Semaphore(0)
    private val pendingPadMask = AtomicInteger(0)

    private val pcmBuffer = ShortArray(4096)
    private var readyBitmap: Bitmap? = null
    private var writeBitmap: Bitmap? = null
    private var renderBitmap: Bitmap? = null
    private var readyAspectRatio: Float = 4f / 3f
    private var renderAspectRatio: Float = 4f / 3f
    private var readyFrameSeq: Long = 0L
    private var renderFrameSeq: Long = -1L
    private var uploadedFrameSeq: Long = -1L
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
                vsyncSemaphore.release()
            }
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    init {
        setEGLContextClientVersion(2)
        preserveEGLContextOnPause = true
        setRenderer(this)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    fun <T> withEngineLock(block: () -> T): T = synchronized(engineLock) { block() }

    fun captureThumbnailBitmap(maxWidth: Int = 240): Bitmap? {
        synchronized(bitmapLock) {
            val src = readyBitmap ?: renderBitmap ?: return null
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
            requestRender()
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
        requestRender()
    }

    private fun runEmulationLoop() {
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY)
        } catch (_: Throwable) {
            // Continuar con prioridad normal si el dispositivo restringe prioridad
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
                    val back = ensureWriteBitmap(frameW, frameH)
                    copiedOk = engine.copyFramebuffer(back)
                }
            }

            if (!isRunning) {
                break
            }

            if (copiedOk) {
                synchronized(bitmapLock) {
                    if (!isDetached) {
                        val oldReady = readyBitmap
                        readyBitmap = writeBitmap
                        writeBitmap = oldReady
                        readyAspectRatio = aspect
                        readyFrameSeq++
                    }
                }
                requestRender()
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

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        programs.clear()
        val texIds = IntArray(1)
        GLES20.glGenTextures(1, texIds, 0)
        textureId = texIds[0]
        uploadedTexW = -1
        uploadedTexH = -1
        uploadedFrameSeq = -1L
        lastAppliedGlFilter = -1

        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        surfaceW = width
        surfaceH = height
        cachedSurfaceW = -1
        cachedSurfaceH = -1
    }

    override fun onDrawFrame(gl: GL10?) {
        if (surfaceW <= 0 || surfaceH <= 0 || textureId == 0) {
            return
        }

        GLES20.glViewport(0, 0, surfaceW, surfaceH)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        // Intercambio triple-buffer en <1 microsegundo: GLThread NUNCA bloquea a SoleilEmuThread
        val bmp: Bitmap?
        val aspect: Float
        val seq: Long
        synchronized(bitmapLock) {
            if (isDetached) {
                return
            }
            if (readyBitmap != null && readyFrameSeq != renderFrameSeq) {
                val oldRender = renderBitmap
                renderBitmap = readyBitmap
                readyBitmap = oldRender
                renderAspectRatio = readyAspectRatio
                renderFrameSeq = readyFrameSeq
            }
            bmp = renderBitmap
            aspect = renderAspectRatio
            seq = renderFrameSeq
        }

        if (bmp == null || bmp.isRecycled || bmp.width <= 0 || bmp.height <= 0) {
            return
        }
        val texW = bmp.width
        val texH = bmp.height

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)

        if (texW != uploadedTexW || texH != uploadedTexH) {
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
            uploadedTexW = texW
            uploadedTexH = texH
            uploadedFrameSeq = seq
        } else if (uploadedFrameSeq != seq) {
            GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, bmp)
            uploadedFrameSeq = seq
        }

        if (surfaceW != cachedSurfaceW || surfaceH != cachedSurfaceH || aspect != cachedAspect) {
            val viewport = engine.fitViewport(surfaceW, surfaceH, aspect)
            if (viewport.size == 4 && viewport[2] > 0 && viewport[3] > 0) {
                destX = viewport[0]
                destY = viewport[1]
                destW = viewport[2]
                destH = viewport[3]
                cachedSurfaceW = surfaceW
                cachedSurfaceH = surfaceH
                cachedAspect = aspect
            } else {
                return
            }
        }

        if (destW <= 0 || destH <= 0) {
            return
        }

        val mode = visualFilterMode
        val desiredGlFilter = if (mode == VisualFilterMode.NONE) GLES20.GL_NEAREST else GLES20.GL_LINEAR
        if (desiredGlFilter != lastAppliedGlFilter) {
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, desiredGlFilter)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, desiredGlFilter)
            lastAppliedGlFilter = desiredGlFilter
        }

        val prog = getOrCompileProgram(mode) ?: return
        val glY = (surfaceH - destY - destH).coerceAtLeast(0)
        GLES20.glViewport(destX, glY, destW, destH)
        GLES20.glUseProgram(prog.programId)

        if (prog.uTextureLoc >= 0) {
            GLES20.glUniform1i(prog.uTextureLoc, 0)
        }
        if (prog.uTexSizeLoc >= 0) {
            GLES20.glUniform2f(prog.uTexSizeLoc, texW.toFloat(), texH.toFloat())
        }
        if (prog.uOutSizeLoc >= 0) {
            GLES20.glUniform2f(prog.uOutSizeLoc, destW.toFloat(), destH.toFloat())
        }

        quadBuffer.position(0)
        GLES20.glEnableVertexAttribArray(prog.aPosLoc)
        GLES20.glVertexAttribPointer(prog.aPosLoc, 2, GLES20.GL_FLOAT, false, 16, quadBuffer)

        quadBuffer.position(2)
        GLES20.glEnableVertexAttribArray(prog.aTexLoc)
        GLES20.glVertexAttribPointer(prog.aTexLoc, 2, GLES20.GL_FLOAT, false, 16, quadBuffer)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(prog.aPosLoc)
        GLES20.glDisableVertexAttribArray(prog.aTexLoc)
    }

    private fun getOrCompileProgram(mode: VisualFilterMode): CompiledProgram? {
        programs[mode]?.let { return it }
        var progId = RetroShaders.buildProgram(
            RetroShaders.VERTEX_SHADER,
            RetroShaders.fragmentSourceFor(mode)
        )
        if (progId == 0 && mode != VisualFilterMode.NONE) {
            progId = RetroShaders.buildProgram(
                RetroShaders.VERTEX_SHADER,
                RetroShaders.FRAG_PASSTHROUGH
            )
        }
        if (progId == 0) {
            return null
        }
        val compiled = CompiledProgram(
            programId = progId,
            aPosLoc = GLES20.glGetAttribLocation(progId, "aPos"),
            aTexLoc = GLES20.glGetAttribLocation(progId, "aTexCoord"),
            uTextureLoc = GLES20.glGetUniformLocation(progId, "uTexture"),
            uTexSizeLoc = GLES20.glGetUniformLocation(progId, "uTexSize"),
            uOutSizeLoc = GLES20.glGetUniformLocation(progId, "uOutSize")
        )
        programs[mode] = compiled
        return compiled
    }

    override fun onDetachedFromWindow() {
        stopRendering()
        synchronized(bitmapLock) {
            isDetached = true
            readyBitmap?.recycle()
            readyBitmap = null
            writeBitmap?.recycle()
            writeBitmap = null
            renderBitmap?.recycle()
            renderBitmap = null
        }
        super.onDetachedFromWindow()
    }

    private fun ensureWriteBitmap(frameW: Int, frameH: Int): Bitmap {
        val current = writeBitmap
        if (current != null && !current.isRecycled && current.width == frameW && current.height == frameH) {
            return current
        }
        current?.recycle()
        val created = Bitmap.createBitmap(frameW, frameH, Bitmap.Config.ARGB_8888)
        writeBitmap = created
        return created
    }

    companion object {
        // Intercalado: x, y, u, v (GL_TRIANGLE_STRIP)
        private val QUAD_VERTS = floatArrayOf(
            -1f, -1f, 0f, 1f,
             1f, -1f, 1f, 1f,
            -1f,  1f, 0f, 0f,
             1f,  1f, 1f, 0f
        )
    }
}
