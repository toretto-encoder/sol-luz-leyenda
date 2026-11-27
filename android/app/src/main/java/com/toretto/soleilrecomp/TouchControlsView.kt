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

    private val startRect = RectF()
    private var currentMask = 0

    fun clearTouchState() {
        if (currentMask != 0) {
            currentMask = 0
            invalidate()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val unit = min(w, h).toFloat()

        dpadRadius = (unit * 0.22f).coerceIn(90f, 175f)
        dpadCx = dpadRadius + unit * 0.06f
        dpadCy = h - dpadRadius - unit * 0.06f

        btnRadius = (unit * 0.095f).coerceIn(42f, 76f)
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
        startRect.set(
            w * 0.5f - startW * 0.5f,
            h - startH - unit * 0.03f,
            w * 0.5f + startW * 0.5f,
            h - unit * 0.03f
        )

        textPaint.textSize = btnRadius * 0.7f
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

        // Botones A, B, C (zona derecha)
        val hitR = btnRadius * 1.25f
        if (hypot(x - btnAx, y - btnAy) <= hitR) mask = mask or PadBits.A
        if (hypot(x - btnBx, y - btnBy) <= hitR) mask = mask or PadBits.B
        if (hypot(x - btnCx, y - btnCy) <= hitR) mask = mask or PadBits.C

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

        // Botones A, B, C
        drawActionButton(canvas, btnAx, btnAy, "A", (currentMask and PadBits.A) != 0)
        drawActionButton(canvas, btnBx, btnBy, "B", (currentMask and PadBits.B) != 0)
        drawActionButton(canvas, btnCx, btnCy, "C", (currentMask and PadBits.C) != 0)

        // Boton START
        fillPaint.color = if ((currentMask and PadBits.START) != 0) {
            Color.argb(180, 250, 204, 21)
        } else {
            Color.argb(95, 30, 41, 59)
        }
        canvas.drawRoundRect(startRect, 18f, 18f, fillPaint)
        canvas.drawRoundRect(startRect, 18f, 18f, strokePaint)
        val oldSize = textPaint.textSize
        textPaint.textSize = startRect.height() * 0.45f
        canvas.drawText(
            "START",
            startRect.centerX(),
            startRect.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f,
            textPaint
        )
        textPaint.textSize = oldSize
    }

    private fun drawDirRect(canvas: Canvas, l: Float, t: Float, r: Float, b: Float, pressed: Boolean) {
        fillPaint.color = if (pressed) Color.argb(185, 250, 204, 21) else Color.argb(95, 71, 85, 105)
        canvas.drawRoundRect(l, t, r, b, 12f, 12f, fillPaint)
    }

    private fun drawActionButton(canvas: Canvas, cx: Float, cy: Float, label: String, pressed: Boolean) {
        fillPaint.color = if (pressed) Color.argb(190, 250, 204, 21) else Color.argb(100, 30, 41, 59)
        canvas.drawCircle(cx, cy, btnRadius, fillPaint)
        canvas.drawCircle(cx, cy, btnRadius, strokePaint)
        canvas.drawText(
            label,
            cx,
            cy - (textPaint.descent() + textPaint.ascent()) * 0.5f,
            textPaint
        )
    }
}
