package com.toretto.soleilrecomp

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot
import kotlin.math.min

class TouchControlsView(
    context: Context,
    private val onTouchMaskChanged: (Int) -> Unit
) : View(context) {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
        color = Color.argb(140, 226, 232, 240)
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(220, 248, 250, 252)
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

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
            dpadCx = dpadRadius + unit * 0.05f
            dpadCy = h - dpadRadius - unit * 0.06f

            btnRadius = (unit * 0.080f).coerceIn(36f, 64f)
            topBtnRadius = btnRadius * 0.86f
            val rightEdge = w - btnRadius - unit * 0.04f
            val baseY = h - btnRadius - unit * 0.09f

            btnCx = rightEdge
            btnCy = baseY - btnRadius * 0.55f

            btnBx = rightEdge - btnRadius * 1.95f
            btnBy = baseY - btnRadius * 0.10f

            btnAx = rightEdge - btnRadius * 3.90f
            btnAy = baseY + btnRadius * 0.35f

            val rowGap = btnRadius * 2.10f
            btnZx = btnCx
            btnZy = btnCy - rowGap
            btnYx = btnBx
            btnYy = btnBy - rowGap
            btnXx = btnAx
            btnXy = btnAy - rowGap

            val pillW = (btnRadius * 1.95f).coerceAtLeast(88f)
            val pillH = (btnRadius * 0.88f).coerceAtLeast(40f)
            val gap = btnRadius * 0.28f
            val bottomY = h - unit * 0.025f
            val topY = bottomY - pillH
            modeRect.set(
                w * 0.5f - pillW - gap * 0.5f,
                topY,
                w * 0.5f - gap * 0.5f,
                bottomY
            )
            startRect.set(
                w * 0.5f + gap * 0.5f,
                topY,
                w * 0.5f + pillW + gap * 0.5f,
                bottomY
            )
        } else {
            dpadRadius = (unit * 0.22f).coerceIn(90f, 175f)
            dpadCx = dpadRadius + unit * 0.06f
            dpadCy = h - dpadRadius - unit * 0.06f

            btnRadius = (unit * 0.095f).coerceIn(42f, 76f)
            topBtnRadius = 0f
            val rightEdge = w - btnRadius - unit * 0.05f
            val baseY = h - btnRadius - unit * 0.09f

            btnCx = rightEdge
            btnCy = baseY - btnRadius * 0.75f

            btnBx = rightEdge - btnRadius * 1.9f
            btnBy = baseY - btnRadius * 0.2f

            btnAx = rightEdge - btnRadius * 3.8f
            btnAy = baseY + btnRadius * 0.35f

            val startW = (btnRadius * 2.4f).coerceAtLeast(110f)
            val startH = (btnRadius * 0.9f).coerceAtLeast(44f)
            modeRect.setEmpty()
            startRect.set(
                w * 0.5f - startW * 0.5f,
                h - startH - unit * 0.03f,
                w * 0.5f + startW * 0.5f,
                h - unit * 0.03f
            )
        }

        textPaint.textSize = btnRadius * 0.68f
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

        // Cruceta direccional (zona izquierda)
        val dx = x - dpadCx
        val dy = y - dpadCy
        val distDpad = hypot(dx, dy)
        if (distDpad <= dpadRadius * 1.35f && distDpad >= dpadRadius * 0.18f) {
            val dead = dpadRadius * 0.28f
            if (dx < -dead) mask = mask or PadBits.LEFT
            if (dx > dead) mask = mask or PadBits.RIGHT
            if (dy < -dead) mask = mask or PadBits.UP
            if (dy > dead) mask = mask or PadBits.DOWN
        }

        // Botones A, B, C (fila inferior derecha)
        val hitR = btnRadius * (if (sixButtonMode) 1.15f else 1.25f)
        if (hypot(x - btnAx, y - btnAy) <= hitR) mask = mask or PadBits.A
        if (hypot(x - btnBx, y - btnBy) <= hitR) mask = mask or PadBits.B
        if (hypot(x - btnCx, y - btnCy) <= hitR) mask = mask or PadBits.C

        // Botones X, Y, Z y MODE (solo en modo 6 botones, ej. The Story of Thor)
        if (sixButtonMode) {
            val topHitR = topBtnRadius * 1.18f
            if (hypot(x - btnXx, y - btnXy) <= topHitR) mask = mask or PadBits.X
            if (hypot(x - btnYx, y - btnYy) <= topHitR) mask = mask or PadBits.Y
            if (hypot(x - btnZx, y - btnZy) <= topHitR) mask = mask or PadBits.Z
            if (modeRect.contains(x, y)) mask = mask or PadBits.MODE
        }

        // Boton START
        if (startRect.contains(x, y)) mask = mask or PadBits.START

        return mask
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        // Base de cruceta
        fillPaint.color = Color.argb(70, 30, 41, 59)
        canvas.drawCircle(dpadCx, dpadCy, dpadRadius, fillPaint)
        canvas.drawCircle(dpadCx, dpadCy, dpadRadius, strokePaint)

        val arm = dpadRadius * 0.34f
        drawDirRect(canvas, dpadCx - arm, dpadCy - dpadRadius * 0.92f, dpadCx + arm, dpadCy - arm * 0.6f, (currentMask and PadBits.UP) != 0)
        drawDirRect(canvas, dpadCx - arm, dpadCy + arm * 0.6f, dpadCx + arm, dpadCy + dpadRadius * 0.92f, (currentMask and PadBits.DOWN) != 0)
        drawDirRect(canvas, dpadCx - dpadRadius * 0.92f, dpadCy - arm, dpadCx - arm * 0.6f, dpadCy + arm, (currentMask and PadBits.LEFT) != 0)
        drawDirRect(canvas, dpadCx + arm * 0.6f, dpadCy - arm, dpadCx + dpadRadius * 0.92f, dpadCy + arm, (currentMask and PadBits.RIGHT) != 0)

        // Fila inferior A, B, C
        drawActionButton(canvas, btnAx, btnAy, btnRadius, "A", (currentMask and PadBits.A) != 0)
        drawActionButton(canvas, btnBx, btnBy, btnRadius, "B", (currentMask and PadBits.B) != 0)
        drawActionButton(canvas, btnCx, btnCy, btnRadius, "C", (currentMask and PadBits.C) != 0)

        // Fila superior X, Y, Z y boton MODE (modo 6 botones)
        if (sixButtonMode) {
            val prevSize = textPaint.textSize
            textPaint.textSize = topBtnRadius * 0.68f
            drawActionButton(canvas, btnXx, btnXy, topBtnRadius, "X", (currentMask and PadBits.X) != 0)
            drawActionButton(canvas, btnYx, btnYy, topBtnRadius, "Y", (currentMask and PadBits.Y) != 0)
            drawActionButton(canvas, btnZx, btnZy, topBtnRadius, "Z", (currentMask and PadBits.Z) != 0)
            textPaint.textSize = prevSize

            drawPillButton(canvas, modeRect, "MODE", (currentMask and PadBits.MODE) != 0)
        }

        // Boton START
        drawPillButton(canvas, startRect, "START", (currentMask and PadBits.START) != 0)
    }

    private fun drawDirRect(canvas: Canvas, l: Float, t: Float, r: Float, b: Float, pressed: Boolean) {
        fillPaint.color = if (pressed) Color.argb(185, 250, 204, 21) else Color.argb(95, 71, 85, 105)
        canvas.drawRoundRect(l, t, r, b, 12f, 12f, fillPaint)
    }

    private fun drawActionButton(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        label: String,
        pressed: Boolean
    ) {
        fillPaint.color = if (pressed) Color.argb(190, 250, 204, 21) else Color.argb(100, 30, 41, 59)
        canvas.drawCircle(cx, cy, radius, fillPaint)
        canvas.drawCircle(cx, cy, radius, strokePaint)
        canvas.drawText(
            label,
            cx,
            cy - (textPaint.descent() + textPaint.ascent()) * 0.5f,
            textPaint
        )
    }

    private fun drawPillButton(canvas: Canvas, rect: RectF, label: String, pressed: Boolean) {
        fillPaint.color = if (pressed) Color.argb(180, 250, 204, 21) else Color.argb(95, 30, 41, 59)
        canvas.drawRoundRect(rect, 18f, 18f, fillPaint)
        canvas.drawRoundRect(rect, 18f, 18f, strokePaint)
        val oldSize = textPaint.textSize
        textPaint.textSize = rect.height() * 0.44f
        canvas.drawText(
            label,
            rect.centerX(),
            rect.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f,
            textPaint
        )
        textPaint.textSize = oldSize
    }
}
