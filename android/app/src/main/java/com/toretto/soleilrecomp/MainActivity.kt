package com.toretto.soleilrecomp

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.io.File

class MainActivity : Activity() {

    private lateinit var engine: NativeEngine
    private lateinit var audioOutput: AudioOutput
    private lateinit var viewportView: ViewportView
    private lateinit var touchControlsView: TouchControlsView
    private lateinit var statusText: TextView
    private lateinit var loadRomButton: Button
    private lateinit var resetButton: Button
    private lateinit var toggleControlsButton: Button
    private lateinit var muteButton: Button

    private val aspectButtons = mutableMapOf<AspectMode, Button>()
    private var activeMode: AspectMode = AspectMode.RATIO_4_3
    private var showTouchControls = true
    private var frameTickCounter = 0

    private var touchPadMask = 0
    private var keyPadMask = 0
    private var axisPadMask = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        engine = NativeEngine()
        audioOutput = AudioOutput(44100)
        viewportView = ViewportView(this, engine, audioOutput) {
            frameTickCounter++
            if (frameTickCounter >= 100) {
                frameTickCounter = 0
                saveSramIfDirty()
            }
        }
        touchControlsView = TouchControlsView(this) { mask ->
            touchPadMask = mask
            syncPadState()
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#090D16"))
            fitsSystemWindows = true
        }

        // Cabecera compacta en 2 filas para no ocupar espacio extra en movil vertical
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setBackgroundColor(Color.parseColor("#111827"))
        }

        val headerTopRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val titleView = TextView(this).apply {
            text = "Soleil Recomp"
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(typeface, Typeface.BOLD)
        }

        muteButton = createHeaderButton("Audio", "#1E293B", "#34D399") {
            audioOutput.setMuted(!audioOutput.muted)
            updateMuteButton()
        }

        toggleControlsButton = createHeaderButton("Mandos", "#334155", "#E2E8F0") {
            showTouchControls = !showTouchControls
            updateControlsVisibility()
        }

        resetButton = createHeaderButton("Reset", "#334155", "#FACC15") {
            saveSramIfDirty()
            engine.resetGame()
            viewportView.resetTiming()
            Toast.makeText(this, "Consola reiniciada.", Toast.LENGTH_SHORT).show()
        }

        loadRomButton = createHeaderButton("Elegir ROM", "#38BDF8", "#0F172A") {
            openRomPicker()
        }

        val titleParams = LinearLayout.LayoutParams(
            0,
            LinearLayout.LayoutParams.WRAP_CONTENT,
            1f
        ).apply {
            marginEnd = dp(6)
        }

        headerTopRow.addView(titleView, titleParams)
        headerTopRow.addView(muteButton, headerBtnParams())
        headerTopRow.addView(toggleControlsButton, headerBtnParams())
        headerTopRow.addView(resetButton, headerBtnParams())
        headerTopRow.addView(loadRomButton, headerBtnParams())

        statusText = TextView(this).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(0, dp(3), 0, 0)
        }

        header.addView(headerTopRow)
        header.addView(statusText)

        val gameContainer = FrameLayout(this)
        gameContainer.addView(
            viewportView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        gameContainer.addView(
            touchControlsView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val viewportParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            0,
            1f
        )

        val controlsBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(6), dp(10), dp(8))
            setBackgroundColor(Color.parseColor("#111827"))
        }

        AspectMode.values().forEach { mode ->
            val button = Button(this).apply {
                text = mode.label
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTypeface(typeface, Typeface.BOLD)
                setOnClickListener { selectAspectMode(mode) }
            }
            val btnParams = LinearLayout.LayoutParams(
                0,
                dp(36),
                1f
            ).apply {
                setMargins(dp(4), 0, dp(4), 0)
            }
            aspectButtons[mode] = button
            controlsBar.addView(button, btnParams)
        }

        root.addView(header)
        root.addView(gameContainer, viewportParams)
        root.addView(controlsBar)

        setContentView(root)
        tryLoadSavedRom()
        selectAspectMode(AspectMode.RATIO_4_3)
        updateControlsVisibility()
        updateMuteButton()
    }

    override fun onResume() {
        super.onResume()
        audioOutput.start()
        viewportView.startRendering()
    }

    override fun onPause() {
        viewportView.stopRendering()
        audioOutput.pause()
        saveSramIfDirty()
        super.onPause()
    }

    override fun onDestroy() {
        viewportView.stopRendering()
        saveSramIfDirty()
        audioOutput.release()
        engine.destroy()
        super.onDestroy()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val bit = mapKeyCodeToPadBit(event.keyCode)
        if (bit != 0) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                keyPadMask = keyPadMask or bit
                syncPadState()
                return true
            } else if (event.action == KeyEvent.ACTION_UP) {
                keyPadMask = keyPadMask and bit.inv()
                syncPadState()
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if ((event.source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK &&
            event.action == MotionEvent.ACTION_MOVE
        ) {
            var mask = 0
            val x = event.getAxisValue(MotionEvent.AXIS_X)
            val y = event.getAxisValue(MotionEvent.AXIS_Y)
            val hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
            val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)

            if (x < -0.5f || hatX < -0.5f) mask = mask or PadBits.LEFT
            if (x > 0.5f || hatX > 0.5f) mask = mask or PadBits.RIGHT
            if (y < -0.5f || hatY < -0.5f) mask = mask or PadBits.UP
            if (y > 0.5f || hatY > 0.5f) mask = mask or PadBits.DOWN

            axisPadMask = mask
            syncPadState()
            return true
        }
        return super.dispatchGenericMotionEvent(event)
    }

    private fun mapKeyCodeToPadBit(keyCode: Int): Int = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_W -> PadBits.UP
        KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_S -> PadBits.DOWN
        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_A -> PadBits.LEFT
        KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_D -> PadBits.RIGHT
        KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_Z -> PadBits.A
        KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_X -> PadBits.B
        KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_C -> PadBits.C
        KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_ENTER -> PadBits.START
        else -> 0
    }

    private fun syncPadState() {
        engine.setPad1State(touchPadMask or keyPadMask or axisPadMask)
    }

    @Deprecated("Se usa startActivityForResult para no depender de AndroidX en Fase 3")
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
    private fun savedSramFile(): File = File(filesDir, "soleil_save.srm")

    private fun loadSavedSramIfPresent() {
        val file = savedSramFile()
        if (!file.exists() || !file.isFile) {
            return
        }
        try {
            val bytes = file.readBytes()
            if (bytes.isNotEmpty()) {
                engine.importSram(bytes)
            }
        } catch (_: Exception) {
            // Ignorar si no existe o no se pudo leer
        }
    }

    private fun saveSramIfDirty() {
        if (!engine.isRomLoaded() || !engine.isSramDirty()) {
            return
        }
        try {
            val data = engine.exportSram() ?: return
            savedSramFile().writeBytes(data)
            engine.clearSramDirty()
        } catch (_: Exception) {
            // Reintentara en el siguiente ciclo o en onPause
        }
    }

    private fun tryLoadSavedRom() {
        val file = savedRomFile()
        if (!file.exists() || !file.isFile) {
            return
        }
        try {
            val bytes = file.readBytes()
            val error = engine.loadRom(bytes)
            if (error == null) {
                loadSavedSramIfPresent()
                viewportView.resetTiming()
                updateUiState()
            }
        } catch (_: Exception) {
            // El usuario podra volver a elegir la ROM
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

            savedRomFile().writeBytes(bytes)
            loadSavedSramIfPresent()
            viewportView.resetTiming()
            updateUiState()
            updateControlsVisibility()
            Toast.makeText(this, "ROM cargada con audio y guardado SRAM.", Toast.LENGTH_SHORT).show()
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
        val loaded = engine.isRomLoaded()
        loadRomButton.text = if (loaded) "ROM" else "Elegir ROM"
        resetButton.visibility = if (loaded) View.VISIBLE else View.GONE
        toggleControlsButton.visibility = if (loaded) View.VISIBLE else View.GONE
        muteButton.visibility = if (loaded) View.VISIBLE else View.GONE
    }

    private fun updateControlsVisibility() {
        val visible = engine.isRomLoaded() && showTouchControls
        touchControlsView.visibility = if (visible) View.VISIBLE else View.GONE
        toggleControlsButton.text = if (showTouchControls) "Ocultar" else "Mandos"
    }

    private fun updateMuteButton() {
        muteButton.text = if (audioOutput.muted) "Mute" else "Audio"
        muteButton.setTextColor(
            Color.parseColor(if (audioOutput.muted) "#F87171" else "#34D399")
        )
    }

    private fun updateButtonStyles() {
        aspectButtons.forEach { (mode, button) ->
            val isSelected = (mode == activeMode)
            button.background = GradientDrawable().apply {
                cornerRadius = dp(9).toFloat()
                setColor(
                    if (isSelected) Color.parseColor("#FACC15")
                    else Color.parseColor("#1E293B")
                )
            }
            button.setTextColor(
                if (isSelected) Color.parseColor("#0F172A")
                else Color.parseColor("#E2E8F0")
            )
        }
    }

    private fun createHeaderButton(label: String, bgHex: String, fgHex: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            minWidth = 0
            minimumWidth = 0
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(9), 0, dp(9), 0)
            setTextColor(Color.parseColor(fgHex))
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(Color.parseColor(bgHex))
            }
            setOnClickListener { onClick() }
        }
    }

    private fun headerBtnParams(): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            dp(32)
        ).apply {
            marginStart = dp(5)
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
