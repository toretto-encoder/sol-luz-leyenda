package com.toretto.soleilrecomp

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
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
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.zip.ZipInputStream

class MainActivity : Activity() {

    private lateinit var engine: NativeEngine
    private lateinit var audioOutput: AudioOutput
    private lateinit var bsoPlayer: BsoPlayer
    private lateinit var launcherMusicPlayer: LauncherMusicPlayer
    private lateinit var saveStateManager: SaveStateManager
    private lateinit var hapticManager: HapticFeedbackManager
    private lateinit var achievementManager: AchievementManager

    private lateinit var rootFrame: FrameLayout
    private lateinit var gameRootLayout: FrameLayout
    private lateinit var launcherOverlay: FrameLayout
    private lateinit var grimoireOverlay: FrameLayout
    private lateinit var grimoireCard: LinearLayout
    private lateinit var headerMedallionView: ImageView
    private lateinit var viewportView: ViewportView
    private lateinit var touchControlsView: TouchControlsView

    private lateinit var titleView: TextView
    private lateinit var bgmBannerText: TextView
    private lateinit var statusText: TextView
    private lateinit var inGameMenuHintView: TextView
    private lateinit var resumeGameButton: Button
    private lateinit var saveStatesButton: Button
    private lateinit var gameControlsButton: Button
    private lateinit var debugButton: Button
    private lateinit var cheatsButton: Button
    private lateinit var resetButton: Button
    private lateinit var bsoButton: Button
    private lateinit var returnLauncherButton: Button
    private lateinit var aspectMenuButton: Button
    private lateinit var achievementsMenuButton: Button
    private lateinit var filterMenuButton: Button
    private lateinit var hapticMenuButton: Button
    private lateinit var continueSessionButton: Button
    private lateinit var globalControlsButton: Button
    private lateinit var launcherAchievementsButton: Button
    private lateinit var launcherProfileButton: Button
    private lateinit var launcherBackupButton: Button
    private lateinit var launcherMusicButton: Button
    private lateinit var launcherExitButton: Button
    private lateinit var achievementBannerView: TextView
    private var hideBannerRunnable: Runnable? = null

    private val launcherCards = mutableMapOf<GameSlot, LauncherCardViews>()

    private var activeSlot: GameSlot = GameSlot.SOLEIL
    private var suspendedSessionSlot: GameSlot? = null
    private var pendingRomPickerSlot: GameSlot = GameSlot.SOLEIL
    private var pendingBsoPickerSlot: GameSlot = GameSlot.SOLEIL
    private var selectedLauncherIndex: Int = 0
    private var launcherFocusZone: Int = LAUNCHER_ZONE_CARDS
    private var launcherFooterIndex: Int = 0
    private var grimoireRow: Int = 0
    private var grimoireCol: Int = 0
    private var grimoireAxisNavCode: Int = 0
    private var isLauncherVisible: Boolean = true
    private var lastLauncherWide: Boolean = false

    private var activeMode: AspectMode = AspectMode.RATIO_4_3
    private var aspectAutoMode: Boolean = true
    private var activeVisualFilter: VisualFilterMode = VisualFilterMode.NONE
    private var activeHapticIntensity: HapticIntensity = HapticIntensity.MEDIUM
    private var showTouchControls = true
    @Volatile
    private var isFullscreen = false
    private var frameTickCounter = 0

    @Volatile
    private var lastReportedFrameW = -1

    @Volatile
    private var lastReportedRoomId = Int.MIN_VALUE
    private var lastReportedBgmId = Int.MIN_VALUE
    @Volatile
    private var lastReportedInGameMenuMode = 0

    @Volatile
    private var currentGameHasSixButton = false

    @Volatile
    private var lastEngineBgmMuted = false

    private var lastReportedNativeSaveSlot = -1
    private val sramFileLock = Any()
    private val sramIoExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "SoleilSramIO").apply { isDaemon = true }
    }

    private var touchPadMask = 0
    private var keyPadMask = 0
    private var axisPadMask = 0
    private var launcherAxisNavDir = 0
    private var debugL2AxisPressed = false
    private var debugR2AxisPressed = false
    private var lastDebugRoomStepMs = 0L
    private var debugRoomToast: Toast? = null

    private var customKeyA = KEY_UNSET
    private var customKeyB = KEY_UNSET
    private var customKeyC = KEY_UNSET
    private var customKeyX = KEY_UNSET
    private var customKeyY = KEY_UNSET
    private var customKeyZ = KEY_UNSET
    private var customKeyMode = KEY_UNSET
    private var customKeyStart = KEY_UNSET
    private var customKeyMenu = KEY_UNSET

    private val gameActionOverrides = mutableMapOf<GameSlot, MutableMap<Int, Int>>()

    private data class GameActionSpec(val padBit: Int, val label: String, val defaultButtonName: String)

    private data class LauncherCardViews(
        val container: LinearLayout,
        val medallionView: ImageView,
        val auraView: View,
        val statusView: TextView,
        val playButton: Button,
        val bsoButton: Button
    )

    private data class SoleilWarpTarget(val roomId: Int, val label: String)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        saveStateManager = SaveStateManager(this)
        launcherMusicPlayer = LauncherMusicPlayer(this)
        hapticManager = HapticFeedbackManager(this)
        achievementManager = AchievementManager(this)
        achievementManager.setOnAchievementUnlockedListener { def, _ ->
            runOnUiThread {
                showAchievementBanner(def)
                updateButtonStyles()
                if (isLauncherVisible) {
                    refreshLauncherCards()
                }
            }
        }
        loadButtonBindings()
        showTouchControls = !hasPhysicalGamepad()

        engine = NativeEngine()
        audioOutput = AudioOutput(44100)
        bsoPlayer = BsoPlayer(this)
        viewportView = ViewportView(this, engine, audioOutput) { currentW ->
            if (currentW != lastReportedFrameW) {
                lastReportedFrameW = currentW
                val summary = viewportView.withEngineLock { engine.getStatusSummary() }
                runOnUiThread {
                    statusText.text = summary
                }
            }
            if (bsoPlayer.isSlotSupported(activeSlot)) {
                syncBsoFromEngineFrame()
            }
            frameTickCounter++
            if (frameTickCounter % 2 == 0 && hapticManager.intensity != HapticIntensity.OFF) {
                var telemetry = 0L
                var hRoomId = 0
                viewportView.withEngineLock {
                    telemetry = engine.getHapticTelemetry()
                    hRoomId = engine.getDebugCurrentRoom()
                }
                hapticManager.onTelemetrySample(telemetry, hRoomId, false)
            }
            if (frameTickCounter % 8 == 0) {
                val hintMode = viewportView.withEngineLock { engine.getInGameMenuHintMode() }
                if (hintMode != lastReportedInGameMenuMode) {
                    lastReportedInGameMenuMode = hintMode
                    runOnUiThread {
                        updateInGameMenuHint(hintMode)
                    }
                }
            }
            if (frameTickCounter % 10 == 0) {
                var curRoom = lastReportedRoomId
                var curBgm = lastReportedBgmId
                var nativeSlot = -1
                var newlyUnlocked: IntArray = IntArray(0)
                viewportView.withEngineLock {
                    if (!isFullscreen) {
                        curRoom = engine.getDebugCurrentRoom()
                        curBgm = engine.getCurrentBgmId()
                    }
                    nativeSlot = engine.getActiveNativeSaveSlot()
                    newlyUnlocked = engine.drainUnlockedAchievements()
                }
                if (!isFullscreen && (curRoom != lastReportedRoomId || curBgm != lastReportedBgmId)) {
                    lastReportedRoomId = curRoom
                    lastReportedBgmId = curBgm
                    runOnUiThread {
                        updateTitleWithRoom(curRoom)
                    }
                }
                val slotIsTainted = nativeSlot in 0..3 &&
                    achievementManager.isSramSlotTainted(activeSlot, nativeSlot)
                achievementManager.setActiveNativeSlotTainted(slotIsTainted)
                if (nativeSlot != lastReportedNativeSaveSlot) {
                    lastReportedNativeSaveSlot = nativeSlot
                    runOnUiThread {
                        updateTitleWithRoom(lastReportedRoomId)
                        updateButtonStyles()
                        if (slotIsTainted && isFullscreen && !isLauncherVisible) {
                            showCheatsWarningBanner(
                                detailLine = "Ranura nativa ${nativeSlot + 1} marcada con trucos · Logros desactivados en esta partida",
                                headerLine = "⚠ PARTIDA CON TRUCOS · LOGROS DESACTIVADOS"
                            )
                        }
                    }
                }
                if (newlyUnlocked.isNotEmpty()) {
                    val unlockedIds = achievementManager.onNativeUnlockedIds(newlyUnlocked) {
                        viewportView.captureThumbnailBitmap(maxWidth = 426)
                    }
                    if (unlockedIds.isNotEmpty()) {
                        // Refinar la captura tras ~650 ms (y reintento a ~1300 ms si hubiera fundido a negro)
                        // para capturar el momento exacto ya renderizado en pantalla (nueva sala/animación).
                        runOnUiThread {
                            scheduleRefinedAchievementCapture(unlockedIds, 650L, retryMs = 650L)
                        }
                    }
                }
            }
            if (frameTickCounter >= 100) {
                frameTickCounter = 0
                saveSramIfDirty(asyncDisk = true)
            }
        }
        viewportView.setOnTouchListener { _, event ->
            val loaded = viewportView.withEngineLock { engine.isRomLoaded() }
            if (event.actionMasked == MotionEvent.ACTION_DOWN &&
                loaded &&
                !isLauncherVisible &&
                !showTouchControls
            ) {
                showTouchControls = true
                updateControlsVisibility()
                true
            } else {
                false
            }
        }
        touchControlsView = TouchControlsView(
            context = this,
            onTouchMaskChanged = { mask ->
                touchPadMask = mask
                syncPadState()
            },
            onMenuRequested = {
                if (!isLauncherVisible && isFullscreen) {
                    setFullscreen(false)
                }
            },
            onButtonHapticTap = {
                hapticManager.triggerTouchPress()
            }
        )

        rootFrame = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor(TrinidadTheme.BG_VOID))
        }

        gameRootLayout = buildGameScreenLayout()
        launcherOverlay = buildLauncherOverlay()

        rootFrame.addView(
            gameRootLayout,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        rootFrame.addView(
            launcherOverlay,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        setContentView(rootFrame)
        loadAspectSettingsAndApply()
        loadVisualAndHapticPrefs()
        updateControlsVisibility()
        showLauncher(true)
        applySystemBarsVisibility(true)
        rootFrame.post {
            if (!isFinishing && !isDestroyed) {
                checkInitialFirstRunSetup()
            }
        }
    }

    private fun disableSystemHighlight(view: View) {
        view.isFocusable = false
        view.isFocusableInTouchMode = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            view.defaultFocusHighlightEnabled = false
        }
    }

    private fun buildGameScreenLayout(): FrameLayout {
        val layout = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor(TrinidadTheme.BG_VOID))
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

        // Pastilla flotante discreta abajo en menús in-game (Aceptar / Atrás según botones reales)
        inGameMenuHintView = TextView(this).apply {
            setTextColor(Color.parseColor(TrinidadTheme.TEXT_IVORY))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(4), dp(12), dp(4))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(Color.parseColor("#BF0B101C"))
                setStroke(dp(1), Color.parseColor("#88D4AF37"))
            }
            visibility = View.GONE
            isClickable = false
            disableSystemHighlight(this)
        }
        gameContainer.addView(
            inGameMenuHintView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply {
                bottomMargin = dp(6)
            }
        )
        // Banner flotante Grimorio al desbloquear un logro (TextView único multilínea dentro de gameContainer,
        // igual que la pastilla inferior, sin elevation ni translationY para que nunca se recorte verticalmente)
        achievementBannerView = TextView(this).apply {
            setTextColor(Color.parseColor(TrinidadTheme.TEXT_IVORY))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.CENTER
            setLineSpacing(dp(2).toFloat(), 1.0f)
            setPadding(dp(18), dp(9), dp(18), dp(9))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#F0161E31"), Color.parseColor("#F50A0F1C"))
            ).apply {
                cornerRadius = dp(12).toFloat()
                setStroke(dp(2), Color.parseColor(TrinidadTheme.GOLD_BRIGHT))
            }
            visibility = View.GONE
            isClickable = false
            disableSystemHighlight(this)
        }
        gameContainer.addView(
            achievementBannerView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            ).apply {
                topMargin = dp(10)
                leftMargin = dp(14)
                rightMargin = dp(14)
            }
        )
        layout.addView(
            gameContainer,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        // Menú Grimorio centrado superpuesto sobre la partida pausada (Select / Atrás)
        grimoireOverlay = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#C2060910"))
            visibility = View.GONE
            isClickable = true
            disableSystemHighlight(this)
            setOnClickListener { setFullscreen(true) }
        }

        val modalScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            disableSystemHighlight(this)
        }

        val cardWidthPx = minOf(dp(420), (resources.displayMetrics.widthPixels * 0.90f).toInt())

        grimoireCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = TrinidadTheme.grimoirePanelDrawable(this@MainActivity, activeSlot)
            isClickable = true
            disableSystemHighlight(this)
        }

        // Cabecera del Grimorio: Medallón + Título + Canción actual
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        headerMedallionView = ImageView(this).apply {
            setImageResource(TrinidadTheme.medallionDrawableRes(activeSlot))
            scaleType = ImageView.ScaleType.FIT_CENTER
        }

        val headerTextCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        titleView = TextView(this).apply {
            text = activeSlot.title
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(Color.parseColor(TrinidadTheme.GOLD_BRIGHT))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            setShadowLayer(4f, 0f, 1.5f, Color.parseColor("#CC000000"))
        }

        bgmBannerText = TextView(this).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(Color.parseColor(TrinidadTheme.GOLD_MUTED))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(2), 0, 0)
            visibility = View.GONE
        }

        statusText = TextView(this).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(Color.parseColor("#8A94A8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setPadding(0, dp(2), 0, 0)
            visibility = if (DEBUG_TOOLS_ENABLED) View.VISIBLE else View.GONE
        }

        headerTextCol.addView(titleView)
        headerTextCol.addView(bgmBannerText)
        headerTextCol.addView(statusText)

        headerRow.addView(
            headerMedallionView,
            LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(10) }
        )
        headerRow.addView(
            headerTextCol,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )

        val dividerTop = View(this).apply {
            background = TrinidadTheme.ornamentDivider(this@MainActivity)
        }

        // Botón principal: Reanudar partida
        resumeGameButton = Button(this).apply {
            text = "▶  Reanudar partida"
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(typeface, Typeface.BOLD)
            disableSystemHighlight(this)
            setOnClickListener { setFullscreen(true) }
        }

        // Fila 0: Guardado rápido (Save States con miniaturas)
        saveStatesButton = createGrimoireButton("Guardado rápido (5 ranuras)", "#4ADE80") {
            openSaveStatesMenu()
        }

        // Fila 1: Controles del juego | BSO
        gameControlsButton = createGrimoireButton("Controles del juego", "#7DD3FC") {
            openGameActionRemapMenu(activeSlot)
        }
        bsoButton = createGrimoireButton("BSO", TrinidadTheme.GOLD_BRIGHT) {
            openBsoDialogForSlot(activeSlot)
        }
        val row1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        row1.addView(gameControlsButton, grimoireHalfBtnParams(isLeft = true))
        row1.addView(bsoButton, grimoireHalfBtnParams(isLeft = false))

        // Fila 2: Relación de aspecto | Logros
        aspectMenuButton = createGrimoireButton("Pantalla: Auto", TrinidadTheme.GOLD_BRIGHT) {
            openAspectRatioMenu()
        }
        achievementsMenuButton = createGrimoireButton("🏆 Logros", "#F5D06B") {
            openAchievementsHub(AchievementGame.fromSlot(activeSlot))
        }
        val row2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        row2.addView(aspectMenuButton, grimoireHalfBtnParams(isLeft = true))
        row2.addView(achievementsMenuButton, grimoireHalfBtnParams(isLeft = false))

        // Fila 2b: Filtro visual (CRT / Scanlines / LCD) | Vibración háptica
        filterMenuButton = createGrimoireButton("Filtro: Nítido", "#FDE68A") {
            openVisualFilterMenu()
        }
        hapticMenuButton = createGrimoireButton("Vibración: Media", "#A5F3FC") {
            openHapticMenu()
        }
        val row2b = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        row2b.addView(filterMenuButton, grimoireHalfBtnParams(isLeft = true))
        row2b.addView(hapticMenuButton, grimoireHalfBtnParams(isLeft = false))

        // Fila 3: Reiniciar juego | Trucos (y Debug solo si DEBUG_TOOLS_ENABLED)
        resetButton = createGrimoireButton("Reiniciar juego", "#FBBF24") {
            confirmResetGame()
        }
        cheatsButton = createGrimoireButton("✨ Trucos", "#E9D5FF") {
            openCheatsMenu()
        }
        debugButton = createGrimoireButton("Debug", "#C4B5FD", borderHex = "#8B5CF6") {
            openDebugMenu()
        }
        val row3 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        row3.addView(resetButton, grimoireHalfBtnParams(isLeft = true))
        row3.addView(cheatsButton, grimoireHalfBtnParams(isLeft = false))

        val dividerBottom = View(this).apply {
            background = TrinidadTheme.ornamentDivider(this@MainActivity)
        }

        // Botón inferior: Volver al Launcher (conservando la partida en memoria para Continuar)
        returnLauncherButton = Button(this).apply {
            text = "Volver al menú principal"
            isAllCaps = false
            setTextColor(Color.parseColor(TrinidadTheme.GOLD_BRIGHT))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(typeface, Typeface.BOLD)
            disableSystemHighlight(this)
            background = TrinidadTheme.stoneButtonDrawable(
                this@MainActivity,
                topHex = "#24293D",
                bottomHex = "#141826",
                borderHex = TrinidadTheme.GOLD_MID,
                radiusDp = 11f
            )
            setOnClickListener { returnToLauncher() }
        }

        grimoireCard.addView(headerRow)
        grimoireCard.addView(
            dividerTop,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(2)).apply {
                topMargin = dp(10)
                bottomMargin = dp(10)
            }
        )
        grimoireCard.addView(
            resumeGameButton,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(42)).apply {
                bottomMargin = dp(8)
            }
        )
        grimoireCard.addView(
            saveStatesButton,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(38)).apply {
                bottomMargin = dp(6)
            }
        )
        grimoireCard.addView(
            row1,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            }
        )
        grimoireCard.addView(
            row2,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            }
        )
        grimoireCard.addView(
            row2b,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            }
        )
        grimoireCard.addView(
            row3,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        )
        if (DEBUG_TOOLS_ENABLED) {
            grimoireCard.addView(
                debugButton,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(36)).apply {
                    topMargin = dp(6)
                }
            )
        }
        grimoireCard.addView(
            dividerBottom,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(2)).apply {
                topMargin = dp(10)
                bottomMargin = dp(10)
            }
        )
        grimoireCard.addView(
            returnLauncherButton,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(40))
        )

        modalScroll.addView(
            grimoireCard,
            FrameLayout.LayoutParams(cardWidthPx, FrameLayout.LayoutParams.WRAP_CONTENT)
        )
        grimoireOverlay.addView(
            modalScroll,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )

        layout.addView(
            grimoireOverlay,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        return layout
    }

    private fun confirmResetGame() {
        GrimoireDialog.showConfirm(
            activity = this,
            title = "Reiniciar ${activeSlot.title}",
            message = "¿Seguro que quieres reiniciar la consola? Se guardará antes tu partida SRAM.",
            confirmLabel = "Reiniciar"
        ) {
            saveSramIfDirty()
            bsoPlayer.stopPlayback()
            lastEngineBgmMuted = false
            hapticManager.resetContext()
            achievementManager.resetCheatTaint()
            lastReportedNativeSaveSlot = -1
            viewportView.withEngineLock {
                engine.resetGame()
                engine.setUnlockedAchievementIds(achievementManager.getUnlockedNumericIds())
                engine.setTaintedSramSlotMask(achievementManager.getTaintedSramSlotMask(activeSlot))
                engine.resetAchievementsSession(90)
            }
            viewportView.resetTiming()
            updateUiState()
            updateButtonStyles()
            setFullscreen(true)
            Toast.makeText(this, "Consola reiniciada.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openSaveStatesMenu(initialSelection: Int = 0) {
        val loaded = viewportView.withEngineLock { engine.isRomLoaded() }
        if (!loaded) {
            Toast.makeText(this, "Carga una ROM primero.", Toast.LENGTH_SHORT).show()
            return
        }
        val slots = saveStateManager.listSlots(activeSlot)
        GrimoireDialog.showSaveStates(
            activity = this,
            gameSlot = activeSlot,
            slots = slots,
            thumbnailLoader = { info -> saveStateManager.loadThumbnail(info) },
            initialSelection = initialSelection
        ) { slotInfo, selectedIdx ->
            if (!slotInfo.exists) {
                saveStateToSlot(slotInfo.slotIndex, reopenAtSelection = selectedIdx)
            } else {
                val actions = listOf(
                    "▶  Cargar partida",
                    "Guardar / sobrescribir aquí",
                    "Borrar ranura"
                )
                val slotSubtitle = if (slotInfo.cheatsTainted) {
                    "${slotInfo.formattedDate()} · ⚠ Con trucos (sin logros)"
                } else {
                    slotInfo.formattedDate()
                }
                GrimoireDialog.showList(
                    activity = this,
                    title = "Ranura ${slotInfo.slotIndex} · ${activeSlot.title}",
                    subtitle = slotSubtitle,
                    items = actions,
                    initialSelection = 0
                ) { actionIdx ->
                    when (actionIdx) {
                        0 -> loadStateFromSlot(slotInfo.slotIndex)
                        1 -> saveStateToSlot(slotInfo.slotIndex, reopenAtSelection = selectedIdx)
                        2 -> {
                            GrimoireDialog.showConfirm(
                                activity = this,
                                title = "Borrar Ranura ${slotInfo.slotIndex}",
                                message = "¿Seguro que quieres eliminar el guardado rápido de la Ranura ${slotInfo.slotIndex}?",
                                confirmLabel = "Borrar"
                            ) {
                                saveStateManager.deleteSlot(activeSlot, slotInfo.slotIndex)
                                Toast.makeText(
                                    this,
                                    "Ranura ${slotInfo.slotIndex} borrada.",
                                    Toast.LENGTH_SHORT
                                ).show()
                                openSaveStatesMenu(initialSelection = selectedIdx)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun saveStateToSlot(slotIndex: Int, reopenAtSelection: Int? = null) {
        val thumb = viewportView.captureThumbnailBitmap(240)
        val bsoElapsedMs = bsoPlayer.getCurrentTrackElapsedMs()
        val (stateBytes, bsoTrackId) = viewportView.withEngineLock {
            engine.saveState() to engine.getCurrentBgmId()
        }
        val isTainted = achievementManager.isSessionCheatsTainted()
        val savedOk = if (stateBytes != null) {
            saveStateManager.saveSlot(
                gameSlot = activeSlot,
                slotIndex = slotIndex,
                stateBytes = stateBytes,
                thumbnail = thumb,
                bsoTrackId = bsoTrackId,
                bsoElapsedMs = bsoElapsedMs,
                cheatsTainted = isTainted
            )
        } else {
            false
        }
        thumb?.recycle()
        if (savedOk) {
            Toast.makeText(this, "Guardado en Ranura $slotIndex.", Toast.LENGTH_SHORT).show()
            if (reopenAtSelection != null) {
                openSaveStatesMenu(initialSelection = reopenAtSelection)
            }
        } else {
            Toast.makeText(this, "Error al guardar en la Ranura $slotIndex.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun loadStateFromSlot(slotIndex: Int) {
        val bytes = saveStateManager.readSlotBytes(activeSlot, slotIndex)
        if (bytes == null) {
            Toast.makeText(this, "La Ranura $slotIndex está vacía.", Toast.LENGTH_SHORT).show()
            return
        }
        val (savedBsoTrackId, savedBsoElapsedMs) = saveStateManager.readSlotBsoPosition(activeSlot, slotIndex)
        val slotCheatsTainted = saveStateManager.readSlotCheatsTainted(activeSlot, slotIndex)
        bsoPlayer.prepareRestoreTrackPosition(savedBsoTrackId, savedBsoElapsedMs)
        val loadedOk = viewportView.withEngineLock {
            engine.loadState(bytes)
        }
        if (loadedOk) {
            lastReportedRoomId = -2
            lastReportedBgmId = -2
            hapticManager.resetContext(suppressMs = 600L)
            val nativeSlot = viewportView.withEngineLock { engine.getActiveNativeSaveSlot() }
            lastReportedNativeSaveSlot = nativeSlot
            val nativeSlotTainted = nativeSlot in 0..3 &&
                achievementManager.isSramSlotTainted(activeSlot, nativeSlot)
            val liveCheats = hasLiveCheatsEnabled()
            val shouldTaintSession = slotCheatsTainted || liveCheats
            viewportView.withEngineLock {
                engine.setUnlockedAchievementIds(achievementManager.getUnlockedNumericIds())
                engine.setTaintedSramSlotMask(achievementManager.getTaintedSramSlotMask(activeSlot))
                engine.resetAchievementsSession(90)
                if (shouldTaintSession) {
                    engine.markAchievementsCheatsTainted()
                }
            }
            if (shouldTaintSession) {
                achievementManager.markCheatUsedInSession()
            } else {
                achievementManager.resetCheatTaint()
            }
            achievementManager.setActiveNativeSlotTainted(nativeSlotTainted)
            viewportView.resetTiming()
            updateTitleWithRoom(lastReportedRoomId)
            updateButtonStyles()
            setFullscreen(true)
            if (slotCheatsTainted) {
                showCheatsWarningBanner(
                    detailLine = "Ranura rápida $slotIndex guardada con trucos · Logros desactivados",
                    headerLine = "⚠ PARTIDA CON TRUCOS · LOGROS DESACTIVADOS"
                )
            } else if (nativeSlotTainted) {
                showCheatsWarningBanner(
                    detailLine = "Ranura nativa ${nativeSlot + 1} marcada con trucos · Logros desactivados",
                    headerLine = "⚠ PARTIDA CON TRUCOS · LOGROS DESACTIVADOS"
                )
            } else {
                Toast.makeText(this, "Ranura $slotIndex cargada.", Toast.LENGTH_SHORT).show()
            }
        } else {
            Toast.makeText(
                this,
                "No se pudo cargar la Ranura $slotIndex (archivo incompatible o dañado).",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun isWideLauncherScreen(): Boolean {
        val (w, h) = getCurrentWindowPixelSize()
        return (w.toFloat() / h.coerceAtLeast(1).toFloat()) >= 1.35f
    }

    private fun buildLauncherOverlay(): FrameLayout {
        val wide = isWideLauncherScreen()
        lastLauncherWide = wide
        launcherCards.clear()

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor(TrinidadTheme.BG_VOID))
        }

        val bgImage = ImageView(this).apply {
            setImageResource(R.drawable.bg_trinidad)
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        root.addView(
            bgImage,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val scrimView = View(this).apply {
            background = TrinidadTheme.launcherScrimDrawable()
        }
        root.addView(
            scrimView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            disableSystemHighlight(this)
        }

        val outerContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(if (wide) 18 else 12), dp(if (wide) 12 else 10), dp(if (wide) 18 else 12), dp(10))
        }

        val appTitle = TextView(this).apply {
            text = "SOL, LUZ Y LEYENDA"
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor(TrinidadTheme.GOLD_BRIGHT))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (wide) 22f else 19f)
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            letterSpacing = 0.08f
            setShadowLayer(8f, 0f, 2f, Color.parseColor("#E6000000"))
        }

        val appSubtitle = TextView(this).apply {
            text = "— LA TRINIDAD DORADA —"
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor(TrinidadTheme.GOLD_MUTED))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (wide) 11.5f else 10.5f)
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            letterSpacing = 0.14f
            setShadowLayer(5f, 0f, 1f, Color.parseColor("#CC000000"))
            setPadding(0, dp(2), 0, dp(5))
        }

        val divider = View(this).apply {
            background = TrinidadTheme.ornamentDivider(this@MainActivity)
        }

        continueSessionButton = Button(this).apply {
            text = "▶ Continuar partida"
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(18), 0, dp(18), 0)
            visibility = View.GONE
            disableSystemHighlight(this)
            setOnClickListener { resumeSuspendedSession() }
        }

        outerContainer.addView(appTitle)
        outerContainer.addView(appSubtitle)
        outerContainer.addView(
            divider,
            LinearLayout.LayoutParams(
                dp(if (wide) 280 else 200),
                dp(2)
            ).apply {
                bottomMargin = dp(if (wide) 10 else 8)
            }
        )
        outerContainer.addView(
            continueSessionButton,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dp(34)
            ).apply {
                bottomMargin = dp(8)
            }
        )

        val cardsHost = LinearLayout(this).apply {
            orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }

        GameSlot.values().forEachIndexed { index, slot ->
            val card = buildTrinidadGameCard(slot, index, wide)
            val cardParams = if (wide) {
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    val side = dp(6)
                    setMargins(side, 0, side, 0)
                }
            } else {
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(8)
                }
            }
            cardsHost.addView(card, cardParams)
        }

        outerContainer.addView(
            cardsHost,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val footerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(if (wide) 10 else 4), 0, dp(2))
        }

        globalControlsButton = Button(this).apply {
            text = "Controles"
            isAllCaps = false
            setTextColor(Color.parseColor(TrinidadTheme.GOLD_BRIGHT))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(if (wide) 14 else 10), 0, dp(if (wide) 14 else 10), 0)
            disableSystemHighlight(this)
            setOnClickListener { openButtonRemapMenu() }
        }

        launcherAchievementsButton = Button(this).apply {
            text = "🏆 Logros"
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(if (wide) 12 else 10), 0, dp(if (wide) 12 else 10), 0)
            disableSystemHighlight(this)
            setOnClickListener { openAchievementsHub(null) }
        }

        launcherProfileButton = Button(this).apply {
            text = "👤 Perfil"
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(if (wide) 12 else 10), 0, dp(if (wide) 12 else 10), 0)
            disableSystemHighlight(this)
            setOnClickListener { openProfileDialog() }
        }

        launcherBackupButton = Button(this).apply {
            text = "💾 Backup"
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(if (wide) 12 else 10), 0, dp(if (wide) 12 else 10), 0)
            disableSystemHighlight(this)
            setOnClickListener { openBackupHub() }
        }

        launcherMusicButton = Button(this).apply {
            text = if (launcherMusicPlayer.isEnabled) "♪ Música" else "♪ Silencio"
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(if (wide) 12 else 10), 0, dp(if (wide) 12 else 10), 0)
            disableSystemHighlight(this)
            setOnClickListener {
                launcherMusicPlayer.toggleEnabled()
                refreshLauncherCards()
            }
        }

        launcherExitButton = Button(this).apply {
            text = "Salir"
            isAllCaps = false
            setTextColor(Color.parseColor("#FDE2E2"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(if (wide) 12 else 10), 0, dp(if (wide) 12 else 10), 0)
            disableSystemHighlight(this)
            setOnClickListener { exitApp() }
        }

        val footerGap = dp(if (wide) 6 else 8)
        if (wide) {
            footerRow.addView(
                globalControlsButton,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)).apply { marginEnd = footerGap }
            )
            footerRow.addView(
                launcherAchievementsButton,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)).apply { marginEnd = footerGap }
            )
            footerRow.addView(
                launcherProfileButton,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)).apply { marginEnd = footerGap }
            )
            footerRow.addView(
                launcherBackupButton,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)).apply { marginEnd = footerGap }
            )
            footerRow.addView(
                launcherMusicButton,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)).apply { marginEnd = footerGap }
            )
            footerRow.addView(
                launcherExitButton,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34))
            )
            outerContainer.addView(footerRow)
        } else {
            val footerCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(0, dp(4), 0, dp(2))
            }
            val rowTop = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            val rowBot = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            rowTop.addView(
                globalControlsButton,
                LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginEnd = footerGap }
            )
            rowTop.addView(
                launcherAchievementsButton,
                LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginEnd = footerGap }
            )
            rowTop.addView(
                launcherProfileButton,
                LinearLayout.LayoutParams(0, dp(36), 1f)
            )
            rowBot.addView(
                launcherBackupButton,
                LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginEnd = footerGap }
            )
            rowBot.addView(
                launcherMusicButton,
                LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginEnd = footerGap }
            )
            rowBot.addView(
                launcherExitButton,
                LinearLayout.LayoutParams(0, dp(36), 1f)
            )
            footerCol.addView(
                rowTop,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
            footerCol.addView(
                rowBot,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(6) }
            )
            outerContainer.addView(
                footerCol,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }

        val hintText = TextView(this).apply {
            text = if (wide) {
                "Cruceta: Navegar · A: Aceptar · X: ROM · Y: BSO · Select: Menú"
            } else {
                "Cruceta: Navegar · A: Jugar · X: ROM · Y: BSO"
            }
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#B8B0A0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setShadowLayer(4f, 0f, 1f, Color.parseColor("#CC000000"))
            setPadding(0, dp(4), 0, 0)
        }
        outerContainer.addView(hintText)

        scroll.addView(outerContainer)
        root.addView(
            scroll,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        return root
    }

    private fun buildTrinidadGameCard(slot: GameSlot, index: Int, verticalCard: Boolean): LinearLayout {
        val medallionDp = if (verticalCard) 88 else 58
        val auraDp = if (verticalCard) 104 else 70

        val medallionBox = FrameLayout(this).apply {
            clipChildren = false
        }
        val auraView = View(this)
        val medallionView = ImageView(this).apply {
            setImageResource(TrinidadTheme.medallionDrawableRes(slot))
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        medallionBox.addView(
            auraView,
            FrameLayout.LayoutParams(dp(auraDp), dp(auraDp), Gravity.CENTER)
        )
        medallionBox.addView(
            medallionView,
            FrameLayout.LayoutParams(dp(medallionDp), dp(medallionDp), Gravity.CENTER)
        )

        val gameTitle = TextView(this).apply {
            text = slot.title
            gravity = if (verticalCard) Gravity.CENTER else Gravity.START
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(Color.parseColor(TrinidadTheme.TEXT_IVORY))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (verticalCard) 15f else 15f)
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            setShadowLayer(4f, 0f, 1.5f, Color.parseColor("#CC000000"))
        }

        val gameSub = TextView(this).apply {
            text = slot.subtitle
            gravity = if (verticalCard) Gravity.CENTER else Gravity.START
            maxLines = 1
            setTextColor(Color.parseColor(TrinidadTheme.GOLD_MUTED))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setPadding(0, dp(1), 0, dp(2))
        }

        val statusView = TextView(this).apply {
            gravity = if (verticalCard) Gravity.CENTER else Gravity.START
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTypeface(typeface, Typeface.BOLD)
        }

        val playBtn = Button(this).apply {
            text = "Jugar"
            isAllCaps = false
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(if (verticalCard) 10 else 12), 0, dp(if (verticalCard) 10 else 12), 0)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(typeface, Typeface.BOLD)
            disableSystemHighlight(this)
            setOnClickListener {
                launcherFocusZone = LAUNCHER_ZONE_CARDS
                selectedLauncherIndex = index
                refreshLauncherCards()
                launchOrPickSlot(slot)
            }
        }

        val romBtn = Button(this).apply {
            text = "ROM"
            isAllCaps = false
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(9), 0, dp(9), 0)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.parseColor(TrinidadTheme.TEXT_IVORY))
            background = TrinidadTheme.stoneButtonDrawable(this@MainActivity, radiusDp = 9f)
            disableSystemHighlight(this)
            setOnClickListener {
                launcherFocusZone = LAUNCHER_ZONE_CARDS
                selectedLauncherIndex = index
                refreshLauncherCards()
                openRomPickerForSlot(slot)
            }
        }

        val cardBsoBtn = Button(this).apply {
            text = "BSO"
            isAllCaps = false
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(9), 0, dp(9), 0)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTypeface(typeface, Typeface.BOLD)
            disableSystemHighlight(this)
            setOnClickListener {
                launcherFocusZone = LAUNCHER_ZONE_CARDS
                selectedLauncherIndex = index
                refreshLauncherCards()
                openBsoDialogForSlot(slot)
            }
        }

        val card = LinearLayout(this).apply {
            orientation = if (verticalCard) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = if (verticalCard) Gravity.CENTER_HORIZONTAL else Gravity.CENTER_VERTICAL
            setPadding(
                dp(if (verticalCard) 10 else 9),
                dp(if (verticalCard) 12 else 8),
                dp(if (verticalCard) 10 else 9),
                dp(if (verticalCard) 12 else 8)
            )
            disableSystemHighlight(this)
            setOnClickListener {
                launcherFocusZone = LAUNCHER_ZONE_CARDS
                selectedLauncherIndex = index
                refreshLauncherCards()
                launchOrPickSlot(slot)
            }
        }

        if (verticalCard) {
            card.addView(
                medallionBox,
                LinearLayout.LayoutParams(dp(auraDp), dp(auraDp)).apply {
                    bottomMargin = dp(6)
                }
            )
            card.addView(
                gameTitle,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
            card.addView(
                gameSub,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
            card.addView(
                statusView,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(10)
                }
            )
            card.addView(
                playBtn,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(34)
                ).apply {
                    bottomMargin = dp(6)
                }
            )
            val subBtnRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            subBtnRow.addView(
                romBtn,
                LinearLayout.LayoutParams(0, dp(30), 1f).apply { marginEnd = dp(5) }
            )
            subBtnRow.addView(
                cardBsoBtn,
                LinearLayout.LayoutParams(0, dp(30), 1f)
            )
            card.addView(
                subBtnRow,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
        } else {
            card.addView(
                medallionBox,
                LinearLayout.LayoutParams(dp(auraDp), dp(auraDp)).apply {
                    marginEnd = dp(8)
                }
            )
            val textCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
            }
            textCol.addView(gameTitle)
            textCol.addView(gameSub)
            textCol.addView(statusView)
            card.addView(
                textCol,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(6)
                }
            )
            val rightCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.END
            }
            rightCol.addView(
                playBtn,
                LinearLayout.LayoutParams(dp(98), dp(32)).apply { bottomMargin = dp(4) }
            )
            val subRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            subRow.addView(
                romBtn,
                LinearLayout.LayoutParams(dp(47), dp(26)).apply { marginEnd = dp(4) }
            )
            subRow.addView(
                cardBsoBtn,
                LinearLayout.LayoutParams(dp(47), dp(26))
            )
            rightCol.addView(subRow)
            card.addView(rightCol)
        }

        launcherCards[slot] = LauncherCardViews(card, medallionView, auraView, statusView, playBtn, cardBsoBtn)
        return card
    }

    private fun refreshLauncherCards() {
        val slots = GameSlot.values()
        val wide = isWideLauncherScreen()
        val auraRadiusDp = if (wide) 52f else 35f

        val suspended = suspendedSessionSlot
        val hasSuspended = (suspended != null && viewportView.withEngineLock { engine.isRomLoaded() })
        if (!hasSuspended && launcherFocusZone == LAUNCHER_ZONE_CONTINUE) {
            launcherFocusZone = LAUNCHER_ZONE_CARDS
        }

        if (hasSuspended && suspended != null) {
            val contFocused = (launcherFocusZone == LAUNCHER_ZONE_CONTINUE)
            continueSessionButton.text = "▶ Continuar partida · ${suspended.title}"
            continueSessionButton.setTextColor(
                if (contFocused) Color.parseColor("#1A1205") else TrinidadTheme.gemButtonTextColor(suspended)
            )
            continueSessionButton.background = if (contFocused) {
                TrinidadTheme.goldSelectedButtonDrawable(this, radiusDp = 11f)
            } else {
                TrinidadTheme.playButtonDrawable(this, suspended, romReady = true)
            }
            continueSessionButton.scaleX = if (contFocused) 1.05f else 1.0f
            continueSessionButton.scaleY = if (contFocused) 1.05f else 1.0f
            continueSessionButton.visibility = View.VISIBLE
        } else {
            continueSessionButton.visibility = View.GONE
        }

        val ctrlFocused = (launcherFocusZone == LAUNCHER_ZONE_FOOTER && launcherFooterIndex == 0)
        globalControlsButton.background = if (ctrlFocused) {
            TrinidadTheme.goldSelectedButtonDrawable(this, radiusDp = 10f)
        } else {
            TrinidadTheme.stoneButtonDrawable(
                this,
                topHex = "#242B3E",
                bottomHex = "#141926",
                borderHex = TrinidadTheme.GOLD_MID,
                radiusDp = 10f
            )
        }
        globalControlsButton.setTextColor(
            Color.parseColor(if (ctrlFocused) "#1A1205" else TrinidadTheme.GOLD_BRIGHT)
        )

        val achFocused = (launcherFocusZone == LAUNCHER_ZONE_FOOTER && launcherFooterIndex == 1)
        val achSum = achievementManager.getSummary(null)
        launcherAchievementsButton.text = "🏆 ${achSum.unlockedCount}/${achSum.totalCount}"
        launcherAchievementsButton.background = if (achFocused) {
            TrinidadTheme.goldSelectedButtonDrawable(this, radiusDp = 10f)
        } else {
            TrinidadTheme.stoneButtonDrawable(
                this,
                topHex = "#242B3E",
                bottomHex = "#141926",
                borderHex = TrinidadTheme.GOLD_MID,
                radiusDp = 10f
            )
        }
        launcherAchievementsButton.setTextColor(
            Color.parseColor(if (achFocused) "#1A1205" else TrinidadTheme.GOLD_BRIGHT)
        )

        val profileFocused = (launcherFocusZone == LAUNCHER_ZONE_FOOTER && launcherFooterIndex == 2)
        launcherProfileButton.background = if (profileFocused) {
            TrinidadTheme.goldSelectedButtonDrawable(this, radiusDp = 10f)
        } else {
            TrinidadTheme.stoneButtonDrawable(
                this,
                topHex = "#242B3E",
                bottomHex = "#141926",
                borderHex = TrinidadTheme.GOLD_MID,
                radiusDp = 10f
            )
        }
        launcherProfileButton.setTextColor(
            Color.parseColor(if (profileFocused) "#1A1205" else "#E9D5FF")
        )

        val backupFocused = (launcherFocusZone == LAUNCHER_ZONE_FOOTER && launcherFooterIndex == 3)
        launcherBackupButton.background = if (backupFocused) {
            TrinidadTheme.goldSelectedButtonDrawable(this, radiusDp = 10f)
        } else {
            TrinidadTheme.stoneButtonDrawable(
                this,
                topHex = "#242B3E",
                bottomHex = "#141926",
                borderHex = TrinidadTheme.GOLD_MID,
                radiusDp = 10f
            )
        }
        launcherBackupButton.setTextColor(
            Color.parseColor(if (backupFocused) "#1A1205" else "#38BDF8")
        )

        val musicFocused = (launcherFocusZone == LAUNCHER_ZONE_FOOTER && launcherFooterIndex == 4)
        val musicOn = launcherMusicPlayer.isEnabled
        launcherMusicButton.text = if (musicOn) "♪ Música" else "♪ Silencio"
        launcherMusicButton.background = if (musicFocused) {
            TrinidadTheme.goldSelectedButtonDrawable(this, radiusDp = 10f)
        } else {
            TrinidadTheme.stoneButtonDrawable(
                this,
                topHex = "#242B3E",
                bottomHex = "#141926",
                borderHex = if (musicOn) TrinidadTheme.GOLD_MID else "#4A5568",
                radiusDp = 10f
            )
        }
        launcherMusicButton.setTextColor(
            Color.parseColor(
                when {
                    musicFocused -> "#1A1205"
                    musicOn -> "#4ADE80"
                    else -> "#94A3B8"
                }
            )
        )

        val exitFocused = (launcherFocusZone == LAUNCHER_ZONE_FOOTER && launcherFooterIndex == 5)
        launcherExitButton.background = if (exitFocused) {
            TrinidadTheme.stoneButtonDrawable(
                this,
                topHex = "#B91C1C",
                bottomHex = "#7F1D1D",
                borderHex = TrinidadTheme.GOLD_BRIGHT,
                radiusDp = 10f
            )
        } else {
            TrinidadTheme.stoneButtonDrawable(
                this,
                topHex = "#6B1D22",
                bottomHex = "#421014",
                borderHex = "#B85A5A",
                radiusDp = 10f
            )
        }
        launcherExitButton.setTextColor(Color.parseColor(if (exitFocused) "#FFFFFF" else "#FDE2E2"))

        slots.forEachIndexed { index, slot ->
            val views = launcherCards[slot] ?: return@forEachIndexed
            val romExists = savedRomFile(slot).let { it.exists() && it.isFile && it.length() > 0L }
            val sramExists = savedSramFile(slot).let { it.exists() && it.isFile && it.length() > 0L }
            val isSelected = (launcherFocusZone == LAUNCHER_ZONE_CARDS && index == selectedLauncherIndex)
            val isSuspendedHere = (suspended == slot && hasSuspended)

            views.container.background = TrinidadTheme.cardBackground(this, slot, isSelected)
            views.auraView.background = TrinidadTheme.medallionAura(this, slot, isSelected, auraRadiusDp)
            val targetScale = if (isSelected) 1.06f else 0.96f
            views.medallionView.scaleX = targetScale
            views.medallionView.scaleY = targetScale
            views.medallionView.alpha = if (isSelected) 1.0f else 0.88f

            val hasBsoFolder = bsoPlayer.hasFolderConfigured(slot)
            val hasBsoRemastered = bsoPlayer.isRemasteredEnabledFor(slot)
            views.bsoButton.text = if (hasBsoRemastered) "BSO♪" else "BSO"
            views.bsoButton.setTextColor(
                Color.parseColor(if (hasBsoRemastered) "#4ADE80" else TrinidadTheme.TEXT_IVORY)
            )
            views.bsoButton.background = TrinidadTheme.stoneButtonDrawable(this, radiusDp = 9f)

            if (romExists) {
                views.statusView.text = when {
                    isSuspendedHere -> if (hasBsoFolder) "Partida en pausa · BSO lista" else "Partida en pausa"
                    hasBsoFolder && sramExists -> "ROM y BSO listas · Guardada"
                    hasBsoFolder -> "ROM lista · BSO lista"
                    sramExists -> "ROM lista · Partida guardada"
                    else -> "ROM lista"
                }
                views.statusView.setTextColor(
                    Color.parseColor(if (isSuspendedHere) TrinidadTheme.GOLD_BRIGHT else TrinidadTheme.STATUS_READY)
                )
                views.playButton.text = if (isSuspendedHere) "Continuar" else "Jugar"
                views.playButton.setTextColor(TrinidadTheme.gemButtonTextColor(slot))
                views.playButton.background = TrinidadTheme.playButtonDrawable(this, slot, romReady = true)
            } else {
                views.statusView.text = if (hasBsoFolder) "Sin ROM · BSO lista" else "Sin ROM"
                views.statusView.setTextColor(Color.parseColor(TrinidadTheme.TEXT_MUTED))
                views.playButton.text = "Elegir"
                views.playButton.setTextColor(Color.parseColor(TrinidadTheme.TEXT_IVORY))
                views.playButton.background = TrinidadTheme.playButtonDrawable(this, slot, romReady = false)
            }
        }
    }

    private fun showLauncher(visible: Boolean) {
        isLauncherVisible = visible
        launcherMusicPlayer.setLauncherVisible(visible)
        if (visible) {
            viewportView.stopRendering()
            audioOutput.pause()
            bsoPlayer.setAppPaused(true)
            keyPadMask = 0
            touchPadMask = 0
            axisPadMask = 0
            syncPadState()
            refreshLauncherCards()
            launcherOverlay.visibility = View.VISIBLE
            gameRootLayout.visibility = View.GONE
            applySystemBarsVisibility(true)
        } else {
            launcherOverlay.visibility = View.GONE
            gameRootLayout.visibility = View.VISIBLE
            applySystemBarsVisibility(true)
        }
    }

    private fun returnToLauncher() {
        saveSramIfDirty()
        if (viewportView.withEngineLock { engine.isRomLoaded() }) {
            suspendedSessionSlot = activeSlot
        }
        showLauncher(true)
    }

    private fun resumeSuspendedSession() {
        val slot = suspendedSessionSlot ?: return
        if (!viewportView.withEngineLock { engine.isRomLoaded() }) {
            suspendedSessionSlot = null
            refreshLauncherCards()
            return
        }
        activeSlot = slot
        selectedLauncherIndex = GameSlot.values().indexOf(slot).coerceAtLeast(0)
        headerMedallionView.setImageResource(TrinidadTheme.medallionDrawableRes(slot))
        if (bsoPlayer.activeSlot != slot) {
            bsoPlayer.loadForSlot(slot)
        }
        bsoPlayer.setGlobalMuted(audioOutput.muted)
        syncBsoMuteImmediate()
        applyAutoAspectIfEnabled()
        showLauncher(false)
        viewportView.withEngineLock {
            engine.setUnlockedAchievementIds(achievementManager.getUnlockedNumericIds())
        }
        viewportView.resetTiming()
        updateUiState()
        updateButtonStyles()
        updateControlsVisibility()
        setFullscreen(true)
    }

    private fun exitApp() {
        saveSramIfDirty()
        viewportView.stopRendering()
        audioOutput.pause()
        bsoPlayer.setAppPaused(true)
        bsoPlayer.stopPlayback()
        finishAffinity()
    }

    private fun launchOrPickSlot(slot: GameSlot) {
        if (slot == suspendedSessionSlot && viewportView.withEngineLock { engine.isRomLoaded() }) {
            resumeSuspendedSession()
            return
        }
        val file = savedRomFile(slot)
        if (!file.exists() || !file.isFile || file.length() <= 0L) {
            openRomPickerForSlot(slot)
            return
        }
        try {
            val bytes = file.readBytes()
            loadAndStartSlot(slot, bytes, persistRom = false)
        } catch (e: Exception) {
            Toast.makeText(this, "Error al abrir la ROM: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun loadAndStartSlot(slot: GameSlot, bytes: ByteArray, persistRom: Boolean) {
        saveSramIfDirty()
        viewportView.stopRendering()
        audioOutput.pause()

        val error = viewportView.withEngineLock {
            engine.loadRom(bytes)
        }
        if (error != null) {
            Toast.makeText(this, error, Toast.LENGTH_LONG).show()
            if (isLauncherVisible) {
                refreshLauncherCards()
            }
            return
        }

        if (persistRom) {
            savedRomFile(slot).writeBytes(bytes)
        }

        activeSlot = slot
        suspendedSessionSlot = slot
        loadVisualFilterForSlot(slot)
        hapticManager.resetContext(suppressMs = 600L)
        selectedLauncherIndex = GameSlot.values().indexOf(slot).coerceAtLeast(0)
        headerMedallionView.setImageResource(TrinidadTheme.medallionDrawableRes(slot))
        grimoireCard.background = TrinidadTheme.grimoirePanelDrawable(this, slot)
        resumeGameButton.setTextColor(TrinidadTheme.gemButtonTextColor(slot))
        resumeGameButton.background = TrinidadTheme.playButtonDrawable(this, slot, romReady = true)
        loadSavedSramIfPresent(slot)

        if (aspectAutoMode) {
            activeMode = detectConsoleAspectMode()
        }

        val (detectedId, sixBtn) = viewportView.withEngineLock {
            engine.setAspectMode(activeMode)
            engine.getGameId() to engine.hasSixButton()
        }
        currentGameHasSixButton = sixBtn
        touchControlsView.setSixButtonMode(sixBtn)
        bsoPlayer.loadForSlot(slot)
        bsoPlayer.setGlobalMuted(audioOutput.muted)
        lastEngineBgmMuted = false
        updateBsoButton()
        lastReportedFrameW = -1
        lastReportedRoomId = Int.MIN_VALUE
        lastReportedBgmId = Int.MIN_VALUE
        updateTitleWithRoom(-1)

        if (detectedId != 0 && detectedId != slot.gameId) {
            val detectedSlot = GameSlot.values().firstOrNull { it.gameId == detectedId }
            if (detectedSlot != null) {
                Toast.makeText(
                    this,
                    "Aviso: esta ROM parece ser ${detectedSlot.title} (cargada en ${slot.title}).",
                    Toast.LENGTH_LONG
                ).show()
            }
        }

        showLauncher(false)
        achievementManager.resetCheatTaint()
        lastReportedNativeSaveSlot = -1
        pruneErasedNativeSlots(slot)
        viewportView.withEngineLock {
            engine.setUnlockedAchievementIds(achievementManager.getUnlockedNumericIds())
            engine.setTaintedSramSlotMask(achievementManager.getTaintedSramSlotMask(slot))
            engine.resetAchievementsSession(90)
        }
        viewportView.resetTiming()
        updateUiState()
        updateButtonStyles()
        updateControlsVisibility()
        setFullscreen(true)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applySystemBarsVisibility(true)
        applyAutoAspectIfEnabled()
        val nowWide = isWideLauncherScreen()
        if (nowWide != lastLauncherWide) {
            val wasVisible = isLauncherVisible
            rootFrame.removeView(launcherOverlay)
            launcherOverlay = buildLauncherOverlay()
            rootFrame.addView(
                launcherOverlay,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
            launcherOverlay.visibility = if (wasVisible) View.VISIBLE else View.GONE
            if (wasVisible) {
                refreshLauncherCards()
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            applySystemBarsVisibility(true)
        }
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (!isLauncherVisible) {
            if (isFullscreen) {
                setFullscreen(false)
            } else {
                setFullscreen(true)
            }
            return
        }
        // En el Launcher no se sale de la app con Atrás / B; solo mediante el botón Salir.
    }

    override fun onResume() {
        super.onResume()
        viewportView.onResume()
        applySystemBarsVisibility(true)
        applyAutoAspectIfEnabled()
        launcherMusicPlayer.onAppResume()
        if (!isLauncherVisible && isFullscreen) {
            audioOutput.start()
            bsoPlayer.setAppPaused(false)
            viewportView.startRendering()
        } else if (isLauncherVisible) {
            refreshLauncherCards()
        }
    }

    override fun onPause() {
        viewportView.stopRendering()
        viewportView.onPause()
        audioOutput.pause()
        bsoPlayer.setAppPaused(true)
        launcherMusicPlayer.onAppPause()
        saveSramIfDirty()
        super.onPause()
    }

    override fun onDestroy() {
        viewportView.stopRendering()
        hideBannerRunnable?.let { achievementBannerView.removeCallbacks(it) }
        saveSramIfDirty()
        sramIoExecutor.shutdown()
        achievementManager.shutdown()
        launcherMusicPlayer.release()
        bsoPlayer.release()
        audioOutput.release()
        viewportView.withEngineLock {
            engine.destroy()
        }
        super.onDestroy()
    }

    private fun handleLauncherNav(dx: Int, dy: Int) {
        val slots = GameSlot.values()
        val hasContinue = (continueSessionButton.visibility == View.VISIBLE)
        val wide = isWideLauncherScreen()

        if (dy < 0) {
            when (launcherFocusZone) {
                LAUNCHER_ZONE_FOOTER -> {
                    if (!wide && launcherFooterIndex >= 3) {
                        launcherFooterIndex -= 3
                    } else {
                        launcherFocusZone = LAUNCHER_ZONE_CARDS
                        if (!wide) selectedLauncherIndex = slots.size - 1
                    }
                }
                LAUNCHER_ZONE_CARDS -> {
                    if (!wide && selectedLauncherIndex > 0) {
                        selectedLauncherIndex--
                    } else if (hasContinue) {
                        launcherFocusZone = LAUNCHER_ZONE_CONTINUE
                    } else {
                        launcherFocusZone = LAUNCHER_ZONE_FOOTER
                        if (!wide && launcherFooterIndex < 3) launcherFooterIndex += 3
                    }
                }
                LAUNCHER_ZONE_CONTINUE -> {
                    launcherFocusZone = LAUNCHER_ZONE_FOOTER
                    if (!wide && launcherFooterIndex < 3) launcherFooterIndex += 3
                }
            }
        } else if (dy > 0) {
            when (launcherFocusZone) {
                LAUNCHER_ZONE_CONTINUE -> {
                    launcherFocusZone = LAUNCHER_ZONE_CARDS
                    if (!wide) selectedLauncherIndex = 0
                }
                LAUNCHER_ZONE_CARDS -> {
                    if (!wide && selectedLauncherIndex < slots.size - 1) {
                        selectedLauncherIndex++
                    } else {
                        launcherFocusZone = LAUNCHER_ZONE_FOOTER
                        if (!wide && launcherFooterIndex >= 3) launcherFooterIndex -= 3
                    }
                }
                LAUNCHER_ZONE_FOOTER -> {
                    if (!wide && launcherFooterIndex < 3) {
                        launcherFooterIndex += 3
                    } else {
                        launcherFocusZone = if (hasContinue) LAUNCHER_ZONE_CONTINUE else LAUNCHER_ZONE_CARDS
                        if (!wide && launcherFocusZone == LAUNCHER_ZONE_CARDS) selectedLauncherIndex = 0
                    }
                }
            }
        } else if (dx != 0) {
            when (launcherFocusZone) {
                LAUNCHER_ZONE_CARDS -> {
                    selectedLauncherIndex = (selectedLauncherIndex + dx + slots.size) % slots.size
                }
                LAUNCHER_ZONE_FOOTER -> {
                    if (wide) {
                        launcherFooterIndex = (launcherFooterIndex + dx + 6) % 6
                    } else {
                        val rowStart = if (launcherFooterIndex < 3) 0 else 3
                        val col = launcherFooterIndex - rowStart
                        launcherFooterIndex = rowStart + (col + dx + 3) % 3
                    }
                }
            }
        }
        refreshLauncherCards()
    }

    private fun activateLauncherFocusedItem() {
        val slots = GameSlot.values()
        when (launcherFocusZone) {
            LAUNCHER_ZONE_CONTINUE -> resumeSuspendedSession()
            LAUNCHER_ZONE_CARDS -> launchOrPickSlot(slots[selectedLauncherIndex])
            LAUNCHER_ZONE_FOOTER -> {
                when (launcherFooterIndex) {
                    0 -> openButtonRemapMenu()
                    1 -> openAchievementsHub(null)
                    2 -> openProfileDialog()
                    3 -> openBackupHub()
                    4 -> {
                        launcherMusicPlayer.toggleEnabled()
                        refreshLauncherCards()
                    }
                    else -> exitApp()
                }
            }
        }
    }

    private fun getGrimoireNavGrid(): List<List<Button>> {
        val rows = mutableListOf<List<Button>>()
        rows.add(listOf(resumeGameButton))
        rows.add(listOf(saveStatesButton))
        val row1 = listOf(gameControlsButton, bsoButton).filter { it.visibility == View.VISIBLE }
        if (row1.isNotEmpty()) rows.add(row1)
        rows.add(listOf(aspectMenuButton, achievementsMenuButton))
        rows.add(listOf(filterMenuButton, hapticMenuButton))
        val row3 = listOf(resetButton, cheatsButton).filter { it.visibility == View.VISIBLE }
        if (row3.isNotEmpty()) rows.add(row3)
        if (DEBUG_TOOLS_ENABLED && debugButton.visibility == View.VISIBLE) {
            rows.add(listOf(debugButton))
        }
        rows.add(listOf(returnLauncherButton))
        return rows
    }

    private fun getFocusedGrimoireButton(): Button? {
        val grid = getGrimoireNavGrid()
        if (grid.isEmpty()) return null
        if (grimoireRow !in grid.indices) grimoireRow = 0
        val row = grid[grimoireRow]
        val col = grimoireCol.coerceIn(0, row.size - 1)
        return row[col]
    }

    private fun refreshGrimoireFocusVisuals() {
        val focusedBtn = getFocusedGrimoireButton() ?: return

        // Restaurar estilos base de todos los botones del Grimorio
        resumeGameButton.setTextColor(TrinidadTheme.gemButtonTextColor(activeSlot))
        resumeGameButton.background = TrinidadTheme.playButtonDrawable(this, activeSlot, romReady = true)
        resumeGameButton.alpha = 0.84f
        saveStatesButton.background = TrinidadTheme.grimoireActionRowDrawable(this, selected = false)
        gameControlsButton.background = TrinidadTheme.grimoireActionRowDrawable(this, selected = false)
        aspectMenuButton.background = TrinidadTheme.grimoireActionRowDrawable(this, selected = false)
        achievementsMenuButton.background = TrinidadTheme.grimoireActionRowDrawable(this, selected = false)
        filterMenuButton.background = TrinidadTheme.grimoireActionRowDrawable(this, selected = false)
        hapticMenuButton.background = TrinidadTheme.grimoireActionRowDrawable(this, selected = false)
        resetButton.background = TrinidadTheme.grimoireActionRowDrawable(this, selected = false)
        cheatsButton.background = TrinidadTheme.grimoireActionRowDrawable(
            this,
            selected = false,
            accentHex = if (achievementManager.isSessionCheatsTainted()) "#F59E0B" else TrinidadTheme.GOLD_BORDER_IDLE
        )
        if (DEBUG_TOOLS_ENABLED) {
            debugButton.background = TrinidadTheme.grimoireActionRowDrawable(this, selected = false, accentHex = "#8B5CF6")
        }
        returnLauncherButton.background = TrinidadTheme.stoneButtonDrawable(
            this,
            topHex = "#24293D",
            bottomHex = "#141826",
            borderHex = TrinidadTheme.GOLD_MID,
            radiusDp = 11f
        )
        returnLauncherButton.setTextColor(Color.parseColor(TrinidadTheme.GOLD_BRIGHT))
        updateBsoButton()
        updateButtonStyles()

        // Resaltar el botón actualmente enfocado con contraste inconfundible (sin escalar para no recortar bordes)
        when (focusedBtn) {
            resumeGameButton -> {
                resumeGameButton.alpha = 1.0f
                resumeGameButton.background = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    TrinidadTheme.gemButtonColors(activeSlot)
                ).apply {
                    cornerRadius = dp(11).toFloat()
                    setStroke(dp(3), Color.parseColor("#FFFBEB"))
                }
            }
            returnLauncherButton -> {
                returnLauncherButton.background = TrinidadTheme.goldSelectedButtonDrawable(this, radiusDp = 11f)
                returnLauncherButton.setTextColor(Color.parseColor("#1A1205"))
            }
            else -> {
                focusedBtn.background = TrinidadTheme.grimoireActionRowDrawable(
                    this,
                    selected = true,
                    accentHex = TrinidadTheme.GOLD_BRIGHT
                )
            }
        }

        focusedBtn.post {
            val rect = android.graphics.Rect(0, 0, focusedBtn.width, focusedBtn.height)
            focusedBtn.requestRectangleOnScreen(rect, false)
        }
    }

    private fun moveGrimoireFocus2D(dx: Int, dy: Int) {
        val grid = getGrimoireNavGrid()
        if (grid.isEmpty()) return
        if (dy != 0) {
            grimoireRow = (grimoireRow + dy + grid.size) % grid.size
        } else if (dx != 0) {
            val row = grid[grimoireRow.coerceIn(0, grid.size - 1)]
            if (row.size > 1) {
                grimoireCol = (grimoireCol + dx + row.size) % row.size
            }
        }
        refreshGrimoireFocusVisuals()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (isLauncherVisible) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                val slots = GameSlot.values()
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_W -> {
                        handleLauncherNav(0, -1)
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_S -> {
                        handleLauncherNav(0, 1)
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_A -> {
                        handleLauncherNav(-1, 0)
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_D -> {
                        handleLauncherNav(1, 0)
                        return true
                    }
                    KeyEvent.KEYCODE_BUTTON_A,
                    KeyEvent.KEYCODE_BUTTON_START,
                    KeyEvent.KEYCODE_ENTER,
                    KeyEvent.KEYCODE_DPAD_CENTER -> {
                        activateLauncherFocusedItem()
                        return true
                    }
                    KeyEvent.KEYCODE_BUTTON_X -> {
                        if (launcherFocusZone == LAUNCHER_ZONE_CARDS) {
                            openRomPickerForSlot(slots[selectedLauncherIndex])
                            return true
                        }
                    }
                    KeyEvent.KEYCODE_BUTTON_Y -> {
                        if (launcherFocusZone == LAUNCHER_ZONE_CARDS) {
                            openBsoDialogForSlot(slots[selectedLauncherIndex])
                            return true
                        }
                    }
                    KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> {
                        // Nunca salir del Launcher al pulsar B o Atrás (solo botón Salir).
                        return true
                    }
                }
            } else if (event.action == KeyEvent.ACTION_UP &&
                (event.keyCode == KeyEvent.KEYCODE_BUTTON_B || event.keyCode == KeyEvent.KEYCODE_BACK)
            ) {
                return true
            }
            return super.dispatchKeyEvent(event)
        }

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

        // Navegación 2D orgánica con mando en el Menú Grimorio (sin enviar teclas al juego)
        if (!isFullscreen) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_W -> {
                        moveGrimoireFocus2D(0, -1)
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_S -> {
                        moveGrimoireFocus2D(0, 1)
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_A -> {
                        moveGrimoireFocus2D(-1, 0)
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_D -> {
                        moveGrimoireFocus2D(1, 0)
                        return true
                    }
                    KeyEvent.KEYCODE_BUTTON_A,
                    KeyEvent.KEYCODE_BUTTON_START,
                    KeyEvent.KEYCODE_ENTER,
                    KeyEvent.KEYCODE_DPAD_CENTER -> {
                        getFocusedGrimoireButton()?.performClick()
                        return true
                    }
                    KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> {
                        setFullscreen(true)
                        return true
                    }
                }
            }
            return true
        }

        if (DEBUG_TOOLS_ENABLED &&
            (activeSlot == GameSlot.SOLEIL || activeSlot == GameSlot.STORY_OF_THOR || activeSlot == GameSlot.LIGHT_CRUSADER) &&
            (event.keyCode == KeyEvent.KEYCODE_BUTTON_L2 || event.keyCode == KeyEvent.KEYCODE_BUTTON_R2)
        ) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                hideTouchControlsOnPhysicalInput()
                val delta = if (event.keyCode == KeyEvent.KEYCODE_BUTTON_L2) -1 else 1
                when (activeSlot) {
                    GameSlot.SOLEIL -> stepSoleilDebugRoom(delta)
                    GameSlot.STORY_OF_THOR -> stepThorDebugZone(delta)
                    GameSlot.LIGHT_CRUSADER -> stepLightCrusaderDebugRoom(delta)
                }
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
            val x = event.getAxisValue(MotionEvent.AXIS_X)
            val y = event.getAxisValue(MotionEvent.AXIS_Y)
            val hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
            val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)

            if (isLauncherVisible) {
                val navCode = when {
                    y < -0.5f || hatY < -0.5f -> -2
                    y > 0.5f || hatY > 0.5f -> 2
                    x < -0.5f || hatX < -0.5f -> -1
                    x > 0.5f || hatX > 0.5f -> 1
                    else -> 0
                }
                if (navCode != 0 && navCode != launcherAxisNavDir) {
                    when (navCode) {
                        -2 -> handleLauncherNav(0, -1)
                        2 -> handleLauncherNav(0, 1)
                        -1 -> handleLauncherNav(-1, 0)
                        1 -> handleLauncherNav(1, 0)
                    }
                }
                launcherAxisNavDir = navCode
                return true
            }

            if (!isFullscreen) {
                val navCode = when {
                    y < -0.5f || hatY < -0.5f -> -2
                    y > 0.5f || hatY > 0.5f -> 2
                    x < -0.5f || hatX < -0.5f -> -1
                    x > 0.5f || hatX > 0.5f -> 1
                    else -> 0
                }
                if (navCode != 0 && navCode != grimoireAxisNavCode) {
                    when (navCode) {
                        -2 -> moveGrimoireFocus2D(0, -1)
                        2 -> moveGrimoireFocus2D(0, 1)
                        -1 -> moveGrimoireFocus2D(-1, 0)
                        1 -> moveGrimoireFocus2D(1, 0)
                    }
                }
                grimoireAxisNavCode = navCode
                return true
            }

            if (DEBUG_TOOLS_ENABLED &&
                (activeSlot == GameSlot.SOLEIL || activeSlot == GameSlot.STORY_OF_THOR || activeSlot == GameSlot.LIGHT_CRUSADER)
            ) {
                val l2Now = event.getAxisValue(MotionEvent.AXIS_LTRIGGER) > 0.5f ||
                    event.getAxisValue(MotionEvent.AXIS_BRAKE) > 0.5f
                val r2Now = event.getAxisValue(MotionEvent.AXIS_RTRIGGER) > 0.5f ||
                    event.getAxisValue(MotionEvent.AXIS_GAS) > 0.5f
                if (l2Now && !debugL2AxisPressed) {
                    hideTouchControlsOnPhysicalInput()
                    when (activeSlot) {
                        GameSlot.SOLEIL -> stepSoleilDebugRoom(-1)
                        GameSlot.STORY_OF_THOR -> stepThorDebugZone(-1)
                        GameSlot.LIGHT_CRUSADER -> stepLightCrusaderDebugRoom(-1)
                    }
                } else if (r2Now && !debugR2AxisPressed) {
                    hideTouchControlsOnPhysicalInput()
                    when (activeSlot) {
                        GameSlot.SOLEIL -> stepSoleilDebugRoom(1)
                        GameSlot.STORY_OF_THOR -> stepThorDebugZone(1)
                        GameSlot.LIGHT_CRUSADER -> stepLightCrusaderDebugRoom(1)
                    }
                }
                debugL2AxisPressed = l2Now
                debugR2AxisPressed = r2Now
            }

            var mask = 0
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
        // Cruceta y teclado siempre activos
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_W -> return PadBits.UP
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_S -> return PadBits.DOWN
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_A -> return PadBits.LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_D -> return PadBits.RIGHT
            KeyEvent.KEYCODE_ENTER -> return PadBits.START
            KeyEvent.KEYCODE_Z -> return PadBits.A
            KeyEvent.KEYCODE_X -> return PadBits.B
            KeyEvent.KEYCODE_C -> return PadBits.C
            KeyEvent.KEYCODE_Q -> return PadBits.X
            KeyEvent.KEYCODE_E -> return PadBits.Y
            KeyEvent.KEYCODE_R -> return PadBits.Z
            KeyEvent.KEYCODE_TAB -> return PadBits.MODE
        }

        // 1) Remapeo por acción específico del juego activo (prioridad máxima)
        val slotOverrides = gameActionOverrides[activeSlot]
        if (slotOverrides != null) {
            for ((padBit, assignedCode) in slotOverrides) {
                if (assignedCode != KEY_UNSET && assignedCode == keyCode) {
                    return padBit
                }
            }
        }

        // 2) Mapeo global de botones físicos (compartido por toda la trilogía)
        val globalBit = mapGlobalKeyCodeToPadBit(keyCode)
        if (globalBit != 0) {
            // Si el usuario reasignó esta acción en este juego a otra tecla física, no duplicar
            val overridden = slotOverrides?.get(globalBit)
            if (overridden != null && overridden != KEY_UNSET && overridden != keyCode) {
                return 0
            }
            return globalBit
        }
        return 0
    }

    private fun mapGlobalKeyCodeToPadBit(keyCode: Int): Int {
        // Start personalizado o por defecto
        if (customKeyStart != KEY_UNSET) {
            if (keyCode == customKeyStart) return PadBits.START
        } else if (keyCode == KeyEvent.KEYCODE_BUTTON_START) {
            return PadBits.START
        }

        // Botones personalizados primero (sin colisiones)
        if (customKeyA != KEY_UNSET && keyCode == customKeyA) return PadBits.A
        if (customKeyB != KEY_UNSET && keyCode == customKeyB) return PadBits.B
        if (customKeyC != KEY_UNSET && keyCode == customKeyC) return PadBits.C
        if (customKeyX != KEY_UNSET && keyCode == customKeyX) return PadBits.X
        if (customKeyY != KEY_UNSET && keyCode == customKeyY) return PadBits.Y
        if (customKeyZ != KEY_UNSET && keyCode == customKeyZ) return PadBits.Z
        if (customKeyMode != KEY_UNSET && keyCode == customKeyMode) return PadBits.MODE

        // Valores por defecto para los botones no personalizados
        if (customKeyA == KEY_UNSET && isDefaultA(keyCode)) return PadBits.A
        if (customKeyB == KEY_UNSET && isDefaultB(keyCode)) return PadBits.B
        if (customKeyC == KEY_UNSET && isDefaultC(keyCode)) return PadBits.C
        if (customKeyX == KEY_UNSET && isDefaultX(keyCode)) return PadBits.X
        if (customKeyY == KEY_UNSET && isDefaultY(keyCode)) return PadBits.Y
        if (customKeyZ == KEY_UNSET && isDefaultZ(keyCode)) return PadBits.Z
        if (customKeyMode == KEY_UNSET && isDefaultMode(keyCode)) return PadBits.MODE
        return 0
    }

    private fun isDefaultA(keyCode: Int): Boolean {
        return if (hasSixButtonGamepad()) {
            keyCode == KeyEvent.KEYCODE_BUTTON_A
        } else if (currentGameHasSixButton) {
            keyCode == KeyEvent.KEYCODE_BUTTON_X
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
            keyCode == KeyEvent.KEYCODE_BUTTON_C
        } else {
            keyCode == KeyEvent.KEYCODE_BUTTON_B ||
                keyCode == KeyEvent.KEYCODE_BUTTON_C ||
                keyCode == KeyEvent.KEYCODE_BUTTON_R1
        }
    }

    private fun isDefaultX(keyCode: Int): Boolean {
        return if (hasSixButtonGamepad()) {
            keyCode == KeyEvent.KEYCODE_BUTTON_X
        } else if (currentGameHasSixButton) {
            keyCode == KeyEvent.KEYCODE_BUTTON_L1
        } else {
            false
        }
    }

    private fun isDefaultY(keyCode: Int): Boolean {
        return if (hasSixButtonGamepad()) {
            keyCode == KeyEvent.KEYCODE_BUTTON_Y
        } else if (currentGameHasSixButton) {
            keyCode == KeyEvent.KEYCODE_BUTTON_Y
        } else {
            false
        }
    }

    private fun isDefaultZ(keyCode: Int): Boolean {
        return if (hasSixButtonGamepad()) {
            keyCode == KeyEvent.KEYCODE_BUTTON_Z || keyCode == KeyEvent.KEYCODE_BUTTON_R1
        } else if (currentGameHasSixButton) {
            keyCode == KeyEvent.KEYCODE_BUTTON_R2
        } else {
            false
        }
    }

    private fun isDefaultMode(keyCode: Int): Boolean {
        return if (hasSixButtonGamepad()) {
            keyCode == KeyEvent.KEYCODE_BUTTON_L1
        } else if (currentGameHasSixButton) {
            keyCode == KeyEvent.KEYCODE_BUTTON_L2
        } else {
            false
        }
    }

    private fun loadButtonBindings() {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        customKeyA = prefs.getInt(KEY_BIND_A, KEY_UNSET)
        customKeyB = prefs.getInt(KEY_BIND_B, KEY_UNSET)
        customKeyC = prefs.getInt(KEY_BIND_C, KEY_UNSET)
        customKeyX = prefs.getInt(KEY_BIND_X, KEY_UNSET)
        customKeyY = prefs.getInt(KEY_BIND_Y, KEY_UNSET)
        customKeyZ = prefs.getInt(KEY_BIND_Z, KEY_UNSET)
        customKeyMode = prefs.getInt(KEY_BIND_MODE, KEY_UNSET)
        customKeyStart = prefs.getInt(KEY_BIND_START, KEY_UNSET)
        customKeyMenu = prefs.getInt(KEY_BIND_MENU, KEY_UNSET)

        gameActionOverrides.clear()
        GameSlot.values().forEach { slot ->
            val map = mutableMapOf<Int, Int>()
            actionsForSlot(slot).forEach { spec ->
                val saved = prefs.getInt(actionOverrideKey(slot, spec.padBit), KEY_UNSET)
                if (saved != KEY_UNSET) {
                    map[spec.padBit] = saved
                }
            }
            gameActionOverrides[slot] = map
        }
    }

    private fun actionOverrideKey(slot: GameSlot, padBit: Int): String =
        "action_override_${slot.name}_$padBit"

    private fun actionsForSlot(slot: GameSlot): List<GameActionSpec> = when (slot) {
        GameSlot.SOLEIL -> listOf(
            GameActionSpec(PadBits.A, "Espada / Hablar / Aceptar", "Botón A"),
            GameActionSpec(PadBits.B, "Saltar / Cancelar", "Botón B"),
            GameActionSpec(PadBits.C, "Habilidad Animal", "Botón C")
        )
        GameSlot.STORY_OF_THOR -> listOf(
            GameActionSpec(PadBits.A, "Invocar / Magia Espíritu", "Botón A"),
            GameActionSpec(PadBits.B, "Atacar / Hablar / Aceptar", "Botón B"),
            GameActionSpec(PadBits.C, "Saltar / Cancelar", "Botón C"),
            GameActionSpec(PadBits.X, "Mapa", "Botón X"),
            GameActionSpec(PadBits.Y, "Menú Armas", "Botón Y"),
            GameActionSpec(PadBits.Z, "Menú Objetos", "Botón Z")
        )
        GameSlot.LIGHT_CRUSADER -> listOf(
            GameActionSpec(PadBits.A, "Magia", "Botón A"),
            GameActionSpec(PadBits.B, "Espada / Hablar / Atrás", "Botón B"),
            GameActionSpec(PadBits.C, "Saltar / Aceptar", "Botón C"),
            GameActionSpec(PadBits.X, "Mapa", "Botón X"),
            GameActionSpec(PadBits.Y, "Inventario", "Botón Y"),
            GameActionSpec(PadBits.Z, "Menú Magia", "Botón Z")
        )
    }

    private fun clearAllGameActionOverrides() {
        val editor = getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
        GameSlot.values().forEach { slot ->
            gameActionOverrides[slot]?.clear()
            actionsForSlot(slot).forEach { spec ->
                editor.putInt(actionOverrideKey(slot, spec.padBit), KEY_UNSET)
            }
        }
        editor.apply()
    }

    private fun effectiveButtonLabel(slot: GameSlot, padBit: Int, fallbackName: String): String {
        val overrideCode = gameActionOverrides[slot]?.get(padBit) ?: KEY_UNSET
        if (overrideCode != KEY_UNSET) return keyLabel(overrideCode, fallbackName)
        val globalCode = globalKeyForPadBit(padBit)
        if (globalCode != KEY_UNSET) return keyLabel(globalCode, fallbackName)
        return fallbackName
    }

    private fun acceptCancelHintForSlot(slot: GameSlot): String = when (slot) {
        GameSlot.SOLEIL -> {
            val acc = effectiveButtonLabel(slot, PadBits.A, "A")
            "[$acc] Aceptar"
        }
        GameSlot.STORY_OF_THOR -> {
            val acc = effectiveButtonLabel(slot, PadBits.B, "B")
            val can = effectiveButtonLabel(slot, PadBits.C, "C")
            "[$acc] Aceptar   ·   [$can] Atrás"
        }
        GameSlot.LIGHT_CRUSADER -> {
            val acc = effectiveButtonLabel(slot, PadBits.C, "C")
            val can = effectiveButtonLabel(slot, PadBits.B, "B")
            "[$acc] Aceptar   ·   [$can] Atrás"
        }
    }

    private fun startButtonLabel(): String = keyLabel(customKeyStart, "START")

    private fun hintTextForMode(slot: GameSlot, mode: Int): String {
        val startLbl = startButtonLabel()
        return when (mode) {
            1 -> {
                val acc = effectiveButtonLabel(slot, PadBits.A, "A")
                "[$acc] Aceptar"
            }
            2 -> acceptCancelHintForSlot(slot)
            3 -> {
                val accBit = if (slot == GameSlot.LIGHT_CRUSADER) PadBits.C else PadBits.B
                val accDef = if (slot == GameSlot.LIGHT_CRUSADER) "C" else "B"
                val acc = effectiveButtonLabel(slot, accBit, accDef)
                "[$acc] Aceptar   ·   [$startLbl] Volver"
            }
            4 -> "[$startLbl] Volver"
            5 -> {
                val can = effectiveButtonLabel(slot, PadBits.B, "B")
                "[$can] Atrás"
            }
            else -> ""
        }
    }

    private fun updateInGameMenuHint(mode: Int) {
        val shouldShow = mode > 0 && isFullscreen && !isLauncherVisible
        if (!shouldShow) {
            inGameMenuHintView.visibility = View.GONE
            return
        }
        inGameMenuHintView.text = hintTextForMode(activeSlot, mode)
        val lp = inGameMenuHintView.layoutParams as FrameLayout.LayoutParams
        val wantGravity = if (showTouchControls) {
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        } else {
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        }
        if (lp.gravity != wantGravity) {
            lp.gravity = wantGravity
            lp.topMargin = if (showTouchControls) dp(8) else 0
            lp.bottomMargin = if (showTouchControls) 0 else dp(6)
            inGameMenuHintView.layoutParams = lp
        }
        inGameMenuHintView.visibility = View.VISIBLE
    }

    private fun saveGameActionOverrides(slot: GameSlot) {
        val editor = getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
        val map = gameActionOverrides[slot] ?: emptyMap()
        actionsForSlot(slot).forEach { spec ->
            val code = map[spec.padBit] ?: KEY_UNSET
            editor.putInt(actionOverrideKey(slot, spec.padBit), code)
        }
        editor.apply()
    }

    private fun globalKeyForPadBit(padBit: Int): Int = when (padBit) {
        PadBits.A -> customKeyA
        PadBits.B -> customKeyB
        PadBits.C -> customKeyC
        PadBits.X -> customKeyX
        PadBits.Y -> customKeyY
        PadBits.Z -> customKeyZ
        PadBits.MODE -> customKeyMode
        else -> KEY_UNSET
    }

    private fun openGameActionRemapMenu(slot: GameSlot, initialSelection: Int = 0) {
        keyPadMask = 0
        syncPadState()

        val actions = actionsForSlot(slot)
        val overrides = gameActionOverrides.getOrPut(slot) { mutableMapOf() }
        val items = mutableListOf<String>()
        items.add("★ Configurar todos los controles de ${slot.title}")
        actions.forEach { spec ->
            val code = overrides[spec.padBit] ?: KEY_UNSET
            val display = if (code != KEY_UNSET) {
                keyLabel(code, "")
            } else {
                val globalCode = globalKeyForPadBit(spec.padBit)
                if (globalCode != KEY_UNSET) {
                    "${spec.defaultButtonName} (${keyLabel(globalCode, "")})"
                } else {
                    "Original (${spec.defaultButtonName})"
                }
            }
            items.add("${spec.label}  ·  $display")
        }
        items.add("Restablecer controles de ${slot.title}")

        GrimoireDialog.showList(
            activity = this,
            title = "Controles de ${slot.title}",
            subtitle = acceptCancelHintForSlot(slot),
            items = items,
            initialSelection = initialSelection
        ) { which ->
            when {
                which == 0 -> captureGameActionsWizard(slot, 0)
                which in 1..actions.size -> {
                    val actionIdx = which - 1
                    val spec = actions[actionIdx]
                    captureSingleButton("${spec.label} (${slot.title})") { keyCode ->
                        overrides.entries.removeAll { it.value == keyCode }
                        overrides[spec.padBit] = keyCode
                        saveGameActionOverrides(slot)
                        Toast.makeText(
                            this,
                            "${spec.label} → ${keyLabel(keyCode, "")}",
                            Toast.LENGTH_SHORT
                        ).show()
                        val nextSel = (which + 1).coerceAtMost(actions.size)
                        openGameActionRemapMenu(slot, initialSelection = nextSel)
                    }
                }
                else -> {
                    overrides.clear()
                    saveGameActionOverrides(slot)
                    Toast.makeText(
                        this,
                        "Controles de ${slot.title} restablecidos a los originales.",
                        Toast.LENGTH_SHORT
                    ).show()
                    openGameActionRemapMenu(slot, initialSelection = 0)
                }
            }
        }
    }

    private fun captureGameActionsWizard(slot: GameSlot, step: Int) {
        val actions = actionsForSlot(slot)
        if (step !in actions.indices) return
        val overrides = gameActionOverrides.getOrPut(slot) { mutableMapOf() }
        if (step == 0) {
            overrides.clear()
        }
        val spec = actions[step]
        captureSingleButton("Paso ${step + 1}/${actions.size} · ${spec.label}") { keyCode ->
            overrides.entries.removeAll { it.value == keyCode }
            overrides[spec.padBit] = keyCode
            saveGameActionOverrides(slot)
            if (step + 1 < actions.size) {
                captureGameActionsWizard(slot, step + 1)
            } else {
                Toast.makeText(this, "Controles de ${slot.title} guardados.", Toast.LENGTH_SHORT).show()
                openGameActionRemapMenu(slot, initialSelection = 0)
            }
        }
    }

    private fun saveButtonBindings() {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .edit()
            .putInt(KEY_BIND_A, customKeyA)
            .putInt(KEY_BIND_B, customKeyB)
            .putInt(KEY_BIND_C, customKeyC)
            .putInt(KEY_BIND_X, customKeyX)
            .putInt(KEY_BIND_Y, customKeyY)
            .putInt(KEY_BIND_Z, customKeyZ)
            .putInt(KEY_BIND_MODE, customKeyMode)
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

    private fun openButtonRemapMenu(initialSelection: Int = 0) {
        keyPadMask = 0
        syncPadState()

        val items = listOf(
            "★ Configurar todos (A → B → C → X → Y → Z)",
            "Botón A  ·  ${keyLabel(customKeyA, "Auto")}",
            "Botón B  ·  ${keyLabel(customKeyB, "Auto")}",
            "Botón C  ·  ${keyLabel(customKeyC, "Auto")}",
            "Botón X  ·  ${keyLabel(customKeyX, "Auto")}",
            "Botón Y  ·  ${keyLabel(customKeyY, "Auto")}",
            "Botón Z  ·  ${keyLabel(customKeyZ, "Auto")}",
            "Botón Start  ·  ${keyLabel(customKeyStart, "START")}",
            "Abrir / Cerrar Menú (Select recomendado)  ·  ${keyLabel(customKeyMenu, "SELECT")}",
            "Restablecer botones globales"
        )

        GrimoireDialog.showList(
            activity = this,
            title = "Controles Globales",
            subtitle = "Compartidos por Soleil, The Story of Thor y Light Crusader",
            items = items,
            initialSelection = initialSelection
        ) { which ->
            when (which) {
                0 -> captureSixButtonWizard(0)
                1 -> captureSingleButton("Botón A (Mega Drive)") { assignCustomKey(SLOT_A, it); openButtonRemapMenu(2) }
                2 -> captureSingleButton("Botón B (Mega Drive)") { assignCustomKey(SLOT_B, it); openButtonRemapMenu(3) }
                3 -> captureSingleButton("Botón C (Mega Drive)") { assignCustomKey(SLOT_C, it); openButtonRemapMenu(4) }
                4 -> captureSingleButton("Botón X (6 botones)") { assignCustomKey(SLOT_X, it); openButtonRemapMenu(5) }
                5 -> captureSingleButton("Botón Y (6 botones)") { assignCustomKey(SLOT_Y, it); openButtonRemapMenu(6) }
                6 -> captureSingleButton("Botón Z (6 botones)") { assignCustomKey(SLOT_Z, it); openButtonRemapMenu(7) }
                7 -> captureSingleButton("Botón Start") { assignCustomKey(SLOT_START, it); openButtonRemapMenu(8) }
                8 -> captureSingleButton("Abrir / Cerrar Menú (Select recomendado)") { assignCustomKey(SLOT_MENU, it); openButtonRemapMenu(8) }
                9 -> {
                    customKeyA = KEY_UNSET
                    customKeyB = KEY_UNSET
                    customKeyC = KEY_UNSET
                    customKeyX = KEY_UNSET
                    customKeyY = KEY_UNSET
                    customKeyZ = KEY_UNSET
                    customKeyMode = KEY_UNSET
                    customKeyStart = KEY_UNSET
                    customKeyMenu = KEY_UNSET
                    saveButtonBindings()
                    clearAllGameActionOverrides()
                    Toast.makeText(this, "Controles globales y de los 3 juegos restablecidos.", Toast.LENGTH_SHORT).show()
                    openButtonRemapMenu(0)
                }
            }
        }
    }

    private fun isInitialControlsMapped(): Boolean {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        if (prefs.getBoolean(KEY_INITIAL_CONTROLS_MAPPED, false)) {
            return true
        }
        // Si ya hay botones personalizados de una instalación previa, marcar como completado.
        if (customKeyA != KEY_UNSET || customKeyB != KEY_UNSET || customKeyC != KEY_UNSET) {
            prefs.edit().putBoolean(KEY_INITIAL_CONTROLS_MAPPED, true).apply()
            return true
        }
        return false
    }

    private fun markInitialControlsMapped() {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_INITIAL_CONTROLS_MAPPED, true)
            .apply()
    }

    private fun isInitialPackDone(): Boolean =
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .getBoolean(KEY_INITIAL_PACK_DONE, false)

    private fun markInitialPackDone() {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_INITIAL_PACK_DONE, true)
            .apply()
    }

    private fun hasAnySavedRom(): Boolean =
        GameSlot.values().any { savedRomFile(it).exists() && savedRomFile(it).length() > 0L }

    private fun checkInitialFirstRunSetup() {
        if (!isInitialPackDone() && !hasAnySavedRom()) {
            showInitialPackWelcomeDialog()
            return
        }
        checkInitialControlSetup()
    }

    private fun showInitialPackWelcomeDialog() {
        GrimoireDialog.showConfirm(
            activity = this,
            title = "Bienvenida · Sol, Luz y Leyenda",
            message = "Selecciona la carpeta donde guardas las 3 ROMs (.md / .bin / .gen / .smd) y las 3 BSO remasterizadas (en archivos .zip o carpetas).\n\nLa app detectará y asignará cada juego automáticamente para dejar todo listo para jugar.",
            confirmLabel = "Elegir carpeta",
            cancelLabel = "Hacerlo manual",
            mandatory = true,
            onCancel = {
                markInitialPackDone()
                checkInitialControlSetup()
            },
            onConfirm = {
                openInitialPackFolderPicker()
            }
        )
    }

    private fun openInitialPackFolderPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            )
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQUEST_PICK_PACK_FOLDER)
        } catch (e: Exception) {
            Toast.makeText(
                this,
                "No se pudo abrir el selector de carpetas: ${e.message}",
                Toast.LENGTH_LONG
            ).show()
            markInitialPackDone()
            checkInitialControlSetup()
        }
    }

    private fun extractRomFromZipUri(zipUri: Uri): ByteArray? {
        return try {
            contentResolver.openInputStream(zipUri)?.use { raw ->
                ZipInputStream(raw.buffered(32768)).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        if (!entry.isDirectory) {
                            val lower = entry.name.lowercase(Locale.US)
                            val isRomExt = lower.endsWith(".md") || lower.endsWith(".bin") ||
                                lower.endsWith(".gen") || lower.endsWith(".smd")
                            if (isRomExt && entry.size <= 16_000_000L) {
                                val out = ByteArrayOutputStream()
                                val buf = ByteArray(16384)
                                var total = 0
                                while (true) {
                                    val n = zis.read(buf)
                                    if (n <= 0) break
                                    total += n
                                    if (total > 16_000_000) return null
                                    out.write(buf, 0, n)
                                }
                                return out.toByteArray()
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            }
            null
        } catch (_: Throwable) {
            null
        }
    }

    private fun importFullPackFromTreeUri(treeUri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: SecurityException) {
            // Algunos proveedores no soportan permisos persistentes
        }

        val progress = GrimoireDialog.showProgress(
            activity = this,
            title = "Importando archivos...",
            message = "Escaneando carpeta en busca de las 3 ROMs y las 3 BSO remasterizadas.\n\nPor favor, espera unos segundos..."
        )

        Thread({
            val romsImported = mutableSetOf<GameSlot>()
            val bsoImported = mutableMapOf<GameSlot, Pair<Int, Int>>()

            data class DocItem(val docId: String, val name: String, val mime: String?, val size: Long)

            fun listChildren(parentDocId: String): List<DocItem> {
                val out = mutableListOf<DocItem>()
                val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
                val projection = arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
                    DocumentsContract.Document.COLUMN_SIZE
                )
                try {
                    contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                        val idCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                        val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                        val mimeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                        val sizeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                        while (cursor.moveToNext()) {
                            val docId = if (idCol >= 0) cursor.getString(idCol) else null
                            val name = if (nameCol >= 0) cursor.getString(nameCol) else null
                            val mime = if (mimeCol >= 0) cursor.getString(mimeCol) else null
                            val size = if (sizeCol >= 0 && !cursor.isNull(sizeCol)) cursor.getLong(sizeCol) else -1L
                            if (!docId.isNullOrEmpty() && !name.isNullOrEmpty()) {
                                out.add(DocItem(docId, name, mime, size))
                            }
                        }
                    }
                } catch (_: Throwable) {
                }
                return out
            }

            fun processItems(items: List<DocItem>, depth: Int) {
                val subdirs = mutableListOf<DocItem>()
                for (item in items) {
                    if (item.mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        subdirs.add(item)
                        continue
                    }
                    val lower = item.name.lowercase(Locale.US)
                    val fileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, item.docId)

                    val isRomFile = lower.endsWith(".md") || lower.endsWith(".bin") ||
                        lower.endsWith(".gen") || lower.endsWith(".smd")
                    if (isRomFile && (item.size <= 0L || item.size <= 16_000_000L)) {
                        try {
                            val bytes = contentResolver.openInputStream(fileUri)?.use { it.readBytes() }
                            if (bytes != null && bytes.isNotEmpty()) {
                                val (valid, slot) = detectMegaDriveRomSlot(bytes)
                                if (valid && slot != null && !romsImported.contains(slot)) {
                                    savedRomFile(slot).writeBytes(bytes)
                                    romsImported.add(slot)
                                }
                            }
                        } catch (_: Throwable) {
                        }
                        continue
                    }

                    if (lower.endsWith(".zip")) {
                        // 1) Comprobar si es una BSO en .zip
                        val detectedBso = bsoPlayer.detectBestSlotForZipUri(fileUri)
                        if (detectedBso != null) {
                            val (slot, _) = detectedBso
                            if (!bsoImported.containsKey(slot)) {
                                val res = bsoPlayer.validateAndSetZipUri(
                                    slot = slot,
                                    zipUri = fileUri,
                                    takePersistablePermission = false
                                )
                                if (res.accepted) {
                                    bsoImported[slot] = res.matchedCount to res.totalCount
                                }
                            }
                            continue
                        }
                        // 2) Si es un .zip pequeño (< 16 MB), comprobar si contiene una ROM Mega Drive
                        if (item.size <= 0L || item.size <= 16_000_000L) {
                            val romBytes = extractRomFromZipUri(fileUri)
                            if (romBytes != null && romBytes.isNotEmpty()) {
                                val (valid, slot) = detectMegaDriveRomSlot(romBytes)
                                if (valid && slot != null && !romsImported.contains(slot)) {
                                    savedRomFile(slot).writeBytes(romBytes)
                                    romsImported.add(slot)
                                }
                            }
                        }
                    }
                }

                // Revisar subcarpetas (por si las BSO vienen en carpetas de .ogg o las ROMs en subcarpetas)
                if (depth < 1) {
                    for (sub in subdirs) {
                        val detectedSubBso = bsoPlayer.detectBestSlotForSubdir(treeUri, sub.docId)
                        if (detectedSubBso != null) {
                            val (slot, _) = detectedSubBso
                            if (!bsoImported.containsKey(slot)) {
                                val res = bsoPlayer.setSubdirFromParentTree(slot, treeUri, sub.docId)
                                if (res.accepted) {
                                    bsoImported[slot] = res.matchedCount to res.totalCount
                                }
                            }
                        } else {
                            processItems(listChildren(sub.docId), depth + 1)
                        }
                    }
                }
            }

            try {
                val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
                processItems(listChildren(rootDocId), depth = 0)
            } catch (_: Throwable) {
            }

            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                try {
                    progress.dismiss()
                } catch (_: Throwable) {
                }
                refreshLauncherCards()

                val lines = buildString {
                    for (slot in GameSlot.values()) {
                        val hasRom = romsImported.contains(slot) || savedRomFile(slot).exists()
                        val bsoInfo = bsoImported[slot]
                        val romTag = if (hasRom) "✓ ROM" else "✗ Sin ROM"
                        val bsoTag = when {
                            bsoInfo != null -> "✓ BSO (${bsoInfo.first}/${bsoInfo.second})"
                            bsoPlayer.hasFolderConfigured(slot) -> "✓ BSO"
                            else -> "— Sin BSO"
                        }
                        append("${slot.title}: $romTag · $bsoTag\n")
                    }
                }.trim()

                val foundAnything = romsImported.isNotEmpty() || bsoImported.isNotEmpty()
                if (!foundAnything) {
                    GrimoireDialog.showConfirm(
                        activity = this,
                        title = "No se encontraron archivos",
                        message = "No se detectaron ROMs ni BSO válidas en esa carpeta.\n\n¿Quieres elegir otra carpeta o continuar al Launcher para configurarlo manualmente?",
                        confirmLabel = "Elegir otra",
                        cancelLabel = "Ir al Launcher",
                        mandatory = true,
                        onCancel = {
                            markInitialPackDone()
                            checkInitialControlSetup()
                        },
                        onConfirm = {
                            openInitialPackFolderPicker()
                        }
                    )
                } else {
                    markInitialPackDone()
                    GrimoireDialog.showNotice(
                        activity = this,
                        title = "Importación completada",
                        message = "$lines\n\nTodo queda asignado en su sitio. Puedes cambiar cualquier ROM o BSO después desde el Launcher.",
                        buttonLabel = "Continuar",
                        mandatory = true
                    ) {
                        checkInitialControlSetup()
                    }
                }
            }
        }, "SoleilPackImporter").start()
    }

    private fun checkInitialControlSetup() {
        if (isInitialControlsMapped()) return
        GrimoireDialog.showNotice(
            activity = this,
            title = "Configuración inicial de controles",
            message = "Antes de empezar, configura los botones de tu consola (A, B, C, X, Y, Z, Start y Menú).\n\nEsta configuración será global para Soleil, The Story of Thor y Light Crusader.",
            buttonLabel = "Configurar controles",
            mandatory = true
        ) {
            runMandatoryInitialControlWizard(0)
        }
    }

    private fun runMandatoryInitialControlWizard(step: Int) {
        val steps = arrayOf(
            Triple(SLOT_A, "Paso 1/8 · Botón A (Mega Drive)", false),
            Triple(SLOT_B, "Paso 2/8 · Botón B (Mega Drive)", false),
            Triple(SLOT_C, "Paso 3/8 · Botón C (Mega Drive)", false),
            Triple(SLOT_X, "Paso 4/8 · Botón X (6 botones)", true),
            Triple(SLOT_Y, "Paso 5/8 · Botón Y (6 botones)", true),
            Triple(SLOT_Z, "Paso 6/8 · Botón Z (6 botones)", true),
            Triple(SLOT_START, "Paso 7/8 · Botón Start", false),
            Triple(SLOT_MENU, "Paso 8/8 · Abrir / Cerrar Menú", false)
        )
        if (step !in steps.indices) {
            clearAllGameActionOverrides()
            markInitialControlsMapped()
            Toast.makeText(this, "¡Controles globales configurados!", Toast.LENGTH_SHORT).show()
            return
        }
        val (slotId, title, optional) = steps[step]
        val hint = when {
            slotId == SLOT_MENU ->
                "Pulsa el botón físico de tu consola (SELECT RECOMENDADO).\n(Atrás para volver al paso anterior)"
            optional ->
                "Pulsa el botón físico de tu consola.\nSi no tienes este botón, pulsa «Omitir»."
            step > 0 ->
                "Pulsa el botón físico de tu consola.\n(Atrás para volver al paso anterior)"
            else ->
                "Pulsa ahora el botón físico de tu consola."
        }
        GrimoireDialog.showCaptureButton(
            activity = this,
            title = title,
            message = hint,
            cancelLabel = when {
                optional -> "Omitir este botón"
                step > 0 -> "Paso anterior"
                else -> null
            },
            mandatory = true,
            onBackOrCancel = when {
                optional -> {
                    { runMandatoryInitialControlWizard(step + 1) }
                }
                step > 0 -> {
                    { runMandatoryInitialControlWizard(step - 1) }
                }
                else -> null
            }
        ) { code ->
            assignCustomKey(slotId, code, showToast = false)
            runMandatoryInitialControlWizard(step + 1)
        }
    }

    private fun captureSixButtonWizard(step: Int) {
        val steps = arrayOf(
            SLOT_A to "Paso 1/6 · Pulsa el botón A",
            SLOT_B to "Paso 2/6 · Pulsa el botón B",
            SLOT_C to "Paso 3/6 · Pulsa el botón C",
            SLOT_X to "Paso 4/6 · Pulsa el botón X",
            SLOT_Y to "Paso 5/6 · Pulsa el botón Y",
            SLOT_Z to "Paso 6/6 · Pulsa el botón Z"
        )
        if (step !in steps.indices) return
        val (slotId, title) = steps[step]
        captureSingleButton(title) { code ->
            assignCustomKey(slotId, code, showToast = false)
            if (step + 1 < steps.size) {
                captureSixButtonWizard(step + 1)
            } else {
                clearAllGameActionOverrides()
                Toast.makeText(this, "A, B, C, X, Y y Z guardados (juegos restablecidos a global).", Toast.LENGTH_SHORT).show()
                openButtonRemapMenu()
            }
        }
    }

    private fun assignCustomKey(slot: Int, keyCode: Int, showToast: Boolean = true) {
        if (customKeyA == keyCode) customKeyA = KEY_UNSET
        if (customKeyB == keyCode) customKeyB = KEY_UNSET
        if (customKeyC == keyCode) customKeyC = KEY_UNSET
        if (customKeyX == keyCode) customKeyX = KEY_UNSET
        if (customKeyY == keyCode) customKeyY = KEY_UNSET
        if (customKeyZ == keyCode) customKeyZ = KEY_UNSET
        if (customKeyMode == keyCode) customKeyMode = KEY_UNSET
        if (customKeyStart == keyCode) customKeyStart = KEY_UNSET
        if (customKeyMenu == keyCode) customKeyMenu = KEY_UNSET

        when (slot) {
            SLOT_A -> customKeyA = keyCode
            SLOT_B -> customKeyB = keyCode
            SLOT_C -> customKeyC = keyCode
            SLOT_X -> customKeyX = keyCode
            SLOT_Y -> customKeyY = keyCode
            SLOT_Z -> customKeyZ = keyCode
            SLOT_MODE -> customKeyMode = keyCode
            SLOT_START -> customKeyStart = keyCode
            SLOT_MENU -> customKeyMenu = keyCode
        }
        saveButtonBindings()
        if (isLauncherVisible) {
            clearAllGameActionOverrides()
        }
        if (showToast) {
            Toast.makeText(this, "Asignado: ${keyLabel(keyCode, "")}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun captureSingleButton(title: String, onCaptured: (Int) -> Unit) {
        GrimoireDialog.showCaptureButton(
            activity = this,
            title = title,
            message = "Pulsa ahora el botón físico de tu consola.\n(Atrás para cancelar)",
            onCaptured = onCaptured
        )
    }

    private fun openDebugMenu() {
        keyPadMask = 0
        syncPadState()

        val (gameId, godMode, curRoom) = viewportView.withEngineLock {
            Triple(engine.getGameId(), engine.isDebugGodMode(), engine.getDebugCurrentRoom())
        }
        val overclockOn = viewportView.withEngineLock { engine.isOverclock68k() }
        val ff = 1
        val isSoleil = (gameId == GameSlot.SOLEIL.gameId)
        val isThor = (gameId == GameSlot.STORY_OF_THOR.gameId)
        val isLightCrusader = (gameId == GameSlot.LIGHT_CRUSADER.gameId)

        if (isThor) {
            openThorDebugMenu(overclockOn, godMode, ff, curRoom)
            return
        }

        if (isLightCrusader) {
            openLightCrusaderDebugMenu(overclockOn, godMode, ff, curRoom)
            return
        }

        if (!isSoleil) {
            val items = arrayOf(
                "Sin ralentizaciones (Turbo 68K): ${if (overclockOn) "ACTIVO" else "OFF (1x)"}",
                "Velocidad rápida: ${ff}x (toca para cambiar)",
                "Nota: Modo Dios específico llegará en la fase de este juego"
            )
            AlertDialog.Builder(this)
                .setTitle("Depuración · ${activeSlot.title}")
                .setItems(items) { _, which ->
                    when (which) {
                        0 -> {
                            val nextOc = !overclockOn
                            viewportView.withEngineLock { engine.setOverclock68k(nextOc) }
                            Toast.makeText(
                                this,
                                if (nextOc) "Turbo 68K ACTIVO (sin ralentizaciones)." else "CPU 68K a velocidad original (1x).",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                        1 -> {
                            Toast.makeText(this, "Velocidad rápida desactivada", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                .setNegativeButton("Cerrar", null)
                .show()
            return
        }

        val roomHex = if (curRoom >= 0) String.format("0x%02X", curRoom) else "--"
        val (curBgmId, oneShotOn) = viewportView.withEngineLock {
            engine.getCurrentBgmId() to engine.isDebugOneShot()
        }
        val curBgmText = bsoPlayer.getTrackDisplayName(curBgmId)
        val allCheatsOn = godMode && oneShotOn
        val items = arrayOf(
            "★ [9O] Probar logro + captura automática",
            "★ [9O] Reiniciar todos los logros",
            "★ FULLCHEAT (Dios + One Shot + Todo): ${if (allCheatsOn) "ACTIVO" else "ACTIVAR"}",
            "★ [8G] Probador de pistas BSO (26 pistas) [$curBgmText]",
            "Sin ralentizaciones (Turbo 68K): ${if (overclockOn) "ACTIVO" else "OFF (1x)"}",
            "Modo Dios (Vida infinita): ${if (godMode) "ACTIVO" else "OFF"}",
            "One Shot (1 golpe — enemigos/jefes): ${if (oneShotOn) "ACTIVO" else "OFF"}",
            "Desbloquear todo (8 Manzanas + 9999 Oro + Animales)",
            "Velocidad rápida: ${ff}x (toca para cambiar)",
            "Sala anterior (-1) [Actual: $roomHex]",
            "Sala siguiente (+1) [Actual: $roomHex]",
            "★ [8G] Saltar a zona por cada pista BSO (22 zonas)...",
            "Elegir cualquier sala (0x00 .. 0x8C)..."
        )

        AlertDialog.Builder(this)
            .setTitle("Modo Depuración · Soleil ($roomHex)")
            .setItems(items) { _, which ->
                if (which == 0) {
                    debugTestUnlockAchievement()
                    return@setItems
                }
                if (which == 1) {
                    confirmResetAchievements()
                    return@setItems
                }
                val adjWhich = which - 2
                when (adjWhich) {
                    0 -> {
                        viewportView.withEngineLock {
                            engine.setDebugGodMode(true)
                            engine.setDebugOneShot(true)
                            engine.debugUnlockAll()
                        }
                        updateTitleWithRoom(curRoom)
                        Toast.makeText(
                            this,
                            "FULLCHEAT ACTIVADO (Modo Dios + One Shot + Todo desbloqueado).",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                    1 -> openSoleilBsoTesterMenu()
                    2 -> {
                        val nextOc = !overclockOn
                        viewportView.withEngineLock { engine.setOverclock68k(nextOc) }
                        Toast.makeText(
                            this,
                            if (nextOc) "Turbo 68K ACTIVO (sin ralentizaciones)." else "CPU 68K a velocidad original (1x).",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    3 -> {
                        val next = !godMode
                        viewportView.withEngineLock { engine.setDebugGodMode(next) }
                        updateTitleWithRoom(curRoom)
                        Toast.makeText(
                            this,
                            if (next) "Modo Dios ACTIVADO (vida infinita)." else "Modo Dios desactivado.",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    4 -> {
                        val nextOs = !oneShotOn
                        viewportView.withEngineLock { engine.setDebugOneShot(nextOs) }
                        updateTitleWithRoom(curRoom)
                        Toast.makeText(
                            this,
                            if (nextOs) "One Shot ACTIVADO (enemigos y jefes mueren de 1 golpe)." else "One Shot desactivado.",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    5 -> {
                        viewportView.withEngineLock { engine.debugUnlockAll() }
                        Toast.makeText(
                            this,
                            "Desbloqueados: 8 Manzanas, 9999 Oro y todos los animales.",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    6 -> {
                        Toast.makeText(this, "Velocidad rápida desactivada", Toast.LENGTH_SHORT).show()
                    }
                    7 -> {
                        val target = if (curRoom > 0) curRoom - 1 else 0x8C
                        warpSoleilRoomAndResume(target)
                    }
                    8 -> {
                        val target = if (curRoom in 0 until 0x8C) curRoom + 1 else 0
                        warpSoleilRoomAndResume(target)
                    }
                    9 -> openSoleilCuratedWarpMenu()
                    10 -> openSoleilAllRoomsWarpMenu(curRoom)
                }
                if (adjWhich == 0 || adjWhich in 2..6) {
                    setFullscreen(true)
                }
            }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    private fun openSoleilCuratedWarpMenu() {
        val labels = SOLEIL_CURATED_ROOMS.map {
            String.format("0x%02X — %s", it.roomId and 0xFF, it.label)
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("Saltar a zona de Soleil")
            .setItems(labels) { _, idx ->
                warpSoleilRoomAndResume(SOLEIL_CURATED_ROOMS[idx].roomId)
            }
            .setNegativeButton("Atrás") { _, _ -> openDebugMenu() }
            .show()
    }

    private fun openSoleilAllRoomsWarpMenu(curRoom: Int) {
        val labels = Array(0x8D) { id ->
            val mark = if (id == curRoom) "  ◀ actual" else ""
            String.format("Sala 0x%02X (%03d)%s", id, id, mark)
        }
        AlertDialog.Builder(this)
            .setTitle("Todas las salas de Soleil (0x00 .. 0x8C)")
            .setItems(labels) { _, idx ->
                warpSoleilRoomAndResume(idx)
            }
            .setNegativeButton("Atrás") { _, _ -> openDebugMenu() }
            .show()
    }

    private fun stepSoleilDebugRoom(delta: Int) {
        if (!DEBUG_TOOLS_ENABLED || isLauncherVisible || activeSlot != GameSlot.SOLEIL) {
            return
        }
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastDebugRoomStepMs < 200L) {
            return
        }
        lastDebugRoomStepMs = now
        val target = viewportView.withEngineLock {
            val cur = engine.getDebugCurrentRoom()
            if (cur < 0) -1 else (cur + delta + 0x8D) % 0x8D
        }
        if (target < 0) {
            return
        }
        val ok = viewportView.withEngineLock { engine.debugWarpRoom(target) }
        if (ok) {
            lastReportedRoomId = target
            updateTitleWithRoom(target)
            debugRoomToast?.cancel()
            debugRoomToast = Toast.makeText(
                this,
                String.format("Sala 0x%02X (%03d)", target, target),
                Toast.LENGTH_SHORT
            ).also { it.show() }
        }
    }

    private fun warpSoleilRoomAndResume(roomId: Int) {
        val ok = viewportView.withEngineLock { engine.debugWarpRoom(roomId) }
        if (ok) {
            lastReportedRoomId = roomId
            updateTitleWithRoom(roomId)
            setFullscreen(true)
            Toast.makeText(
                this,
                String.format("Viajando a sala 0x%02X...", roomId),
                Toast.LENGTH_SHORT
            ).show()
        } else {
            Toast.makeText(this, "Inicia o carga una partida primero para teletransportarte.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun formatThorZoneId(roomId: Int): String {
        if (roomId < 0) return "--"
        val area = (roomId ushr 8) and 0xFF
        val room = roomId and 0xFF
        return String.format("%02X-%02X", area, room)
    }

    private fun openThorDebugMenu(overclockOn: Boolean, godMode: Boolean, ff: Int, curRoom: Int) {
        val zoneTag = formatThorZoneId(curRoom)
        var zoneCount = 0
        var curBgmId = 0
        var oneShotOn = false
        viewportView.withEngineLock {
            zoneCount = engine.getDebugZoneIds().size
            curBgmId = engine.getCurrentBgmId()
            oneShotOn = engine.isDebugOneShot()
        }
        val curBgmText = bsoPlayer.getTrackDisplayName(curBgmId)
        val allCheatsOn = godMode && oneShotOn
        val items = arrayOf(
            "★ [9O] Probar logro + captura automática",
            "★ [9O] Reiniciar todos los logros",
            "★ FULLCHEAT (Dios + One Shot + Todo): ${if (allCheatsOn) "ACTIVO" else "ACTIVAR"}",
            "★ [8G] Probador de pistas BSO (30 .ogg + 4 MD) [$curBgmText]",
            "Sin ralentizaciones (Turbo 68K): ${if (overclockOn) "ACTIVO" else "OFF (1x)"}",
            "Modo Dios (Vida y Espíritu infinitos): ${if (godMode) "ACTIVO" else "OFF"}",
            "One Shot (1 golpe — enemigos/jefes): ${if (oneShotOn) "ACTIVO" else "OFF"}",
            "Desbloquear todo (4 Espíritus + Armas ∞ + Objetos)",
            "Velocidad rápida: ${ff}x (toca para cambiar)",
            "Zona anterior (-1 / L2) [Actual: $zoneTag]",
            "Zona siguiente (+1 / R2) [Actual: $zoneTag]",
            "★ [8G] Saltar a zona por cada pista BSO (${THOR_CURATED_ZONES.size} zonas)...",
            "Elegir cualquier zona ($zoneCount zonas)..."
        )

        AlertDialog.Builder(this)
            .setTitle("Modo Depuración · Thor ($zoneTag)")
            .setItems(items) { _, which ->
                if (which == 0) {
                    debugTestUnlockAchievement()
                    return@setItems
                }
                if (which == 1) {
                    confirmResetAchievements()
                    return@setItems
                }
                val adjWhich = which - 2
                when (adjWhich) {
                    0 -> {
                        viewportView.withEngineLock {
                            engine.setDebugGodMode(true)
                            engine.setDebugOneShot(true)
                            engine.debugUnlockAll()
                        }
                        updateTitleWithRoom(curRoom)
                        Toast.makeText(
                            this,
                            "FULLCHEAT ACTIVADO (Modo Dios + One Shot + 4 Espíritus + Armas ∞ + Objetos).",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                    1 -> openThorBsoTesterMenu()
                    2 -> {
                        val nextOc = !overclockOn
                        viewportView.withEngineLock { engine.setOverclock68k(nextOc) }
                        Toast.makeText(
                            this,
                            if (nextOc) "Turbo 68K ACTIVO (sin ralentizaciones)." else "CPU 68K a velocidad original (1x).",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    3 -> {
                        val next = !godMode
                        viewportView.withEngineLock { engine.setDebugGodMode(next) }
                        updateTitleWithRoom(curRoom)
                        Toast.makeText(
                            this,
                            if (next) "Modo Dios ACTIVADO (HP y SP infinitos)." else "Modo Dios desactivado.",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    4 -> {
                        val nextOs = !oneShotOn
                        viewportView.withEngineLock { engine.setDebugOneShot(nextOs) }
                        updateTitleWithRoom(curRoom)
                        Toast.makeText(
                            this,
                            if (nextOs) "One Shot ACTIVADO (enemigos y jefes mueren de 1 golpe)." else "One Shot desactivado.",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    5 -> {
                        viewportView.withEngineLock { engine.debugUnlockAll() }
                        Toast.makeText(
                            this,
                            "Desbloqueados: 4 Espíritus, Armas ∞, Objetos y Max HP/SP.",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    6 -> {
                        Toast.makeText(this, "Velocidad rápida desactivada", Toast.LENGTH_SHORT).show()
                    }
                    7 -> stepThorDebugZone(-1, closeMenu = true)
                    8 -> stepThorDebugZone(1, closeMenu = true)
                    9 -> openThorCuratedWarpMenu()
                    10 -> openThorAllZonesWarpMenu(curRoom)
                }
                if (adjWhich == 0 || adjWhich in 2..6) {
                    setFullscreen(true)
                }
            }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    private fun openThorCuratedWarpMenu() {
        val labels = THOR_CURATED_ZONES.map {
            "${formatThorZoneId(it.roomId)} — ${it.label}"
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("Zonas por cada pista BSO · Thor (${THOR_CURATED_ZONES.size})")
            .setItems(labels) { _, idx ->
                warpThorZoneAndResume(THOR_CURATED_ZONES[idx].roomId)
            }
            .setNegativeButton("Atrás") { _, _ -> openDebugMenu() }
            .show()
    }

    private fun openThorAllZonesWarpMenu(curRoom: Int) {
        val (ids, rawLabels) = viewportView.withEngineLock {
            engine.getDebugZoneIds() to engine.getDebugZoneLabels()
        }
        if (ids.isEmpty()) {
            Toast.makeText(this, "No se encontró la tabla de zonas en la ROM.", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = Array(ids.size) { i ->
            val mark = if (ids[i] == curRoom) "  ◀ actual" else ""
            val base = if (i < rawLabels.size) rawLabels[i] else formatThorZoneId(ids[i])
            "$base$mark"
        }
        AlertDialog.Builder(this)
            .setTitle("Todas las zonas de Thor (${ids.size})")
            .setItems(labels) { _, idx ->
                warpThorZoneAndResume(ids[idx])
            }
            .setNegativeButton("Atrás") { _, _ -> openDebugMenu() }
            .show()
    }

    private fun stepThorDebugZone(delta: Int, closeMenu: Boolean = false) {
        if (!DEBUG_TOOLS_ENABLED || isLauncherVisible || activeSlot != GameSlot.STORY_OF_THOR) {
            return
        }
        val now = android.os.SystemClock.uptimeMillis()
        if (!closeMenu && now - lastDebugRoomStepMs < 200L) {
            return
        }
        lastDebugRoomStepMs = now
        val (targetId, targetLabel) = viewportView.withEngineLock {
            val cur = engine.getDebugCurrentRoom()
            val ids = engine.getDebugZoneIds()
            val labels = engine.getDebugZoneLabels()
            if (cur < 0 || ids.isEmpty()) {
                -1 to ""
            } else {
                val curIdx = ids.indexOf(cur).let { if (it >= 0) it else 0 }
                val nextIdx = (curIdx + delta + ids.size) % ids.size
                val lbl = if (nextIdx < labels.size) labels[nextIdx] else formatThorZoneId(ids[nextIdx])
                ids[nextIdx] to lbl
            }
        }
        if (targetId < 0) {
            Toast.makeText(this, "Inicia o carga una partida primero para saltar de zona.", Toast.LENGTH_SHORT).show()
            return
        }
        val ok = viewportView.withEngineLock { engine.debugWarpRoom(targetId) }
        if (ok) {
            lastReportedRoomId = targetId
            updateTitleWithRoom(targetId)
            if (closeMenu) {
                setFullscreen(true)
            }
            debugRoomToast?.cancel()
            debugRoomToast = Toast.makeText(
                this,
                "Zona $targetLabel",
                Toast.LENGTH_SHORT
            ).also { it.show() }
        } else {
            Toast.makeText(this, "Inicia o carga una partida primero para saltar de zona.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun warpThorZoneAndResume(roomId: Int) {
        val ok = viewportView.withEngineLock { engine.debugWarpRoom(roomId) }
        if (ok) {
            lastReportedRoomId = roomId
            updateTitleWithRoom(roomId)
            setFullscreen(true)
            Toast.makeText(
                this,
                "Viajando a zona ${formatThorZoneId(roomId)}...",
                Toast.LENGTH_SHORT
            ).show()
        } else {
            Toast.makeText(this, "Inicia o carga una partida primero para teletransportarte.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun formatLightCrusaderRoomId(roomId: Int): String {
        if (roomId < 0) return "P--"
        val floor = (roomId ushr 8) and 0xFF
        val room = roomId and 0xFF
        return String.format("P%d-%02X", floor, room)
    }

    private fun openLightCrusaderDebugMenu(overclockOn: Boolean, godMode: Boolean, ff: Int, curRoom: Int) {
        val roomTag = formatLightCrusaderRoomId(curRoom)
        var roomCount = 0
        var doubleJumpOn = false
        var noWindOn = false
        var noIceOn = false
        var openDoorsOn = false
        var oneShotOn = false
        var curBgmId = 0
        viewportView.withEngineLock {
            roomCount = engine.getDebugZoneIds().size
            doubleJumpOn = engine.isDebugDoubleJump()
            noWindOn = engine.isDebugNoWind()
            noIceOn = engine.isDebugNoIce()
            openDoorsOn = engine.isDebugOpenDoors()
            oneShotOn = engine.isDebugOneShot()
            curBgmId = engine.getCurrentBgmId()
        }
        val curBgmText = bsoPlayer.getTrackDisplayName(curBgmId)
        val allCheatsOn = godMode && oneShotOn && doubleJumpOn && noWindOn && noIceOn && openDoorsOn
        val items = arrayOf(
            "★ [9O] Probar logro + captura automática",
            "★ [9O] Reiniciar todos los logros",
            "★ FULLCHEAT (Dios + 1-Hit + 2xSalto + -Viento + -Hielo + Puertas + Todo): ${if (allCheatsOn) "ACTIVO" else "ACTIVAR"}",
            "★ [8H] Probador de pistas BSO (28 .ogg + 4 MD) [$curBgmText]",
            "Sin ralentizaciones (Turbo 68K): ${if (overclockOn) "ACTIVO" else "OFF (1x)"}",
            "Modo Dios (Invulnerable + Vida/Magia): ${if (godMode) "ACTIVO" else "OFF"}",
            "One Shot (1 golpe — enemigos/jefes): ${if (oneShotOn) "ACTIVO" else "OFF"}",
            "Doble Salto (Cheat): ${if (doubleJumpOn) "ACTIVO" else "OFF"}",
            "Sin viento ni corrientes (Cheat): ${if (noWindOn) "ACTIVO" else "OFF"}",
            "Sin suelo de hielo (Cheat): ${if (noIceOn) "ACTIVO" else "OFF"}",
            "Abrir todas las puertas (Debug): ${if (openDoorsOn) "ACTIVO" else "OFF"}",
            "Desbloquear todo (990 HP + 9999 Oro + Magias + Equipo)",
            "Velocidad rápida: ${ff}x (toca para cambiar)",
            "★ Saltar a zona destacada (BSO 8H y jefes)...",
            "Sala anterior (-1 / L2) [Actual: $roomTag]",
            "Sala siguiente (+1 / R2) [Actual: $roomTag]",
            "Elegir cualquier sala ($roomCount salas)..."
        )

        AlertDialog.Builder(this)
            .setTitle("Modo Depuración · Light Crusader ($roomTag)")
            .setItems(items) { _, which ->
                if (which == 0) {
                    debugTestUnlockAchievement()
                    return@setItems
                }
                if (which == 1) {
                    confirmResetAchievements()
                    return@setItems
                }
                val adjWhich = which - 2
                when (adjWhich) {
                    0 -> {
                        viewportView.withEngineLock {
                            engine.setDebugGodMode(true)
                            engine.setDebugOneShot(true)
                            engine.setDebugDoubleJump(true)
                            engine.setDebugNoWind(true)
                            engine.setDebugNoIce(true)
                            engine.setDebugOpenDoors(true)
                            engine.debugUnlockAll()
                        }
                        updateTitleWithRoom(curRoom)
                        Toast.makeText(
                            this,
                            "FULLCHEAT ACTIVADO (Dios + One Shot + 2xSalto + -Viento + -Hielo + Puertas + Todo).",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                    1 -> openLightCrusaderBsoTesterMenu()
                    2 -> {
                        val nextOc = !overclockOn
                        viewportView.withEngineLock { engine.setOverclock68k(nextOc) }
                        Toast.makeText(
                            this,
                            if (nextOc) "Turbo 68K ACTIVO (sin ralentizaciones)." else "CPU 68K a velocidad original (1x).",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    3 -> {
                        val next = !godMode
                        viewportView.withEngineLock { engine.setDebugGodMode(next) }
                        updateTitleWithRoom(curRoom)
                        Toast.makeText(
                            this,
                            if (next) "Modo Dios ACTIVADO (Invulnerable + Vida/Magia)." else "Modo Dios desactivado.",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    4 -> {
                        val nextOs = !oneShotOn
                        viewportView.withEngineLock { engine.setDebugOneShot(nextOs) }
                        updateTitleWithRoom(curRoom)
                        Toast.makeText(
                            this,
                            if (nextOs) "One Shot ACTIVADO (enemigos y jefes mueren de 1 golpe)." else "One Shot desactivado.",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    5 -> {
                        val nextDj = !doubleJumpOn
                        viewportView.withEngineLock { engine.setDebugDoubleJump(nextDj) }
                        updateTitleWithRoom(curRoom)
                        Toast.makeText(
                            this,
                            if (nextDj) "Doble Salto ACTIVADO." else "Doble Salto desactivado.",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    6 -> {
                        val nextWind = !noWindOn
                        viewportView.withEngineLock { engine.setDebugNoWind(nextWind) }
                        updateTitleWithRoom(curRoom)
                        Toast.makeText(
                            this,
                            if (nextWind) "Sin viento ni corrientes ACTIVADO." else "Viento y corrientes restaurados.",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    7 -> {
                        val nextIce = !noIceOn
                        viewportView.withEngineLock { engine.setDebugNoIce(nextIce) }
                        updateTitleWithRoom(curRoom)
                        Toast.makeText(
                            this,
                            if (nextIce) "Sin suelo de hielo ACTIVADO." else "Suelo de hielo restaurado (original).",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    8 -> {
                        val nextDoors = !openDoorsOn
                        viewportView.withEngineLock { engine.setDebugOpenDoors(nextDoors) }
                        updateTitleWithRoom(curRoom)
                        Toast.makeText(
                            this,
                            if (nextDoors) "Abrir todas las puertas ACTIVADO (entra en cualquier sala)." else "Puertas restauradas (original).",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    9 -> {
                        viewportView.withEngineLock { engine.debugUnlockAll() }
                        Toast.makeText(
                            this,
                            "Desbloqueados: 990 HP, 9999 Oro, 4 Magias x99 y todo el equipo.",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    10 -> {
                        Toast.makeText(this, "Velocidad rápida desactivada", Toast.LENGTH_SHORT).show()
                    }
                    11 -> openLightCrusaderCuratedWarpMenu()
                    12 -> stepLightCrusaderDebugRoom(-1, closeMenu = true)
                    13 -> stepLightCrusaderDebugRoom(1, closeMenu = true)
                    14 -> openLightCrusaderAllRoomsWarpMenu(curRoom)
                }
                if (adjWhich == 0 || adjWhich in 2..10) {
                    setFullscreen(true)
                }
            }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    private fun openLightCrusaderCuratedWarpMenu() {
        val entries = arrayOf(
            0x0105 to "★ [8M] BGM 0x84 — Grave Matters (P1-05)",
            0x000D to "★ [8M] BGM 0x9F — Cemetery (P0-0D)",
            0x0009 to "★ [8H] BGM 0x89 — This Land of Green Row (P0-09)",
            0x0000 to "★ [8H] BGM 0x96 — King Weeden's Castle (P0-00)",
            0x0012 to "★ [8H] BGM 0x93 — Green Row Pub (P0-12)",
            0x0016 to "★ [8H] BGM 0x82 — The Merchant (P0-16)",
            0x0003 to "★ [8H] BGM 0x81 — Magic Fountain (P0-03)",
            0x0100 to "★ [8M] BGM 0x84 — Grave Matters (P1-00)",
            0x0103 to "★ [8H] BGM 0x83 — Beat Them! (P1-03)",
            0x0107 to "★ [8H] BGM 0x9D — What Lies Ahead (P1-07)",
            0x010E to "★ [8H] BGM 0xA0 — Meow! Sala Gato (P1-0E)",
            0x0200 to "★ [8H] BGM 0x8A — Orbs of Power (P2-00)",
            0x0306 to "★ [8H] BGM 0x8D — Goblin City (P3-06)",
            0x030B to "★ [8H] BGM 0x92 — Creepy Corridors (P3-0B)",
            0x0303 to "★ [8H] BGM 0x90 — Terror! (P3-03)",
            0x0407 to "★ [8H] BGM 0x9C — Wizard's Guild (P4-07)",
            0x0408 to "★ [8H] BGM 0x8B — Lair of the Magi (P4-08)",
            0x0500 to "★ [8H] BGM 0x94 — Realms of Mind's Chaos (P5-00)",
            0x0507 to "★ [8H] BGM 0x88 — Boss (P5-07)",
            0x050F to "★ [8H] BGM 0x98 — Ninja City (P5-0F)",
            0x051D to "★ [8H] BGM 0x9A — Zombie City (P5-1D)",
            0x0524 to "★ [8H] BGM 0x9B — Future (P5-24)",
            0x0532 to "★ [8H] BGM 0x95 — Test Our Strength (P5-32)",
            0x0700 to "★ [8H] BGM 0x97 — Ending & Staff Roll (P7-00)",
            0x0531 to "★ [7Z2] Jefe Dragón — P5-31 (Planta B5)",
            0x042C to "★ [7X] Jefe Escorpión — P4-2C (Planta B4)",
            0x052A to "★ [7X] Masa — P5-2A (Planta B5)",
            0x0538 to "★ [7X] Tanque — P5-38 (Planta B5)"
        )
        val labels = Array(entries.size) { i -> entries[i].second }
        AlertDialog.Builder(this)
            .setTitle("Zonas BSO y pruebas · Light Crusader 8H")
            .setItems(labels) { _, idx ->
                warpLightCrusaderRoomAndResume(entries[idx].first)
            }
            .setNegativeButton("Atrás") { _, _ -> openDebugMenu() }
            .show()
    }

    private fun openLightCrusaderAllRoomsWarpMenu(curRoom: Int) {
        val (ids, rawLabels) = viewportView.withEngineLock {
            engine.getDebugZoneIds() to engine.getDebugZoneLabels()
        }
        if (ids.isEmpty()) {
            Toast.makeText(this, "No se encontró la tabla de salas en la ROM.", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = Array(ids.size) { i ->
            val mark = if (ids[i] == curRoom) "  ◀ actual" else ""
            val base = if (i < rawLabels.size) rawLabels[i] else formatLightCrusaderRoomId(ids[i])
            "$base$mark"
        }
        AlertDialog.Builder(this)
            .setTitle("Todas las salas de Light Crusader (${ids.size})")
            .setItems(labels) { _, idx ->
                warpLightCrusaderRoomAndResume(ids[idx])
            }
            .setNegativeButton("Atrás") { _, _ -> openDebugMenu() }
            .show()
    }

    private fun stepLightCrusaderDebugRoom(delta: Int, closeMenu: Boolean = false) {
        if (!DEBUG_TOOLS_ENABLED || isLauncherVisible || activeSlot != GameSlot.LIGHT_CRUSADER) {
            return
        }
        val now = android.os.SystemClock.uptimeMillis()
        if (!closeMenu && now - lastDebugRoomStepMs < 200L) {
            return
        }
        lastDebugRoomStepMs = now
        val (targetId, targetLabel) = viewportView.withEngineLock {
            val cur = engine.getDebugCurrentRoom()
            val ids = engine.getDebugZoneIds()
            val labels = engine.getDebugZoneLabels()
            if (cur < 0 || ids.isEmpty()) {
                -1 to ""
            } else {
                val curIdx = ids.indexOf(cur).let { if (it >= 0) it else 0 }
                val nextIdx = (curIdx + delta + ids.size) % ids.size
                val lbl = if (nextIdx < labels.size) labels[nextIdx] else formatLightCrusaderRoomId(ids[nextIdx])
                ids[nextIdx] to lbl
            }
        }
        if (targetId < 0) {
            Toast.makeText(this, "Inicia o carga una partida primero para saltar de sala.", Toast.LENGTH_SHORT).show()
            return
        }
        val ok = viewportView.withEngineLock { engine.debugWarpRoom(targetId) }
        if (ok) {
            lastReportedRoomId = targetId
            updateTitleWithRoom(targetId)
            if (closeMenu) {
                setFullscreen(true)
            }
            debugRoomToast?.cancel()
            debugRoomToast = Toast.makeText(
                this,
                targetLabel,
                Toast.LENGTH_SHORT
            ).also { it.show() }
        } else {
            Toast.makeText(this, "Inicia o carga una partida primero para saltar de sala.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun warpLightCrusaderRoomAndResume(roomId: Int) {
        val ok = viewportView.withEngineLock { engine.debugWarpRoom(roomId) }
        if (ok) {
            lastReportedRoomId = roomId
            updateTitleWithRoom(roomId)
            setFullscreen(true)
            Toast.makeText(
                this,
                "Viajando a ${formatLightCrusaderRoomId(roomId)}...",
                Toast.LENGTH_SHORT
            ).show()
        } else {
            Toast.makeText(this, "Inicia o carga una partida primero para teletransportarte.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun syncPadState() {
        viewportView.setPad1State(touchPadMask or keyPadMask or axisPadMask)
    }

    @Deprecated("Se usa startActivityForResult para no depender de AndroidX")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_PICK_ROM && resultCode == RESULT_OK) {
            val uri = data?.data
            if (uri != null) {
                importRomFromUri(pendingRomPickerSlot, uri)
            }
        } else if (requestCode == REQUEST_PICK_BSO_FOLDER && resultCode == RESULT_OK) {
            val treeUri = data?.data
            if (treeUri != null) {
                val targetSlot = pendingBsoPickerSlot
                val res = bsoPlayer.validateAndSetFolderUri(targetSlot, treeUri)
                if (!res.accepted) {
                    val other = res.detectedOtherSlot
                    val errorMsg = if (other != null) {
                        "Has seleccionado la carpeta de BSO de ${other.title}, no la de ${targetSlot.title}.\n\nElige la carpeta correcta con las pistas .ogg de ${targetSlot.title}."
                    } else {
                        "No se encontraron pistas .ogg válidas de ${targetSlot.title} en esa carpeta.\n\nComprueba que has seleccionado la carpeta correcta."
                    }
                    GrimoireDialog.showNotice(
                        activity = this,
                        title = "Carpeta de BSO incorrecta",
                        message = errorMsg,
                        buttonLabel = "Entendido"
                    )
                    return
                }
                if (!isLauncherVisible && targetSlot == activeSlot) {
                    syncBsoMuteImmediate()
                    updateBsoButton()
                } else {
                    refreshLauncherCards()
                }
                Toast.makeText(
                    this,
                    "BSO de ${targetSlot.title} lista (${res.matchedCount}/${res.totalCount} pistas .ogg).",
                    Toast.LENGTH_LONG
                ).show()
                openBsoDialogForSlot(targetSlot)
            }
        } else if (requestCode == REQUEST_PICK_BSO_ZIP && resultCode == RESULT_OK) {
            val zipUri = data?.data
            if (zipUri != null) {
                val targetSlot = pendingBsoPickerSlot
                val progress = GrimoireDialog.showProgress(
                    activity = this,
                    title = "Analizando BSO (.zip)...",
                    message = "Comprobando las pistas .ogg de ${targetSlot.title}..."
                )
                Thread({
                    val res = bsoPlayer.validateAndSetZipUri(targetSlot, zipUri)
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        try {
                            progress.dismiss()
                        } catch (_: Throwable) {
                        }
                        if (!res.accepted) {
                            val other = res.detectedOtherSlot
                            val errorMsg = if (other != null) {
                                "Has seleccionado el archivo .zip de BSO de ${other.title}, no el de ${targetSlot.title}.\n\nElige el .zip correcto con las pistas .ogg de ${targetSlot.title}."
                            } else {
                                "No se encontraron pistas .ogg válidas de ${targetSlot.title} dentro de ese archivo .zip."
                            }
                            GrimoireDialog.showNotice(
                                activity = this,
                                title = "Archivo BSO incorrecto",
                                message = errorMsg,
                                buttonLabel = "Entendido"
                            )
                            return@runOnUiThread
                        }
                        if (!isLauncherVisible && targetSlot == activeSlot) {
                            syncBsoMuteImmediate()
                            updateBsoButton()
                        } else {
                            refreshLauncherCards()
                        }
                        Toast.makeText(
                            this,
                            "BSO (.zip) de ${targetSlot.title} lista (${res.matchedCount}/${res.totalCount} pistas .ogg).",
                            Toast.LENGTH_LONG
                        ).show()
                        openBsoDialogForSlot(targetSlot)
                    }
                }, "SoleilBsoZipValidator").start()
            }
        } else if (requestCode == REQUEST_PICK_PACK_FOLDER) {
            val treeUri = if (resultCode == RESULT_OK) data?.data else null
            if (treeUri != null) {
                importFullPackFromTreeUri(treeUri)
            } else if (!isInitialPackDone()) {
                showInitialPackWelcomeDialog()
            }
        } else if (requestCode == REQUEST_PICK_AVATAR && resultCode == RESULT_OK) {
            val uri = data?.data
            if (uri != null) {
                achievementManager.saveAvatarFromUriAsync(uri) { ok ->
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        Toast.makeText(
                            this,
                            if (ok) "Avatar actualizado desde la Galería." else "No se pudo cargar esa imagen.",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        } else if (requestCode == REQUEST_EXPORT_BACKUP && resultCode == RESULT_OK) {
            val uri = data?.data
            if (uri != null) {
                exportBackupToUriAsync(uri)
            }
        } else if (requestCode == REQUEST_IMPORT_BACKUP && resultCode == RESULT_OK) {
            val uri = data?.data
            if (uri != null) {
                inspectAndConfirmImportBackup(uri)
            }
        }
    }

    private fun syncBsoFromEngineFrame() {
        var tid = 0
        var seq = 0
        var paused = false
        var gain = 1.0f
        viewportView.withEngineLock {
            tid = engine.getCurrentBgmId()
            seq = engine.getBgmChangeSeq()
            paused = engine.isBgmPaused()
            gain = engine.getBgmFadeGain()
        }
        val wantMute = bsoPlayer.syncFromEngine(tid, seq, paused, gain)
        if (wantMute != lastEngineBgmMuted) {
            lastEngineBgmMuted = wantMute
            viewportView.withEngineLock {
                engine.setBgmMuted(wantMute)
            }
        }
    }

    private fun syncBsoMuteImmediate() {
        if (!bsoPlayer.isSlotSupported(activeSlot)) {
            if (lastEngineBgmMuted) {
                lastEngineBgmMuted = false
                viewportView.withEngineLock { engine.setBgmMuted(false) }
            }
            return
        }
        val tid = viewportView.withEngineLock { engine.getCurrentBgmId() }
        val wantMute = bsoPlayer.shouldMuteOriginalBgm(tid)
        lastEngineBgmMuted = wantMute
        viewportView.withEngineLock {
            engine.setBgmMuted(wantMute)
        }
    }

    private fun updateBsoButton() {
        val supported = bsoPlayer.isSlotSupported(activeSlot)
        bsoButton.visibility = if (supported) View.VISIBLE else View.GONE
        if (!supported) return
        val activeRemastered = bsoPlayer.remasteredEnabled && bsoPlayer.matchedTrackCount > 0
        bsoButton.text = if (activeRemastered) "BSO♪" else "BSO"
        bsoButton.setTextColor(
            Color.parseColor(if (activeRemastered) "#4ADE80" else TrinidadTheme.TEXT_IVORY)
        )
        bsoButton.background = TrinidadTheme.grimoireActionRowDrawable(this, selected = false)
    }

    private fun openBsoZipPicker(slot: GameSlot = activeSlot) {
        pendingBsoPickerSlot = slot
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(
                Intent.EXTRA_MIME_TYPES,
                arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream", "*/*")
            )
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            )
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQUEST_PICK_BSO_ZIP)
        } catch (e: Exception) {
            Toast.makeText(
                this,
                "No se pudo abrir el selector de archivos: ${e.message}",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun openBsoFolderPicker(slot: GameSlot = activeSlot) {
        pendingBsoPickerSlot = slot
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            )
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQUEST_PICK_BSO_FOLDER)
        } catch (e: Exception) {
            Toast.makeText(
                this,
                "No se pudo abrir el selector de carpetas: ${e.message}",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun openBsoDialog() {
        openBsoDialogForSlot(activeSlot)
    }

    private fun openBsoDialogForSlot(slot: GameSlot) {
        if (!bsoPlayer.isSlotSupported(slot)) {
            Toast.makeText(this, "BSO alternativa disponible próximamente para ${slot.title}.", Toast.LENGTH_SHORT).show()
            return
        }
        if (bsoPlayer.activeSlot != slot) {
            bsoPlayer.loadForSlot(slot)
        }

        val inGameForThisSlot = !isLauncherVisible && slot == activeSlot
        val curBgmId = if (inGameForThisSlot) viewportView.withEngineLock { engine.getCurrentBgmId() } else 0
        val curTrackLabel = bsoPlayer.getTrackDisplayName(curBgmId)
        val curTrackHasOgg = bsoPlayer.hasMatchedTrack(curBgmId)

        val infoText = TextView(this).apply {
            setTextColor(Color.parseColor(TrinidadTheme.TEXT_IVORY))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        }

        val origBtn = Button(this).apply {
            text = "Original (MD)"
            isAllCaps = false
            setTypeface(typeface, Typeface.BOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        val remastBtn = Button(this).apply {
            text = "Remasterizada (.ogg)"
            isAllCaps = false
            setTypeface(typeface, Typeface.BOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }

        val volLabel = TextView(this).apply {
            text = "Volumen BSO: ${bsoPlayer.volumePercent}%  (◀ / ▶)"
            setTextColor(Color.parseColor(TrinidadTheme.TEXT_IVORY))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(typeface, Typeface.BOLD)
        }

        val volSeek = SeekBar(this).apply {
            max = 100
            progress = bsoPlayer.volumePercent
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    volLabel.text = "Volumen BSO: $progress%  (◀ / ▶)"
                    if (fromUser) {
                        bsoPlayer.setVolumePercent(progress)
                    }
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }

        val volRow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(6))
        }
        volRow.addView(volLabel)
        volRow.addView(
            volSeek,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(4)
            }
        )

        fun refreshDialogState() {
            val rem = bsoPlayer.remasteredEnabled
            val matched = bsoPlayer.matchedTrackCount
            val total = bsoPlayer.totalTrackCount
            val folderState = if (bsoPlayer.folderUriString.isNullOrBlank()) {
                "Origen BSO: sin seleccionar (.zip o carpeta)"
            } else if (bsoPlayer.isZipSource) {
                "Archivo .zip activo: $matched / $total pistas .ogg detectadas"
            } else {
                "Carpeta activa: $matched / $total pistas .ogg detectadas"
            }
            val playingNote = if (curBgmId > 0) {
                val srcTag = if (rem && curTrackHasOgg) "sonando .ogg + SFX Mega Drive" else "sonando Mega Drive"
                "\nPista actual: $curTrackLabel ($srcTag)"
            } else {
                ""
            }
            infoText.text = "$folderState$playingNote"

            origBtn.text = if (!rem) "✓ Original (MD)" else "Original (MD)"
            origBtn.setTextColor(Color.parseColor(if (!rem) "#4ADE80" else TrinidadTheme.TEXT_IVORY))
            origBtn.background = TrinidadTheme.stoneButtonDrawable(this, radiusDp = 9f)

            remastBtn.text = if (rem) "✓ Remasterizada (.ogg)" else "Remasterizada (.ogg)"
            remastBtn.setTextColor(Color.parseColor(if (rem) "#4ADE80" else TrinidadTheme.TEXT_IVORY))
            remastBtn.background = TrinidadTheme.stoneButtonDrawable(this, radiusDp = 9f)

            if (inGameForThisSlot) {
                updateBsoButton()
            } else {
                refreshLauncherCards()
            }
        }

        origBtn.setOnClickListener {
            bsoPlayer.setRemasteredEnabled(false)
            if (inGameForThisSlot) syncBsoMuteImmediate()
            refreshDialogState()
        }
        remastBtn.setOnClickListener {
            if (bsoPlayer.matchedTrackCount == 0) {
                Toast.makeText(
                    this,
                    "Primero elige una carpeta con archivos .ogg de ${slot.title}.",
                    Toast.LENGTH_SHORT
                ).show()
                return@setOnClickListener
            }
            bsoPlayer.setRemasteredEnabled(true)
            if (inGameForThisSlot) syncBsoMuteImmediate()
            refreshDialogState()
        }

        refreshDialogState()

        val hasFolder = !bsoPlayer.folderUriString.isNullOrBlank()
        GrimoireDialog.showBsoControl(
            activity = this,
            title = "BSO Híbrida · ${slot.title}",
            infoTextView = infoText,
            origBtn = origBtn,
            remastBtn = remastBtn,
            volRow = volRow,
            volLabel = volLabel,
            volSeek = volSeek,
            onVolumeStep = { delta ->
                val next = (bsoPlayer.volumePercent + delta).coerceIn(0, 100)
                bsoPlayer.setVolumePercent(next)
                volSeek.progress = next
                volLabel.text = "Volumen BSO: $next%  (◀ / ▶)"
            },
            hasFolder = hasFolder,
            onPickZip = { openBsoZipPicker(slot) },
            onPickFolder = { openBsoFolderPicker(slot) },
            onClearFolder = {
                bsoPlayer.clearFolder(slot)
                if (inGameForThisSlot) {
                    syncBsoMuteImmediate()
                    updateBsoButton()
                } else {
                    refreshLauncherCards()
                }
                Toast.makeText(this, "Carpeta BSO eliminada (modo Original).", Toast.LENGTH_SHORT).show()
            }
        )
    }

    private fun openSoleilBsoTesterMenu() {
        val curId = viewportView.withEngineLock { engine.getCurrentBgmId() }
        val tracks = BsoPlayer.SOLEIL_TRACKS
        val labels = tracks.map { spec ->
            val hasOgg = bsoPlayer.hasMatchedTrack(spec.id)
            val tag = if (hasOgg) "♪ .ogg" else "MD"
            val mark = if (spec.id == curId) " ◀" else ""
            String.format("0x%02X — %s [%s]%s", spec.id, spec.canonicalName, tag, mark)
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("Probador BSO Soleil (26 pistas)")
            .setItems(labels) { _, idx ->
                val spec = tracks[idx]
                viewportView.withEngineLock {
                    engine.debugTriggerBgm(spec.id)
                }
                Toast.makeText(
                    this,
                    String.format("Reproduciendo 0x%02X — %s", spec.id, spec.canonicalName),
                    Toast.LENGTH_SHORT
                ).show()
            }
            .setNeutralButton("Cambiar MD / .ogg") { _, _ ->
                openBsoDialog()
            }
            .setNegativeButton("Atrás") { _, _ -> openDebugMenu() }
            .show()
    }

    private fun openThorBsoTesterMenu() {
        val curId = viewportView.withEngineLock { engine.getCurrentBgmId() }
        val tracks = BsoPlayer.THOR_ALL_TRACKS
        val labels = tracks.map { spec ->
            val hasOgg = bsoPlayer.hasMatchedTrack(spec.id)
            val tag = if (hasOgg) "♪ .ogg" else "MD"
            val mark = if (spec.id == curId) " ◀" else ""
            String.format("0x%04X — %s [%s]%s", spec.id, spec.canonicalName, tag, mark)
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("Probador BSO Thor (30 .ogg + 4 MD)")
            .setItems(labels) { _, idx ->
                val spec = tracks[idx]
                viewportView.withEngineLock {
                    engine.debugTriggerBgm(spec.id)
                }
                Toast.makeText(
                    this,
                    String.format("Reproduciendo 0x%04X — %s", spec.id, spec.canonicalName),
                    Toast.LENGTH_SHORT
                ).show()
            }
            .setNeutralButton("Cambiar MD / .ogg") { _, _ ->
                openBsoDialog()
            }
            .setNegativeButton("Atrás") { _, _ -> openDebugMenu() }
            .show()
    }

    private fun openLightCrusaderBsoTesterMenu() {
        val curId = viewportView.withEngineLock { engine.getCurrentBgmId() }
        val tracks = BsoPlayer.LIGHT_CRUSADER_ALL_TRACKS
        val labels = tracks.map { spec ->
            val hasOgg = bsoPlayer.hasMatchedTrack(spec.id)
            val tag = if (hasOgg) "♪ .ogg" else "MD"
            val mark = if (spec.id == curId) " ◀" else ""
            String.format("0x%02X — %s [%s]%s", spec.id, spec.canonicalName, tag, mark)
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("Probador BSO Light Crusader (28 .ogg + 4 MD)")
            .setItems(labels) { _, idx ->
                val spec = tracks[idx]
                viewportView.withEngineLock {
                    engine.debugTriggerBgm(spec.id)
                }
                Toast.makeText(
                    this,
                    String.format("Reproduciendo 0x%02X — %s", spec.id, spec.canonicalName),
                    Toast.LENGTH_SHORT
                ).show()
            }
            .setNeutralButton("Cambiar MD / .ogg") { _, _ ->
                openBsoDialog()
            }
            .setNegativeButton("Atrás") { _, _ -> openDebugMenu() }
            .show()
    }

    private fun openRomPickerForSlot(slot: GameSlot) {
        pendingRomPickerSlot = slot
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        startActivityForResult(intent, REQUEST_PICK_ROM)
    }

    private fun savedRomFile(slot: GameSlot): File = File(filesDir, slot.romFileName)
    private fun savedSramFile(slot: GameSlot): File = File(filesDir, slot.sramFileName)

    private fun loadSavedSramIfPresent(slot: GameSlot) {
        val file = savedSramFile(slot)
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

    private fun saveSramIfDirty(asyncDisk: Boolean = false) {
        val slot = activeSlot
        var dirtySlotMask = 0
        var activeNativeSlot = -1
        val data = viewportView.withEngineLock {
            if (!engine.isRomLoaded() || !engine.isSramDirty()) {
                return@withEngineLock null
            }
            dirtySlotMask = engine.getSramDirtySlotMask()
            activeNativeSlot = engine.getActiveNativeSaveSlot()
            val exported = engine.exportSram()
            if (exported != null && asyncDisk) {
                engine.clearSramDirty()
            }
            exported
        } ?: return
        if (achievementManager.isSessionCheatsTainted()) {
            val occupiedMask = viewportView.withEngineLock { engine.getOccupiedNativeSlotMask() }
            if (dirtySlotMask != 0) {
                for (s in 0..3) {
                    if ((dirtySlotMask and (1 shl s)) != 0 && (occupiedMask and (1 shl s)) != 0) {
                        achievementManager.markSramSlotTainted(slot, s)
                    }
                }
            } else if (activeNativeSlot in 0..3 && (occupiedMask and (1 shl activeNativeSlot)) != 0) {
                achievementManager.markSramSlotTainted(slot, activeNativeSlot)
            }
        }
        pruneErasedNativeSlots(slot)
        if (asyncDisk) {
            sramIoExecutor.execute {
                try {
                    synchronized(sramFileLock) {
                        savedSramFile(slot).writeBytes(data)
                    }
                } catch (_: Exception) {
                    // Reintentara en el siguiente ciclo o en onPause
                }
            }
        } else {
            try {
                synchronized(sramFileLock) {
                    savedSramFile(slot).writeBytes(data)
                }
                viewportView.withEngineLock {
                    engine.clearSramDirty()
                }
            } catch (_: Exception) {
                // Reintentara en el siguiente ciclo o en onPause
            }
        }
    }

    private fun pruneErasedNativeSlots(slot: GameSlot) {
        val tainted = achievementManager.getTaintedSramSlotList(slot)
        if (tainted.isEmpty()) return
        val occupiedMask = viewportView.withEngineLock { engine.getOccupiedNativeSlotMask() }
        var changed = false
        for (s in tainted) {
            if ((occupiedMask and (1 shl s)) == 0) {
                achievementManager.clearSramSlotTainted(slot, s)
                changed = true
            }
        }
        val newMask = achievementManager.getTaintedSramSlotMask(slot)
        viewportView.withEngineLock {
            engine.setTaintedSramSlotMask(newMask)
        }
        if (changed) {
            runOnUiThread {
                updateTitleWithRoom(lastReportedRoomId)
                updateButtonStyles()
            }
        }
    }

    private fun hasLiveCheatsEnabled(): Boolean {
        return viewportView.withEngineLock {
            engine.isDebugGodMode() ||
                engine.isDebugOneShot() ||
                engine.isDebugDoubleJump() ||
                engine.isDebugNoWind() ||
                engine.isDebugNoIce() ||
                engine.isDebugOpenDoors()
        }
    }

    private fun detectMegaDriveRomSlot(bytes: ByteArray): Pair<Boolean, GameSlot?> {
        if (bytes.size < 0x200) return false to null
        // Soportar ROM binaria estándar (.md/.bin/.gen) o interleaved (.smd de 512 bytes de cabecera)
        val hasSegaDirect = String(bytes, 0x100, 16, Charsets.ISO_8859_1).contains("SEGA", ignoreCase = true)
        val headerBytes = if (hasSegaDirect) {
            bytes
        } else {
            val isSmd = bytes.size >= 512 + 16384 && ((bytes.size - 512) % 16384 == 0) &&
                (bytes[8].toInt() and 0xFF) == 0xAA && (bytes[9].toInt() and 0xFF) == 0xBB
            if (!isSmd) return false to null
            val block = ByteArray(16384)
            for (i in 0 until 8192) {
                block[i * 2] = bytes[512 + 8192 + i]
                block[i * 2 + 1] = bytes[512 + i]
            }
            if (!String(block, 0x100, 16, Charsets.ISO_8859_1).contains("SEGA", ignoreCase = true)) {
                return false to null
            }
            block
        }
        val titles = String(headerBytes, 0x120, 96, Charsets.ISO_8859_1).uppercase()
        val detected = when {
            titles.contains("SOLEIL") || titles.contains("CENTY") || titles.contains("RAGNA") -> GameSlot.SOLEIL
            titles.contains("STORY OF THOR") || titles.contains("BEYOND OASIS") || titles.contains("THOR") -> GameSlot.STORY_OF_THOR
            titles.contains("LIGHT CRUSADER") -> GameSlot.LIGHT_CRUSADER
            else -> null
        }
        return true to detected
    }

    private fun importRomFromUri(slot: GameSlot, uri: Uri) {
        try {
            val bytes = contentResolver.openInputStream(uri)?.use { input ->
                input.readBytes()
            }
            if (bytes == null || bytes.isEmpty()) {
                Toast.makeText(this, "No se pudo leer el archivo elegido.", Toast.LENGTH_LONG).show()
                return
            }
            val (valid, detectedSlot) = detectMegaDriveRomSlot(bytes)
            if (!valid) {
                GrimoireDialog.showNotice(
                    activity = this,
                    title = "Archivo no válido",
                    message = "El archivo elegido no es una ROM válida de Sega Mega Drive (.md, .bin, .gen o .smd)."
                )
                return
            }
            if (detectedSlot != slot) {
                val msg = if (detectedSlot != null) {
                    "La ROM elegida pertenece a ${detectedSlot.title}, no a ${slot.title}.\n\nCada sección solo acepta su propia ROM."
                } else {
                    "La ROM de Mega Drive elegida no corresponde a ${slot.title}.\n\nCada sección solo acepta su propia ROM."
                }
                GrimoireDialog.showNotice(
                    activity = this,
                    title = "ROM incorrecta",
                    message = msg
                )
                return
            }
            if (isLauncherVisible) {
                savedRomFile(slot).writeBytes(bytes)
                refreshLauncherCards()
                Toast.makeText(
                    this,
                    "ROM de ${slot.title} lista.",
                    Toast.LENGTH_SHORT
                ).show()
                return
            }
            loadAndStartSlot(slot, bytes, persistRom = true)
            Toast.makeText(
                this,
                "${slot.title} listo. Pulsa Select para abrir el menú.",
                Toast.LENGTH_SHORT
            ).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Error al abrir la ROM: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun getCurrentWindowPixelSize(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            bounds.width().coerceAtLeast(1) to bounds.height().coerceAtLeast(1)
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(dm)
            dm.widthPixels.coerceAtLeast(1) to dm.heightPixels.coerceAtLeast(1)
        }
    }

    private fun detectConsoleAspectMode(): AspectMode {
        val (rawW, rawH) = getCurrentWindowPixelSize()
        val longSide = maxOf(rawW, rawH).toFloat()
        val shortSide = minOf(rawW, rawH).coerceAtLeast(1).toFloat()
        val screenRatio = longSide / shortSide

        return when {
            screenRatio <= 1.07f -> AspectMode.RATIO_1_1   // ej. Anbernic RG Rotate (720x720)
            screenRatio <= 1.24f -> AspectMode.RATIO_8_7   // ej. Retroid Pocket Classic (1240x1080)
            screenRatio <= 1.47f -> AspectMode.RATIO_4_3   // ej. Retroid Pocket DUO inferior 4:3
            screenRatio <= 1.69f -> AspectMode.RATIO_16_10 // ej. Steam Deck (1280x800) / tablets 16:10
            else -> AspectMode.RATIO_16_9                  // ej. Retroid Pocket DUO superior 16:9
        }
    }

    private fun saveAspectAutoPref(auto: Boolean) {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ASPECT_AUTO, auto)
            .apply()
    }

    private fun loadAspectSettingsAndApply() {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        aspectAutoMode = prefs.getBoolean(KEY_ASPECT_AUTO, true)
        val detected = detectConsoleAspectMode()
        val lastScreen = prefs.getInt(KEY_LAST_SCREEN_ASPECT, KEY_UNSET)
        // Si la app se abrió en una pantalla diferente (ej. 16:9 <-> 4:3 en Retroid Pocket DUO),
        // se adapta automáticamente a la nueva pantalla.
        if (lastScreen != detected.id) {
            prefs.edit().putInt(KEY_LAST_SCREEN_ASPECT, detected.id).apply()
            aspectAutoMode = true
            saveAspectAutoPref(true)
        }
        val targetMode = if (aspectAutoMode) {
            detected
        } else {
            val savedId = prefs.getInt(KEY_ASPECT_MODE_V2, KEY_UNSET)
            AspectMode.values().firstOrNull { it.id == savedId } ?: detected
        }
        selectAspectMode(targetMode, persist = false)
    }

    private fun enableAutoAspectMode() {
        aspectAutoMode = true
        saveAspectAutoPref(true)
        selectAspectMode(detectConsoleAspectMode(), persist = false)
    }

    private fun applyAutoAspectIfEnabled() {
        val detected = detectConsoleAspectMode()
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val lastScreen = prefs.getInt(KEY_LAST_SCREEN_ASPECT, KEY_UNSET)
        if (lastScreen != detected.id) {
            prefs.edit().putInt(KEY_LAST_SCREEN_ASPECT, detected.id).apply()
            aspectAutoMode = true
            saveAspectAutoPref(true)
        }
        if (aspectAutoMode && activeMode != detected) {
            selectAspectMode(detected, persist = false)
        }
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
        viewportView.requestRender()
    }

    private fun setFullscreen(enabled: Boolean) {
        isFullscreen = enabled
        grimoireOverlay.visibility = if (enabled) View.GONE else View.VISIBLE

        if (enabled) {
            if (!isLauncherVisible) {
                audioOutput.start()
                bsoPlayer.setAppPaused(false)
                viewportView.startRendering()
                updateInGameMenuHint(lastReportedInGameMenuMode)
            }
        } else {
            inGameMenuHintView.visibility = View.GONE
            keyPadMask = 0
            touchPadMask = 0
            axisPadMask = 0
            syncPadState()
            viewportView.stopRendering()
            audioOutput.pause()
            bsoPlayer.setAppPaused(true)
            updateUiState()
            updateBsoButton()
            updateButtonStyles()
            updateControlsVisibility()
            grimoireRow = 0
            grimoireCol = 0
            refreshGrimoireFocusVisuals()
        }
        applySystemBarsVisibility(true)
        viewportView.requestRender()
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

    private fun updateTitleWithRoom(roomId: Int) {
        val bgmId = if (lastReportedBgmId > 0) lastReportedBgmId else 0
        if (bgmId > 0 && bsoPlayer.isSlotSupported(activeSlot)) {
            val trackLabel = bsoPlayer.getTrackDisplayName(bgmId)
            val srcTag = if (bsoPlayer.remasteredEnabled && bsoPlayer.hasMatchedTrack(bgmId)) "[.ogg]" else "[MD]"
            bgmBannerText.text = "♪ $trackLabel $srcTag"
            bgmBannerText.visibility = View.VISIBLE
        } else {
            bgmBannerText.visibility = View.GONE
        }

        titleView.text = if (DEBUG_TOOLS_ENABLED) {
            val god = engine.isDebugGodMode()
            val oneShot = engine.isDebugOneShot()
            when (activeSlot) {
                GameSlot.STORY_OF_THOR -> {
                    val base = if (roomId >= 0) {
                        "${activeSlot.shortTitle} · Zona ${formatThorZoneId(roomId)}"
                    } else {
                        "${activeSlot.shortTitle} · Zona --"
                    }
                    val cheatTag = when {
                        god && oneShot -> " · FULLCHEAT"
                        god -> " · DIOS"
                        oneShot -> " · 1-HIT"
                        else -> ""
                    }
                    "$base$cheatTag"
                }
                GameSlot.LIGHT_CRUSADER -> {
                    val dj = engine.isDebugDoubleJump()
                    val wind = engine.isDebugNoWind()
                    val ice = engine.isDebugNoIce()
                    val doors = engine.isDebugOpenDoors()
                    val activeCount = listOf(god, oneShot, dj, wind, ice, doors).count { it }
                    val cheatTag = when {
                        activeCount >= 2 -> " · FULLCHEAT"
                        god -> " · DIOS"
                        oneShot -> " · 1-HIT"
                        dj -> " · 2xSALTO"
                        wind -> " · -VIENTO"
                        ice -> " · -HIELO"
                        doors -> " · PUERTAS"
                        else -> ""
                    }
                    "${activeSlot.shortTitle} · ${formatLightCrusaderRoomId(roomId)}$cheatTag"
                }
                else -> {
                    val base = if (roomId >= 0) {
                        String.format("%s · Sala 0x%02X (%d)", activeSlot.shortTitle, roomId, roomId)
                    } else {
                        "${activeSlot.shortTitle} · Sala --"
                    }
                    val cheatTag = when {
                        god && oneShot -> " · FULLCHEAT"
                        god -> " · DIOS"
                        oneShot -> " · 1-HIT"
                        else -> ""
                    }
                    "$base$cheatTag"
                }
            }
        } else {
            if (achievementManager.isSessionCheatsTainted()) {
                "${activeSlot.title} · Trucos"
            } else {
                activeSlot.title
            }
        }
    }

    private fun updateUiState() {
        var summary = ""
        var isLoaded = false
        var curRoom = -1
        var curBgm = 0
        viewportView.withEngineLock {
            summary = engine.getStatusSummary()
            isLoaded = engine.isRomLoaded()
            curRoom = engine.getDebugCurrentRoom()
            curBgm = engine.getCurrentBgmId()
        }
        lastReportedRoomId = curRoom
        lastReportedBgmId = curBgm
        updateTitleWithRoom(curRoom)
        statusText.text = summary
        resetButton.visibility = if (isLoaded) View.VISIBLE else View.GONE
        cheatsButton.visibility = if (isLoaded) View.VISIBLE else View.GONE
        gameControlsButton.visibility = if (isLoaded) View.VISIBLE else View.GONE
        if (DEBUG_TOOLS_ENABLED) {
            debugButton.visibility = if (isLoaded) View.VISIBLE else View.GONE
        }
    }

    private fun updateControlsVisibility() {
        val visible = !isLauncherVisible && viewportView.withEngineLock { engine.isRomLoaded() } && showTouchControls
        touchControlsView.visibility = if (visible) View.VISIBLE else View.GONE
        updateInGameMenuHint(lastReportedInGameMenuMode)
    }

    private fun openAspectRatioMenu() {
        val detected = detectConsoleAspectMode()
        val items = listOf(
            "Auto — Pantalla actual (${detected.label})" + if (aspectAutoMode) "  ✓" else "",
            "4:3 — Clásico Mega Drive" + if (!aspectAutoMode && activeMode == AspectMode.RATIO_4_3) "  ✓" else "",
            "16:10 — Steam Deck / Panorámico" + if (!aspectAutoMode && activeMode == AspectMode.RATIO_16_10) "  ✓" else "",
            "16:9 — Panorámico" + if (!aspectAutoMode && activeMode == AspectMode.RATIO_16_9) "  ✓" else "",
            "8:7 — Pantalla casi cuadrada" + if (!aspectAutoMode && activeMode == AspectMode.RATIO_8_7) "  ✓" else "",
            "1:1 — Pantalla cuadrada" + if (!aspectAutoMode && activeMode == AspectMode.RATIO_1_1) "  ✓" else ""
        )
        GrimoireDialog.showList(
            activity = this,
            title = "Relación de aspecto",
            subtitle = "Auto se adapta al instante a la pantalla en la que juegas",
            items = items
        ) { which ->
            when (which) {
                0 -> enableAutoAspectMode()
                1 -> { aspectAutoMode = false; saveAspectAutoPref(false); selectAspectMode(AspectMode.RATIO_4_3) }
                2 -> { aspectAutoMode = false; saveAspectAutoPref(false); selectAspectMode(AspectMode.RATIO_16_10) }
                3 -> { aspectAutoMode = false; saveAspectAutoPref(false); selectAspectMode(AspectMode.RATIO_16_9) }
                4 -> { aspectAutoMode = false; saveAspectAutoPref(false); selectAspectMode(AspectMode.RATIO_8_7) }
                5 -> { aspectAutoMode = false; saveAspectAutoPref(false); selectAspectMode(AspectMode.RATIO_1_1) }
            }
            if (!isFullscreen) {
                refreshGrimoireFocusVisuals()
            }
        }
    }

    private fun loadVisualFilterForSlot(slot: GameSlot) {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val perGameKey = "${KEY_VISUAL_FILTER}_${slot.name}"
        activeVisualFilter = VisualFilterMode.fromId(prefs.getString(perGameKey, VisualFilterMode.NONE.id))
        viewportView.setVisualFilterMode(activeVisualFilter)
        updateButtonStyles()
    }

    private fun loadVisualAndHapticPrefs() {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        loadVisualFilterForSlot(activeSlot)
        activeHapticIntensity = HapticIntensity.fromId(prefs.getString(KEY_HAPTIC_INTENSITY, HapticIntensity.MEDIUM.id))
        hapticManager.intensity = activeHapticIntensity
        updateButtonStyles()
    }

    private fun openVisualFilterMenu() {
        val modes = VisualFilterMode.values()
        val items = modes.map { mode ->
            val check = if (mode == activeVisualFilter) "  ✓" else ""
            "${mode.title}$check"
        }
        GrimoireDialog.showList(
            activity = this,
            title = "Filtro visual · ${activeSlot.title}",
            subtitle = null,
            items = items,
            initialSelection = activeVisualFilter.ordinal
        ) { which ->
            val chosen = modes.getOrNull(which) ?: VisualFilterMode.NONE
            activeVisualFilter = chosen
            viewportView.setVisualFilterMode(chosen)
            getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .edit()
                .putString("${KEY_VISUAL_FILTER}_${activeSlot.name}", chosen.id)
                .apply()
            updateButtonStyles()
            setFullscreen(true)
        }
    }

    private fun openHapticMenu() {
        val levels = HapticIntensity.values()
        val items = levels.map { level ->
            val check = if (level == activeHapticIntensity) "  ✓" else ""
            "${level.title} — ${level.description}$check"
        }
        val subtitle = if (hapticManager.isHardwareSupported()) {
            "Vibra al recibir daño, K.O., usar magia/curar y pulsar botones táctiles"
        } else {
            "Este dispositivo no reporta motor de vibración"
        }
        GrimoireDialog.showList(
            activity = this,
            title = "Vibración háptica",
            subtitle = subtitle,
            items = items,
            initialSelection = activeHapticIntensity.ordinal
        ) { which ->
            val chosen = levels.getOrNull(which) ?: HapticIntensity.OFF
            activeHapticIntensity = chosen
            hapticManager.intensity = chosen
            hapticManager.resetContext(suppressMs = 200L)
            getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .edit()
                .putString(KEY_HAPTIC_INTENSITY, chosen.id)
                .apply()
            if (chosen != HapticIntensity.OFF) {
                hapticManager.triggerPreviewPulse()
            }
            updateButtonStyles()
            if (!isFullscreen) {
                refreshGrimoireFocusVisuals()
            }
        }
    }

    private fun updateButtonStyles() {
        aspectMenuButton.text = if (aspectAutoMode) {
            "Pantalla: Auto (${activeMode.label})"
        } else {
            "Pantalla: ${activeMode.label}"
        }
        filterMenuButton.text = "Filtro: ${activeVisualFilter.shortLabel}"
        hapticMenuButton.text = "Vibración: ${activeHapticIntensity.shortLabel}"
        val achSum = achievementManager.getSummary(AchievementGame.fromSlot(activeSlot))
        achievementsMenuButton.text = "🏆 Logros (${achSum.unlockedCount}/${achSum.totalCount})"
        if (achievementManager.isSessionCheatsTainted()) {
            cheatsButton.text = "⚠ Trucos (ON)"
            cheatsButton.setTextColor(Color.parseColor("#FBBF24"))
        } else {
            cheatsButton.text = "✨ Trucos"
            cheatsButton.setTextColor(Color.parseColor("#E9D5FF"))
        }
    }

    private fun openCheatsMenu(initialSelection: Int = 0) {
        val loaded = viewportView.withEngineLock { engine.isRomLoaded() }
        if (!loaded) {
            Toast.makeText(this, "Carga una ROM primero.", Toast.LENGTH_SHORT).show()
            return
        }

        var godMode = false
        var oneShot = false
        var doubleJump = false
        var noWind = false
        var noIce = false
        var openDoors = false
        viewportView.withEngineLock {
            godMode = engine.isDebugGodMode()
            oneShot = engine.isDebugOneShot()
            if (activeSlot == GameSlot.LIGHT_CRUSADER) {
                doubleJump = engine.isDebugDoubleJump()
                noWind = engine.isDebugNoWind()
                noIce = engine.isDebugNoIce()
                openDoors = engine.isDebugOpenDoors()
            }
        }
        val anyToggleActive = godMode || oneShot || doubleJump || noWind || noIce || openDoors

        val currentNativeSlot = viewportView.withEngineLock { engine.getActiveNativeSaveSlot() }
        pruneErasedNativeSlots(activeSlot)
        val taintedSlots = achievementManager.getTaintedSramSlotList(activeSlot)
        val currentSlotTainted = currentNativeSlot in 0..3 && taintedSlots.contains(currentNativeSlot)
        val subtitle = when {
            currentSlotTainted ->
                "⚠ La Ranura nativa ${currentNativeSlot + 1} está marcada con trucos · Logros desactivados en esta partida (otras ranuras siguen limpias)"
            achievementManager.isSessionCheatsTainted() ->
                "⚠ Trucos usados en esta sesión · Si guardas, solo esa ranura quedará marcada sin logros"
            taintedSlots.isNotEmpty() -> {
                val nums = taintedSlots.joinToString(", ") { "${it + 1}" }
                "Ranuras con trucos en este juego: $nums · Activar trucos desactiva logros en esta partida"
            }
            else ->
                "Activar trucos desactiva logros y marca solo la ranura donde guardes (nativa o guardado rápido)"
        }

        val items = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()

        fun onCheatEnabled(detailText: String) {
            achievementManager.markCheatUsedInSession()
            viewportView.withEngineLock {
                engine.markAchievementsCheatsTainted()
            }
            updateTitleWithRoom(lastReportedRoomId)
            updateButtonStyles()
            setFullscreen(true)
            showCheatsWarningBanner(detailText)
        }

        fun onCheatDisabled(toastText: String) {
            updateTitleWithRoom(lastReportedRoomId)
            updateButtonStyles()
            setFullscreen(true)
            Toast.makeText(this, toastText, Toast.LENGTH_SHORT).show()
        }

        when (activeSlot) {
            GameSlot.SOLEIL -> {
                items.add("Modo Dios (Vida infinita): ${if (godMode) "ON  ✓" else "OFF"}")
                actions.add {
                    val next = !godMode
                    viewportView.withEngineLock { engine.setDebugGodMode(next) }
                    if (next) {
                        onCheatEnabled("Modo Dios activado · Reinicia el juego para reactivar logros")
                    } else {
                        onCheatDisabled("Modo Dios desactivado.")
                    }
                }

                items.add("One Shot (Enemigos y jefes de 1 golpe): ${if (oneShot) "ON  ✓" else "OFF"}")
                actions.add {
                    val next = !oneShot
                    viewportView.withEngineLock { engine.setDebugOneShot(next) }
                    if (next) {
                        onCheatEnabled("One Shot activado · Reinicia el juego para reactivar logros")
                    } else {
                        onCheatDisabled("One Shot desactivado.")
                    }
                }

                items.add("Desbloquear todo (8 Manzanas, 9999 Oro y Animales)")
                actions.add {
                    viewportView.withEngineLock { engine.debugUnlockAll() }
                    onCheatEnabled("Todo desbloqueado · Reinicia el juego para reactivar logros")
                }
            }

            GameSlot.STORY_OF_THOR -> {
                items.add("Modo Dios (Vida y Espíritu infinitos): ${if (godMode) "ON  ✓" else "OFF"}")
                actions.add {
                    val next = !godMode
                    viewportView.withEngineLock { engine.setDebugGodMode(next) }
                    if (next) {
                        onCheatEnabled("Modo Dios activado · Reinicia el juego para reactivar logros")
                    } else {
                        onCheatDisabled("Modo Dios desactivado.")
                    }
                }

                items.add("One Shot (Enemigos y jefes de 1 golpe): ${if (oneShot) "ON  ✓" else "OFF"}")
                actions.add {
                    val next = !oneShot
                    viewportView.withEngineLock { engine.setDebugOneShot(next) }
                    if (next) {
                        onCheatEnabled("One Shot activado · Reinicia el juego para reactivar logros")
                    } else {
                        onCheatDisabled("One Shot desactivado.")
                    }
                }

                items.add("Desbloquear todo (4 Espíritus, Armas ∞ y Objetos)")
                actions.add {
                    viewportView.withEngineLock { engine.debugUnlockAll() }
                    onCheatEnabled("Todo desbloqueado · Reinicia el juego para reactivar logros")
                }
            }

            GameSlot.LIGHT_CRUSADER -> {
                items.add("Modo Dios (Invulnerable + Vida y Magia): ${if (godMode) "ON  ✓" else "OFF"}")
                actions.add {
                    val next = !godMode
                    viewportView.withEngineLock { engine.setDebugGodMode(next) }
                    if (next) {
                        onCheatEnabled("Modo Dios activado · Reinicia el juego para reactivar logros")
                    } else {
                        onCheatDisabled("Modo Dios desactivado.")
                    }
                }

                items.add("One Shot (Enemigos y jefes de 1 golpe): ${if (oneShot) "ON  ✓" else "OFF"}")
                actions.add {
                    val next = !oneShot
                    viewportView.withEngineLock { engine.setDebugOneShot(next) }
                    if (next) {
                        onCheatEnabled("One Shot activado · Reinicia el juego para reactivar logros")
                    } else {
                        onCheatDisabled("One Shot desactivado.")
                    }
                }

                items.add("Doble Salto: ${if (doubleJump) "ON  ✓" else "OFF"}")
                actions.add {
                    val next = !doubleJump
                    viewportView.withEngineLock { engine.setDebugDoubleJump(next) }
                    if (next) {
                        onCheatEnabled("Doble Salto activado · Reinicia el juego para reactivar logros")
                    } else {
                        onCheatDisabled("Doble Salto desactivado.")
                    }
                }

                items.add("Sin viento ni corrientes: ${if (noWind) "ON  ✓" else "OFF"}")
                actions.add {
                    val next = !noWind
                    viewportView.withEngineLock { engine.setDebugNoWind(next) }
                    if (next) {
                        onCheatEnabled("Sin viento ni corrientes activado · Reinicia para reactivar logros")
                    } else {
                        onCheatDisabled("Viento y corrientes restaurados.")
                    }
                }

                items.add("Sin suelo de hielo: ${if (noIce) "ON  ✓" else "OFF"}")
                actions.add {
                    val next = !noIce
                    viewportView.withEngineLock { engine.setDebugNoIce(next) }
                    if (next) {
                        onCheatEnabled("Sin suelo de hielo activado · Reinicia para reactivar logros")
                    } else {
                        onCheatDisabled("Suelo de hielo restaurado.")
                    }
                }

                items.add("Abrir todas las puertas: ${if (openDoors) "ON  ✓" else "OFF"}")
                actions.add {
                    val next = !openDoors
                    viewportView.withEngineLock { engine.setDebugOpenDoors(next) }
                    if (next) {
                        onCheatEnabled("Abrir todas las puertas activado · Reinicia para reactivar logros")
                    } else {
                        onCheatDisabled("Puertas restauradas.")
                    }
                }

                items.add("Desbloquear todo (990 HP, 9999 Oro, Magias y Equipo)")
                actions.add {
                    viewportView.withEngineLock { engine.debugUnlockAll() }
                    onCheatEnabled("Todo desbloqueado · Reinicia el juego para reactivar logros")
                }
            }
        }

        if (anyToggleActive) {
            items.add("Desactivar todos los trucos activos")
            actions.add {
                viewportView.withEngineLock {
                    engine.setDebugGodMode(false)
                    engine.setDebugOneShot(false)
                    if (activeSlot == GameSlot.LIGHT_CRUSADER) {
                        engine.setDebugDoubleJump(false)
                        engine.setDebugNoWind(false)
                        engine.setDebugNoIce(false)
                        engine.setDebugOpenDoors(false)
                    }
                }
                onCheatDisabled("Todos los trucos desactivados.")
            }
        }

        GrimoireDialog.showList(
            activity = this,
            title = "✨ Trucos · ${activeSlot.title}",
            subtitle = subtitle,
            items = items,
            initialSelection = initialSelection.coerceIn(0, (items.size - 1).coerceAtLeast(0))
        ) { which ->
            actions.getOrNull(which)?.invoke()
        }
    }

    private fun showCheatsWarningBanner(
        detailLine: String,
        headerLine: String = "⚠ TRUCOS ACTIVOS · LOGROS DESACTIVADOS"
    ) {
        hideBannerRunnable?.let { achievementBannerView.removeCallbacks(it) }
        achievementBannerView.animate().cancel()

        val line1 = headerLine
        val ssb = android.text.SpannableStringBuilder()
        ssb.append(line1)
        ssb.setSpan(
            android.text.style.ForegroundColorSpan(Color.parseColor("#FBBF24")),
            0, line1.length,
            android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        ssb.setSpan(
            android.text.style.StyleSpan(Typeface.BOLD),
            0, line1.length,
            android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        ssb.append("\n")
        val subStart = ssb.length
        ssb.append(detailLine)
        ssb.setSpan(
            android.text.style.ForegroundColorSpan(Color.parseColor(TrinidadTheme.TEXT_IVORY)),
            subStart, ssb.length,
            android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        ssb.setSpan(
            android.text.style.RelativeSizeSpan(0.90f),
            subStart, ssb.length,
            android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )

        achievementBannerView.text = ssb
        achievementBannerView.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.parseColor("#F533180A"), Color.parseColor("#FA1A0B05"))
        ).apply {
            cornerRadius = dp(12).toFloat()
            setStroke(dp(2), Color.parseColor("#F59E0B"))
        }
        achievementBannerView.visibility = View.VISIBLE
        achievementBannerView.alpha = 0f
        achievementBannerView.requestLayout()
        achievementBannerView.animate()
            .alpha(1f)
            .setDuration(220L)
            .start()

        val hideTask = Runnable {
            achievementBannerView.animate()
                .alpha(0f)
                .setDuration(260L)
                .withEndAction { achievementBannerView.visibility = View.GONE }
                .start()
        }
        hideBannerRunnable = hideTask
        achievementBannerView.postDelayed(hideTask, 4200L)
    }

    private fun openProfileDialog() {
        AchievementHubDialog.showProfileEditor(
            activity = this,
            manager = achievementManager,
            onPickAvatarFromGallery = { openAvatarPicker() }
        ) {
            if (isLauncherVisible) {
                refreshLauncherCards()
            }
        }
    }

    private fun openAchievementsHub(lockedGame: AchievementGame? = null) {
        AchievementHubDialog.showHub(
            activity = this,
            manager = achievementManager,
            lockedGame = lockedGame,
            onResetAchievements = { targetGame ->
                if (targetGame == null) {
                    achievementManager.resetAllProgress()
                } else {
                    achievementManager.resetGameProgress(targetGame)
                }
                val remainingIds = achievementManager.getUnlockedNumericIds()
                viewportView.withEngineLock {
                    engine.setUnlockedAchievementIds(remainingIds)
                    if (!achievementManager.isSessionCheatsTainted()) {
                        engine.resetAchievementsSession(30)
                    }
                }
                updateButtonStyles()
                if (isLauncherVisible) {
                    refreshLauncherCards()
                }
                val label = targetGame?.label ?: "todos los juegos"
                Toast.makeText(this, "Logros de $label reiniciados.", Toast.LENGTH_SHORT).show()
            }
        ) {
            updateButtonStyles()
            if (isLauncherVisible) {
                refreshLauncherCards()
            } else if (!isFullscreen) {
                refreshGrimoireFocusVisuals()
            }
        }
    }

    private fun openAvatarPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQUEST_PICK_AVATAR)
        } catch (_: Throwable) {
            Toast.makeText(this, "No se pudo abrir la Galería.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun scheduleRefinedAchievementCapture(ids: List<String>, delayMs: Long, retryMs: Long) {
        viewportView.postDelayed({
            if (!isFullscreen || isLauncherVisible) return@postDelayed
            val bmp = viewportView.captureThumbnailBitmap(maxWidth = 426)
            val saved = achievementManager.updateScreenshotsForIds(ids, bmp)
            if (!saved && retryMs > 0L) {
                scheduleRefinedAchievementCapture(ids, retryMs, 0L)
            }
        }, delayMs)
    }

    private fun showAchievementBanner(def: AchievementDef) {
        AchievementSoundPlayer.playTrophyChime()
        hideBannerRunnable?.let { achievementBannerView.removeCallbacks(it) }
        achievementBannerView.animate().cancel()

        val line1 = "${def.tier.icon} ¡LOGRO DESBLOQUEADO!  +${def.points} pts"
        val line2 = "${def.title} · ${def.game.label}"
        val ssb = android.text.SpannableStringBuilder()
        ssb.append(line1)
        ssb.setSpan(
            android.text.style.ForegroundColorSpan(Color.parseColor(TrinidadTheme.GOLD_BRIGHT)),
            0, line1.length,
            android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        ssb.setSpan(
            android.text.style.StyleSpan(Typeface.BOLD),
            0, line1.length,
            android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        ssb.append("\n")
        val subStart = ssb.length
        ssb.append(line2)
        ssb.setSpan(
            android.text.style.ForegroundColorSpan(Color.parseColor(TrinidadTheme.TEXT_IVORY)),
            subStart, ssb.length,
            android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        ssb.setSpan(
            android.text.style.RelativeSizeSpan(0.92f),
            subStart, ssb.length,
            android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )

        achievementBannerView.text = ssb
        achievementBannerView.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.parseColor("#F4182238"), Color.parseColor("#FA0B101D"))
        ).apply {
            cornerRadius = dp(12).toFloat()
            setStroke(dp(2), Color.parseColor(def.tier.borderHex))
        }
        achievementBannerView.visibility = View.VISIBLE
        achievementBannerView.alpha = 0f
        achievementBannerView.requestLayout()
        achievementBannerView.animate()
            .alpha(1f)
            .setDuration(220L)
            .start()

        val hideTask = Runnable {
            achievementBannerView.animate()
                .alpha(0f)
                .setDuration(260L)
                .withEndAction { achievementBannerView.visibility = View.GONE }
                .start()
        }
        hideBannerRunnable = hideTask
        achievementBannerView.postDelayed(hideTask, 4400L)
    }

    private fun debugTestUnlockAchievement() {
        val unlocked = achievementManager.debugUnlockNextForGame(activeSlot) {
            viewportView.captureThumbnailBitmap(maxWidth = 426)
        }
        setFullscreen(true)
        if (unlocked == null) {
            Toast.makeText(this, "No hay logros disponibles para probar.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun confirmResetAchievements() {
        GrimoireDialog.showConfirm(
            activity = this,
            title = "Reiniciar logros",
            message = "¿Seguro que quieres borrar todos los logros y capturas automáticas guardadas?",
            confirmLabel = "Borrar todo"
        ) {
            achievementManager.resetAllProgress()
            viewportView.withEngineLock {
                engine.setUnlockedAchievementIds(IntArray(0))
                engine.resetAchievementsSession(30)
            }
            updateButtonStyles()
            if (isLauncherVisible) {
                refreshLauncherCards()
            }
            Toast.makeText(this, "Logros y capturas reiniciados.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun createGrimoireButton(
        label: String,
        fgHex: String,
        borderHex: String = TrinidadTheme.GOLD_BORDER_IDLE,
        onClick: () -> Unit
    ): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            minWidth = 0
            minimumWidth = 0
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(8), 0, dp(8), 0)
            setTextColor(Color.parseColor(fgHex))
            disableSystemHighlight(this)
            background = TrinidadTheme.grimoireActionRowDrawable(
                this@MainActivity,
                selected = false,
                accentHex = borderHex
            )
            setOnClickListener { onClick() }
        }
    }

    private fun grimoireHalfBtnParams(isLeft: Boolean): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(
            0,
            dp(38),
            1f
        ).apply {
            if (isLeft) marginEnd = dp(3) else marginStart = dp(3)
        }
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    // =========================================================================
    // Fase 9P — Exportar / Importar progreso (.sllbackup) entre consolas
    // =========================================================================

    private fun openBackupHub() {
        saveSramIfDirty()
        val summary = ProgressBackupManager.getLocalSummary(this, achievementManager)
        BackupDialog.showBackupHub(
            activity = this,
            localSummary = summary,
            onShareBackup = { shareBackupFileAsync() },
            onSaveBackupToStorage = { openExportBackupPicker() },
            onImportBackup = { openImportBackupPicker() }
        )
    }

    private fun shareBackupFileAsync() {
        saveSramIfDirty()
        Thread {
            val intent = ProgressBackupManager.buildShareBackupIntent(this, achievementManager)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (intent != null) {
                    try {
                        startActivity(intent)
                    } catch (_: Throwable) {
                        Toast.makeText(this, "No se pudo abrir el menú de compartir.", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    Toast.makeText(this, "No se pudo generar el archivo .sllbackup.", Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun openExportBackupPicker() {
        saveSramIfDirty()
        try {
            val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/octet-stream"
                putExtra(Intent.EXTRA_TITLE, ProgressBackupManager.suggestedFileName())
            }
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQUEST_EXPORT_BACKUP)
        } catch (_: Throwable) {
            Toast.makeText(this, "No se pudo abrir el selector de guardado.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openImportBackupPicker() {
        try {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQUEST_IMPORT_BACKUP)
        } catch (_: Throwable) {
            Toast.makeText(this, "No se pudo abrir el selector de archivos.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun exportBackupToUriAsync(uri: android.net.Uri) {
        Thread {
            val ok = ProgressBackupManager.exportToUri(this, achievementManager, uri)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                Toast.makeText(
                    this,
                    if (ok) "Backup .sllbackup guardado correctamente." else "Error al guardar el archivo .sllbackup.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }.start()
    }

    private fun inspectAndConfirmImportBackup(uri: android.net.Uri) {
        Thread {
            val summary = ProgressBackupManager.inspectBackupUri(this, uri)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (summary == null) {
                    Toast.makeText(
                        this,
                        "Archivo no válido. Selecciona un .sllbackup de Sol, Luz y Leyenda.",
                        Toast.LENGTH_LONG
                    ).show()
                    return@runOnUiThread
                }
                BackupDialog.showImportConfirm(
                    activity = this,
                    backupSummary = summary,
                    onMerge = { executeBackupImportAsync(uri, mergeMode = true) },
                    onOverwrite = { executeBackupImportAsync(uri, mergeMode = false) }
                )
            }
        }.start()
    }

    private fun executeBackupImportAsync(uri: android.net.Uri, mergeMode: Boolean) {
        Thread {
            val res = ProgressBackupManager.importFromUri(this, achievementManager, uri, mergeMode)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (res.ok) {
                    if (res.sramsImported > 0) {
                        // Invalida sesión suspendida en RAM para que al pulsar Jugar cargue el SRAM recién importado
                        suspendedSessionSlot = null
                    }
                    viewportView.withEngineLock {
                        engine.setUnlockedAchievementIds(achievementManager.getUnlockedNumericIds())
                        engine.resetAchievementsSession(90)
                    }
                    refreshLauncherCards()
                }
                Toast.makeText(this, res.message, Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    companion object {
        private const val DEBUG_TOOLS_ENABLED = false

        private const val REQUEST_PICK_ROM = 1001
        private const val REQUEST_PICK_BSO_FOLDER = 1002
        private const val REQUEST_PICK_AVATAR = 1003
        private const val REQUEST_EXPORT_BACKUP = 1004
        private const val REQUEST_IMPORT_BACKUP = 1005
        private const val REQUEST_PICK_BSO_ZIP = 1006
        private const val REQUEST_PICK_PACK_FOLDER = 1007
        private const val PREFS_NAME = "soleil_prefs"
        private const val KEY_ASPECT_MODE_V2 = "aspect_mode_v2"
        private const val KEY_ASPECT_AUTO = "aspect_auto_v1"
        private const val KEY_LAST_SCREEN_ASPECT = "last_screen_aspect_v1"
        private const val KEY_VISUAL_FILTER = "visual_filter_v1"
        private const val KEY_HAPTIC_INTENSITY = "haptic_intensity_v1"
        private const val KEY_INITIAL_PACK_DONE = "initial_pack_done_v1"
        private const val KEY_INITIAL_CONTROLS_MAPPED = "initial_controls_mapped_v1"
        private const val KEY_BIND_A = "bind_a"
        private const val KEY_BIND_B = "bind_b"
        private const val KEY_BIND_C = "bind_c"
        private const val KEY_BIND_X = "bind_x"
        private const val KEY_BIND_Y = "bind_y"
        private const val KEY_BIND_Z = "bind_z"
        private const val KEY_BIND_MODE = "bind_mode"
        private const val KEY_BIND_START = "bind_start"
        private const val KEY_BIND_MENU = "bind_menu"
        private const val KEY_UNSET = -1

        private const val SLOT_A = 0
        private const val SLOT_B = 1
        private const val SLOT_C = 2
        private const val SLOT_X = 3
        private const val SLOT_Y = 4
        private const val SLOT_Z = 5
        private const val SLOT_MODE = 6
        private const val SLOT_START = 7
        private const val SLOT_MENU = 8

        private const val LAUNCHER_ZONE_CONTINUE = 0
        private const val LAUNCHER_ZONE_CARDS = 1
        private const val LAUNCHER_ZONE_FOOTER = 2

        private val SOLEIL_CURATED_ROOMS = listOf(
            SoleilWarpTarget(0x27, "★ [8M] Palacio del Cielo — Cielo 1:1 / 8:7"),
            SoleilWarpTarget(0x2F, "★ [8M] Sombras sprites 1:1 / 8:7 (Sala 0x2F)"),
            SoleilWarpTarget(0x8B, "★ [8M] Sombras sprites 1:1 / 8:7 (Sala 0x8B)"),
            SoleilWarpTarget(0x6E, "★ [8K] Texto «¡por» corregido (Sala 0x6E)"),
            SoleilWarpTarget(0x85, "★ [8K] Iglesia pasado — Texto «hubo» (0x85)"),
            SoleilWarpTarget(0x01, "★ [8K] Pueblo Soleil — Entrada Iglesia (0x01)"),
            SoleilWarpTarget(0x01, "BGM 0x01 — Town (Pueblo Soleil)"),
            SoleilWarpTarget(0x10, "BGM 0x02 — Battle Theme 2 (Sala 0x10)"),
            SoleilWarpTarget(0x1B, "BGM 0x03 — Soleil Plaza (Sala 0x1B)"),
            SoleilWarpTarget(0x1A, "BGM 0x04 — Anemone Beach (Playa Anémona)"),
            SoleilWarpTarget(0x12, "BGM 0x05 — Root Temple (Templo Raíz)"),
            SoleilWarpTarget(0x14, "BGM 0x06 — Dahlia Valley (Valle Dalia)"),
            SoleilWarpTarget(0x04, "BGM 0x07 — Rafflesia Training Grounds (Rafresa)"),
            SoleilWarpTarget(0x00, "BGM 0x08 — Overworld Map (Mapa Mundial)"),
            SoleilWarpTarget(0x39, "BGM 0x09 — Battle Theme 1 (Jefe Pulpo)"),
            SoleilWarpTarget(0x1F, "BGM 0x0A — Animal Town (Pueblo Animal)"),
            SoleilWarpTarget(0x22, "BGM 0x0B — Monster Area (Sala 0x22)"),
            SoleilWarpTarget(0x45, "BGM 0x0C — Castle Freesia (Castillo Fresa)"),
            SoleilWarpTarget(0x28, "BGM 0x0D — Camellia Desert (Desierto Camelia)"),
            SoleilWarpTarget(0x80, "BGM 0x0E — Mother Monster (Madre Monstruo)"),
            SoleilWarpTarget(0x07, "BGM 0x0F — Place of Peace (Iglesia / San Cielo)"),
            SoleilWarpTarget(0x47, "BGM 0x10 — Tower of Babel (Torre de Babel)"),
            SoleilWarpTarget(0x41, "BGM 0x11 — Burn Daisy (Sala 0x41)"),
            SoleilWarpTarget(0x7F, "BGM 0x21 — Battle Theme 3 (Jefe Final 0x7F)"),
            SoleilWarpTarget(0x1C, "BGM 0x22 — Water Lily (Sala 0x1C)"),
            SoleilWarpTarget(0x1D, "BGM 0x23 — Fortuneteller (Sala 0x1D)"),
            SoleilWarpTarget(0x2F, "BGM 0x26 — Desert Palace (Palacio Camelia)"),
            SoleilWarpTarget(0x79, "BGM 0x29 — Dark Night (Noche Oscura)")
        )

        private val THOR_CURATED_ZONES = listOf(
            SoleilWarpTarget(0x10C00, "★ [8V] 0C-00 — Rocas cayendo desde el borde superior")
        )
    }
}
