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
import kotlin.math.hypot
import kotlin.math.min

/**
 * Controles táctiles inspirados en el mando oficial de 3 / 6 botones de Sega Mega Drive:
 * - Cruceta circular de 8 direcciones con flechas triangulares grabadas y aro cóncavo brillante.
 * - Botones A, B, C en arco inferior (negro brillante con relieve convexo 3D).
 * - Botones X, Y, Z en arco superior (gris plata clásico de Mega Drive, ligeramente más pequeños).
 * - Botón START azul-lavanda Sega con etiqueta superior + MODE discreto en modo 6 botones.
 */
class TouchControlsView(
    context: Context,
    private val onTouchMaskChanged: (Int) -> Unit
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
    private val modeRect = RectF()
    private var currentMask = 0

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
        if (currentMask != 0) {
            currentMask = 0
            invalidate()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        recomputeLayout(w, h)
    }

    private fun recomputeLayout(w: Int, h: Int) {
        val unit = min(w, h).toFloat()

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

            // MODE discreto arriba a la derecha de la zona de botones
            val modeW = (btnRadius * 1.65f).coerceAtLeast(72f)
            val modeH = (btnRadius * 0.56f).coerceAtLeast(26f)
            modeRect.set(
                rightEdge - modeW + btnRadius * 0.4f,
                btnZy - topBtnRadius - modeH - btnRadius * 0.55f,
                rightEdge + btnRadius * 0.4f,
                btnZy - topBtnRadius - btnRadius * 0.55f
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
            modeRect.setEmpty()
            startRect.set(
                w * 0.5f - startW * 0.5f,
                h - startH - unit * 0.035f,
                w * 0.5f + startW * 0.5f,
                h - unit * 0.035f
            )
        }

        labelPaint.textSize = btnRadius * 0.70f
        smallLabelPaint.textSize = (btnRadius * 0.34f).coerceIn(13f, 22f)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        val upIndex = if (action == MotionEvent.ACTION_UP ||
            action == MotionEvent.ACTION_POINTER_UP ||
            action == MotionEvent.ACTION_CANCEL
        ) {
            event.actionIndex
        } else {
            -1
        }

        var mask = 0
        if (action != MotionEvent.ACTION_CANCEL) {
            for (i in 0 until event.pointerCount) {
                if (i == upIndex) continue
                val x = event.getX(i)
                val y = event.getY(i)
                mask = mask or evaluatePointer(x, y)
            }
        }

        if (mask != currentMask) {
            currentMask = mask
            onTouchMaskChanged(mask)
            invalidate()
        }
        return true
    }

    private fun evaluatePointer(x: Float, y: Float): Int {
        var mask = 0

        val dx = x - dpadCx
        val dy = y - dpadCy
        val distDpad = hypot(dx, dy)
        if (distDpad <= dpadRadius * 1.35f && distDpad >= dpadRadius * 0.16f) {
            val dead = dpadRadius * 0.26f
            if (dx < -dead) mask = mask or PadBits.LEFT
            if (dx > dead) mask = mask or PadBits.RIGHT
            if (dy < -dead) mask = mask or PadBits.UP
            if (dy > dead) mask = mask or PadBits.DOWN
        }

        val hitR = btnRadius * (if (sixButtonMode) 1.15f else 1.25f)
        if (hypot(x - btnAx, y - btnAy) <= hitR) mask = mask or PadBits.A
        if (hypot(x - btnBx, y - btnBy) <= hitR) mask = mask or PadBits.B
        if (hypot(x - btnCx, y - btnCy) <= hitR) mask = mask or PadBits.C

        if (sixButtonMode) {
            val topHitR = topBtnRadius * 1.22f
            if (hypot(x - btnXx, y - btnXy) <= topHitR) mask = mask or PadBits.X
            if (hypot(x - btnYx, y - btnYy) <= topHitR) mask = mask or PadBits.Y
            if (hypot(x - btnZx, y - btnZy) <= topHitR) mask = mask or PadBits.Z
            if (modeRect.contains(x, y)) mask = mask or PadBits.MODE
        }

        if (startRect.contains(x, y)) mask = mask or PadBits.START

        return mask
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        drawMegaDriveDpad(canvas)

        // Botones A, B, C (negro brillante con relieve 3D)
        drawMegaDriveButton(canvas, btnAx, btnAy, btnRadius, "A", isTopRow = false, pressed = (currentMask and PadBits.A) != 0)
        drawMegaDriveButton(canvas, btnBx, btnBy, btnRadius, "B", isTopRow = false, pressed = (currentMask and PadBits.B) != 0)
        drawMegaDriveButton(canvas, btnCx, btnCy, btnRadius, "C", isTopRow = false, pressed = (currentMask and PadBits.C) != 0)

        // Botones X, Y, Z (gris plata clásico Mega Drive) + MODE
        if (sixButtonMode) {
            drawMegaDriveButton(canvas, btnXx, btnXy, topBtnRadius, "X", isTopRow = true, pressed = (currentMask and PadBits.X) != 0)
            drawMegaDriveButton(canvas, btnYx, btnYy, topBtnRadius, "Y", isTopRow = true, pressed = (currentMask and PadBits.Y) != 0)
            drawMegaDriveButton(canvas, btnZx, btnZy, topBtnRadius, "Z", isTopRow = true, pressed = (currentMask and PadBits.Z) != 0)
            drawModePill(canvas, modeRect, (currentMask and PadBits.MODE) != 0)
        }

        // Botón START azul-lavanda icónico de Mega Drive
        drawStartPill(canvas, startRect, (currentMask and PadBits.START) != 0)
    }

    private fun drawMegaDriveDpad(canvas: Canvas) {
        // Hueco cóncavo exterior negro brillante
        fillPaint.shader = RadialGradient(
            dpadCx,
            dpadCy - dpadRadius * 0.25f,
            dpadRadius * 1.15f,
            intArrayOf(
                Color.argb(135, 36, 40, 48),
                Color.argb(155, 16, 18, 24),
                Color.argb(170, 8, 10, 14)
            ),
            floatArrayOf(0f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(dpadCx, dpadCy, dpadRadius * 1.06f, fillPaint)
        fillPaint.shader = null

        strokePaint.color = Color.argb(145, 130, 140, 158)
        strokePaint.strokeWidth = 2.5f
        canvas.drawCircle(dpadCx, dpadCy, dpadRadius * 1.06f, strokePaint)

        // Disco giratorio de 8 direcciones (cruceta circular Mega Drive)
        fillPaint.shader = RadialGradient(
            dpadCx - dpadRadius * 0.18f,
            dpadCy - dpadRadius * 0.22f,
            dpadRadius * 0.95f,
            intArrayOf(
                Color.argb(190, 72, 76, 84),
                Color.argb(195, 42, 46, 54),
                Color.argb(205, 24, 26, 32)
            ),
            floatArrayOf(0f, 0.65f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(dpadCx, dpadCy, dpadRadius * 0.88f, fillPaint)
        fillPaint.shader = null

        // Cruz en relieve característica
        val arm = dpadRadius * 0.28f
        val reach = dpadRadius * 0.84f
        fillPaint.color = Color.argb(185, 58, 62, 70)
        canvas.drawRoundRect(dpadCx - arm, dpadCy - reach, dpadCx + arm, dpadCy + reach, arm * 0.35f, arm * 0.35f, fillPaint)
        canvas.drawRoundRect(dpadCx - reach, dpadCy - arm, dpadCx + reach, dpadCy + arm, arm * 0.35f, arm * 0.35f, fillPaint)

        // Iluminación direccional al pulsar
        drawDirHighlight(canvas, dpadCx - arm, dpadCy - reach, dpadCx + arm, dpadCy - arm * 0.7f, (currentMask and PadBits.UP) != 0)
        drawDirHighlight(canvas, dpadCx - arm, dpadCy + arm * 0.7f, dpadCx + arm, dpadCy + reach, (currentMask and PadBits.DOWN) != 0)
        drawDirHighlight(canvas, dpadCx - reach, dpadCy - arm, dpadCx - arm * 0.7f, dpadCy + arm, (currentMask and PadBits.LEFT) != 0)
        drawDirHighlight(canvas, dpadCx + arm * 0.7f, dpadCy - arm, dpadCx + reach, dpadCy + arm, (currentMask and PadBits.RIGHT) != 0)

        // Centro cóncavo pequeño
        fillPaint.color = Color.argb(180, 26, 28, 34)
        canvas.drawCircle(dpadCx, dpadCy, arm * 0.56f, fillPaint)

        // 4 flechas triangulares grabadas (arriba, abajo, izquierda, derecha)
        val triDist = dpadRadius * 0.62f
        val triSize = dpadRadius * 0.11f
        drawTriangle(canvas, dpadCx, dpadCy - triDist - triSize, dpadCx - triSize, dpadCy - triDist + triSize * 0.7f, dpadCx + triSize, dpadCy - triDist + triSize * 0.7f, (currentMask and PadBits.UP) != 0)
        drawTriangle(canvas, dpadCx, dpadCy + triDist + triSize, dpadCx - triSize, dpadCy + triDist - triSize * 0.7f, dpadCx + triSize, dpadCy + triDist - triSize * 0.7f, (currentMask and PadBits.DOWN) != 0)
        drawTriangle(canvas, dpadCx - triDist - triSize, dpadCy, dpadCx - triDist + triSize * 0.7f, dpadCy - triSize, dpadCx - triDist + triSize * 0.7f, dpadCy + triSize, (currentMask and PadBits.LEFT) != 0)
        drawTriangle(canvas, dpadCx + triDist + triSize, dpadCy, dpadCx + triDist - triSize * 0.7f, dpadCy - triSize, dpadCx + triDist - triSize * 0.7f, dpadCy + triSize, (currentMask and PadBits.RIGHT) != 0)
    }

    private fun drawDirHighlight(canvas: Canvas, l: Float, t: Float, r: Float, b: Float, pressed: Boolean) {
        if (!pressed) return
        fillPaint.color = Color.argb(165, 245, 208, 107)
        canvas.drawRoundRect(l, t, r, b, 10f, 10f, fillPaint)
    }

    private fun drawTriangle(
        canvas: Canvas,
        x1: Float, y1: Float,
        x2: Float, y2: Float,
        x3: Float, y3: Float,
        pressed: Boolean
    ) {
        trianglePath.reset()
        trianglePath.moveTo(x1, y1)
        trianglePath.lineTo(x2, y2)
        trianglePath.lineTo(x3, y3)
        trianglePath.close()
        fillPaint.color = if (pressed) Color.argb(235, 30, 22, 8) else Color.argb(165, 165, 174, 190)
        canvas.drawPath(trianglePath, fillPaint)
    }

    private fun drawMegaDriveButton(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        label: String,
        isTopRow: Boolean,
        pressed: Boolean
    ) {
        // Sombra / bisel oscuro exterior
        fillPaint.color = Color.argb(135, 6, 8, 12)
        canvas.drawCircle(cx, cy + 2f, radius * 1.08f, fillPaint)

        // Cuerpo convexo 3D (negro brillante para A/B/C, gris plata clásico para X/Y/Z)
        val colors = when {
            pressed -> intArrayOf(
                Color.argb(225, 250, 214, 115),
                Color.argb(215, 212, 154, 34),
                Color.argb(220, 146, 98, 16)
            )
            isTopRow -> intArrayOf(
                Color.argb(215, 196, 202, 210),
                Color.argb(210, 146, 152, 162),
                Color.argb(215, 104, 110, 120)
            )
            else -> intArrayOf(
                Color.argb(215, 66, 72, 84),
                Color.argb(215, 26, 30, 38),
                Color.argb(225, 12, 14, 20)
            )
        }
        fillPaint.shader = RadialGradient(
            cx - radius * 0.25f,
            cy - radius * 0.30f,
            radius * 1.15f,
            colors,
            floatArrayOf(0f, 0.65f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, radius, fillPaint)
        fillPaint.shader = null

        strokePaint.strokeWidth = 2f
        strokePaint.color = when {
            pressed -> Color.argb(230, 255, 244, 204)
            isTopRow -> Color.argb(180, 232, 236, 244)
            else -> Color.argb(150, 130, 140, 158)
        }
        canvas.drawCircle(cx, cy, radius, strokePaint)

        labelPaint.textSize = radius * 0.72f
        labelPaint.color = when {
            pressed -> Color.argb(240, 26, 18, 5)
            isTopRow -> Color.argb(225, 34, 38, 46)
            else -> Color.argb(215, 215, 222, 235)
        }
        canvas.drawText(
            label,
            cx,
            cy - (labelPaint.descent() + labelPaint.ascent()) * 0.5f,
            labelPaint
        )
    }

    private fun drawStartPill(canvas: Canvas, rect: RectF, pressed: Boolean) {
        // Etiqueta "START" grabada justo encima (como en el mando real de Mega Drive)
        canvas.drawText("START", rect.centerX(), rect.top - 7f, smallLabelPaint)

        val r = rect.height() * 0.48f
        fillPaint.shader = LinearGradient(
            rect.left, rect.top, rect.left, rect.bottom,
            if (pressed) {
                intArrayOf(Color.argb(230, 165, 180, 252), Color.argb(230, 99, 102, 241))
            } else {
                intArrayOf(Color.argb(215, 132, 148, 242), Color.argb(215, 86, 102, 212))
            },
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(rect, r, r, fillPaint)
        fillPaint.shader = null

        strokePaint.strokeWidth = 2f
        strokePaint.color = Color.argb(190, 199, 210, 254)
        canvas.drawRoundRect(rect, r, r, strokePaint)
    }

    private fun drawModePill(canvas: Canvas, rect: RectF, pressed: Boolean) {
        val r = rect.height() * 0.48f
        fillPaint.color = if (pressed) Color.argb(210, 245, 208, 107) else Color.argb(165, 34, 38, 48)
        canvas.drawRoundRect(rect, r, r, fillPaint)
        strokePaint.strokeWidth = 2f
        strokePaint.color = Color.argb(155, 140, 150, 168)
        canvas.drawRoundRect(rect, r, r, strokePaint)

        val oldSize = smallLabelPaint.textSize
        smallLabelPaint.textSize = rect.height() * 0.48f
        smallLabelPaint.color = if (pressed) Color.argb(240, 26, 18, 5) else Color.argb(210, 215, 222, 235)
        canvas.drawText(
            "MODE",
            rect.centerX(),
            rect.centerY() - (smallLabelPaint.descent() + smallLabelPaint.ascent()) * 0.5f,
            smallLabelPaint
        )
        smallLabelPaint.textSize = oldSize
        smallLabelPaint.color = Color.argb(200, 215, 222, 235)
    }
}
