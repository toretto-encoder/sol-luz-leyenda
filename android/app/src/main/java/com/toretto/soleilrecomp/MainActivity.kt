package com.toretto.soleilrecomp

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.io.File

class MainActivity : Activity() {

    private lateinit var engine: NativeEngine
    private lateinit var viewportView: ViewportView
    private lateinit var statusText: TextView
    private lateinit var loadRomButton: Button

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
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(8))
            setBackgroundColor(Color.parseColor("#111827"))
        }

        val headerInfo = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        val titleView = TextView(this).apply {
            text = "Soleil Recomp — Fase 1 (ROM + VDP 4:3)"
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTypeface(typeface, Typeface.BOLD)
        }

        statusText = TextView(this).apply {
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(3), 0, 0)
        }

        headerInfo.addView(titleView)
        headerInfo.addView(statusText)

        loadRomButton = Button(this).apply {
            text = "Elegir ROM"
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(14), 0, dp(14), 0)
            setTextColor(Color.parseColor("#0F172A"))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#38BDF8"))
            }
            setOnClickListener { openRomPicker() }
        }

        val infoParams = LinearLayout.LayoutParams(
            0,
            LinearLayout.LayoutParams.WRAP_CONTENT,
            1f
        ).apply {
            marginEnd = dp(10)
        }

        val romBtnParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            dp(40)
        )

        header.addView(headerInfo, infoParams)
        header.addView(loadRomButton, romBtnParams)

        val viewportParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            0,
            1f
        )

        val controlsBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(8), dp(12), dp(10))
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
                dp(42),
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
        tryLoadSavedRom()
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

    @Deprecated("Se usa startActivityForResult para no depender de AndroidX en Fase 1")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_PICK_ROM && resultCode == RESULT_OK) {
            val uri = data?.data
            if (uri != null) {
                importRomFromUri(uri)
            }
        }
    }

    private fun openRomPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        startActivityForResult(intent, REQUEST_PICK_ROM)
    }

    private fun savedRomFile(): File = File(filesDir, "soleil_local_rom.bin")

    private fun tryLoadSavedRom() {
        val file = savedRomFile()
        if (!file.exists() || !file.isFile) {
            return
        }
        try {
            val bytes = file.readBytes()
            val error = engine.loadRom(bytes)
            if (error == null) {
                updateUiState()
            }
        } catch (_: Exception) {
            // Si el archivo guardado estaba corrupto, el usuario podra elegirlo de nuevo.
        }
    }

    private fun importRomFromUri(uri: Uri) {
        try {
            val bytes = contentResolver.openInputStream(uri)?.use { input ->
                input.readBytes()
            }
            if (bytes == null || bytes.isEmpty()) {
                Toast.makeText(this, "No se pudo leer el archivo elegido.", Toast.LENGTH_LONG).show()
                return
            }

            val error = engine.loadRom(bytes)
            if (error != null) {
                Toast.makeText(this, error, Toast.LENGTH_LONG).show()
                return
            }

            // Guardar copia privada en la app para recordar la ROM en proximos inicios
            savedRomFile().writeBytes(bytes)
            updateUiState()
            viewportView.invalidate()
            Toast.makeText(this, "ROM cargada y verificada correctamente.", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Error al abrir la ROM: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun selectAspectMode(mode: AspectMode) {
        activeMode = mode
        engine.setAspectMode(mode)
        updateUiState()
        updateButtonStyles()
        viewportView.invalidate()
    }

    private fun updateUiState() {
        statusText.text = engine.getStatusSummary()
        loadRomButton.text = if (engine.isRomLoaded()) "Cambiar ROM" else "Elegir ROM"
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

    companion object {
        private const val REQUEST_PICK_ROM = 1001
    }
}
