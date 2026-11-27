package com.toretto.soleilrecomp

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {

    private lateinit var engine: NativeEngine
    private lateinit var viewportView: ViewportView
    private lateinit var statusText: TextView

    private val aspectButtons = mutableMapOf<AspectMode, Button>()
    private var activeMode: AspectMode = AspectMode.RATIO_4_3

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        engine = NativeEngine()
        viewportView = ViewportView(this, engine)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#090D16"))
            fitsSystemWindows = true
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(10))
            setBackgroundColor(Color.parseColor("#111827"))
        }

        val titleView = TextView(this).apply {
            text = "Soleil Recomp — Fase 0 (Prueba APK)"
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            setTypeface(typeface, Typeface.BOLD)
        }

        statusText = TextView(this).apply {
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, dp(4), 0, 0)
        }

        header.addView(titleView)
        header.addView(statusText)

        val viewportParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            0,
            1f
        )

        val controlsBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(10), dp(12), dp(12))
            setBackgroundColor(Color.parseColor("#111827"))
        }

        AspectMode.values().forEach { mode ->
            val button = Button(this).apply {
                text = mode.label
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTypeface(typeface, Typeface.BOLD)
                setOnClickListener { selectAspectMode(mode) }
            }
            val btnParams = LinearLayout.LayoutParams(
                0,
                dp(44),
                1f
            ).apply {
                setMargins(dp(5), 0, dp(5), 0)
            }
            aspectButtons[mode] = button
            controlsBar.addView(button, btnParams)
        }

        root.addView(header)
        root.addView(viewportView, viewportParams)
        root.addView(controlsBar)

        setContentView(root)
        selectAspectMode(AspectMode.RATIO_4_3)
    }

    override fun onResume() {
        super.onResume()
        viewportView.startRendering()
    }

    override fun onPause() {
        viewportView.stopRendering()
        super.onPause()
    }

    override fun onDestroy() {
        viewportView.stopRendering()
        engine.destroy()
        super.onDestroy()
    }

    private fun selectAspectMode(mode: AspectMode) {
        activeMode = mode
        engine.setAspectMode(mode)
        statusText.text = engine.getStatusSummary()
        updateButtonStyles()
        viewportView.invalidate()
    }

    private fun updateButtonStyles() {
        aspectButtons.forEach { (mode, button) ->
            val isSelected = (mode == activeMode)
            val background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(
                    if (isSelected) Color.parseColor("#FACC15")
                    else Color.parseColor("#1E293B")
                )
            }
            button.background = background
            button.setTextColor(
                if (isSelected) Color.parseColor("#0F172A")
                else Color.parseColor("#E2E8F0")
            )
        }
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
    }
}
