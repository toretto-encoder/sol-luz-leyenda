package com.toretto.soleilrecomp

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import kotlin.math.min

/**
 * Controles táctiles inspirados en el mando oficial de 3 / 6 botones de Sega Mega Drive:
 * - Cruceta circular de 8 direcciones con aro cóncavo brillante y flechitas grabadas en las 4 diagonales.
 * - Botones A, B, C en arco inferior (negro brillante con relieve 3D y letras inclinadas estilo Sega).
 * - Botones X, Y, Z en arco superior (gris plata clásico Mega Drive, más pequeños y letras inclinadas).
 * - Botón START azul-lavanda Sega con etiqueta superior.
 * - Botón MENÚ discreto en la esquina superior derecha para abrir el Menú Grimorio.
 */
class TouchControlsView(
    context: Context,
    private val onTouchMaskChanged: (Int) -> Unit,
    private val onMenuRequested: () -> Unit,
    private val onButtonHapticTap: () -> Unit = {}
) : View(context) {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }
    private val smallLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        color = Color.argb(200, 215, 222, 235)
    }
    private val trianglePath = Path()

    private var sixButtonMode = false

    private var dpadCx = 0f
    private var dpadCy = 0f
    private var dpadRadius = 0f

    private var btnAx = 0f
    private var btnAy = 0f
    private var btnBx = 0f
    private var btnBy = 0f
    private var btnCx = 0f
    private var btnCy = 0f
    private var btnRadius = 0f

    private var btnXx = 0f
    private var btnXy = 0f
    private var btnYx = 0f
    private var btnYy = 0f
    private var btnZx = 0f
    private var btnZy = 0f
    private var topBtnRadius = 0f

    private val startRect = RectF()
    private val menuRect = RectF()
    private val menuHitRect = RectF()
    private var menuPressed = false
    private var currentMask = 0

    // Shaders cacheados por layout para cero asignaciones en onDraw()
    private var dpadOuterShader: RadialGradient? = null
    private var dpadDiscShader: RadialGradient? = null
    private var btnAShaderNormal: RadialGradient? = null
    private var btnAShaderPressed: RadialGradient? = null
    private var btnBShaderNormal: RadialGradient? = null
    private var btnBShaderPressed: RadialGradient? = null
    private var btnCShaderNormal: RadialGradient? = null
    private var btnCShaderPressed: RadialGradient? = null
    private var btnXShaderNormal: RadialGradient? = null
    private var btnXShaderPressed: RadialGradient? = null
    private var btnYShaderNormal: RadialGradient? = null
    private var btnYShaderPressed: RadialGradient? = null
    private var btnZShaderNormal: RadialGradient? = null
    private var btnZShaderPressed: RadialGradient? = null
    private var startShaderNormal: LinearGradient? = null
    private var startShaderPressed: LinearGradient? = null

    fun setSixButtonMode(enabled: Boolean) {
        if (sixButtonMode == enabled) {
            return
        }
        sixButtonMode = enabled
        currentMask = 0
        if (width > 0 && height > 0) {
            recomputeLayout(width, height)
        }
        invalidate()
    }

    fun clearTouchState() {
        if (currentMask != 0 || menuPressed) {
            currentMask = 0
            menuPressed = false
            invalidate()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        recomputeLayout(w, h)
    }

    private fun recomputeLayout(w: Int, h: Int) {
        val unit = min(w, h).toFloat()

        // Botón MENÚ discreto en la esquina superior derecha (con área táctil amplia)
        val menuW = (unit * 0.155f).coerceIn(92f, 134f)
        val menuH = (unit * 0.068f).coerceIn(40f, 54f)
        val marginTop = (unit * 0.024f).coerceIn(10f, 22f)
        val marginRight = (unit * 0.028f).coerceIn(12f, 26f)
        menuRect.set(
            w - marginRight - menuW,
            marginTop,
            w - marginRight,
            marginTop + menuH
        )
        val padHit = (unit * 0.036f).coerceIn(22f, 38f)
        menuHitRect.set(
            menuRect.left - padHit,
            0f,
            w.toFloat(),
            menuRect.bottom + padHit
        )

        if (sixButtonMode) {
            dpadRadius = (unit * 0.21f).coerceIn(84f, 170f)
            dpadCx = dpadRadius + unit * 0.055f
            dpadCy = h - dpadRadius - unit * 0.065f

            btnRadius = (unit * 0.080f).coerceIn(36f, 64f)
            topBtnRadius = btnRadius * 0.80f
            val rightEdge = w - btnRadius - unit * 0.045f
            val baseY = h - btnRadius - unit * 0.085f

            // Arco clásico A, B, C abajo
            btnCx = rightEdge
            btnCy = baseY - btnRadius * 0.62f

            btnBx = rightEdge - btnRadius * 1.98f
            btnBy = baseY - btnRadius * 0.14f

            btnAx = rightEdge - btnRadius * 3.92f
            btnAy = baseY + btnRadius * 0.36f

            // Arco clásico X, Y, Z arriba (más pequeños y ligeramente desplazados)
            val rowGap = btnRadius * 2.02f
            btnZx = btnCx - btnRadius * 0.28f
            btnZy = btnCy - rowGap
            btnYx = btnBx - btnRadius * 0.24f
            btnYy = btnBy - rowGap
            btnXx = btnAx - btnRadius * 0.18f
            btnXy = btnAy - rowGap

            val startW = (btnRadius * 2.10f).coerceAtLeast(88f)
            val startH = (btnRadius * 0.68f).coerceAtLeast(30f)
            val bottomY = h - unit * 0.032f
            startRect.set(
                w * 0.5f - startW * 0.5f,
                bottomY - startH,
                w * 0.5f + startW * 0.5f,
                bottomY
            )
        } else {
            dpadRadius = (unit * 0.22f).coerceIn(90f, 175f)
            dpadCx = dpadRadius + unit * 0.06f
            dpadCy = h - dpadRadius - unit * 0.065f

            btnRadius = (unit * 0.095f).coerceIn(42f, 76f)
            topBtnRadius = 0f
            val rightEdge = w - btnRadius - unit * 0.05f
            val baseY = h - btnRadius - unit * 0.085f

            btnCx = rightEdge
            btnCy = baseY - btnRadius * 0.72f

            btnBx = rightEdge - btnRadius * 1.95f
            btnBy = baseY - btnRadius * 0.18f

            btnAx = rightEdge - btnRadius * 3.85f
            btnAy = baseY + btnRadius * 0.36f

            val startW = (btnRadius * 2.25f).coerceAtLeast(98f)
            val startH = (btnRadius * 0.68f).coerceAtLeast(32f)
            startRect.set(
                w * 0.5f - startW * 0.5f,
                h - startH - unit * 0.035f,
                w * 0.5f + startW * 0.5f,
                h - unit * 0.035f
            )
        }

        labelPaint.textSize = btnRadius * 0.70f
        smallLabelPaint.textSize = (btnRadius * 0.34f).coerceIn(13f, 22f)

        // Precalcular degradados para evitar asignaciones nativas en cada onDraw()
        if (dpadRadius > 0f) {
            dpadOuterShader = RadialGradient(
                dpadCx, dpadCy - dpadRadius * 0.25f, dpadRadius * 1.15f,
                DPAD_OUTER_COLORS, DPAD_OUTER_STOPS, Shader.TileMode.CLAMP
            )
            dpadDiscShader = RadialGradient(
                dpadCx - dpadRadius * 0.18f, dpadCy - dpadRadius * 0.22f, dpadRadius * 0.95f,
                DPAD_DISC_COLORS, DPAD_DISC_STOPS, Shader.TileMode.CLAMP
            )
        }
        if (btnRadius > 0f) {
            btnAShaderNormal = makeBtnShader(btnAx, btnAy, btnRadius, BTN_BOTTOM_COLORS)
            btnAShaderPressed = makeBtnShader(btnAx, btnAy, btnRadius, BTN_PRESSED_COLORS)
            btnBShaderNormal = makeBtnShader(btnBx, btnBy, btnRadius, BTN_BOTTOM_COLORS)
            btnBShaderPressed = makeBtnShader(btnBx, btnBy, btnRadius, BTN_PRESSED_COLORS)
            btnCShaderNormal = makeBtnShader(btnCx, btnCy, btnRadius, BTN_BOTTOM_COLORS)
            btnCShaderPressed = makeBtnShader(btnCx, btnCy, btnRadius, BTN_PRESSED_COLORS)
        }
        if (sixButtonMode && topBtnRadius > 0f) {
            btnXShaderNormal = makeBtnShader(btnXx, btnXy, topBtnRadius, BTN_TOP_COLORS)
            btnXShaderPressed = makeBtnShader(btnXx, btnXy, topBtnRadius, BTN_PRESSED_COLORS)
            btnYShaderNormal = makeBtnShader(btnYx, btnYy, topBtnRadius, BTN_TOP_COLORS)
            btnYShaderPressed = makeBtnShader(btnYx, btnYy, topBtnRadius, BTN_PRESSED_COLORS)
            btnZShaderNormal = makeBtnShader(btnZx, btnZy, topBtnRadius, BTN_TOP_COLORS)
            btnZShaderPressed = makeBtnShader(btnZx, btnZy, topBtnRadius, BTN_PRESSED_COLORS)
        }
        if (startRect.height() > 0f) {
            startShaderNormal = LinearGradient(
                startRect.left, startRect.top, startRect.left, startRect.bottom,
                START_NORMAL_COLORS, null, Shader.TileMode.CLAMP
            )
            startShaderPressed = LinearGradient(
                startRect.left, startRect.top, startRect.left, startRect.bottom,
                START_PRESSED_COLORS, null, Shader.TileMode.CLAMP
            )
        }
    }

    private fun makeBtnShader(cx: Float, cy: Float, radius: Float, colors: IntArray): RadialGradient =
        RadialGradient(
            cx - radius * 0.25f, cy - radius * 0.30f, radius * 1.15f,
            colors, BTN_STOPS, Shader.TileMode.CLAMP
        )

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked

        // Detectar toque sobre el botón discreto MENÚ en la esquina superior derecha (área amplia)
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
            val idx = event.actionIndex
            if (menuHitRect.contains(event.getX(idx), event.getY(idx))) {
                menuPressed = true
                onButtonHapticTap()
                invalidate()
                return true
            }
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP) {
            val idx = event.actionIndex
            if (menuPressed && menuHitRect.contains(event.getX(idx), event.getY(idx))) {
                menuPressed = false
                if (currentMask != 0) {
                    currentMask = 0
                    onTouchMaskChanged(0)
                }
                invalidate()
                onMenuRequested()
                return true
            }
        }

        val upIndex = if (action == MotionEvent.ACTION_UP ||
            action == MotionEvent.ACTION_POINTER_UP ||
            action == MotionEvent.ACTION_CANCEL
        ) {
            event.actionIndex
        } else {
            -1
        }

        var mask = 0
        var stillMenu = false
        if (action != MotionEvent.ACTION_CANCEL) {
            for (i in 0 until event.pointerCount) {
                if (i == upIndex) continue
                val x = event.getX(i)
                val y = event.getY(i)
                if (menuHitRect.contains(x, y)) {
                    stillMenu = true
                } else {
                    mask = mask or evaluatePointer(x, y)
                }
            }
        }

        val changed = (mask != currentMask) || (stillMenu != menuPressed)
        menuPressed = stillMenu
        if (mask != currentMask) {
            val newlyPressed = mask and currentMask.inv()
            currentMask = mask
            if (newlyPressed != 0) {
                onButtonHapticTap()
            }
            onTouchMaskChanged(mask)
        }
        if (changed) {
            invalidate()
        }
        return true
    }

    private fun evaluatePointer(x: Float, y: Float): Int {
        var mask = 0

        val dx = x - dpadCx
        val dy = y - dpadCy
        val distDpadSq = dx * dx + dy * dy
        val maxDpadR = dpadRadius * 1.35f
        val minDpadR = dpadRadius * 0.16f
        if (distDpadSq <= maxDpadR * maxDpadR && distDpadSq >= minDpadR * minDpadR) {
            val dead = dpadRadius * 0.26f
            if (dx < -dead) mask = mask or PadBits.LEFT
            if (dx > dead) mask = mask or PadBits.RIGHT
            if (dy < -dead) mask = mask or PadBits.UP
            if (dy > dead) mask = mask or PadBits.DOWN
        }

        val hitR = btnRadius * (if (sixButtonMode) 1.15f else 1.25f)
        val hitRSq = hitR * hitR
        if (distSq(x, y, btnAx, btnAy) <= hitRSq) mask = mask or PadBits.A
        if (distSq(x, y, btnBx, btnBy) <= hitRSq) mask = mask or PadBits.B
        if (distSq(x, y, btnCx, btnCy) <= hitRSq) mask = mask or PadBits.C

        if (sixButtonMode) {
            val topHitR = topBtnRadius * 1.22f
            val topHitRSq = topHitR * topHitR
            if (distSq(x, y, btnXx, btnXy) <= topHitRSq) mask = mask or PadBits.X
            if (distSq(x, y, btnYx, btnYy) <= topHitRSq) mask = mask or PadBits.Y
            if (distSq(x, y, btnZx, btnZy) <= topHitRSq) mask = mask or PadBits.Z
        }

        if (startRect.contains(x, y)) mask = mask or PadBits.START

        return mask
    }

    private fun distSq(x1: Float, y1: Float, x2: Float, y2: Float): Float {
        val dx = x1 - x2
        val dy = y1 - y2
        return dx * dx + dy * dy
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        drawMegaDriveDpad(canvas)

        // Botones A, B, C (negro brillante con relieve 3D y letras inclinadas)
        val aPressed = (currentMask and PadBits.A) != 0
        val bPressed = (currentMask and PadBits.B) != 0
        val cPressed = (currentMask and PadBits.C) != 0
        drawMegaDriveButton(canvas, btnAx, btnAy, btnRadius, "A", isTopRow = false, pressed = aPressed, shader = if (aPressed) btnAShaderPressed else btnAShaderNormal)
        drawMegaDriveButton(canvas, btnBx, btnBy, btnRadius, "B", isTopRow = false, pressed = bPressed, shader = if (bPressed) btnBShaderPressed else btnBShaderNormal)
        drawMegaDriveButton(canvas, btnCx, btnCy, btnRadius, "C", isTopRow = false, pressed = cPressed, shader = if (cPressed) btnCShaderPressed else btnCShaderNormal)

        // Botones X, Y, Z (gris plata clásico Mega Drive y letras inclinadas)
        if (sixButtonMode) {
            val xPressed = (currentMask and PadBits.X) != 0
            val yPressed = (currentMask and PadBits.Y) != 0
            val zPressed = (currentMask and PadBits.Z) != 0
            drawMegaDriveButton(canvas, btnXx, btnXy, topBtnRadius, "X", isTopRow = true, pressed = xPressed, shader = if (xPressed) btnXShaderPressed else btnXShaderNormal)
            drawMegaDriveButton(canvas, btnYx, btnYy, topBtnRadius, "Y", isTopRow = true, pressed = yPressed, shader = if (yPressed) btnYShaderPressed else btnYShaderNormal)
            drawMegaDriveButton(canvas, btnZx, btnZy, topBtnRadius, "Z", isTopRow = true, pressed = zPressed, shader = if (zPressed) btnZShaderPressed else btnZShaderNormal)
        }

        // Botón START azul-lavanda icónico de Mega Drive
        drawStartPill(canvas, startRect, (currentMask and PadBits.START) != 0)

        // Botón MENÚ discreto en esquina superior derecha
        drawMenuPill(canvas, menuRect, menuPressed)
    }

    private fun drawMegaDriveDpad(canvas: Canvas) {
        // Hueco cóncavo exterior negro brillante
        fillPaint.shader = dpadOuterShader
        canvas.drawCircle(dpadCx, dpadCy, dpadRadius * 1.06f, fillPaint)
        fillPaint.shader = null

        strokePaint.color = Color.argb(145, 130, 140, 158)
        strokePaint.strokeWidth = 2.5f
        canvas.drawCircle(dpadCx, dpadCy, dpadRadius * 1.06f, strokePaint)

        // Disco giratorio de 8 direcciones (cruceta circular Mega Drive)
        fillPaint.shader = dpadDiscShader
        canvas.drawCircle(dpadCx, dpadCy, dpadRadius * 0.88f, fillPaint)
        fillPaint.shader = null

        // Cruz en relieve característica
        val arm = dpadRadius * 0.27f
        val reach = dpadRadius * 0.84f
        fillPaint.color = Color.argb(185, 58, 62, 70)
        canvas.drawRoundRect(dpadCx - arm, dpadCy - reach, dpadCx + arm, dpadCy + reach, arm * 0.35f, arm * 0.35f, fillPaint)
        canvas.drawRoundRect(dpadCx - reach, dpadCy - arm, dpadCx + reach, dpadCy + arm, arm * 0.35f, arm * 0.35f, fillPaint)

        val upPressed = (currentMask and PadBits.UP) != 0
        val downPressed = (currentMask and PadBits.DOWN) != 0
        val leftPressed = (currentMask and PadBits.LEFT) != 0
        val rightPressed = (currentMask and PadBits.RIGHT) != 0

        // Iluminación direccional al pulsar
        drawDirHighlight(canvas, dpadCx - arm, dpadCy - reach, dpadCx + arm, dpadCy - arm * 0.7f, upPressed)
        drawDirHighlight(canvas, dpadCx - arm, dpadCy + arm * 0.7f, dpadCx + arm, dpadCy + reach, downPressed)
        drawDirHighlight(canvas, dpadCx - reach, dpadCy - arm, dpadCx - arm * 0.7f, dpadCy + arm, leftPressed)
        drawDirHighlight(canvas, dpadCx + arm * 0.7f, dpadCy - arm, dpadCx + reach, dpadCy + arm, rightPressed)

        // Centro cóncavo pequeño
        fillPaint.color = Color.argb(185, 24, 26, 32)
        canvas.drawCircle(dpadCx, dpadCy, arm * 0.54f, fillPaint)

        // 4 flechitas triangulares grabadas en las DIAGONALES (como en el mando real de Mega Drive)
        val diagDist = dpadRadius * 0.62f
        val diagSize = dpadRadius * 0.085f
        drawDiagonalArrow(canvas, -INV_SQRT2, -INV_SQRT2, diagDist, diagSize, upPressed && leftPressed)   // Arriba-Izquierda
        drawDiagonalArrow(canvas, INV_SQRT2, -INV_SQRT2, diagDist, diagSize, upPressed && rightPressed)   // Arriba-Derecha
        drawDiagonalArrow(canvas, -INV_SQRT2, INV_SQRT2, diagDist, diagSize, downPressed && leftPressed)  // Abajo-Izquierda
        drawDiagonalArrow(canvas, INV_SQRT2, INV_SQRT2, diagDist, diagSize, downPressed && rightPressed)  // Abajo-Derecha
    }

    private fun drawDiagonalArrow(
        canvas: Canvas,
        ux: Float,
        uy: Float,
        dist: Float,
        size: Float,
        pressed: Boolean
    ) {
        val px = -uy
        val py = ux

        val tipX = dpadCx + ux * (dist + size * 1.15f)
        val tipY = dpadCy + uy * (dist + size * 1.15f)
        val baseCx = dpadCx + ux * (dist - size * 0.65f)
        val baseCy = dpadCy + uy * (dist - size * 0.65f)

        trianglePath.reset()
        trianglePath.moveTo(tipX, tipY)
        trianglePath.lineTo(baseCx + px * size, baseCy + py * size)
        trianglePath.lineTo(baseCx - px * size, baseCy - py * size)
        trianglePath.close()

        fillPaint.color = if (pressed) Color.argb(235, 245, 208, 107) else Color.argb(175, 168, 178, 194)
        canvas.drawPath(trianglePath, fillPaint)
    }

    private fun drawDirHighlight(canvas: Canvas, l: Float, t: Float, r: Float, b: Float, pressed: Boolean) {
        if (!pressed) return
        fillPaint.color = Color.argb(165, 245, 208, 107)
        canvas.drawRoundRect(l, t, r, b, 10f, 10f, fillPaint)
    }

    private fun drawMegaDriveButton(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        label: String,
        isTopRow: Boolean,
        pressed: Boolean,
        shader: RadialGradient?
    ) {
        // Sombra / bisel oscuro exterior
        fillPaint.color = Color.argb(135, 6, 8, 12)
        canvas.drawCircle(cx, cy + 2f, radius * 1.08f, fillPaint)

        // Cuerpo convexo 3D (negro brillante para A/B/C, gris plata clásico para X/Y/Z)
        fillPaint.shader = shader
        canvas.drawCircle(cx, cy, radius, fillPaint)
        fillPaint.shader = null

        strokePaint.strokeWidth = 2f
        strokePaint.color = when {
            pressed -> Color.argb(230, 255, 244, 204)
            isTopRow -> Color.argb(180, 232, 236, 244)
            else -> Color.argb(150, 130, 140, 158)
        }
        canvas.drawCircle(cx, cy, radius, strokePaint)

        // Letras inclinadas (-22°) siguiendo el ángulo real del arco del mando Mega Drive
        labelPaint.textSize = radius * 0.72f
        labelPaint.color = when {
            pressed -> Color.argb(240, 26, 18, 5)
            isTopRow -> Color.argb(225, 34, 38, 46)
            else -> Color.argb(215, 215, 222, 235)
        }
        canvas.save()
        canvas.rotate(-22f, cx, cy)
        canvas.drawText(
            label,
            cx,
            cy - (labelPaint.descent() + labelPaint.ascent()) * 0.5f,
            labelPaint
        )
        canvas.restore()
    }

    private fun drawStartPill(canvas: Canvas, rect: RectF, pressed: Boolean) {
        canvas.drawText("START", rect.centerX(), rect.top - 7f, smallLabelPaint)

        val r = rect.height() * 0.48f
        fillPaint.shader = if (pressed) startShaderPressed else startShaderNormal
        canvas.drawRoundRect(rect, r, r, fillPaint)
        fillPaint.shader = null

        strokePaint.strokeWidth = 2f
        strokePaint.color = Color.argb(190, 199, 210, 254)
        canvas.drawRoundRect(rect, r, r, strokePaint)
    }

    private fun drawMenuPill(canvas: Canvas, rect: RectF, pressed: Boolean) {
        val r = rect.height() * 0.46f
        fillPaint.color = if (pressed) Color.argb(215, 245, 208, 107) else Color.argb(140, 15, 20, 34)
        canvas.drawRoundRect(rect, r, r, fillPaint)
        strokePaint.strokeWidth = 2f
        strokePaint.color = if (pressed) Color.argb(235, 255, 244, 204) else Color.argb(175, 212, 175, 55)
        canvas.drawRoundRect(rect, r, r, strokePaint)

        val oldSize = smallLabelPaint.textSize
        smallLabelPaint.textSize = rect.height() * 0.44f
        smallLabelPaint.color = if (pressed) Color.argb(240, 26, 18, 5) else Color.argb(225, 245, 208, 107)
        canvas.drawText(
            "MENÚ",
            rect.centerX(),
            rect.centerY() - (smallLabelPaint.descent() + smallLabelPaint.ascent()) * 0.5f,
            smallLabelPaint
        )
        smallLabelPaint.textSize = oldSize
        smallLabelPaint.color = Color.argb(200, 215, 222, 235)
    }

    companion object {
        private const val INV_SQRT2 = 0.70710677f

        private val DPAD_OUTER_COLORS = intArrayOf(
            Color.argb(135, 36, 40, 48),
            Color.argb(155, 16, 18, 24),
            Color.argb(170, 8, 10, 14)
        )
        private val DPAD_OUTER_STOPS = floatArrayOf(0f, 0.72f, 1f)

        private val DPAD_DISC_COLORS = intArrayOf(
            Color.argb(190, 72, 76, 84),
            Color.argb(195, 42, 46, 54),
            Color.argb(205, 24, 26, 32)
        )
        private val DPAD_DISC_STOPS = floatArrayOf(0f, 0.65f, 1f)

        private val BTN_PRESSED_COLORS = intArrayOf(
            Color.argb(225, 250, 214, 115),
            Color.argb(215, 212, 154, 34),
            Color.argb(220, 146, 98, 16)
        )
        private val BTN_TOP_COLORS = intArrayOf(
            Color.argb(215, 196, 202, 210),
            Color.argb(210, 146, 152, 162),
            Color.argb(215, 104, 110, 120)
        )
        private val BTN_BOTTOM_COLORS = intArrayOf(
            Color.argb(215, 66, 72, 84),
            Color.argb(215, 26, 30, 38),
            Color.argb(225, 12, 14, 20)
        )
        private val BTN_STOPS = floatArrayOf(0f, 0.65f, 1f)

        private val START_PRESSED_COLORS = intArrayOf(
            Color.argb(230, 165, 180, 252),
            Color.argb(230, 99, 102, 241)
        )
        private val START_NORMAL_COLORS = intArrayOf(
            Color.argb(215, 132, 148, 242),
            Color.argb(215, 86, 102, 212)
        )
    }
}
