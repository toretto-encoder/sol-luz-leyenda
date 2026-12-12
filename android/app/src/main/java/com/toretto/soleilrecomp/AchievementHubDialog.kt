package com.toretto.soleilrecomp

import android.app.Activity
import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * Interfaz Grimorio «La Trinidad Dorada» para:
 * - Hub de logros offline con pestañas por juego y capturas automáticas
 * - Visor ampliado de captura automática de cada logro
 * - Editor de perfil @usuario de Telegram
 * - Vista previa y exportación/compartición de Tarjeta PNG
 */
object AchievementHubDialog {

    private val FILTER_TABS: List<Pair<String, AchievementGame?>> = listOf(
        "Todos (156)" to null,
        "Soleil (79)" to AchievementGame.SOLEIL,
        "The Story of Thor (33)" to AchievementGame.STORY_OF_THOR,
        "Light Crusader (44)" to AchievementGame.LIGHT_CRUSADER
    )

    private val FILTER_TAB_WEIGHTS: FloatArray = floatArrayOf(0.85f, 0.80f, 1.45f, 1.25f)

    fun showHub(
        activity: Activity,
        manager: AchievementManager,
        lockedGame: AchievementGame? = null,
        onResetAchievements: ((AchievementGame?) -> Unit)? = null,
        onDismiss: () -> Unit = {}
    ): Dialog {
        val dialog = createBaseDialog(activity)
        val dm = activity.resources.displayMetrics
        val card = buildCardContainer(activity, maxWidthDp = 620)

        var currentTabIdx = FILTER_TABS.indexOfFirst { it.second == lockedGame }.coerceAtLeast(0)
        // Zona de foco: 0 = botones superiores (0=Perfil, 1=Tarjeta, 2=Cerrar), 1 = pestañas (0..3), 2 = lista de logros
        var focusZone = 2
        var topBtnIdx = 0
        var listRowIdx = 0

        val titleTv = TextView(activity).apply {
            text = if (lockedGame != null) {
                "🏆 LOGROS · ${lockedGame.label.uppercase(java.util.Locale.getDefault())}"
            } else {
                "🏆 LOGROS · LA TRINIDAD DORADA"
            }
            setTextColor(Color.parseColor(TrinidadTheme.GOLD_BRIGHT))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        val subtitleTv = TextView(activity).apply {
            setTextColor(Color.parseColor(TrinidadTheme.TEXT_MUTED))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            gravity = Gravity.CENTER
        }

        fun refreshHeaderText() {
            val profile = manager.getProfile()
            val summary = manager.getSummary(lockedGame)
            val cheatTag = if (manager.isSessionCheatsTainted()) " · (Trucos activos: pausados)" else ""
            subtitleTv.text = "${profile.displayHandle()} · ${summary.unlockedCount}/${summary.totalCount} logros · " +
                "${summary.earnedPoints}/${summary.totalPoints} pts · ${summary.rankTitle}$cheatTag"
        }
        refreshHeaderText()

        card.addView(titleTv, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        card.addView(subtitleTv, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(activity, 2) })
        card.addView(View(activity).apply {
            background = TrinidadTheme.ornamentDivider(activity)
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(activity, 2)
        ).apply { topMargin = dp(activity, 7); bottomMargin = dp(activity, 7) })

        // Fila de botones superiores: Compartir Logros | Reiniciar | Cerrar
        val topRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val cardBtn = makeCompactButton(activity, "Compartir Logros")
        val resetBtn = makeCompactButton(activity, "🗑 Reiniciar")
        val closeBtn = makeCompactButton(activity, "Cerrar")
        val topButtons = listOf(cardBtn, resetBtn, closeBtn)

        topButtons.forEachIndexed { idx, btn ->
            topRow.addView(btn, LinearLayout.LayoutParams(0, dp(activity, 34), 1f).apply {
                if (idx > 0) leftMargin = dp(activity, 6)
            })
        }
        card.addView(topRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(activity, 7) })

        // Fila de pestañas de filtro
        val tabRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val tabButtons = FILTER_TABS.mapIndexed { idx, (label, _) ->
            Button(activity).apply {
                text = label
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.8f)
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(dp(activity, 4), dp(activity, 2), dp(activity, 4), dp(activity, 2))
                minHeight = 0
                minimumHeight = 0
                minWidth = 0
                minimumWidth = 0
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                disableSystemHighlight(this)
            }.also { btn ->
                tabRow.addView(btn, LinearLayout.LayoutParams(0, dp(activity, 34), FILTER_TAB_WEIGHTS[idx]).apply {
                    if (idx > 0) leftMargin = dp(activity, 4)
                })
            }
        }
        if (lockedGame != null) {
            tabRow.visibility = View.GONE
        }
        card.addView(tabRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(activity, 7) })

        // Lista desplazable de logros
        val scroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            disableSystemHighlight(this)
        }
        val listContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(listContainer)
        val availH = (dm.heightPixels - dp(activity, 210)).coerceIn(dp(activity, 140), (dm.heightPixels * 0.56f).toInt())
        card.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, availH
        ))

        val loadedThumbs = mutableListOf<Bitmap>()
        var displayedDefs: List<AchievementDef> = emptyList()
        val rowViews = mutableListOf<LinearLayout>()

        fun recycleThumbs() {
            loadedThumbs.forEach { if (!it.isRecycled) it.recycle() }
            loadedThumbs.clear()
        }

        fun refreshFocusVisuals() {
            // Botones superiores
            topButtons.forEachIndexed { idx, btn ->
                val sel = (focusZone == 0 && topBtnIdx == idx)
                if (idx == 2) {
                    btn.background = if (sel) {
                        TrinidadTheme.stoneButtonDrawable(activity, "#991B1B", "#6B1418", TrinidadTheme.GOLD_BRIGHT, 9f)
                    } else {
                        TrinidadTheme.stoneButtonDrawable(activity, "#5A1A20", "#380E12", "#B85A5A", 9f)
                    }
                    btn.setTextColor(Color.parseColor(if (sel) "#FFFFFF" else "#FDE2E2"))
                } else {
                    btn.background = if (sel) {
                        TrinidadTheme.goldSelectedButtonDrawable(activity, 9f)
                    } else {
                        TrinidadTheme.stoneButtonDrawable(activity, "#232C42", "#141A29", TrinidadTheme.GOLD_BORDER_IDLE, 9f)
                    }
                    btn.setTextColor(Color.parseColor(if (sel) "#1A1205" else TrinidadTheme.TEXT_IVORY))
                }
            }

            // Pestañas
            tabButtons.forEachIndexed { idx, btn ->
                val isCurrent = (idx == currentTabIdx)
                val isFocused = (focusZone == 1 && idx == currentTabIdx)
                btn.background = when {
                    isFocused -> TrinidadTheme.goldSelectedButtonDrawable(activity, 8f)
                    isCurrent -> TrinidadTheme.stoneButtonDrawable(activity, "#2D3854", "#1B2338", TrinidadTheme.GOLD_MID, 8f)
                    else -> TrinidadTheme.stoneButtonDrawable(activity, "#161C2B", "#101521", "#44B8924A", 8f)
                }
                btn.setTextColor(
                    Color.parseColor(
                        when {
                            isFocused -> "#1A1205"
                            isCurrent -> TrinidadTheme.GOLD_BRIGHT
                            else -> TrinidadTheme.TEXT_MUTED
                        }
                    )
                )
            }

            // Filas de logros
            rowViews.forEachIndexed { idx, row ->
                val def = displayedDefs.getOrNull(idx) ?: return@forEachIndexed
                val unlocked = manager.isUnlocked(def.id)
                val sel = (focusZone == 2 && listRowIdx == idx)
                row.background = TrinidadTheme.grimoireActionRowDrawable(
                    activity,
                    selected = sel,
                    accentHex = if (sel) TrinidadTheme.GOLD_BRIGHT else if (unlocked) def.game.accentHex else TrinidadTheme.GOLD_BORDER_IDLE
                )
            }
            if (focusZone == 2 && listRowIdx in rowViews.indices) {
                val target = rowViews[listRowIdx]
                target.post {
                    target.requestRectangleOnScreen(android.graphics.Rect(0, 0, target.width, target.height), false)
                }
            }
        }

        fun rebuildList(resetScroll: Boolean = true) {
            recycleThumbs()
            listContainer.removeAllViews()
            rowViews.clear()

            val filterGame = lockedGame ?: FILTER_TABS[currentTabIdx].second
            val rawList = if (filterGame == null) manager.getAllDefs() else manager.getDefsForGame(filterGame)
            // Mostrar primero los desbloqueados en el filtro global o mantener orden natural dentro de cada juego
            displayedDefs = if (filterGame == null) {
                rawList.sortedByDescending { manager.isUnlocked(it.id) }
            } else {
                rawList
            }
            if (listRowIdx >= displayedDefs.size) {
                listRowIdx = (displayedDefs.size - 1).coerceAtLeast(0)
            }

            displayedDefs.forEachIndexed { idx, def ->
                val unlock = manager.getUnlock(def.id)
                val unlocked = unlock != null
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(activity, 8), dp(activity, 6), dp(activity, 8), dp(activity, 6))
                    isClickable = true
                    isFocusable = false
                    disableSystemHighlight(this)
                    alpha = if (unlocked) 1f else 0.72f
                    setOnClickListener {
                        focusZone = 2
                        listRowIdx = idx
                        refreshFocusVisuals()
                        showAchievementDetail(activity, manager, def)
                    }
                }

                // Miniatura de captura automática o icono de trofeo
                val thumbBox = FrameLayout(activity).apply {
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#0B0F1A"))
                        cornerRadius = dp(activity, 7).toFloat()
                        setStroke(dp(activity, 1), Color.parseColor(if (unlocked) def.tier.borderHex else "#44B8924A"))
                    }
                    clipToOutline = true
                }
                val thumbBmp = if (unlocked) manager.loadScreenshotBitmap(def.id) else null
                if (thumbBmp != null) {
                    loadedThumbs.add(thumbBmp)
                    thumbBox.addView(ImageView(activity).apply {
                        setImageBitmap(thumbBmp)
                        scaleType = ImageView.ScaleType.CENTER_CROP
                    }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
                } else {
                    thumbBox.addView(TextView(activity).apply {
                        text = if (unlocked) def.tier.icon else "🔒"
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                        gravity = Gravity.CENTER
                    }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
                }
                row.addView(thumbBox, LinearLayout.LayoutParams(dp(activity, 66), dp(activity, 40)).apply {
                    rightMargin = dp(activity, 9)
                })

                // Textos centrales
                val textCol = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
                val titleLine = TextView(activity).apply {
                    text = "${def.tier.icon} ${def.title}"
                    setTextColor(Color.parseColor(if (unlocked) TrinidadTheme.GOLD_BRIGHT else TrinidadTheme.TEXT_IVORY))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                    setTypeface(typeface, Typeface.BOLD)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
                val descLine = TextView(activity).apply {
                    text = def.description
                    setTextColor(Color.parseColor(TrinidadTheme.TEXT_MUTED))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                }
                val metaLine = TextView(activity).apply {
                    text = if (unlocked && unlock != null) {
                        "${def.game.label} · ${def.tier.label} · +${def.points} pts · ${unlock.formattedDate()}"
                    } else {
                        "${def.game.label} · ${def.tier.label} · ${def.points} pts · Bloqueado"
                    }
                    setTextColor(Color.parseColor(if (unlocked) TrinidadTheme.STATUS_READY else "#8B8478"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
                textCol.addView(titleLine)
                textCol.addView(descLine)
                textCol.addView(metaLine)

                row.addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                rowViews.add(row)
                listContainer.addView(row, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(activity, 5) })
            }

            if (resetScroll) {
                scroll.post { scroll.scrollTo(0, 0) }
            }
            refreshFocusVisuals()
        }

        cardBtn.setOnClickListener {
            showCardPreview(activity, manager)
        }
        resetBtn.setOnClickListener {
            if (onResetAchievements == null) return@setOnClickListener
            if (lockedGame != null) {
                GrimoireDialog.showConfirm(
                    activity = activity,
                    title = "Reiniciar logros · ${lockedGame.label}",
                    message = "¿Seguro que quieres borrar los logros desbloqueados y capturas de ${lockedGame.label}? Los logros de los otros juegos y tus partidas guardadas no se borran.",
                    confirmLabel = "Borrar"
                ) {
                    onResetAchievements.invoke(lockedGame)
                    refreshHeaderText()
                    rebuildList(resetScroll = true)
                }
            } else {
                val options = listOf(
                    "Reiniciar logros de Soleil",
                    "Reiniciar logros de The Story of Thor",
                    "Reiniciar logros de Light Crusader",
                    "Reiniciar TODOS los logros (los 3 juegos)"
                )
                GrimoireDialog.showList(
                    activity = activity,
                    title = "🗑 Reiniciar logros",
                    subtitle = "Elige de qué juego quieres reiniciar los logros (tus partidas guardadas no se borran)",
                    items = options
                ) { idx ->
                    val targetGame: AchievementGame? = when (idx) {
                        0 -> AchievementGame.SOLEIL
                        1 -> AchievementGame.STORY_OF_THOR
                        2 -> AchievementGame.LIGHT_CRUSADER
                        else -> null
                    }
                    val targetLabel = targetGame?.label ?: "todos los juegos"
                    GrimoireDialog.showConfirm(
                        activity = activity,
                        title = "Confirmar reinicio",
                        message = "¿Seguro que quieres borrar los logros desbloqueados y sus capturas de $targetLabel?",
                        confirmLabel = "Borrar logros"
                    ) {
                        onResetAchievements.invoke(targetGame)
                        refreshHeaderText()
                        rebuildList(resetScroll = true)
                    }
                }
            }
        }
        closeBtn.setOnClickListener { dialog.dismiss() }

        tabButtons.forEachIndexed { idx, btn ->
            btn.setOnClickListener {
                currentTabIdx = idx
                listRowIdx = 0
                focusZone = 1
                rebuildList(resetScroll = true)
            }
        }

        rebuildList(resetScroll = true)

        dialog.setOnDismissListener {
            recycleThumbs()
            onDismiss()
        }

        dialog.setContentView(wrapInOverlay(activity, card))

        var lastStickNavMs = 0L
        fun moveVertical(dy: Int) {
            when (focusZone) {
                0 -> if (dy > 0) focusZone = if (lockedGame == null) 1 else if (rowViews.isNotEmpty()) 2 else 0
                1 -> {
                    if (dy < 0) focusZone = 0
                    else if (dy > 0 && rowViews.isNotEmpty()) focusZone = 2
                }
                2 -> {
                    if (dy < 0) {
                        if (listRowIdx > 0) listRowIdx-- else focusZone = if (lockedGame == null) 1 else 0
                    } else if (dy > 0) {
                        if (listRowIdx < rowViews.lastIndex) listRowIdx++
                    }
                }
            }
            refreshFocusVisuals()
        }

        fun moveHorizontal(dx: Int) {
            when (focusZone) {
                0 -> {
                    topBtnIdx = (topBtnIdx + dx + topButtons.size) % topButtons.size
                    refreshFocusVisuals()
                }
                1 -> if (lockedGame == null) {
                    currentTabIdx = (currentTabIdx + dx + FILTER_TABS.size) % FILTER_TABS.size
                    listRowIdx = 0
                    rebuildList(resetScroll = true)
                }
                2 -> if (lockedGame == null) {
                    currentTabIdx = (currentTabIdx + dx + FILTER_TABS.size) % FILTER_TABS.size
                    listRowIdx = 0
                    rebuildList(resetScroll = true)
                }
            }
        }

        fun activateFocused() {
            when (focusZone) {
                0 -> topButtons[topBtnIdx].performClick()
                1 -> if (rowViews.isNotEmpty()) {
                    focusZone = 2
                    refreshFocusVisuals()
                }
                2 -> {
                    val def = displayedDefs.getOrNull(listRowIdx) ?: return
                    showAchievementDetail(activity, manager, def)
                }
            }
        }

        dialog.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> { moveVertical(-1); true }
                KeyEvent.KEYCODE_DPAD_DOWN -> { moveVertical(1); true }
                KeyEvent.KEYCODE_DPAD_LEFT -> { moveHorizontal(-1); true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { moveHorizontal(1); true }
                KeyEvent.KEYCODE_BUTTON_L1 -> {
                    if (lockedGame == null) {
                        currentTabIdx = (currentTabIdx - 1 + FILTER_TABS.size) % FILTER_TABS.size
                        listRowIdx = 0
                        rebuildList(resetScroll = true)
                    }
                    true
                }
                KeyEvent.KEYCODE_BUTTON_R1 -> {
                    if (lockedGame == null) {
                        currentTabIdx = (currentTabIdx + 1) % FILTER_TABS.size
                        listRowIdx = 0
                        rebuildList(resetScroll = true)
                    }
                    true
                }
                KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    activateFocused()
                    true
                }
                KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> {
                    dialog.dismiss()
                    true
                }
                else -> false
            }
        }

        dialog.window?.decorView?.setOnGenericMotionListener { _, event ->
            if (event.action == MotionEvent.ACTION_MOVE &&
                (event.source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
            ) {
                val now = System.currentTimeMillis()
                if (now - lastStickNavMs >= 165L) {
                    val ay = event.getAxisValue(MotionEvent.AXIS_Y)
                    val ax = event.getAxisValue(MotionEvent.AXIS_X)
                    val hy = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
                    val hx = event.getAxisValue(MotionEvent.AXIS_HAT_X)
                    val dy = when {
                        ay < -0.55f || hy < -0.55f -> -1
                        ay > 0.55f || hy > 0.55f -> 1
                        else -> 0
                    }
                    val dx = when {
                        ax < -0.55f || hx < -0.55f -> -1
                        ax > 0.55f || hx > 0.55f -> 1
                        else -> 0
                    }
                    if (dy != 0) {
                        lastStickNavMs = now
                        moveVertical(dy)
                        return@setOnGenericMotionListener true
                    }
                    if (dx != 0) {
                        lastStickNavMs = now
                        moveHorizontal(dx)
                        return@setOnGenericMotionListener true
                    }
                }
            }
            false
        }

        showImmersive(dialog)
        return dialog
    }

    fun showAchievementDetail(
        activity: Activity,
        manager: AchievementManager,
        def: AchievementDef
    ): Dialog {
        val dialog = createBaseDialog(activity)
        val card = buildCardContainer(activity, maxWidthDp = 480)
        val unlock = manager.getUnlock(def.id)
        val unlocked = unlock != null

        card.addView(TextView(activity).apply {
            text = "${def.tier.icon} ${def.title}"
            setTextColor(Color.parseColor(TrinidadTheme.GOLD_BRIGHT))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            gravity = Gravity.CENTER
        })
        card.addView(TextView(activity).apply {
            text = "${def.game.label} · ${def.tier.label} · ${def.points} pts"
            setTextColor(Color.parseColor(def.game.accentHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(activity, 2); bottomMargin = dp(activity, 8) })

        val shotBmp = if (unlocked) manager.loadScreenshotBitmap(def.id) else null
        val shotContainer = FrameLayout(activity).apply {
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#080B12"))
                cornerRadius = dp(activity, 10).toFloat()
                setStroke(dp(activity, 2), Color.parseColor(if (unlocked) def.tier.borderHex else "#44B8924A"))
            }
            clipToOutline = true
        }
        val shotH = (activity.resources.displayMetrics.heightPixels * 0.34f).toInt().coerceIn(dp(activity, 120), dp(activity, 220))
        if (shotBmp != null) {
            shotContainer.addView(ImageView(activity).apply {
                setImageBitmap(shotBmp)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        } else {
            shotContainer.addView(TextView(activity).apply {
                text = if (unlocked) "${def.tier.icon}\nDesbloqueado sin captura" else "🔒\nLogro aún bloqueado"
                setTextColor(Color.parseColor(TrinidadTheme.TEXT_MUTED))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                gravity = Gravity.CENTER
            }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        card.addView(shotContainer, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, shotH
        ).apply { bottomMargin = dp(activity, 10) })

        card.addView(TextView(activity).apply {
            text = def.description
            setTextColor(Color.parseColor(TrinidadTheme.TEXT_IVORY))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(activity, 6) })

        card.addView(TextView(activity).apply {
            text = if (unlocked && unlock != null) "Desbloqueado el ${unlock.formattedDate()}" else "Sigue jugando sin trucos para desbloquearlo"
            setTextColor(Color.parseColor(if (unlocked) TrinidadTheme.STATUS_READY else TrinidadTheme.TEXT_MUTED))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(activity, 10) })

        val closeBtn = makeCompactButton(activity, "Cerrar").apply {
            background = TrinidadTheme.stoneButtonDrawable(activity, "#991B1B", "#6B1418", TrinidadTheme.GOLD_BRIGHT, 10f)
            setTextColor(Color.WHITE)
            setOnClickListener { dialog.dismiss() }
        }
        card.addView(closeBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(activity, 38)
        ))

        dialog.setOnDismissListener {
            if (shotBmp != null && !shotBmp.isRecycled) shotBmp.recycle()
        }
        dialog.setContentView(wrapInOverlay(activity, card))
        dialog.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN &&
                (keyCode == KeyEvent.KEYCODE_BUTTON_B || keyCode == KeyEvent.KEYCODE_BUTTON_A ||
                    keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ENTER)
            ) {
                dialog.dismiss()
                true
            } else {
                false
            }
        }
        showImmersive(dialog)
        return dialog
    }

    fun showProfileEditor(
        activity: Activity,
        manager: AchievementManager,
        onPickAvatarFromGallery: (() -> Unit)? = null,
        onSaved: () -> Unit
    ): Dialog {
        val dialog = createBaseDialog(activity)
        // Permitir teclado en pantalla al editar @usuario
        dialog.window?.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

        val card = buildCardContainer(activity, maxWidthDp = 440)
        card.addView(TextView(activity).apply {
            text = "PERFIL Y AVATAR"
            setTextColor(Color.parseColor(TrinidadTheme.GOLD_BRIGHT))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            gravity = Gravity.CENTER
        })
        val subtitleView = TextView(activity).apply {
            text = "Introduce tu @usuario de Telegram para importar tu avatar público, o elige una foto local de la Galería."
            setTextColor(Color.parseColor(TrinidadTheme.TEXT_MUTED))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f)
            gravity = Gravity.CENTER
        }
        card.addView(subtitleView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(activity, 4); bottomMargin = dp(activity, 8) })

        val existingAvatar = manager.loadAvatarBitmap()
        var avatarView: ImageView? = null
        if (existingAvatar != null) {
            val avImg = ImageView(activity).apply {
                setImageBitmap(existingAvatar)
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setStroke(dp(activity, 2), Color.parseColor(TrinidadTheme.GOLD_BRIGHT))
                }
                clipToOutline = true
            }
            avatarView = avImg
            card.addView(avImg, LinearLayout.LayoutParams(dp(activity, 56), dp(activity, 56)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(activity, 8)
            })
        }

        val current = manager.getProfile().telegramHandle
        val edit = EditText(activity).apply {
            setText(current)
            hint = "@tu_usuario"
            setHintTextColor(Color.parseColor("#6E778B"))
            setTextColor(Color.parseColor(TrinidadTheme.TEXT_IVORY))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE or
                android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setSingleLine(true)
            setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12), dp(activity, 10))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0D1322"))
                cornerRadius = dp(activity, 10).toFloat()
                setStroke(dp(activity, 2), Color.parseColor("#38BDF8"))
            }
            setSelection(text.length)
        }
        card.addView(edit, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(activity, 10) })

        val syncBtn = makeCompactButton(activity, "Guardar y sincronizar avatar Telegram").apply {
            setOnClickListener {
                val handle = edit.text?.toString().orEmpty()
                manager.saveProfile(handle)
                onSaved()
                Toast.makeText(activity, "Sincronizando avatar de ${manager.getProfile().displayHandle()}...", Toast.LENGTH_SHORT).show()
                manager.syncTelegramAvatarAsync(handle) { _, msg ->
                    activity.runOnUiThread {
                        Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
                        onSaved()
                    }
                }
                dialog.dismiss()
            }
        }
        card.addView(syncBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(activity, 38)
        ).apply { bottomMargin = dp(activity, 6) })

        val btnRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val galleryBtn = makeCompactButton(activity, "🖼 Elegir de Galería").apply {
            setOnClickListener {
                manager.saveProfile(edit.text?.toString().orEmpty())
                onSaved()
                dialog.dismiss()
                onPickAvatarFromGallery?.invoke()
            }
        }
        val cancelBtn = makeCompactButton(activity, "Cancelar").apply {
            setOnClickListener { dialog.dismiss() }
        }
        btnRow.addView(galleryBtn, LinearLayout.LayoutParams(0, dp(activity, 36), 1f).apply { rightMargin = dp(activity, 5) })
        btnRow.addView(cancelBtn, LinearLayout.LayoutParams(0, dp(activity, 36), 1f).apply { leftMargin = dp(activity, 5) })
        card.addView(btnRow)

        // Navegación completa con controles físicos: 0=EditText, 1=Sync, 2=Galería, 3=Cancelar
        var focusIdx = 1
        val imm = activity.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager

        fun refreshProfileFocus() {
            edit.background = GradientDrawable().apply {
                setColor(Color.parseColor("#0D1322"))
                cornerRadius = dp(activity, 10).toFloat()
                setStroke(
                    dp(activity, 2),
                    Color.parseColor(if (focusIdx == 0) TrinidadTheme.GOLD_BRIGHT else "#4A6088")
                )
            }
            if (focusIdx != 0) {
                edit.clearFocus()
                val token = edit.windowToken ?: dialog.window?.decorView?.windowToken
                if (token != null) {
                    imm?.hideSoftInputFromWindow(token, 0)
                }
            }
            syncBtn.background = if (focusIdx == 1) {
                TrinidadTheme.goldSelectedButtonDrawable(activity, 10f)
            } else {
                TrinidadTheme.stoneButtonDrawable(activity, "#232C42", "#141A29", TrinidadTheme.GOLD_BORDER_IDLE, 10f)
            }
            syncBtn.setTextColor(Color.parseColor(if (focusIdx == 1) "#1A1205" else TrinidadTheme.TEXT_IVORY))

            galleryBtn.background = if (focusIdx == 2) {
                TrinidadTheme.goldSelectedButtonDrawable(activity, 10f)
            } else {
                TrinidadTheme.stoneButtonDrawable(activity, "#232C42", "#141A29", TrinidadTheme.GOLD_MID, 10f)
            }
            galleryBtn.setTextColor(Color.parseColor(if (focusIdx == 2) "#1A1205" else TrinidadTheme.TEXT_IVORY))

            cancelBtn.background = if (focusIdx == 3) {
                TrinidadTheme.stoneButtonDrawable(activity, "#991B1B", "#6B1418", TrinidadTheme.GOLD_BRIGHT, 10f)
            } else {
                TrinidadTheme.stoneButtonDrawable(activity, "#5A1A20", "#380E12", "#B85A5A", 10f)
            }
            cancelBtn.setTextColor(Color.parseColor(if (focusIdx == 3) "#FFFFFF" else "#FDE2E2"))
        }

        val scrollHolder = FrameLayout(activity).apply {
            addView(card)
        }
        val scrollView = ScrollView(activity).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            addView(scrollHolder, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            ))
        }
        val rootWrap = wrapInOverlay(activity, scrollView)
        val fullScreenHeight = activity.resources.displayMetrics.heightPixels
        var isCompactForIme = false
        fun setCompactForIme(compact: Boolean) {
            if (isCompactForIme == compact) return
            isCompactForIme = compact
            val vis = if (compact) View.GONE else View.VISIBLE
            subtitleView.visibility = vis
            avatarView?.visibility = vis
            if (compact) {
                scrollView.post {
                    scrollView.smoothScrollTo(0, (edit.top - dp(activity, 8)).coerceAtLeast(0))
                }
            }
        }
        rootWrap.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            val currentH = bottom - top
            if (currentH > 0) {
                val imeVisible = currentH < (fullScreenHeight * 0.75f).toInt()
                setCompactForIme(imeVisible)
                if (imeVisible && edit.hasFocus()) {
                    scrollView.post {
                        scrollView.smoothScrollTo(0, (edit.top - dp(activity, 8)).coerceAtLeast(0))
                    }
                }
            }
        }
        edit.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                if (focusIdx != 0) {
                    focusIdx = 0
                    refreshProfileFocus()
                }
                scrollView.postDelayed({
                    scrollView.smoothScrollTo(0, (edit.top - dp(activity, 8)).coerceAtLeast(0))
                }, 120L)
            }
        }
        edit.setOnClickListener {
            focusIdx = 0
            refreshProfileFocus()
            edit.requestFocus()
            imm?.showSoftInput(edit, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
        }
        edit.setOnEditorActionListener { _, actionId, event ->
            val isDone = actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE ||
                actionId == android.view.inputmethod.EditorInfo.IME_ACTION_GO ||
                actionId == android.view.inputmethod.EditorInfo.IME_ACTION_NEXT ||
                actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEND ||
                actionId == android.view.inputmethod.EditorInfo.IME_NULL ||
                (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            if (isDone) {
                focusIdx = 1
                refreshProfileFocus()
                true
            } else {
                false
            }
        }
        refreshProfileFocus()

        var lastStickNavMs = 0L
        rootWrap.setOnGenericMotionListener { _, event ->
            if (event.action == MotionEvent.ACTION_MOVE &&
                (event.source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
            ) {
                val now = android.os.SystemClock.uptimeMillis()
                if (now - lastStickNavMs >= 180L) {
                    val axX = event.getAxisValue(MotionEvent.AXIS_X)
                    val axY = event.getAxisValue(MotionEvent.AXIS_Y)
                    val hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
                    val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
                    val x = if (kotlin.math.abs(hatX) > kotlin.math.abs(axX)) hatX else axX
                    val y = if (kotlin.math.abs(hatY) > kotlin.math.abs(axY)) hatY else axY
                    when {
                        y < -0.55f -> {
                            focusIdx = when (focusIdx) { 1 -> 0; 2, 3 -> 1; else -> 0 }
                            refreshProfileFocus()
                            lastStickNavMs = now
                            return@setOnGenericMotionListener true
                        }
                        y > 0.55f -> {
                            focusIdx = when (focusIdx) { 0 -> 1; 1 -> 2; else -> focusIdx }
                            refreshProfileFocus()
                            lastStickNavMs = now
                            return@setOnGenericMotionListener true
                        }
                        x < -0.55f && (focusIdx == 2 || focusIdx == 3) -> {
                            focusIdx = 2; refreshProfileFocus(); lastStickNavMs = now
                            return@setOnGenericMotionListener true
                        }
                        x > 0.55f && (focusIdx == 2 || focusIdx == 3) -> {
                            focusIdx = 3; refreshProfileFocus(); lastStickNavMs = now
                            return@setOnGenericMotionListener true
                        }
                    }
                }
            }
            false
        }

        dialog.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> {
                    focusIdx = when (focusIdx) { 1 -> 0; 2, 3 -> 1; else -> 0 }
                    refreshProfileFocus()
                    true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    focusIdx = when (focusIdx) { 0 -> 1; 1 -> 2; else -> focusIdx }
                    refreshProfileFocus()
                    true
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (focusIdx == 3) { focusIdx = 2; refreshProfileFocus(); true } else false
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (focusIdx == 2) { focusIdx = 3; refreshProfileFocus(); true } else false
                }
                KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER -> {
                    when (focusIdx) {
                        0 -> {
                            edit.requestFocus()
                            edit.setSelection(edit.text?.length ?: 0)
                            imm?.showSoftInput(edit, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
                        }
                        1 -> syncBtn.performClick()
                        2 -> galleryBtn.performClick()
                        3 -> cancelBtn.performClick()
                    }
                    true
                }
                KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    if (focusIdx == 0) {
                        focusIdx = 1
                        refreshProfileFocus()
                        true
                    } else {
                        false
                    }
                }
                KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> {
                    dialog.dismiss()
                    true
                }
                else -> false
            }
        }

        dialog.setOnDismissListener {
            if (existingAvatar != null && !existingAvatar.isRecycled) existingAvatar.recycle()
        }
        dialog.setContentView(rootWrap)
        dialog.show()
        // Evitar que el EditText robe el foco/teclado automáticamente al abrir con mando
        edit.clearFocus()
        return dialog
    }

    fun showCardPreview(
        activity: Activity,
        manager: AchievementManager
    ): Dialog {
        val dialog = createBaseDialog(activity)
        val card = buildCardContainer(activity, maxWidthDp = 620)

        card.addView(TextView(activity).apply {
            text = "COMPARTIR LOGROS"
            setTextColor(Color.parseColor(TrinidadTheme.GOLD_BRIGHT))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            gravity = Gravity.CENTER
        })
        card.addView(TextView(activity).apply {
            text = "Lista para enviar por Telegram o guardar en la Galería"
            setTextColor(Color.parseColor(TrinidadTheme.TEXT_MUTED))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(activity, 2); bottomMargin = dp(activity, 8) })

        val previewBmp = AchievementCardGenerator.renderCardBitmap(activity, manager)
        val imgH = (activity.resources.displayMetrics.heightPixels * 0.44f).toInt().coerceIn(dp(activity, 130), dp(activity, 260))
        val previewView = ImageView(activity).apply {
            setImageBitmap(previewBmp)
            scaleType = ImageView.ScaleType.FIT_CENTER
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#080B12"))
                cornerRadius = dp(activity, 10).toFloat()
                setStroke(dp(activity, 1), Color.parseColor(TrinidadTheme.GOLD_MID))
            }
        }
        card.addView(previewView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, imgH
        ).apply { bottomMargin = dp(activity, 10) })

        val shareBtn = makeCompactButton(activity, "📤 Compartir (Telegram)")
        val saveBtn = makeCompactButton(activity, "💾 Guardar Galería")
        val closeBtn = makeCompactButton(activity, "Cerrar")
        val buttons = listOf(shareBtn, saveBtn, closeBtn)
        var selIdx = 0

        fun refreshBtns() {
            buttons.forEachIndexed { idx, btn ->
                val sel = (idx == selIdx)
                if (idx == 2) {
                    btn.background = if (sel) {
                        TrinidadTheme.stoneButtonDrawable(activity, "#991B1B", "#6B1418", TrinidadTheme.GOLD_BRIGHT, 10f)
                    } else {
                        TrinidadTheme.stoneButtonDrawable(activity, "#5A1A20", "#380E12", "#B85A5A", 10f)
                    }
                    btn.setTextColor(Color.parseColor(if (sel) "#FFFFFF" else "#FDE2E2"))
                } else {
                    btn.background = if (sel) {
                        TrinidadTheme.goldSelectedButtonDrawable(activity, 10f)
                    } else {
                        TrinidadTheme.stoneButtonDrawable(activity, "#222A3C", "#141A27", TrinidadTheme.GOLD_BORDER_IDLE, 10f)
                    }
                    btn.setTextColor(Color.parseColor(if (sel) "#1A1205" else TrinidadTheme.TEXT_IVORY))
                }
            }
        }

        shareBtn.setOnClickListener {
            val intent = AchievementCardGenerator.buildShareIntent(activity, manager)
            if (intent != null) {
                try {
                    activity.startActivity(intent)
                } catch (_: Throwable) {
                    Toast.makeText(activity, "No se encontró ninguna app para compartir.", Toast.LENGTH_SHORT).show()
                }
            } else {
                Toast.makeText(activity, "No se pudo generar la tarjeta PNG.", Toast.LENGTH_SHORT).show()
            }
        }
        saveBtn.setOnClickListener {
            val savedPath = AchievementCardGenerator.saveCardToGallery(activity, manager)
            if (savedPath != null) {
                Toast.makeText(activity, "Tarjeta guardada en $savedPath", Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(activity, "No se pudo guardar la tarjeta PNG.", Toast.LENGTH_SHORT).show()
            }
        }
        closeBtn.setOnClickListener { dialog.dismiss() }

        val btnRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        buttons.forEachIndexed { idx, btn ->
            btnRow.addView(btn, LinearLayout.LayoutParams(0, dp(activity, 38), 1f).apply {
                if (idx > 0) leftMargin = dp(activity, 6)
            })
        }
        card.addView(btnRow)
        refreshBtns()

        dialog.setOnDismissListener {
            if (!previewBmp.isRecycled) previewBmp.recycle()
        }
        dialog.setContentView(wrapInOverlay(activity, card))
        dialog.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> { selIdx = (selIdx - 1 + buttons.size) % buttons.size; refreshBtns(); true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { selIdx = (selIdx + 1) % buttons.size; refreshBtns(); true }
                KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    buttons[selIdx].performClick(); true
                }
                KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> {
                    dialog.dismiss(); true
                }
                else -> false
            }
        }
        showImmersive(dialog)
        return dialog
    }

    // --- Helpers internos ---

    private fun createBaseDialog(activity: Activity): Dialog {
        return Dialog(activity).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setCancelable(true)
            setCanceledOnTouchOutside(true)
            window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
                setFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
            }
        }
    }

    private fun showImmersive(dialog: Dialog) {
        dialog.show()
        dialog.window?.let { win ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                win.setDecorFitsSystemWindows(false)
                win.insetsController?.let { ctrl ->
                    ctrl.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                    ctrl.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                }
            } else {
                @Suppress("DEPRECATION")
                win.decorView.systemUiVisibility = (
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        or View.SYSTEM_UI_FLAG_FULLSCREEN
                        or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                )
            }
            win.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        }
    }

    private fun buildCardContainer(activity: Activity, maxWidthDp: Int): LinearLayout {
        val dm = activity.resources.displayMetrics
        val targetW = (dm.widthPixels * 0.92f).toInt().coerceAtMost(dp(activity, maxWidthDp))
        return LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 14), dp(activity, 12), dp(activity, 14), dp(activity, 12))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#F7131928"), Color.parseColor("#FA0B0F1A"))
            ).apply {
                cornerRadius = dp(activity, 16).toFloat()
                setStroke(dp(activity, 2), Color.parseColor(TrinidadTheme.GOLD_MID))
            }
            layoutParams = FrameLayout.LayoutParams(targetW, FrameLayout.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER
            }
            disableSystemHighlight(this)
        }
    }

    private fun wrapInOverlay(activity: Activity, card: View): FrameLayout {
        return FrameLayout(activity).apply {
            setBackgroundColor(Color.parseColor("#BB04060B"))
            addView(card)
        }
    }

    private fun makeCompactButton(activity: Activity, label: String): Button {
        return Button(activity).apply {
            text = label
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(activity, 8), dp(activity, 4), dp(activity, 8), dp(activity, 4))
            minHeight = 0
            minimumHeight = 0
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
            disableSystemHighlight(this)
        }
    }

    private fun disableSystemHighlight(view: View) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            view.defaultFocusHighlightEnabled = false
        }
    }

    private fun dp(activity: Activity, value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            activity.resources.displayMetrics
        ).toInt().coerceAtLeast(1)
}
