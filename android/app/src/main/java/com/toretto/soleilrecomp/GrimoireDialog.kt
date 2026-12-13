package com.toretto.soleilrecomp

import android.app.Activity
import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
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
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Diálogos modales con estética Grimorio «La Trinidad Dorada»,
 * pantalla completa inmersiva preservada y navegación completa con mando (cruceta/stick + A/B).
 */
object GrimoireDialog {

    fun showList(
        activity: Activity,
        title: String,
        subtitle: String? = null,
        items: List<String>,
        initialSelection: Int = 0,
        onSelected: (Int) -> Unit
    ): Dialog {
        val dialog = createBaseDialog(activity)
        val card = buildCardContainer(activity)
        addHeader(activity, card, title, subtitle)

        val scroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            disableSystemHighlight(this)
        }
        val listLayout = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }

        val rowButtons = mutableListOf<Button>()
        var selectedIdx = initialSelection.coerceIn(0, items.size)

        val closeBtn = Button(activity).apply {
            text = "Cerrar"
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(typeface, Typeface.BOLD)
            disableSystemHighlight(this)
            setOnClickListener { dialog.dismiss() }
        }

        fun refreshRowSelection() {
            val totalCount = rowButtons.size + 1
            if (selectedIdx !in 0 until totalCount) selectedIdx = 0

            rowButtons.forEachIndexed { idx, btn ->
                val isSel = (idx == selectedIdx)
                btn.background = TrinidadTheme.grimoireActionRowDrawable(
                    activity,
                    selected = isSel,
                    accentHex = TrinidadTheme.GOLD_BRIGHT
                )
                btn.setTextColor(
                    Color.parseColor(if (isSel) TrinidadTheme.GOLD_BRIGHT else TrinidadTheme.TEXT_IVORY)
                )
            }

            val closeSelected = (selectedIdx == rowButtons.size)
            closeBtn.background = if (closeSelected) {
                TrinidadTheme.stoneButtonDrawable(
                    activity,
                    topHex = "#991B1B",
                    bottomHex = "#6B1418",
                    borderHex = TrinidadTheme.GOLD_BRIGHT,
                    radiusDp = 10f
                )
            } else {
                TrinidadTheme.stoneButtonDrawable(
                    activity,
                    topHex = "#5A1A20",
                    bottomHex = "#380E12",
                    borderHex = "#B85A5A",
                    radiusDp = 10f
                )
            }
            closeBtn.setTextColor(Color.parseColor(if (closeSelected) "#FFFFFF" else "#FDE2E2"))

            if (selectedIdx in rowButtons.indices) {
                val target = rowButtons[selectedIdx]
                target.post {
                    val rect = android.graphics.Rect(0, 0, target.width, target.height)
                    target.requestRectangleOnScreen(rect, false)
                }
            }
        }

        items.forEachIndexed { idx, label ->
            val btn = Button(activity).apply {
                text = label
                isAllCaps = false
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                setPadding(dp(activity, 12), dp(activity, 8), dp(activity, 12), dp(activity, 8))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTypeface(typeface, Typeface.BOLD)
                disableSystemHighlight(this)
                setOnClickListener {
                    dialog.dismiss()
                    onSelected(idx)
                }
            }
            rowButtons.add(btn)
            listLayout.addView(
                btn,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(activity, 5)
                }
            )
        }

        scroll.addView(listLayout)
        val maxListHeight = (activity.resources.displayMetrics.heightPixels * 0.54f).toInt()
        card.addView(
            scroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                if (items.size > 6) {
                    height = maxListHeight
                }
            }
        )

        card.addView(
            closeBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(activity, 36)).apply {
                topMargin = dp(activity, 8)
            }
        )

        refreshRowSelection()
        dialog.setContentView(wrapCard(activity, card))

        var lastAxisDir = 0
        val totalNavCount = rowButtons.size + 1
        dialog.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount != 0) return@setOnKeyListener false
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_W -> {
                    selectedIdx = (selectedIdx - 1 + totalNavCount) % totalNavCount
                    refreshRowSelection()
                    true
                }
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_S -> {
                    selectedIdx = (selectedIdx + 1) % totalNavCount
                    refreshRowSelection()
                    true
                }
                KeyEvent.KEYCODE_BUTTON_A,
                KeyEvent.KEYCODE_BUTTON_START,
                KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_DPAD_CENTER -> {
                    dialog.dismiss()
                    if (selectedIdx in rowButtons.indices) {
                        onSelected(selectedIdx)
                    }
                    true
                }
                KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> {
                    dialog.dismiss()
                    true
                }
                else -> false
            }
        }

        card.setOnGenericMotionListener { _, event ->
            if ((event.source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK &&
                event.action == MotionEvent.ACTION_MOVE
            ) {
                val y = event.getAxisValue(MotionEvent.AXIS_Y)
                val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
                val dir = when {
                    y < -0.5f || hatY < -0.5f -> -1
                    y > 0.5f || hatY > 0.5f -> 1
                    else -> 0
                }
                if (dir != 0 && dir != lastAxisDir) {
                    selectedIdx = (selectedIdx + dir + totalNavCount) % totalNavCount
                    refreshRowSelection()
                }
                lastAxisDir = dir
                true
            } else {
                false
            }
        }

        showImmersive(dialog)
        return dialog
    }

    fun showCaptureButton(
        activity: Activity,
        title: String,
        message: String,
        cancelLabel: String? = "Cancelar",
        mandatory: Boolean = false,
        onBackOrCancel: (() -> Unit)? = null,
        onCaptured: (Int) -> Unit
    ): Dialog {
        val dialog = createBaseDialog(activity)
        if (mandatory) {
            dialog.setCancelable(false)
            dialog.setCanceledOnTouchOutside(false)
        }
        val card = buildCardContainer(activity)
        addHeader(activity, card, title, null)

        val msgView = TextView(activity).apply {
            text = message
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor(TrinidadTheme.TEXT_IVORY))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setPadding(dp(activity, 6), dp(activity, 10), dp(activity, 6), dp(activity, 14))
        }
        card.addView(msgView)

        if (cancelLabel != null) {
            val cancelBtn = Button(activity).apply {
                text = cancelLabel
                isAllCaps = false
                setTextColor(Color.parseColor(TrinidadTheme.GOLD_MUTED))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTypeface(typeface, Typeface.BOLD)
                background = TrinidadTheme.stoneButtonDrawable(activity, radiusDp = 10f)
                setOnClickListener {
                    dialog.dismiss()
                    onBackOrCancel?.invoke()
                }
            }
            card.addView(
                cancelBtn,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(activity, 36))
            )
        }

        dialog.setContentView(wrapCard(activity, card))
        dialog.setOnKeyListener { dlg, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount != 0) {
                return@setOnKeyListener false
            }
            if (keyCode == KeyEvent.KEYCODE_BACK) {
                if (mandatory && onBackOrCancel == null) {
                    return@setOnKeyListener true
                }
                dlg.dismiss()
                onBackOrCancel?.invoke()
                return@setOnKeyListener true
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP ||
                keyCode == KeyEvent.KEYCODE_DPAD_DOWN ||
                keyCode == KeyEvent.KEYCODE_DPAD_LEFT ||
                keyCode == KeyEvent.KEYCODE_DPAD_RIGHT ||
                keyCode == KeyEvent.KEYCODE_VOLUME_UP ||
                keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
            ) {
                return@setOnKeyListener false
            }
            dlg.dismiss()
            onCaptured(keyCode)
            true
        }

        showImmersive(dialog)
        return dialog
    }

    fun showNotice(
        activity: Activity,
        title: String,
        message: String,
        buttonLabel: String = "Aceptar",
        mandatory: Boolean = false,
        onAccept: (() -> Unit)? = null
    ): Dialog {
        val dialog = createBaseDialog(activity)
        if (mandatory) {
            dialog.setCancelable(false)
            dialog.setCanceledOnTouchOutside(false)
        }
        val card = buildCardContainer(activity)
        addHeader(activity, card, title, null)

        val msgView = TextView(activity).apply {
            text = message
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor(TrinidadTheme.TEXT_IVORY))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(dp(activity, 6), dp(activity, 8), dp(activity, 6), dp(activity, 14))
        }
        card.addView(msgView)

        val okBtn = Button(activity).apply {
            text = buttonLabel
            isAllCaps = false
            setTextColor(Color.parseColor("#1A1205"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(typeface, Typeface.BOLD)
            background = TrinidadTheme.goldSelectedButtonDrawable(activity, radiusDp = 10f)
            setOnClickListener {
                dialog.dismiss()
                onAccept?.invoke()
            }
        }
        card.addView(
            okBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(activity, 40))
        )

        dialog.setContentView(wrapCard(activity, card))
        dialog.setOnKeyListener { dlg, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount != 0) {
                return@setOnKeyListener false
            }
            when (keyCode) {
                KeyEvent.KEYCODE_BUTTON_A,
                KeyEvent.KEYCODE_BUTTON_START,
                KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_DPAD_CENTER -> {
                    dlg.dismiss()
                    onAccept?.invoke()
                    true
                }
                KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> {
                    if (!mandatory) {
                        dlg.dismiss()
                        onAccept?.invoke()
                    }
                    true
                }
                else -> false
            }
        }

        showImmersive(dialog)
        return dialog
    }

    fun showConfirm(
        activity: Activity,
        title: String,
        message: String,
        confirmLabel: String,
        cancelLabel: String = "Cancelar",
        mandatory: Boolean = false,
        onCancel: (() -> Unit)? = null,
        onConfirm: () -> Unit
    ): Dialog {
        val dialog = createBaseDialog(activity)
        if (mandatory) {
            dialog.setCancelable(false)
            dialog.setCanceledOnTouchOutside(false)
        }
        val card = buildCardContainer(activity)
        addHeader(activity, card, title, null)

        val msgView = TextView(activity).apply {
            text = message
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor(TrinidadTheme.TEXT_IVORY))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(dp(activity, 4), dp(activity, 8), dp(activity, 4), dp(activity, 14))
        }
        card.addView(msgView)

        var confirmSelected = true
        val cancelBtn = Button(activity).apply {
            text = cancelLabel
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(typeface, Typeface.BOLD)
            setOnClickListener {
                dialog.dismiss()
                onCancel?.invoke()
            }
        }
        val okBtn = Button(activity).apply {
            text = confirmLabel
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(typeface, Typeface.BOLD)
            setOnClickListener {
                dialog.dismiss()
                onConfirm()
            }
        }

        fun refreshBtns() {
            if (confirmSelected) {
                okBtn.background = TrinidadTheme.goldSelectedButtonDrawable(activity, radiusDp = 10f)
                okBtn.setTextColor(Color.parseColor("#1A1205"))
                cancelBtn.background = TrinidadTheme.stoneButtonDrawable(activity, radiusDp = 10f)
                cancelBtn.setTextColor(Color.parseColor(TrinidadTheme.TEXT_IVORY))
            } else {
                okBtn.background = TrinidadTheme.stoneButtonDrawable(activity, radiusDp = 10f)
                okBtn.setTextColor(Color.parseColor(TrinidadTheme.GOLD_BRIGHT))
                cancelBtn.background = TrinidadTheme.goldSelectedButtonDrawable(activity, radiusDp = 10f)
                cancelBtn.setTextColor(Color.parseColor("#1A1205"))
            }
        }
        refreshBtns()

        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        row.addView(
            cancelBtn,
            LinearLayout.LayoutParams(0, dp(activity, 38), 1f).apply { marginEnd = dp(activity, 6) }
        )
        row.addView(
            okBtn,
            LinearLayout.LayoutParams(0, dp(activity, 38), 1f)
        )
        card.addView(row)

        dialog.setContentView(wrapCard(activity, card))
        dialog.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount != 0) return@setOnKeyListener false
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    confirmSelected = !confirmSelected
                    refreshBtns()
                    true
                }
                KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_ENTER -> {
                    dialog.dismiss()
                    if (confirmSelected) onConfirm() else onCancel?.invoke()
                    true
                }
                KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> {
                    if (!mandatory) {
                        dialog.dismiss()
                        onCancel?.invoke()
                    }
                    true
                }
                else -> false
            }
        }

        showImmersive(dialog)
        return dialog
    }

    fun showProgress(
        activity: Activity,
        title: String,
        message: String
    ): Dialog {
        val dialog = createBaseDialog(activity)
        dialog.setCancelable(false)
        dialog.setCanceledOnTouchOutside(false)
        val card = buildCardContainer(activity)
        addHeader(activity, card, title, null)

        val msgView = TextView(activity).apply {
            text = message
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor(TrinidadTheme.TEXT_IVORY))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(dp(activity, 6), dp(activity, 10), dp(activity, 6), dp(activity, 14))
        }
        card.addView(msgView)
        dialog.setContentView(wrapCard(activity, card))
        showImmersive(dialog)
        return dialog
    }

    fun showBsoControl(
        activity: Activity,
        title: String,
        infoTextView: TextView,
        origBtn: Button,
        remastBtn: Button,
        volRow: LinearLayout,
        volLabel: TextView,
        volSeek: android.widget.SeekBar,
        onVolumeStep: (Int) -> Unit,
        hasFolder: Boolean,
        onPickZip: () -> Unit,
        onPickFolder: () -> Unit,
        onClearFolder: () -> Unit
    ): Dialog {
        val dialog = createBaseDialog(activity)
        val card = buildCardContainer(activity)
        addHeader(activity, card, title, null)

        disableSystemHighlight(origBtn)
        disableSystemHighlight(remastBtn)
        disableSystemHighlight(volRow)
        disableSystemHighlight(volSeek)

        val modeRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(activity, 10), 0, dp(activity, 10))
        }
        modeRow.addView(
            origBtn,
            LinearLayout.LayoutParams(0, dp(activity, 38), 1f).apply { marginEnd = dp(activity, 6) }
        )
        modeRow.addView(
            remastBtn,
            LinearLayout.LayoutParams(0, dp(activity, 38), 1f)
        )

        card.addView(infoTextView)
        card.addView(modeRow)
        card.addView(
            volRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(activity, 10)
            }
        )

        val clearBtn = if (hasFolder) {
            Button(activity).apply {
                text = "Quitar BSO"
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                disableSystemHighlight(this)
                setOnClickListener {
                    dialog.dismiss()
                    onClearFolder()
                }
            }
        } else null

        val pickZipBtn = Button(activity).apply {
            text = "Elegir .zip"
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            disableSystemHighlight(this)
            setOnClickListener {
                dialog.dismiss()
                onPickZip()
            }
        }

        val pickFolderBtn = Button(activity).apply {
            text = "Elegir carpeta"
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            disableSystemHighlight(this)
            setOnClickListener {
                dialog.dismiss()
                onPickFolder()
            }
        }

        val closeBtn = Button(activity).apply {
            text = "Cerrar"
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            disableSystemHighlight(this)
            setOnClickListener { dialog.dismiss() }
        }

        val pickButtons = listOf(pickZipBtn, pickFolderBtn)
        val pickRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        pickRow.addView(
            pickZipBtn,
            LinearLayout.LayoutParams(0, dp(activity, 36), 1f).apply { marginEnd = dp(activity, 6) }
        )
        pickRow.addView(
            pickFolderBtn,
            LinearLayout.LayoutParams(0, dp(activity, 36), 1f)
        )
        card.addView(
            pickRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(activity, 6) }
        )

        val bottomButtons = mutableListOf<Button>()
        val bottomRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        if (clearBtn != null) {
            bottomButtons.add(clearBtn)
            bottomRow.addView(
                clearBtn,
                LinearLayout.LayoutParams(0, dp(activity, 36), 1f).apply { marginEnd = dp(activity, 6) }
            )
        }
        bottomButtons.add(closeBtn)
        bottomRow.addView(
            closeBtn,
            LinearLayout.LayoutParams(0, dp(activity, 36), 1f)
        )
        card.addView(bottomRow)

        // Navegación 2D: Fila 0 = [origBtn, remastBtn], Fila 1 = Volumen, Fila 2 = [pickZip, pickFolder], Fila 3 = [clear?, close]
        var focusRow = 0
        var focusCol = 0

        fun refreshFocus() {
            // Fila 0: resaltar botón enfocado con borde dorado brillante (respetando su relleno activo/inactivo)
            val origFocused = (focusRow == 0 && focusCol == 0)
            val remFocused = (focusRow == 0 && focusCol == 1)
            origBtn.alpha = if (origFocused || focusRow != 0) 1.0f else 0.78f
            remastBtn.alpha = if (remFocused || focusRow != 0) 1.0f else 0.78f
            if (origFocused) {
                origBtn.background = TrinidadTheme.grimoireActionRowDrawable(
                    activity, selected = true, accentHex = TrinidadTheme.GOLD_BRIGHT
                )
            }
            if (remFocused) {
                remastBtn.background = TrinidadTheme.grimoireActionRowDrawable(
                    activity, selected = true, accentHex = TrinidadTheme.GOLD_BRIGHT
                )
            }

            // Fila 1: volumen
            val volFocused = (focusRow == 1)
            volRow.background = TrinidadTheme.grimoireActionRowDrawable(
                activity,
                selected = volFocused,
                accentHex = TrinidadTheme.GOLD_BRIGHT
            )
            volLabel.setTextColor(
                Color.parseColor(if (volFocused) TrinidadTheme.GOLD_BRIGHT else TrinidadTheme.TEXT_IVORY)
            )

            // Fila 2: elegir .zip / carpeta
            pickButtons.forEachIndexed { idx, btn ->
                val isSel = (focusRow == 2 && focusCol.coerceIn(0, pickButtons.size - 1) == idx)
                btn.background = if (isSel) {
                    TrinidadTheme.goldSelectedButtonDrawable(activity, radiusDp = 9f)
                } else {
                    TrinidadTheme.stoneButtonDrawable(
                        activity, topHex = "#242B3E", bottomHex = "#141926",
                        borderHex = TrinidadTheme.GOLD_MID, radiusDp = 9f
                    )
                }
                btn.setTextColor(Color.parseColor(if (isSel) "#1A1205" else TrinidadTheme.GOLD_BRIGHT))
            }

            // Fila 3: quitar BSO / cerrar
            bottomButtons.forEachIndexed { idx, btn ->
                val isSel = (focusRow == 3 && focusCol.coerceIn(0, bottomButtons.size - 1) == idx)
                if (btn === closeBtn) {
                    btn.background = if (isSel) {
                        TrinidadTheme.stoneButtonDrawable(
                            activity, topHex = "#991B1B", bottomHex = "#6B1418",
                            borderHex = TrinidadTheme.GOLD_BRIGHT, radiusDp = 9f
                        )
                    } else {
                        TrinidadTheme.stoneButtonDrawable(
                            activity, topHex = "#5A1A20", bottomHex = "#380E12",
                            borderHex = "#B85A5A", radiusDp = 9f
                        )
                    }
                    btn.setTextColor(Color.parseColor(if (isSel) "#FFFFFF" else "#FDE2E2"))
                } else {
                    btn.background = TrinidadTheme.stoneButtonDrawable(
                        activity,
                        topHex = if (isSel) "#6B242D" else "#4C1D24",
                        bottomHex = if (isSel) "#44151B" else "#2D1015",
                        borderHex = if (isSel) TrinidadTheme.GOLD_BRIGHT else "#B85A5A",
                        radiusDp = 9f
                    )
                    btn.setTextColor(Color.parseColor(if (isSel) "#FFFFFF" else "#FCA5A5"))
                }
            }
        }

        fun moveFocus(dx: Int, dy: Int) {
            if (dy != 0) {
                focusRow = (focusRow + dy + 4) % 4
                when (focusRow) {
                    0 -> focusCol = focusCol.coerceIn(0, 1)
                    2 -> focusCol = focusCol.coerceIn(0, pickButtons.size - 1)
                    3 -> focusCol = focusCol.coerceIn(0, bottomButtons.size - 1)
                }
            } else if (dx != 0) {
                when (focusRow) {
                    0 -> focusCol = (focusCol + dx + 2) % 2
                    1 -> onVolumeStep(dx * 5)
                    2 -> focusCol = (focusCol + dx + pickButtons.size) % pickButtons.size
                    3 -> focusCol = (focusCol + dx + bottomButtons.size) % bottomButtons.size
                }
            }
            refreshFocus()
        }

        refreshFocus()
        dialog.setContentView(wrapCard(activity, card))

        var lastAxisCode = 0
        dialog.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount != 0) return@setOnKeyListener false
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_W -> { moveFocus(0, -1); true }
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_S -> { moveFocus(0, 1); true }
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_A -> { moveFocus(-1, 0); true }
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_D -> { moveFocus(1, 0); true }
                KeyEvent.KEYCODE_BUTTON_A,
                KeyEvent.KEYCODE_BUTTON_START,
                KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_DPAD_CENTER -> {
                    when (focusRow) {
                        0 -> {
                            if (focusCol == 0) origBtn.performClick() else remastBtn.performClick()
                            refreshFocus()
                        }
                        2 -> {
                            val idx = focusCol.coerceIn(0, pickButtons.size - 1)
                            pickButtons[idx].performClick()
                        }
                        3 -> {
                            val idx = focusCol.coerceIn(0, bottomButtons.size - 1)
                            bottomButtons[idx].performClick()
                        }
                    }
                    true
                }
                KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> {
                    dialog.dismiss()
                    true
                }
                else -> false
            }
        }

        card.setOnGenericMotionListener { _, event ->
            if ((event.source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK &&
                event.action == MotionEvent.ACTION_MOVE
            ) {
                val x = event.getAxisValue(MotionEvent.AXIS_X)
                val y = event.getAxisValue(MotionEvent.AXIS_Y)
                val hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
                val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
                val code = when {
                    y < -0.5f || hatY < -0.5f -> -2
                    y > 0.5f || hatY > 0.5f -> 2
                    x < -0.5f || hatX < -0.5f -> -1
                    x > 0.5f || hatX > 0.5f -> 1
                    else -> 0
                }
                if (code != 0 && code != lastAxisCode) {
                    when (code) {
                        -2 -> moveFocus(0, -1)
                        2 -> moveFocus(0, 1)
                        -1 -> moveFocus(-1, 0)
                        1 -> moveFocus(1, 0)
                    }
                }
                lastAxisCode = code
                true
            } else {
                false
            }
        }

        showImmersive(dialog)
        return dialog
    }

    fun showSaveStates(
        activity: Activity,
        gameSlot: GameSlot,
        slots: List<SaveSlotInfo>,
        thumbnailLoader: (SaveSlotInfo) -> Bitmap?,
        initialSelection: Int = 0,
        onSlotActivated: (SaveSlotInfo, Int) -> Unit
    ): Dialog {
        val dialog = createBaseDialog(activity)
        val card = buildCardContainer(activity).apply {
            background = TrinidadTheme.grimoirePanelDrawable(activity, gameSlot)
        }
        addHeader(
            activity,
            card,
            "Guardado rápido · ${gameSlot.title}",
            "Elige ranura (libre: guardar · ocupada: cargar / sobrescribir)"
        )

        val scroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            disableSystemHighlight(this)
        }
        val listLayout = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }

        val loadedBitmaps = mutableListOf<Bitmap>()
        val rowViews = mutableListOf<LinearLayout>()
        val rowTitles = mutableListOf<TextView>()
        val rowBadges = mutableListOf<TextView>()
        var selectedIdx = initialSelection.coerceIn(0, slots.size)

        val closeBtn = Button(activity).apply {
            text = "Cerrar"
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(typeface, Typeface.BOLD)
            disableSystemHighlight(this)
            setOnClickListener { dialog.dismiss() }
        }

        fun refreshSelection() {
            val totalCount = rowViews.size + 1
            if (selectedIdx !in 0 until totalCount) selectedIdx = 0

            rowViews.forEachIndexed { idx, row ->
                val isSel = (idx == selectedIdx)
                val info = slots[idx]
                row.background = TrinidadTheme.grimoireActionRowDrawable(
                    activity,
                    selected = isSel,
                    accentHex = TrinidadTheme.GOLD_BRIGHT
                )
                rowTitles[idx].setTextColor(
                    Color.parseColor(
                        if (isSel) TrinidadTheme.GOLD_BRIGHT
                        else if (info.exists) TrinidadTheme.TEXT_IVORY
                        else "#A8B0C2"
                    )
                )
                rowBadges[idx].setTextColor(
                    Color.parseColor(
                        if (info.exists) {
                            if (info.cheatsTainted) "#FBBF24"
                            else if (isSel) "#FDE68A" else "#4ADE80"
                        } else {
                            if (isSel) "#E2E8F0" else "#7E8799"
                        }
                    )
                )
            }

            val closeSelected = (selectedIdx == rowViews.size)
            closeBtn.background = if (closeSelected) {
                TrinidadTheme.stoneButtonDrawable(
                    activity,
                    topHex = "#991B1B",
                    bottomHex = "#6B1418",
                    borderHex = TrinidadTheme.GOLD_BRIGHT,
                    radiusDp = 10f
                )
            } else {
                TrinidadTheme.stoneButtonDrawable(
                    activity,
                    topHex = "#5A1A20",
                    bottomHex = "#380E12",
                    borderHex = "#B85A5A",
                    radiusDp = 10f
                )
            }
            closeBtn.setTextColor(Color.parseColor(if (closeSelected) "#FFFFFF" else "#FDE2E2"))

            if (selectedIdx in rowViews.indices) {
                val target = rowViews[selectedIdx]
                target.post {
                    val rect = android.graphics.Rect(0, 0, target.width, target.height)
                    target.requestRectangleOnScreen(rect, false)
                }
            }
        }

        slots.forEachIndexed { idx, info ->
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(activity, 8), dp(activity, 5), dp(activity, 10), dp(activity, 5))
                isClickable = true
                disableSystemHighlight(this)
                setOnClickListener {
                    dialog.dismiss()
                    onSlotActivated(info, idx)
                }
            }

            // Marco de miniatura (88x54 dp)
            val thumbFrame = FrameLayout(activity).apply {
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#0B0E17"))
                    cornerRadius = dp(activity, 6).toFloat()
                    setStroke(
                        dp(activity, 1),
                        Color.parseColor(if (info.exists) TrinidadTheme.GOLD_MID else "#3A4256")
                    )
                }
                setPadding(dp(activity, 1), dp(activity, 1), dp(activity, 1), dp(activity, 1))
                clipToOutline = true
            }

            val bmp = if (info.exists) thumbnailLoader(info) else null
            if (bmp != null) {
                loadedBitmaps.add(bmp)
                val img = ImageView(activity).apply {
                    setImageBitmap(bmp)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                }
                thumbFrame.addView(
                    img,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                )
            } else {
                val emptyLbl = TextView(activity).apply {
                    text = if (info.exists) "OK" else "Vacía"
                    gravity = Gravity.CENTER
                    setTextColor(Color.parseColor("#64748B"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    setTypeface(typeface, Typeface.BOLD)
                }
                thumbFrame.addView(
                    emptyLbl,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                )
            }

            val textCol = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(activity, 10), 0, dp(activity, 6), 0)
            }
            val titleTxt = TextView(activity).apply {
                text = "Ranura ${info.slotIndex}"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTypeface(typeface, Typeface.BOLD)
            }
            val dateTxt = TextView(activity).apply {
                text = info.formattedDate()
                setTextColor(Color.parseColor("#B6BECE"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setPadding(0, dp(activity, 2), 0, 0)
            }
            textCol.addView(titleTxt)
            textCol.addView(dateTxt)

            val badgeTxt = TextView(activity).apply {
                text = when {
                    !info.exists -> "LIBRE"
                    info.cheatsTainted -> "⚠ TRUCOS"
                    else -> "GUARDADA"
                }
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
            }

            row.addView(thumbFrame, LinearLayout.LayoutParams(dp(activity, 80), dp(activity, 46)))
            row.addView(
                textCol,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
            row.addView(
                badgeTxt,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )

            rowViews.add(row)
            rowTitles.add(titleTxt)
            rowBadges.add(badgeTxt)
            listLayout.addView(
                row,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(activity, 5)
                }
            )
        }

        scroll.addView(listLayout)
        val screenH = activity.resources.displayMetrics.heightPixels
        val estimatedListH = slots.size * dp(activity, 62)
        val maxAvailableListH = (screenH - dp(activity, 165)).coerceAtLeast(dp(activity, 140))
        val useBoundedScroll = estimatedListH > maxAvailableListH
        card.addView(
            scroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                if (useBoundedScroll) maxAvailableListH else LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        card.addView(
            closeBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(activity, 36)).apply {
                topMargin = dp(activity, 6)
            }
        )

        refreshSelection()
        dialog.setContentView(wrapCard(activity, card))

        dialog.setOnDismissListener {
            loadedBitmaps.forEach { if (!it.isRecycled) it.recycle() }
            loadedBitmaps.clear()
        }

        var lastAxisDir = 0
        val totalNavCount = rowViews.size + 1
        dialog.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount != 0) {
                return@setOnKeyListener false
            }
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_W -> {
                    selectedIdx = (selectedIdx - 1 + totalNavCount) % totalNavCount
                    refreshSelection()
                    true
                }
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_S -> {
                    selectedIdx = (selectedIdx + 1) % totalNavCount
                    refreshSelection()
                    true
                }
                KeyEvent.KEYCODE_BUTTON_A,
                KeyEvent.KEYCODE_BUTTON_START,
                KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_DPAD_CENTER -> {
                    dialog.dismiss()
                    if (selectedIdx in slots.indices) {
                        onSlotActivated(slots[selectedIdx], selectedIdx)
                    }
                    true
                }
                KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> {
                    dialog.dismiss()
                    true
                }
                else -> false
            }
        }

        card.setOnGenericMotionListener { _, event ->
            if ((event.source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK &&
                event.action == MotionEvent.ACTION_MOVE
            ) {
                val y = event.getAxisValue(MotionEvent.AXIS_Y)
                val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
                val dir = when {
                    y < -0.5f || hatY < -0.5f -> -1
                    y > 0.5f || hatY > 0.5f -> 1
                    else -> 0
                }
                if (dir != 0 && dir != lastAxisDir) {
                    selectedIdx = (selectedIdx + dir + totalNavCount) % totalNavCount
                    refreshSelection()
                }
                lastAxisDir = dir
                true
            } else {
                false
            }
        }

        showImmersive(dialog)
        return dialog
    }

    private fun createBaseDialog(activity: Activity): Dialog {
        return Dialog(activity).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setCanceledOnTouchOutside(true)
        }
    }

    private fun buildCardContainer(activity: Activity): LinearLayout {
        return LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 16), dp(activity, 14), dp(activity, 16), dp(activity, 14))
            background = TrinidadTheme.grimoirePanelDrawable(activity, GameSlot.SOLEIL)
            disableSystemHighlight(this)
        }
    }

    private fun disableSystemHighlight(view: View) {
        view.isFocusable = false
        view.isFocusableInTouchMode = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            view.defaultFocusHighlightEnabled = false
        }
    }

    private fun wrapCard(activity: Activity, card: LinearLayout): LinearLayout {
        val widthPx = minOf(dp(activity, 430), (activity.resources.displayMetrics.widthPixels * 0.90f).toInt())
        return LinearLayout(activity).apply {
            gravity = Gravity.CENTER
            addView(card, LinearLayout.LayoutParams(widthPx, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
    }

    private fun addHeader(activity: Activity, card: LinearLayout, title: String, subtitle: String?) {
        val titleView = TextView(activity).apply {
            text = title
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor(TrinidadTheme.GOLD_BRIGHT))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            setShadowLayer(4f, 0f, 1.5f, Color.parseColor("#CC000000"))
        }
        card.addView(titleView)

        if (!subtitle.isNullOrBlank()) {
            val subView = TextView(activity).apply {
                text = subtitle
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor(TrinidadTheme.GOLD_MUTED))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setPadding(0, dp(activity, 2), 0, 0)
            }
            card.addView(subView)
        }

        val divider = View(activity).apply {
            background = TrinidadTheme.ornamentDivider(activity)
        }
        card.addView(
            divider,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(activity, 2)).apply {
                topMargin = dp(activity, 8)
                bottomMargin = dp(activity, 10)
            }
        )
    }

    @Suppress("DEPRECATION")
    private fun showImmersive(dialog: Dialog) {
        val w = dialog.window
        w?.setFlags(
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        )
        dialog.show()
        if (w != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                w.insetsController?.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                w.insetsController?.systemBarsBehavior =
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            } else {
                w.decorView.systemUiVisibility = (
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        or View.SYSTEM_UI_FLAG_FULLSCREEN
                        or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    )
            }
            w.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        }
    }

    private fun dp(activity: Activity, value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            activity.resources.displayMetrics
        ).toInt()
}
