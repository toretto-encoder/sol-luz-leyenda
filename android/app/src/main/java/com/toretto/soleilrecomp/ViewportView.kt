package com.toretto.soleilrecomp

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.os.Build
import android.os.Process
import android.view.Surface
import android.view.SurfaceHolder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.EnumMap
import java.util.concurrent.atomic.AtomicInteger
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
    CRT_CURVED_PLUS(
        id = "crt_curved_plus",
        shortLabel = "CRT CURVO+",
        title = "CRT CURVO+"
    );

    companion object {
        fun fromId(id: String?): VisualFilterMode =
            values().firstOrNull { it.id == id } ?: NONE
    }
}

/**
 * Vista OpenGL ES 2.0 con emulación acoplada 1:1 al VSync único de SurfaceFlinger (GLThread).
 * Elimina el desfase de doble VSync (Choreographer vs eglSwapBuffers) en Android 14 / Retroid Pocket Classic,
 * logrando 60 fps completamente fluidos y sedosos en todas las consolas.
 */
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
    private val pendingPadMask = AtomicInteger(0)

    private val pcmBuffer = ShortArray(4096)
    private var frameBitmap: Bitmap? = null
    private var frameAspectRatio: Float = 4f / 3f
    private var hasFrameReady = false
    private var isDetached = false
    private var glThreadPrioritySet = false

    @Volatile
    private var isRunning = false

    @Volatile
    private var timingResetRequested = true

    @Volatile
    private var cachedNear60Hz = true

    private var nextEmuDeadlineNs: Long = 0L

    init {
        setEGLContextClientVersion(2)
        preserveEGLContextOnPause = true
        setRenderer(this)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    fun <T> withEngineLock(block: () -> T): T = synchronized(engineLock) { block() }

    fun captureThumbnailBitmap(maxWidth: Int = 240): Bitmap? {
        synchronized(bitmapLock) {
            val src = frameBitmap ?: return null
            if (src.isRecycled || src.width <= 0 || src.height <= 0) return null
            val scale = if (src.width > maxWidth) maxWidth.toFloat() / src.width.toFloat() else 1f
            val dstW = (src.width * scale).toInt().coerceAtLeast(1)
            val dstH = (src.height * scale).toInt().coerceAtLeast(1)
            // Devolver siempre una copia independiente para no competir con GLThread
            return if (dstW == src.width && dstH == src.height) {
                src.copy(Bitmap.Config.ARGB_8888, false)
            } else {
                Bitmap.createScaledBitmap(src, dstW, dstH, true)
            }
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

    private fun refreshDisplayRateCache() {
        val rate = try {
            display?.refreshRate ?: 60f
        } catch (_: Throwable) {
            60f
        }
        cachedNear60Hz = rate in 57.5f..62.5f
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        refreshDisplayRateCache()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {
        super.surfaceChanged(holder, format, w, h)
        refreshDisplayRateCache()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                holder.surface?.setFrameRate(60f, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE)
            } catch (_: Throwable) {
            }
        }
    }

    fun startRendering() {
        synchronized(bitmapLock) {
            isDetached = false
        }
        refreshDisplayRateCache()
        timingResetRequested = true
        isRunning = true
        renderMode = RENDERMODE_CONTINUOUSLY
        requestRender()
    }

    fun stopRendering() {
        isRunning = false
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    fun resetTiming() {
        timingResetRequested = true
        requestRender()
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        glThreadPrioritySet = false
        programs.clear()
        val texIds = IntArray(1)
        GLES20.glGenTextures(1, texIds, 0)
        textureId = texIds[0]
        uploadedTexW = -1
        uploadedTexH = -1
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
        if (!glThreadPrioritySet) {
            glThreadPrioritySet = true
            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY)
            } catch (_: Throwable) {
                // Ignorar si el sistema restringe prioridad
            }
        }

        if (surfaceW <= 0 || surfaceH <= 0 || textureId == 0) {
            return
        }

        var uploadedNewFrame = false
        if (isRunning) {
            val shouldStep = if (cachedNear60Hz) {
                // En pantallas de 60 Hz, eglSwapBuffers() ya esta sincronizado 1:1 con hardware VSync:
                // exactamente 1 frame de emulacion por cada VSync, cero tirones.
                timingResetRequested = false
                true
            } else {
                // En pantallas >60 Hz (90/120 Hz): avanzar el emulador a 60.00 Hz exactos
                val nowNs = System.nanoTime()
                if (timingResetRequested || nextEmuDeadlineNs == 0L || (nowNs - nextEmuDeadlineNs) > 50_000_000L) {
                    timingResetRequested = false
                    nextEmuDeadlineNs = nowNs
                }
                if (nowNs >= nextEmuDeadlineNs) {
                    nextEmuDeadlineNs += BASE_FRAME_NS
                    true
                } else {
                    false
                }
            }

            if (shouldStep) {
                var audioCount = 0
                var frameW = 0
                var copiedOk = false

                synchronized(engineLock) {
                    if (isRunning) {
                        engine.setPad1State(pendingPadMask.get())
                        engine.stepFrame()
                        audioCount = engine.drainAudioPcm(pcmBuffer)
                        frameW = engine.getFrameWidth()
                        val frameH = engine.getFrameHeight()
                        val aspect = engine.getDisplayAspectRatio()

                        if (frameW > 0 && frameH > 0) {
                            synchronized(bitmapLock) {
                                if (!isDetached) {
                                    val bmp = ensureFrameBitmapLocked(frameW, frameH)
                                    copiedOk = engine.copyFramebuffer(bmp)
                                    if (copiedOk) {
                                        frameAspectRatio = aspect
                                        hasFrameReady = true
                                    }
                                }
                            }
                        }
                    }
                }

                if (audioCount > 0 && isRunning) {
                    audioOutput.writeSamples(pcmBuffer, audioCount)
                }
                if (frameW > 0 && isRunning) {
                    onAfterFrame(frameW)
                }
                uploadedNewFrame = copiedOk
            }
        }

        GLES20.glViewport(0, 0, surfaceW, surfaceH)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        val texW: Int
        val texH: Int
        val aspect: Float
        synchronized(bitmapLock) {
            val bmp = frameBitmap
            if (!hasFrameReady || bmp == null || bmp.isRecycled || bmp.width <= 0 || bmp.height <= 0) {
                return
            }
            texW = bmp.width
            texH = bmp.height
            aspect = frameAspectRatio

            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)

            if (texW != uploadedTexW || texH != uploadedTexH) {
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
                uploadedTexW = texW
                uploadedTexH = texH
            } else if (uploadedNewFrame) {
                GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, bmp)
            }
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
        // NONE y SMOOTH usan exactamente el mismo shader FRAG_PASSTHROUGH
        val cacheKey = if (mode == VisualFilterMode.SMOOTH) VisualFilterMode.NONE else mode
        programs[cacheKey]?.let { return it }
        var progId = RetroShaders.buildProgram(
            RetroShaders.VERTEX_SHADER,
            RetroShaders.fragmentSourceFor(cacheKey)
        )
        if (progId == 0 && cacheKey != VisualFilterMode.NONE) {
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
        programs[cacheKey] = compiled
        return compiled
    }

    override fun onDetachedFromWindow() {
        stopRendering()
        synchronized(bitmapLock) {
            isDetached = true
            hasFrameReady = false
            frameBitmap?.recycle()
            frameBitmap = null
        }
        textureId = 0
        uploadedTexW = -1
        uploadedTexH = -1
        lastAppliedGlFilter = -1
        super.onDetachedFromWindow()
    }

    private fun ensureFrameBitmapLocked(frameW: Int, frameH: Int): Bitmap {
        val current = frameBitmap
        if (current != null && !current.isRecycled && current.width == frameW && current.height == frameH) {
            return current
        }
        current?.recycle()
        val created = Bitmap.createBitmap(frameW, frameH, Bitmap.Config.ARGB_8888)
        frameBitmap = created
        return created
    }

    companion object {
        private const val BASE_FRAME_NS = 16_666_667L // 60.00 Hz exactos

        // Intercalado: x, y, u, v (GL_TRIANGLE_STRIP)
        private val QUAD_VERTS = floatArrayOf(
            -1f, -1f, 0f, 1f,
             1f, -1f, 1f, 1f,
            -1f,  1f, 0f, 0f,
             1f,  1f, 1f, 0f
        )
    }
}
