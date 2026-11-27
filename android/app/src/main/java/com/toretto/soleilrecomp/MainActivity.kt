package com.toretto.soleilrecomp

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.io.File

class MainActivity : Activity() {

    private lateinit var engine: NativeEngine
    private lateinit var audioOutput: AudioOutput
    private lateinit var rootLayout: LinearLayout
    private lateinit var headerLayout: LinearLayout
    private lateinit var controlsBar: LinearLayout
    private lateinit var viewportView: ViewportView
    private lateinit var touchControlsView: TouchControlsView
    private lateinit var statusText: TextView
    private lateinit var loadRomButton: Button
    private lateinit var resetButton: Button
    private lateinit var toggleControlsButton: Button
    private lateinit var muteButton: Button
    private lateinit var fullscreenButton: Button
    private lateinit var exitFullscreenButton: Button

    private val aspectButtons = mutableMapOf<AspectMode, Button>()
    private var activeMode: AspectMode = AspectMode.RATIO_4_3
    private var showTouchControls = true
    private var isFullscreen = false
    private var frameTickCounter = 0

    @Volatile
    private var lastReportedFrameW = -1

    private val sramFileLock = Any()

    private var touchPadMask = 0
    private var keyPadMask = 0
    private var axisPadMask = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        engine = NativeEngine()
        audioOutput = AudioOutput(44100)
        viewportView = ViewportView(this, engine, audioOutput) { currentW ->
            if (currentW != lastReportedFrameW) {
                lastReportedFrameW = currentW
                val summary = viewportView.withEngineLock { engine.getStatusSummary() }
                runOnUiThread {
                    statusText.text = summary
                }
            }
            frameTickCounter++
            if (frameTickCounter >= 100) {
                frameTickCounter = 0
                saveSramIfDirty()
            }
        }
        viewportView.setOnTouchListener { _, event ->
            val loaded = viewportView.withEngineLock { engine.isRomLoaded() }
            if (event.actionMasked == MotionEvent.ACTION_DOWN &&
                loaded &&
                !showTouchControls
            ) {
                showTouchControls = true
                updateControlsVisibility()
                true
            } else {
                false
            }
        }
        touchControlsView = TouchControlsView(this) { mask ->
            touchPadMask = mask
            syncPadState()
        }

        rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#090D16"))
            fitsSystemWindows = true
        }

        // Cabecera compacta en 2 filas para no ocupar espacio extra en movil vertical
        headerLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setBackgroundColor(Color.parseColor("#111827"))
        }

        val headerTopRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val titleView = TextView(this).apply {
            text = "Soleil Recomp 4M"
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
            viewportView.withEngineLock {
                engine.resetGame()
            }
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
            marginEnd = dp(4)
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

        headerLayout.addView(headerTopRow)
        headerLayout.addView(statusText)

        exitFullscreenButton = Button(this).apply {
            text = "Menú"
            isAllCaps = false
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            setTextColor(Color.parseColor("#E2E8F0"))
            alpha = 0.65f
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(Color.parseColor("#CC111827"))
                setStroke(dp(1), Color.parseColor("#6694A3B8"))
            }
            visibility = View.GONE
            setOnClickListener { setFullscreen(false) }
        }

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
        gameContainer.addView(
            exitFullscreenButton,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                dp(28),
                Gravity.TOP or Gravity.END
            ).apply {
                topMargin = dp(10)
                marginEnd = dp(10)
            }
        )

        val viewportParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            0,
            1f
        )

        controlsBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(6), dp(10), dp(8))
            setBackgroundColor(Color.parseColor("#111827"))
        }

        AspectMode.values().forEach { mode ->
            val button = Button(this).apply {
                text = mode.label
                isAllCaps = false
                minWidth = 0
                minimumWidth = 0
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTypeface(typeface, Typeface.BOLD)
                setOnClickListener { selectAspectMode(mode) }
            }
            val btnParams = LinearLayout.LayoutParams(
                0,
                dp(36),
                1f
            ).apply {
                setMargins(dp(3), 0, dp(3), 0)
            }
            aspectButtons[mode] = button
            controlsBar.addView(button, btnParams)
        }

        fullscreenButton = Button(this).apply {
            text = "Full"
            isAllCaps = false
            minWidth = 0
            minimumWidth = 0
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.parseColor("#0F172A"))
            background = GradientDrawable().apply {
                cornerRadius = dp(9).toFloat()
                setColor(Color.parseColor("#38BDF8"))
            }
            setOnClickListener { setFullscreen(true) }
        }
        val fullBtnParams = LinearLayout.LayoutParams(
            0,
            dp(36),
            1f
        ).apply {
            setMargins(dp(3), 0, dp(3), 0)
        }
        controlsBar.addView(fullscreenButton, fullBtnParams)

        rootLayout.addView(headerLayout)
        rootLayout.addView(gameContainer, viewportParams)
        rootLayout.addView(controlsBar)

        setContentView(rootLayout)
        tryLoadSavedRom()
        selectAspectMode(loadSavedAspectMode(), persist = false)
        updateControlsVisibility()
        updateMuteButton()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && isFullscreen) {
            applySystemBarsVisibility(true)
        }
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (isFullscreen) {
            setFullscreen(false)
            return
        }
        super.onBackPressed()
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
        viewportView.withEngineLock {
            engine.destroy()
        }
        super.onDestroy()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val fromGamepad = (event.source and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
            (event.source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
        if (event.action == KeyEvent.ACTION_DOWN && fromGamepad &&
            event.keyCode != KeyEvent.KEYCODE_BACK &&
            event.keyCode != KeyEvent.KEYCODE_VOLUME_UP &&
            event.keyCode != KeyEvent.KEYCODE_VOLUME_DOWN
        ) {
            hideTouchControlsOnPhysicalInput()
        }

        if (event.keyCode == KeyEvent.KEYCODE_BUTTON_SELECT) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                hideTouchControlsOnPhysicalInput()
                setFullscreen(!isFullscreen)
            }
            return true
        }
        val bit = mapKeyCodeToPadBit(event.keyCode)
        if (bit != 0) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                hideTouchControlsOnPhysicalInput()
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

            if (mask != 0) {
                hideTouchControlsOnPhysicalInput()
            }
            axisPadMask = mask
            syncPadState()
            return true
        }
        return super.dispatchGenericMotionEvent(event)
    }

    private fun hideTouchControlsOnPhysicalInput() {
        if (showTouchControls) {
            showTouchControls = false
            touchPadMask = 0
            touchControlsView.clearTouchState()
            updateControlsVisibility()
        }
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
        viewportView.setPad1State(touchPadMask or keyPadMask or axisPadMask)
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
            val bytes = synchronized(sramFileLock) { file.readBytes() }
            if (bytes.isNotEmpty()) {
                viewportView.withEngineLock {
                    engine.importSram(bytes)
                }
            }
        } catch (_: Exception) {
            // Ignorar si no existe o no se pudo leer
        }
    }

    private fun saveSramIfDirty() {
        val data = viewportView.withEngineLock {
            if (!engine.isRomLoaded() || !engine.isSramDirty()) {
                return@withEngineLock null
            }
            engine.exportSram()
        } ?: return
        try {
            synchronized(sramFileLock) {
                savedSramFile().writeBytes(data)
            }
            viewportView.withEngineLock {
                engine.clearSramDirty()
            }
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
            val error = viewportView.withEngineLock { engine.loadRom(bytes) }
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

            val error = viewportView.withEngineLock { engine.loadRom(bytes) }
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

    private fun loadSavedAspectMode(): AspectMode {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val savedId = prefs.getInt(KEY_ASPECT_MODE, AspectMode.RATIO_4_3.id)
        return AspectMode.values().firstOrNull { it.id == savedId } ?: AspectMode.RATIO_4_3
    }

    private fun selectAspectMode(mode: AspectMode, persist: Boolean = true) {
        activeMode = mode
        if (persist) {
            getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .edit()
                .putInt(KEY_ASPECT_MODE, mode.id)
                .apply()
        }
        lastReportedFrameW = viewportView.withEngineLock {
            engine.setAspectMode(mode)
            engine.getFrameWidth()
        }
        updateUiState()
        updateButtonStyles()
        viewportView.invalidate()
    }

    private fun setFullscreen(enabled: Boolean) {
        isFullscreen = enabled
        headerLayout.visibility = if (enabled) View.GONE else View.VISIBLE
        controlsBar.visibility = if (enabled) View.GONE else View.VISIBLE
        exitFullscreenButton.visibility = if (enabled) View.VISIBLE else View.GONE

        rootLayout.fitsSystemWindows = !enabled
        if (enabled) {
            rootLayout.setPadding(0, 0, 0, 0)
        }
        applySystemBarsVisibility(enabled)
        rootLayout.requestApplyInsets()
        viewportView.invalidate()
    }

    @Suppress("DEPRECATION")
    private fun applySystemBarsVisibility(hideBars: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = if (hideBars) {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                } else {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
                }
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(!hideBars)
            val controller = window.insetsController
            if (hideBars) {
                controller?.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                controller?.systemBarsBehavior =
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            } else {
                controller?.show(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
            }
        } else {
            window.decorView.systemUiVisibility = if (hideBars) {
                (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or View.SYSTEM_UI_FLAG_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION)
            } else {
                View.SYSTEM_UI_FLAG_VISIBLE
            }
        }
    }

    private fun updateUiState() {
        val (summary, loaded) = viewportView.withEngineLock {
            engine.getStatusSummary() to engine.isRomLoaded()
        }
        statusText.text = summary
        loadRomButton.text = if (loaded) "ROM" else "Elegir ROM"
        resetButton.visibility = if (loaded) View.VISIBLE else View.GONE
        toggleControlsButton.visibility = if (loaded) View.VISIBLE else View.GONE
        muteButton.visibility = if (loaded) View.VISIBLE else View.GONE
    }

    private fun updateControlsVisibility() {
        val visible = viewportView.withEngineLock { engine.isRomLoaded() } && showTouchControls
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
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(7), 0, dp(7), 0)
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
            marginStart = dp(4)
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
        private const val PREFS_NAME = "soleil_prefs"
        private const val KEY_ASPECT_MODE = "aspect_mode"
    }
}
