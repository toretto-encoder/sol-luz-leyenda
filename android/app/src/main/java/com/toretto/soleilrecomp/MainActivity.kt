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
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.io.File

class MainActivity : Activity() {

    private lateinit var engine: NativeEngine
    private lateinit var audioOutput: AudioOutput
    private lateinit var bsoPlayer: BsoPlayer

    private lateinit var rootFrame: FrameLayout
    private lateinit var gameRootLayout: FrameLayout
    private lateinit var launcherOverlay: FrameLayout
    private lateinit var headerLayout: LinearLayout
    private lateinit var headerMedallionView: ImageView
    private lateinit var controlsBar: LinearLayout
    private lateinit var viewportView: ViewportView
    private lateinit var touchControlsView: TouchControlsView

    private lateinit var titleView: TextView
    private lateinit var bgmBannerText: TextView
    private lateinit var statusText: TextView
    private lateinit var headerActionsRow: LinearLayout
    private lateinit var gamesButton: Button
    private lateinit var exitButton: Button
    private lateinit var debugButton: Button
    private lateinit var resetButton: Button
    private lateinit var remapButton: Button
    private lateinit var toggleControlsButton: Button
    private lateinit var muteButton: Button
    private lateinit var bsoButton: Button
    private lateinit var fullscreenButton: Button

    private val aspectButtons = mutableMapOf<AspectMode, Button>()
    private val launcherCards = mutableMapOf<GameSlot, LauncherCardViews>()

    private var activeSlot: GameSlot = GameSlot.SOLEIL
    private var pendingRomPickerSlot: GameSlot = GameSlot.SOLEIL
    private var selectedLauncherIndex: Int = 0
    private var isLauncherVisible: Boolean = true

    private var activeMode: AspectMode = AspectMode.RATIO_4_3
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
    private var currentGameHasSixButton = false

    @Volatile
    private var lastEngineBgmMuted = false

    private val sramFileLock = Any()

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

    private data class LauncherCardViews(
        val container: LinearLayout,
        val medallionView: ImageView,
        val auraView: View,
        val statusView: TextView,
        val playButton: Button
    )

    private data class SoleilWarpTarget(val roomId: Int, val label: String)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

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
            if (!isFullscreen && (frameTickCounter % 10 == 0)) {
                val (curRoom, curBgm) = viewportView.withEngineLock {
                    engine.getDebugCurrentRoom() to engine.getCurrentBgmId()
                }
                if (curRoom != lastReportedRoomId || curBgm != lastReportedBgmId) {
                    lastReportedRoomId = curRoom
                    lastReportedBgmId = curBgm
                    runOnUiThread {
                        updateTitleWithRoom(curRoom)
                    }
                }
            }
            if (frameTickCounter >= 100) {
                frameTickCounter = 0
                saveSramIfDirty()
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
        touchControlsView = TouchControlsView(this) { mask ->
            touchPadMask = mask
            syncPadState()
        }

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
        selectAspectMode(loadSavedAspectMode(), persist = false)
        updateControlsVisibility()
        updateMuteButton()
        showLauncher(true)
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
        layout.addView(
            gameContainer,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        // Cabecera superpuesta estilo grimorio «La Trinidad Dorada» (Select / Atrás)
        headerLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(10))
            background = TrinidadTheme.grimoireBarBackground(this@MainActivity, borderOnBottom = true)
            fitsSystemWindows = true
            isClickable = true
        }

        val headerTopRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        headerMedallionView = ImageView(this).apply {
            setImageResource(TrinidadTheme.medallionDrawableRes(activeSlot))
            scaleType = ImageView.ScaleType.FIT_CENTER
        }

        titleView = TextView(this).apply {
            text = activeSlot.shortTitle
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(Color.parseColor(TrinidadTheme.GOLD_BRIGHT))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            setShadowLayer(4f, 0f, 1.5f, Color.parseColor("#CC000000"))
        }

        gamesButton = createHeaderButton("Juegos", "#F5D06B", "#1A1205", isGold = true) {
            returnToLauncher()
        }

        exitButton = createHeaderButton("Salir", "#7F1D1D", "#FEE2E2", borderHex = "#C86464") {
            confirmExitApp()
        }

        debugButton = createHeaderButton("Debug", "#4C1D95", "#F3E8FF", borderHex = "#A78BFA") {
            openDebugMenu()
        }

        muteButton = createHeaderButton("Audio", "#1B2336", "#4ADE80") {
            audioOutput.setMuted(!audioOutput.muted)
            bsoPlayer.setGlobalMuted(audioOutput.muted)
            updateMuteButton()
        }

        bsoButton = createHeaderButton("BSO", "#1B2336", TrinidadTheme.GOLD_BRIGHT) {
            openBsoDialog()
        }

        remapButton = createHeaderButton("Botones", "#1B2336", "#7DD3FC") {
            openButtonRemapMenu()
        }

        toggleControlsButton = createHeaderButton("Táctil", "#1B2336", TrinidadTheme.TEXT_IVORY) {
            showTouchControls = !showTouchControls
            updateControlsVisibility()
        }

        resetButton = createHeaderButton("Reset", "#1B2336", "#FBBF24") {
            saveSramIfDirty()
            bsoPlayer.stopPlayback()
            lastEngineBgmMuted = false
            viewportView.withEngineLock {
                engine.resetGame()
            }
            viewportView.resetTiming()
            Toast.makeText(this, "Consola reiniciada.", Toast.LENGTH_SHORT).show()
        }

        val medallionParams = LinearLayout.LayoutParams(dp(24), dp(24)).apply {
            marginEnd = dp(7)
        }
        val titleParams = LinearLayout.LayoutParams(
            0,
            LinearLayout.LayoutParams.WRAP_CONTENT,
            1f
        ).apply {
            marginEnd = dp(4)
        }

        headerTopRow.addView(headerMedallionView, medallionParams)
        headerTopRow.addView(titleView, titleParams)
        headerTopRow.addView(gamesButton, headerBtnParams())
        headerTopRow.addView(exitButton, headerBtnParams())

        headerActionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, 0)
        }
        if (DEBUG_TOOLS_ENABLED) {
            headerActionsRow.addView(debugButton, headerActionBtnParams())
        }
        headerActionsRow.addView(muteButton, headerActionBtnParams())
        headerActionsRow.addView(bsoButton, headerActionBtnParams())
        headerActionsRow.addView(remapButton, headerActionBtnParams())
        headerActionsRow.addView(toggleControlsButton, headerActionBtnParams())
        headerActionsRow.addView(resetButton, headerActionBtnParams())

        bgmBannerText = TextView(this).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(Color.parseColor(TrinidadTheme.GOLD_BRIGHT))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(4), 0, 0)
            visibility = View.GONE
        }

        statusText = TextView(this).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(Color.parseColor(TrinidadTheme.TEXT_MUTED))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setPadding(0, dp(2), 0, 0)
        }

        headerLayout.addView(headerTopRow)
        headerLayout.addView(headerActionsRow)
        headerLayout.addView(bgmBannerText)
        headerLayout.addView(statusText)

        // Barra inferior superpuesta estilo grimorio
        controlsBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = TrinidadTheme.grimoireBarBackground(this@MainActivity, borderOnBottom = false)
            isClickable = true
        }

        AspectMode.values().forEach { mode ->
            val button = Button(this).apply {
                text = mode.label
                isAllCaps = false
                minWidth = 0
                minimumWidth = 0
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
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
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.parseColor("#F0F7FF"))
            background = TrinidadTheme.stoneButtonDrawable(
                this@MainActivity,
                topHex = "#2B5AA8",
                bottomHex = "#1B3A75",
                borderHex = "#93C5FD",
                radiusDp = 9f
            )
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

        layout.addView(
            headerLayout,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
        )
        layout.addView(
            controlsBar,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
        )
        return layout
    }

    private fun isWideLauncherScreen(): Boolean {
        val dm = resources.displayMetrics
        val w = dm.widthPixels.coerceAtLeast(1).toFloat()
        val h = dm.heightPixels.coerceAtLeast(1).toFloat()
        return (w / h) >= 1.35f
    }

    private fun buildLauncherOverlay(): FrameLayout {
        val wide = isWideLauncherScreen()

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
            fitsSystemWindows = true
            isVerticalScrollBarEnabled = false
        }

        val outerContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(if (wide) 18 else 14), dp(if (wide) 12 else 14), dp(if (wide) 18 else 14), dp(12))
        }

        val appTitle = TextView(this).apply {
            text = "SOL, LUZ Y LEYENDA"
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor(TrinidadTheme.GOLD_BRIGHT))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (wide) 22f else 20f)
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            letterSpacing = 0.08f
            setShadowLayer(8f, 0f, 2f, Color.parseColor("#E6000000"))
        }

        val appSubtitle = TextView(this).apply {
            text = "— LA TRINIDAD DORADA —"
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor(TrinidadTheme.GOLD_MUTED))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (wide) 12f else 11.5f)
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            letterSpacing = 0.14f
            setShadowLayer(5f, 0f, 1f, Color.parseColor("#CC000000"))
            setPadding(0, dp(2), 0, dp(6))
        }

        val divider = View(this).apply {
            background = TrinidadTheme.ornamentDivider(this@MainActivity)
        }

        outerContainer.addView(appTitle)
        outerContainer.addView(appSubtitle)
        outerContainer.addView(
            divider,
            LinearLayout.LayoutParams(
                dp(if (wide) 280 else 210),
                dp(2)
            ).apply {
                bottomMargin = dp(if (wide) 14 else 12)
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
                    bottomMargin = dp(10)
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
            setPadding(0, dp(if (wide) 12 else 6), 0, dp(2))
        }

        val launcherExitBtn = Button(this).apply {
            text = "Salir de la app"
            isAllCaps = false
            setTextColor(Color.parseColor("#FDE2E2"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(18), 0, dp(18), 0)
            background = TrinidadTheme.stoneButtonDrawable(
                this@MainActivity,
                topHex = "#6B1D22",
                bottomHex = "#421014",
                borderHex = "#B85A5A",
                radiusDp = 10f
            )
            setOnClickListener { exitApp() }
        }
        footerRow.addView(
            launcherExitBtn,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dp(34)
            )
        )
        outerContainer.addView(footerRow)

        val hintText = TextView(this).apply {
            text = if (wide) {
                "Cruceta + A/Start para jugar · Select abre el menú en partida"
            } else {
                "Cruceta + A/Start para jugar · Select abre el menú"
            }
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#B8B0A0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setShadowLayer(4f, 0f, 1f, Color.parseColor("#CC000000"))
            setPadding(0, dp(5), 0, 0)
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
        val medallionDp = if (verticalCard) 92 else 66
        val auraDp = if (verticalCard) 110 else 78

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
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (verticalCard) 15.5f else 16f)
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            setShadowLayer(4f, 0f, 1.5f, Color.parseColor("#CC000000"))
        }

        val gameSub = TextView(this).apply {
            text = slot.subtitle
            gravity = if (verticalCard) Gravity.CENTER else Gravity.START
            maxLines = 1
            setTextColor(Color.parseColor(TrinidadTheme.GOLD_MUTED))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(0, dp(2), 0, dp(3))
        }

        val statusView = TextView(this).apply {
            gravity = if (verticalCard) Gravity.CENTER else Gravity.START
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTypeface(typeface, Typeface.BOLD)
        }

        val playBtn = Button(this).apply {
            text = "Jugar"
            isAllCaps = false
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(14), 0, dp(14), 0)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(typeface, Typeface.BOLD)
            setOnClickListener {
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
            setPadding(dp(11), 0, dp(11), 0)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.parseColor(TrinidadTheme.TEXT_IVORY))
            background = TrinidadTheme.stoneButtonDrawable(this@MainActivity, radiusDp = 10f)
            setOnClickListener {
                selectedLauncherIndex = index
                refreshLauncherCards()
                openRomPickerForSlot(slot)
            }
        }

        val card = LinearLayout(this).apply {
            orientation = if (verticalCard) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = if (verticalCard) Gravity.CENTER_HORIZONTAL else Gravity.CENTER_VERTICAL
            setPadding(
                dp(if (verticalCard) 12 else 10),
                dp(if (verticalCard) 14 else 10),
                dp(if (verticalCard) 12 else 10),
                dp(if (verticalCard) 14 else 10)
            )
            setOnClickListener {
                selectedLauncherIndex = index
                refreshLauncherCards()
                launchOrPickSlot(slot)
            }
        }

        if (verticalCard) {
            card.addView(
                medallionBox,
                LinearLayout.LayoutParams(dp(auraDp), dp(auraDp)).apply {
                    bottomMargin = dp(8)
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
                    bottomMargin = dp(12)
                }
            )
            val btnRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            btnRow.addView(
                playBtn,
                LinearLayout.LayoutParams(0, dp(36), 1f).apply {
                    marginEnd = dp(6)
                }
            )
            btnRow.addView(
                romBtn,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36))
            )
            card.addView(
                btnRow,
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
                    marginEnd = dp(8)
                }
            )
            card.addView(
                playBtn,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36)).apply {
                    marginEnd = dp(6)
                }
            )
            card.addView(
                romBtn,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36))
            )
        }

        launcherCards[slot] = LauncherCardViews(card, medallionView, auraView, statusView, playBtn)
        return card
    }

    private fun refreshLauncherCards() {
        val slots = GameSlot.values()
        val wide = isWideLauncherScreen()
        val auraRadiusDp = if (wide) 54f else 39f
        slots.forEachIndexed { index, slot ->
            val views = launcherCards[slot] ?: return@forEachIndexed
            val romExists = savedRomFile(slot).let { it.exists() && it.isFile && it.length() > 0L }
            val sramExists = savedSramFile(slot).let { it.exists() && it.isFile && it.length() > 0L }
            val isSelected = (index == selectedLauncherIndex)

            views.container.background = TrinidadTheme.cardBackground(this, slot, isSelected)
            views.auraView.background = TrinidadTheme.medallionAura(this, slot, isSelected, auraRadiusDp)
            val targetScale = if (isSelected) 1.06f else 0.96f
            views.medallionView.scaleX = targetScale
            views.medallionView.scaleY = targetScale
            views.medallionView.alpha = if (isSelected) 1.0f else 0.88f

            if (romExists) {
                views.statusView.text = if (sramExists) "ROM lista · Partida guardada" else "ROM lista"
                views.statusView.setTextColor(Color.parseColor(TrinidadTheme.STATUS_READY))
                views.playButton.text = "Jugar"
                views.playButton.setTextColor(TrinidadTheme.gemButtonTextColor(slot))
                views.playButton.background = TrinidadTheme.playButtonDrawable(this, slot, romReady = true)
            } else {
                views.statusView.text = "Sin ROM"
                views.statusView.setTextColor(Color.parseColor(TrinidadTheme.TEXT_MUTED))
                views.playButton.text = "Elegir"
                views.playButton.setTextColor(Color.parseColor(TrinidadTheme.TEXT_IVORY))
                views.playButton.background = TrinidadTheme.playButtonDrawable(this, slot, romReady = false)
            }
        }
    }

    private fun showLauncher(visible: Boolean) {
        isLauncherVisible = visible
        if (visible) {
            viewportView.fastForwardMultiplier = 1
            viewportView.stopRendering()
            audioOutput.pause()
            bsoPlayer.setAppPaused(true)
            bsoPlayer.stopPlayback()
            keyPadMask = 0
            touchPadMask = 0
            axisPadMask = 0
            syncPadState()
            refreshLauncherCards()
            launcherOverlay.visibility = View.VISIBLE
            gameRootLayout.visibility = View.GONE
            applySystemBarsVisibility(false)
        } else {
            launcherOverlay.visibility = View.GONE
            gameRootLayout.visibility = View.VISIBLE
            audioOutput.start()
            bsoPlayer.setAppPaused(false)
            viewportView.startRendering()
        }
    }

    private fun returnToLauncher() {
        saveSramIfDirty()
        showLauncher(true)
    }

    private fun confirmExitApp() {
        keyPadMask = 0
        syncPadState()
        AlertDialog.Builder(this)
            .setTitle("Salir de Sol, Luz y Leyenda")
            .setMessage("Se guardará tu partida antes de cerrar la aplicación.")
            .setPositiveButton("Salir") { _, _ -> exitApp() }
            .setNegativeButton("Cancelar", null)
            .show()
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
        viewportView.fastForwardMultiplier = 1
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
        selectedLauncherIndex = GameSlot.values().indexOf(slot).coerceAtLeast(0)
        headerMedallionView.setImageResource(TrinidadTheme.medallionDrawableRes(slot))
        loadSavedSramIfPresent(slot)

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
        viewportView.resetTiming()
        updateUiState()
        updateControlsVisibility()
        setFullscreen(true)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && !isLauncherVisible && isFullscreen) {
            applySystemBarsVisibility(true)
        }
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (!isLauncherVisible) {
            if (isFullscreen) {
                setFullscreen(false)
                return
            }
            returnToLauncher()
            return
        }
        super.onBackPressed()
    }

    override fun onResume() {
        super.onResume()
        if (!isLauncherVisible) {
            audioOutput.start()
            bsoPlayer.setAppPaused(false)
            viewportView.startRendering()
        } else {
            refreshLauncherCards()
        }
    }

    override fun onPause() {
        viewportView.stopRendering()
        audioOutput.pause()
        bsoPlayer.setAppPaused(true)
        saveSramIfDirty()
        super.onPause()
    }

    override fun onDestroy() {
        viewportView.stopRendering()
        saveSramIfDirty()
        bsoPlayer.release()
        audioOutput.release()
        viewportView.withEngineLock {
            engine.destroy()
        }
        super.onDestroy()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (isLauncherVisible) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                val slots = GameSlot.values()
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP,
                    KeyEvent.KEYCODE_DPAD_LEFT,
                    KeyEvent.KEYCODE_W,
                    KeyEvent.KEYCODE_A -> {
                        selectedLauncherIndex = (selectedLauncherIndex - 1 + slots.size) % slots.size
                        refreshLauncherCards()
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN,
                    KeyEvent.KEYCODE_DPAD_RIGHT,
                    KeyEvent.KEYCODE_S,
                    KeyEvent.KEYCODE_D -> {
                        selectedLauncherIndex = (selectedLauncherIndex + 1) % slots.size
                        refreshLauncherCards()
                        return true
                    }
                    KeyEvent.KEYCODE_BUTTON_A,
                    KeyEvent.KEYCODE_BUTTON_B,
                    KeyEvent.KEYCODE_BUTTON_C,
                    KeyEvent.KEYCODE_BUTTON_START,
                    KeyEvent.KEYCODE_ENTER,
                    KeyEvent.KEYCODE_DPAD_CENTER -> {
                        launchOrPickSlot(slots[selectedLauncherIndex])
                        return true
                    }
                }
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
                val navDir = when {
                    y < -0.5f || hatY < -0.5f || x < -0.5f || hatX < -0.5f -> -1
                    y > 0.5f || hatY > 0.5f || x > 0.5f || hatX > 0.5f -> 1
                    else -> 0
                }
                if (navDir != 0 && navDir != launcherAxisNavDir) {
                    val slots = GameSlot.values()
                    selectedLauncherIndex = (selectedLauncherIndex + navDir + slots.size) % slots.size
                    refreshLauncherCards()
                }
                launcherAxisNavDir = navDir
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

    private fun openButtonRemapMenu() {
        keyPadMask = 0
        syncPadState()

        val isLc = activeSlot == GameSlot.LIGHT_CRUSADER
        val labelX = if (isLc) "Botón X (Mapa)" else "Botón X"
        val labelY = if (isLc) "Botón Y (Inventario)" else "Botón Y"
        val labelZ = if (isLc) "Botón Z (Magia)" else "Botón Z"

        val items = arrayOf(
            "Configurar A → B → C paso a paso",
            "Configurar X → Y → Z (6 botones)",
            "Botón A: ${keyLabel(customKeyA, "Auto")}",
            "Botón B: ${keyLabel(customKeyB, "Auto")}",
            "Botón C: ${keyLabel(customKeyC, "Auto")}",
            "$labelX: ${keyLabel(customKeyX, "Auto")}",
            "$labelY: ${keyLabel(customKeyY, "Auto")}",
            "$labelZ: ${keyLabel(customKeyZ, "Auto")}",
            "Botón Mode: ${keyLabel(customKeyMode, "Auto")}",
            "Botón Start: ${keyLabel(customKeyStart, "START")}",
            "Abrir/Cerrar Menú: ${keyLabel(customKeyMenu, "SELECT")}",
            "Restablecer botones por defecto"
        )

        AlertDialog.Builder(this)
            .setTitle("Mapear botones físicos (3 / 6 botones)")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> captureAbcWizard(0)
                    1 -> captureXyzWizard(0)
                    2 -> captureSingleButton("Botón A (Mega Drive)") { assignCustomKey(SLOT_A, it) }
                    3 -> captureSingleButton("Botón B (Mega Drive)") { assignCustomKey(SLOT_B, it) }
                    4 -> captureSingleButton("Botón C (Mega Drive)") { assignCustomKey(SLOT_C, it) }
                    5 -> captureSingleButton("Botón X (6 botones)") { assignCustomKey(SLOT_X, it) }
                    6 -> captureSingleButton("Botón Y (6 botones)") { assignCustomKey(SLOT_Y, it) }
                    7 -> captureSingleButton("Botón Z (6 botones)") { assignCustomKey(SLOT_Z, it) }
                    8 -> captureSingleButton("Botón Mode (6 botones)") { assignCustomKey(SLOT_MODE, it) }
                    9 -> captureSingleButton("Botón Start") { assignCustomKey(SLOT_START, it) }
                    10 -> captureSingleButton("Abrir / Cerrar Menú") { assignCustomKey(SLOT_MENU, it) }
                    11 -> {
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

    private fun captureXyzWizard(step: Int) {
        when (step) {
            0 -> captureSingleButton("Paso 1/3: Pulsa el botón X") { code ->
                assignCustomKey(SLOT_X, code, showToast = false)
                captureXyzWizard(1)
            }
            1 -> captureSingleButton("Paso 2/3: Pulsa el botón Y") { code ->
                assignCustomKey(SLOT_Y, code, showToast = false)
                captureXyzWizard(2)
            }
            2 -> captureSingleButton("Paso 3/3: Pulsa el botón Z") { code ->
                assignCustomKey(SLOT_Z, code, showToast = false)
                Toast.makeText(this, "Botones X, Y y Z guardados.", Toast.LENGTH_SHORT).show()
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
        if (showToast) {
            Toast.makeText(this, "Asignado: ${keyLabel(keyCode, "")}", Toast.LENGTH_SHORT).show()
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

    private fun openDebugMenu() {
        keyPadMask = 0
        syncPadState()

        val (gameId, godMode, curRoom) = viewportView.withEngineLock {
            Triple(engine.getGameId(), engine.isDebugGodMode(), engine.getDebugCurrentRoom())
        }
        val overclockOn = viewportView.withEngineLock { engine.isOverclock68k() }
        val ff = viewportView.fastForwardMultiplier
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
                            val nextFf = when (ff) {
                                1 -> 2
                                2 -> 3
                                else -> 1
                            }
                            viewportView.fastForwardMultiplier = nextFf
                            Toast.makeText(this, "Velocidad: ${nextFf}x", Toast.LENGTH_SHORT).show()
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
                when (which) {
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
                        val nextFf = when (ff) {
                            1 -> 2
                            2 -> 3
                            else -> 1
                        }
                        viewportView.fastForwardMultiplier = nextFf
                        Toast.makeText(this, "Velocidad: ${nextFf}x", Toast.LENGTH_SHORT).show()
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
                when (which) {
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
                        val nextFf = when (ff) {
                            1 -> 2
                            2 -> 3
                            else -> 1
                        }
                        viewportView.fastForwardMultiplier = nextFf
                        Toast.makeText(this, "Velocidad: ${nextFf}x", Toast.LENGTH_SHORT).show()
                    }
                    7 -> stepThorDebugZone(-1, closeMenu = true)
                    8 -> stepThorDebugZone(1, closeMenu = true)
                    9 -> openThorCuratedWarpMenu()
                    10 -> openThorAllZonesWarpMenu(curRoom)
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
                when (which) {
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
                        val nextFf = when (ff) {
                            1 -> 2
                            2 -> 3
                            else -> 1
                        }
                        viewportView.fastForwardMultiplier = nextFf
                        Toast.makeText(this, "Velocidad: ${nextFf}x", Toast.LENGTH_SHORT).show()
                    }
                    11 -> openLightCrusaderCuratedWarpMenu()
                    12 -> stepLightCrusaderDebugRoom(-1, closeMenu = true)
                    13 -> stepLightCrusaderDebugRoom(1, closeMenu = true)
                    14 -> openLightCrusaderAllRoomsWarpMenu(curRoom)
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
                val matched = bsoPlayer.setFolderUri(activeSlot, treeUri)
                syncBsoMuteImmediate()
                updateBsoButton()
                val msg = if (matched > 0) {
                    "Carpeta BSO guardada: $matched/${bsoPlayer.totalTrackCount} pistas .ogg detectadas."
                } else {
                    "Carpeta guardada, pero no se encontraron pistas .ogg de ${activeSlot.title}."
                }
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                openBsoDialog()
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
            Color.parseColor(if (activeRemastered) "#1A1205" else TrinidadTheme.GOLD_BRIGHT)
        )
        bsoButton.background = if (activeRemastered) {
            TrinidadTheme.goldSelectedButtonDrawable(this, radiusDp = 8f)
        } else {
            TrinidadTheme.stoneButtonDrawable(this, radiusDp = 8f)
        }
    }

    private fun openBsoFolderPicker() {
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
        if (!bsoPlayer.isSlotSupported(activeSlot)) {
            Toast.makeText(this, "BSO alternativa disponible próximamente para ${activeSlot.title}.", Toast.LENGTH_SHORT).show()
            return
        }

        val curBgmId = viewportView.withEngineLock { engine.getCurrentBgmId() }
        val curTrackLabel = bsoPlayer.getTrackDisplayName(curBgmId)
        val curTrackHasOgg = bsoPlayer.hasMatchedTrack(curBgmId)

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(8))
        }

        val infoText = TextView(this).apply {
            setTextColor(Color.parseColor("#334155"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }

        val modeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, dp(12))
        }

        val origBtn = Button(this).apply {
            text = "Original (MD)"
            isAllCaps = false
            setTypeface(typeface, Typeface.BOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        }
        val remastBtn = Button(this).apply {
            text = "Remasterizada (.ogg)"
            isAllCaps = false
            setTypeface(typeface, Typeface.BOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        }

        val volLabel = TextView(this).apply {
            text = "Volumen BSO: ${bsoPlayer.volumePercent}%"
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(typeface, Typeface.BOLD)
        }

        val volSeek = SeekBar(this).apply {
            max = 100
            progress = bsoPlayer.volumePercent
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    volLabel.text = "Volumen BSO: $progress%"
                    if (fromUser) {
                        bsoPlayer.setVolumePercent(progress)
                    }
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }

        fun refreshDialogState() {
            val rem = bsoPlayer.remasteredEnabled
            val matched = bsoPlayer.matchedTrackCount
            val total = bsoPlayer.totalTrackCount
            val folderState = if (bsoPlayer.folderUriString.isNullOrBlank()) {
                "Carpeta: sin seleccionar"
            } else {
                "Carpeta activa: $matched / $total pistas .ogg detectadas"
            }
            val playingNote = if (curBgmId > 0) {
                val srcTag = if (rem && curTrackHasOgg) "sonando .ogg + SFX Mega Drive" else "sonando Mega Drive"
                "\nPista actual: $curTrackLabel ($srcTag)"
            } else {
                "\nPista actual: Silencio"
            }
            infoText.text = "$folderState$playingNote"

            origBtn.setTextColor(Color.parseColor(if (!rem) "#FFFFFF" else "#334155"))
            origBtn.background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(Color.parseColor(if (!rem) "#0F172A" else "#E2E8F0"))
            }
            remastBtn.setTextColor(Color.parseColor(if (rem) "#0F172A" else "#334155"))
            remastBtn.background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(Color.parseColor(if (rem) "#FACC15" else "#E2E8F0"))
            }
            updateBsoButton()
        }

        origBtn.setOnClickListener {
            bsoPlayer.setRemasteredEnabled(false)
            syncBsoMuteImmediate()
            refreshDialogState()
        }
        remastBtn.setOnClickListener {
            if (bsoPlayer.matchedTrackCount == 0) {
                Toast.makeText(
                    this,
                    "Primero elige una carpeta con archivos .ogg de ${activeSlot.title}.",
                    Toast.LENGTH_SHORT
                ).show()
                return@setOnClickListener
            }
            bsoPlayer.setRemasteredEnabled(true)
            syncBsoMuteImmediate()
            refreshDialogState()
        }

        modeRow.addView(
            origBtn,
            LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(6) }
        )
        modeRow.addView(
            remastBtn,
            LinearLayout.LayoutParams(0, dp(38), 1f)
        )

        container.addView(infoText)
        container.addView(modeRow)
        container.addView(volLabel)
        container.addView(
            volSeek,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(4)
                bottomMargin = dp(6)
            }
        )

        refreshDialogState()

        val builder = AlertDialog.Builder(this)
            .setTitle("BSO Híbrida · ${activeSlot.title}")
            .setView(container)
            .setPositiveButton("Elegir carpeta .ogg") { _, _ ->
                openBsoFolderPicker()
            }
            .setNegativeButton("Cerrar", null)

        if (!bsoPlayer.folderUriString.isNullOrBlank()) {
            builder.setNeutralButton("Quitar carpeta") { _, _ ->
                bsoPlayer.clearFolder(activeSlot)
                syncBsoMuteImmediate()
                updateBsoButton()
                Toast.makeText(this, "Carpeta BSO eliminada (modo Original).", Toast.LENGTH_SHORT).show()
            }
        }
        builder.show()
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

    private fun saveSramIfDirty() {
        val slot = activeSlot
        val data = viewportView.withEngineLock {
            if (!engine.isRomLoaded() || !engine.isSramDirty()) {
                return@withEngineLock null
            }
            engine.exportSram()
        } ?: return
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

    private fun importRomFromUri(slot: GameSlot, uri: Uri) {
        try {
            val bytes = contentResolver.openInputStream(uri)?.use { input ->
                input.readBytes()
            }
            if (bytes == null || bytes.isEmpty()) {
                Toast.makeText(this, "No se pudo leer el archivo elegido.", Toast.LENGTH_LONG).show()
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

        if (!enabled) {
            updateUiState()
        }
        applySystemBarsVisibility(enabled)
        headerLayout.requestApplyInsets()
        controlsBar.requestApplyInsets()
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
            activeSlot.shortTitle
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
        headerActionsRow.visibility = if (isLoaded) View.VISIBLE else View.GONE
        resetButton.visibility = if (isLoaded) View.VISIBLE else View.GONE
        remapButton.visibility = if (isLoaded) View.VISIBLE else View.GONE
        toggleControlsButton.visibility = if (isLoaded) View.VISIBLE else View.GONE
        muteButton.visibility = if (isLoaded) View.VISIBLE else View.GONE
        if (DEBUG_TOOLS_ENABLED) {
            debugButton.visibility = if (isLoaded) View.VISIBLE else View.GONE
        }
    }

    private fun updateControlsVisibility() {
        val visible = !isLauncherVisible && viewportView.withEngineLock { engine.isRomLoaded() } && showTouchControls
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
            button.background = if (isSelected) {
                TrinidadTheme.goldSelectedButtonDrawable(this, radiusDp = 9f)
            } else {
                TrinidadTheme.stoneButtonDrawable(this, radiusDp = 9f)
            }
            button.setTextColor(
                if (isSelected) Color.parseColor("#1A1205")
                else Color.parseColor(TrinidadTheme.TEXT_IVORY)
            )
        }
    }

    private fun createHeaderButton(
        label: String,
        bgHex: String,
        fgHex: String,
        borderHex: String = TrinidadTheme.GOLD_BORDER_IDLE,
        isGold: Boolean = false,
        onClick: () -> Unit
    ): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            minWidth = 0
            minimumWidth = 0
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(5), 0, dp(5), 0)
            setTextColor(Color.parseColor(fgHex))
            background = if (isGold) {
                TrinidadTheme.goldSelectedButtonDrawable(this@MainActivity, radiusDp = 8f)
            } else {
                TrinidadTheme.stoneButtonDrawable(
                    this@MainActivity,
                    topHex = bgHex,
                    bottomHex = "#101521",
                    borderHex = borderHex,
                    radiusDp = 8f
                )
            }
            setOnClickListener { onClick() }
        }
    }

    private fun headerBtnParams(): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            dp(30)
        ).apply {
            marginStart = dp(4)
        }
    }

    private fun headerActionBtnParams(): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(
            0,
            dp(28),
            1f
        ).apply {
            marginStart = dp(2)
            marginEnd = dp(2)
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
        private const val DEBUG_TOOLS_ENABLED = true

        private const val REQUEST_PICK_ROM = 1001
        private const val REQUEST_PICK_BSO_FOLDER = 1002
        private const val PREFS_NAME = "soleil_prefs"
        private const val KEY_ASPECT_MODE_V2 = "aspect_mode_v2"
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
