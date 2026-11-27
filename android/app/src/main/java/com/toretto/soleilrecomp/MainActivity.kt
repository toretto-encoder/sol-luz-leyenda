package com.toretto.soleilrecomp

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.TextUtils
import android.util.DisplayMetrics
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
    private lateinit var remapButton: Button
    private lateinit var toggleControlsButton: Button
    private lateinit var muteButton: Button
    private lateinit var fullscreenButton: Button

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

    private var customKeyA = KEY_UNSET
    private var customKeyB = KEY_UNSET
    private var customKeyC = KEY_UNSET
    private var customKeyStart = KEY_UNSET
    private var customKeyMenu = KEY_UNSET

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        loadButtonBindings()
        showTouchControls = !hasPhysicalGamepad()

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

        // Cabecera compacta en 2 filas (solo visible cuando se abre el menu con Select/Atras)
        headerLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            setBackgroundColor(Color.parseColor("#111827"))
        }

        val headerTopRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val titleView = TextView(this).apply {
            text = "Soleil 4N"
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(typeface, Typeface.BOLD)
        }

        muteButton = createHeaderButton("Audio", "#1E293B", "#34D399") {
            audioOutput.setMuted(!audioOutput.muted)
            updateMuteButton()
        }

        remapButton = createHeaderButton("Botones", "#334155", "#38BDF8") {
            openButtonRemapMenu()
        }

        toggleControlsButton = createHeaderButton("Táctil", "#334155", "#E2E8F0") {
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
        headerTopRow.addView(remapButton, headerBtnParams())
        headerTopRow.addView(toggleControlsButton, headerBtnParams())
        headerTopRow.addView(resetButton, headerBtnParams())
        headerTopRow.addView(loadRomButton, headerBtnParams())

        statusText = TextView(this).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setPadding(0, dp(3), 0, 0)
        }

        headerLayout.addView(headerTopRow)
        headerLayout.addView(statusText)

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

        // Arrancar en pantalla completa automaticamente cuando ya hay ROM cargada
        if (viewportView.withEngineLock { engine.isRomLoaded() }) {
            setFullscreen(true)
        }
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

        val isMenuKey = if (customKeyMenu != KEY_UNSET) {
            event.keyCode == customKeyMenu || event.keyCode == KeyEvent.KEYCODE_MENU
        } else {
            event.keyCode == KeyEvent.KEYCODE_BUTTON_SELECT || event.keyCode == KeyEvent.KEYCODE_MENU
        }
        if (isMenuKey) {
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

    private fun hasPhysicalGamepad(): Boolean {
        for (id in InputDevice.getDeviceIds()) {
            val dev = InputDevice.getDevice(id) ?: continue
            if ((dev.sources and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD) {
                return true
            }
        }
        return false
    }

    private fun hasSixButtonGamepad(): Boolean {
        for (id in InputDevice.getDeviceIds()) {
            val dev = InputDevice.getDevice(id) ?: continue
            if ((dev.sources and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD) {
                val hasC = dev.hasKeys(KeyEvent.KEYCODE_BUTTON_C)
                if (hasC.isNotEmpty() && hasC[0]) {
                    return true
                }
            }
        }
        return false
    }

    private fun hideTouchControlsOnPhysicalInput() {
        if (showTouchControls) {
            showTouchControls = false
            touchPadMask = 0
            touchControlsView.clearTouchState()
            updateControlsVisibility()
        }
    }

    private fun mapKeyCodeToPadBit(keyCode: Int): Int {
        // Cruceta y teclado direccional siempre activos
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_W -> return PadBits.UP
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_S -> return PadBits.DOWN
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_A -> return PadBits.LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_D -> return PadBits.RIGHT
            KeyEvent.KEYCODE_ENTER -> return PadBits.START
            KeyEvent.KEYCODE_Z -> return PadBits.A
            KeyEvent.KEYCODE_X -> return PadBits.B
            KeyEvent.KEYCODE_C -> return PadBits.C
        }

        // Start personalizado o por defecto
        if (customKeyStart != KEY_UNSET) {
            if (keyCode == customKeyStart) return PadBits.START
        } else if (keyCode == KeyEvent.KEYCODE_BUTTON_START) {
            return PadBits.START
        }

        // Botones A, B y C: si el usuario los mapeo manualmente, respetar su mapeo sin colisiones
        val hasCustomAbc = (customKeyA != KEY_UNSET || customKeyB != KEY_UNSET || customKeyC != KEY_UNSET)
        if (hasCustomAbc) {
            if (keyCode == customKeyA) return PadBits.A
            if (keyCode == customKeyB) return PadBits.B
            if (keyCode == customKeyC) return PadBits.C
            // Para cualquier boton de A/B/C aun no personalizado, usar su valor por defecto si no choca
            if (customKeyA == KEY_UNSET && isDefaultA(keyCode)) return PadBits.A
            if (customKeyB == KEY_UNSET && isDefaultB(keyCode)) return PadBits.B
            if (customKeyC == KEY_UNSET && isDefaultC(keyCode)) return PadBits.C
            return 0
        }

        if (isDefaultA(keyCode)) return PadBits.A
        if (isDefaultB(keyCode)) return PadBits.B
        if (isDefaultC(keyCode)) return PadBits.C
        return 0
    }

    private fun isDefaultA(keyCode: Int): Boolean {
        return if (hasSixButtonGamepad()) {
            keyCode == KeyEvent.KEYCODE_BUTTON_A
        } else {
            keyCode == KeyEvent.KEYCODE_BUTTON_X || keyCode == KeyEvent.KEYCODE_BUTTON_Y
        }
    }

    private fun isDefaultB(keyCode: Int): Boolean {
        return if (hasSixButtonGamepad()) {
            keyCode == KeyEvent.KEYCODE_BUTTON_B
        } else {
            keyCode == KeyEvent.KEYCODE_BUTTON_A
        }
    }

    private fun isDefaultC(keyCode: Int): Boolean {
        return if (hasSixButtonGamepad()) {
            keyCode == KeyEvent.KEYCODE_BUTTON_C || keyCode == KeyEvent.KEYCODE_BUTTON_R1
        } else {
            keyCode == KeyEvent.KEYCODE_BUTTON_B ||
                keyCode == KeyEvent.KEYCODE_BUTTON_C ||
                keyCode == KeyEvent.KEYCODE_BUTTON_R1
        }
    }

    private fun loadButtonBindings() {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        customKeyA = prefs.getInt(KEY_BIND_A, KEY_UNSET)
        customKeyB = prefs.getInt(KEY_BIND_B, KEY_UNSET)
        customKeyC = prefs.getInt(KEY_BIND_C, KEY_UNSET)
        customKeyStart = prefs.getInt(KEY_BIND_START, KEY_UNSET)
        customKeyMenu = prefs.getInt(KEY_BIND_MENU, KEY_UNSET)
    }

    private fun saveButtonBindings() {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .edit()
            .putInt(KEY_BIND_A, customKeyA)
            .putInt(KEY_BIND_B, customKeyB)
            .putInt(KEY_BIND_C, customKeyC)
            .putInt(KEY_BIND_START, customKeyStart)
            .putInt(KEY_BIND_MENU, customKeyMenu)
            .apply()
    }

    private fun keyLabel(code: Int, defaultLabel: String): String {
        if (code == KEY_UNSET) {
            return defaultLabel
        }
        return KeyEvent.keyCodeToString(code)
            .removePrefix("KEYCODE_")
            .replace("BUTTON_", "")
    }

    private fun openButtonRemapMenu() {
        keyPadMask = 0
        syncPadState()

        val items = arrayOf(
            "Configurar A → B → C paso a paso",
            "Botón A: ${keyLabel(customKeyA, "Auto")}",
            "Botón B: ${keyLabel(customKeyB, "Auto")}",
            "Botón C: ${keyLabel(customKeyC, "Auto")}",
            "Botón Start: ${keyLabel(customKeyStart, "START")}",
            "Abrir/Cerrar Menú: ${keyLabel(customKeyMenu, "SELECT")}",
            "Restablecer botones por defecto"
        )

        AlertDialog.Builder(this)
            .setTitle("Mapear botones físicos")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> captureAbcWizard(0)
                    1 -> captureSingleButton("Botón A (Mega Drive)") { code ->
                        assignCustomKey(SLOT_A, code)
                    }
                    2 -> captureSingleButton("Botón B (Mega Drive)") { code ->
                        assignCustomKey(SLOT_B, code)
                    }
                    3 -> captureSingleButton("Botón C (Mega Drive)") { code ->
                        assignCustomKey(SLOT_C, code)
                    }
                    4 -> captureSingleButton("Botón Start") { code ->
                        assignCustomKey(SLOT_START, code)
                    }
                    5 -> captureSingleButton("Abrir / Cerrar Menú") { code ->
                        assignCustomKey(SLOT_MENU, code)
                    }
                    6 -> {
                        customKeyA = KEY_UNSET
                        customKeyB = KEY_UNSET
                        customKeyC = KEY_UNSET
                        customKeyStart = KEY_UNSET
                        customKeyMenu = KEY_UNSET
                        saveButtonBindings()
                        Toast.makeText(this, "Botones restablecidos por defecto.", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    private fun captureAbcWizard(step: Int) {
        when (step) {
            0 -> captureSingleButton("Paso 1/3: Pulsa el botón A") { code ->
                assignCustomKey(SLOT_A, code, showToast = false)
                captureAbcWizard(1)
            }
            1 -> captureSingleButton("Paso 2/3: Pulsa el botón B") { code ->
                assignCustomKey(SLOT_B, code, showToast = false)
                captureAbcWizard(2)
            }
            2 -> captureSingleButton("Paso 3/3: Pulsa el botón C") { code ->
                assignCustomKey(SLOT_C, code, showToast = false)
                Toast.makeText(this, "Botones A, B y C guardados.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun assignCustomKey(slot: Int, keyCode: Int, showToast: Boolean = true) {
        if (customKeyA == keyCode) customKeyA = KEY_UNSET
        if (customKeyB == keyCode) customKeyB = KEY_UNSET
        if (customKeyC == keyCode) customKeyC = KEY_UNSET
        if (customKeyStart == keyCode) customKeyStart = KEY_UNSET
        if (customKeyMenu == keyCode) customKeyMenu = KEY_UNSET

        when (slot) {
            SLOT_A -> customKeyA = keyCode
            SLOT_B -> customKeyB = keyCode
            SLOT_C -> customKeyC = keyCode
            SLOT_START -> customKeyStart = keyCode
            SLOT_MENU -> customKeyMenu = keyCode
        }
        saveButtonBindings()
        if (showToast) {
            Toast.makeText(
                this,
                "Asignado: ${keyLabel(keyCode, "")}",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun captureSingleButton(title: String, onCaptured: (Int) -> Unit) {
        val dialog = AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage("Pulsa ahora el botón físico de tu consola.\n(Atrás para cancelar)")
            .setNegativeButton("Cancelar", null)
            .create()

        dialog.setOnKeyListener { dlg, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount != 0) {
                return@setOnKeyListener false
            }
            if (keyCode == KeyEvent.KEYCODE_BACK) {
                dlg.dismiss()
                return@setOnKeyListener true
            }
            if (keyCode == KeyEvent.KEYCODE_VOLUME_UP ||
                keyCode == KeyEvent.KEYCODE_VOLUME_DOWN ||
                keyCode == KeyEvent.KEYCODE_POWER ||
                keyCode == KeyEvent.KEYCODE_HOME ||
                keyCode == KeyEvent.KEYCODE_DPAD_UP ||
                keyCode == KeyEvent.KEYCODE_DPAD_DOWN ||
                keyCode == KeyEvent.KEYCODE_DPAD_LEFT ||
                keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
            ) {
                return@setOnKeyListener false
            }
            dlg.dismiss()
            onCaptured(keyCode)
            true
        }
        dialog.show()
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
            setFullscreen(true)
            Toast.makeText(this, "ROM cargada. Pulsa Select para abrir el menú.", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Error al abrir la ROM: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun detectConsoleAspectMode(): AspectMode {
        val (rawW, rawH) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.maximumWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(dm)
            dm.widthPixels to dm.heightPixels
        }
        val longSide = maxOf(rawW, rawH).toFloat()
        val shortSide = minOf(rawW, rawH).coerceAtLeast(1).toFloat()
        val screenRatio = longSide / shortSide

        return when {
            screenRatio <= 1.07f -> AspectMode.RATIO_1_1   // ej. Anbernic RG Rotate (720x720)
            screenRatio <= 1.24f -> AspectMode.RATIO_8_7   // ej. Retroid Pocket Classic (1240x1080)
            screenRatio <= 1.50f -> AspectMode.RATIO_4_3   // ej. consolas 4:3
            else -> AspectMode.RATIO_16_9                  // ej. consolas y moviles panoramicos
        }
    }

    private fun loadSavedAspectMode(): AspectMode {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val savedId = prefs.getInt(KEY_ASPECT_MODE_V2, KEY_UNSET)
        if (savedId != KEY_UNSET) {
            AspectMode.values().firstOrNull { it.id == savedId }?.let { return it }
        }
        return detectConsoleAspectMode()
    }

    private fun selectAspectMode(mode: AspectMode, persist: Boolean = true) {
        activeMode = mode
        if (persist) {
            getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .edit()
                .putInt(KEY_ASPECT_MODE_V2, mode.id)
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

        rootLayout.fitsSystemWindows = !enabled
        if (enabled) {
            rootLayout.setPadding(0, 0, 0, 0)
        } else {
            updateUiState()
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
        remapButton.visibility = if (loaded) View.VISIBLE else View.GONE
        toggleControlsButton.visibility = if (loaded) View.VISIBLE else View.GONE
        muteButton.visibility = if (loaded) View.VISIBLE else View.GONE
    }

    private fun updateControlsVisibility() {
        val visible = viewportView.withEngineLock { engine.isRomLoaded() } && showTouchControls
        touchControlsView.visibility = if (visible) View.VISIBLE else View.GONE
        toggleControlsButton.text = if (showTouchControls) "Ocultar" else "Táctil"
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
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(6), 0, dp(6), 0)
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
            dp(30)
        ).apply {
            marginStart = dp(3)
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
        private const val KEY_ASPECT_MODE_V2 = "aspect_mode_v2"
        private const val KEY_BIND_A = "bind_a"
        private const val KEY_BIND_B = "bind_b"
        private const val KEY_BIND_C = "bind_c"
        private const val KEY_BIND_START = "bind_start"
        private const val KEY_BIND_MENU = "bind_menu"
        private const val KEY_UNSET = -1

        private const val SLOT_A = 0
        private const val SLOT_B = 1
        private const val SLOT_C = 2
        private const val SLOT_START = 3
        private const val SLOT_MENU = 4
    }
}
