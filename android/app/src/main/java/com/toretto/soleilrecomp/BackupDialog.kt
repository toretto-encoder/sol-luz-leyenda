package com.toretto.soleilrecomp

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Fase 9P — Modales de Exportar / Importar progreso (.sllbackup) entre consolas.
 * Estética «La Trinidad Dorada», 100 % navegables con mando físico (cruceta, stick, A, B) y táctil.
 */
object BackupDialog {

    fun showBackupHub(
        activity: Activity,
        localSummary: BackupSummary,
        onShareBackup: () -> Unit,
        onSaveBackupToStorage: () -> Unit,
        onImportBackup: () -> Unit
    ): Dialog {
        val dialog = createBaseDialog(activity)
        val card = buildCardContainer(activity, maxWidthDp = 460)

        val titleTv = TextView(activity).apply {
            text = "💾 PROGRESO ENTRE CONSOLAS"
            setTextColor(Color.parseColor(TrinidadTheme.GOLD_BRIGHT))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        card.addView(titleTv, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        card.addView(View(activity).apply {
            background = TrinidadTheme.ornamentDivider(activity)
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(activity, 2)
        ).apply { topMargin = dp(activity, 8); bottomMargin = dp(activity, 10) })

        val infoBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12), dp(activity, 10))
            background = TrinidadTheme.stoneButtonDrawable(
                activity,
                topHex = "#141C2E",
                bottomHex = "#0E1422",
                borderHex = "#44D4AF37",
                radiusDp = 10f
            )
        }
        infoBox.addView(TextView(activity).apply {
            text = "En esta consola (${localSummary.handle}):"
            setTextColor(Color.parseColor(TrinidadTheme.GOLD_BRIGHT))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(typeface, Typeface.BOLD)
        })
        infoBox.addView(TextView(activity).apply {
            text = "• Partidas SRAM: ${localSummary.sramCount}/3 juegos\n" +
                "• Save States: ${localSummary.saveStateCount} ranuras guardadas\n" +
                "• Logros: ${localSummary.achievementCount}/156 (${localSummary.shotCount} capturas)"
            setTextColor(Color.parseColor(TrinidadTheme.TEXT_IVORY))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(0, dp(activity, 4), 0, 0)
        })
        infoBox.addView(TextView(activity).apply {
            text = "El archivo .sllbackup incluye tus partidas, Save States, perfil y logros (nunca ROMs ni BSO)."
            setTextColor(Color.parseColor(TrinidadTheme.TEXT_MUTED))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setPadding(0, dp(activity, 6), 0, 0)
        })
        card.addView(infoBox, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(activity, 12) })

        val shareBtn = makeActionButton(activity, "📤 Compartir .sllbackup (Telegram / Quick Share)")
        val saveBtn = makeActionButton(activity, "💾 Guardar .sllbackup en almacenamiento")
        val importBtn = makeActionButton(activity, "📥 Importar .sllbackup desde archivo")
        val closeBtn = makeActionButton(activity, "Cerrar")
        val buttons = listOf(shareBtn, saveBtn, importBtn, closeBtn)

        buttons.forEachIndexed { idx, btn ->
            card.addView(btn, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(activity, 40)
            ).apply {
                if (idx > 0) topMargin = dp(activity, 8)
            })
        }

        var selectedIdx = 0

        fun refreshFocus() {
            buttons.forEachIndexed { idx, btn ->
                val sel = (idx == selectedIdx)
                val isClose = (idx == buttons.lastIndex)
                btn.background = when {
                    sel && isClose -> TrinidadTheme.stoneButtonDrawable(
                        activity, topHex = "#B91C1C", bottomHex = "#7F1D1D",
                        borderHex = TrinidadTheme.GOLD_BRIGHT, radiusDp = 10f
                    )
                    sel -> TrinidadTheme.goldSelectedButtonDrawable(activity, radiusDp = 10f)
                    isClose -> TrinidadTheme.stoneButtonDrawable(
                        activity, topHex = "#6B1D22", bottomHex = "#421014",
                        borderHex = "#B85A5A", radiusDp = 10f
                    )
                    else -> TrinidadTheme.stoneButtonDrawable(
                        activity, topHex = "#1E263B", bottomHex = "#131929",
                        borderHex = "#5A4B2B", radiusDp = 10f
                    )
                }
                btn.setTextColor(
                    Color.parseColor(
                        when {
                            sel && !isClose -> "#1A1205"
                            isClose -> "#FDE2E2"
                            else -> TrinidadTheme.TEXT_IVORY
                        }
                    )
                )
            }
        }

        fun triggerSelected() {
            when (selectedIdx) {
                0 -> {
                    dialog.dismiss()
                    onShareBackup()
                }
                1 -> {
                    dialog.dismiss()
                    onSaveBackupToStorage()
                }
                2 -> {
                    dialog.dismiss()
                    onImportBackup()
                }
                3 -> dialog.dismiss()
            }
        }

        buttons.forEachIndexed { idx, btn ->
            btn.setOnClickListener {
                selectedIdx = idx
                refreshFocus()
                triggerSelected()
            }
        }

        attachVerticalGamepadNav(
            dialog = dialog,
            itemCount = buttons.size,
            getIndex = { selectedIdx },
            setIndex = {
                selectedIdx = it
                refreshFocus()
            },
            onConfirm = { triggerSelected() }
        )

        refreshFocus()
        dialog.setContentView(card)
        dialog.show()
        applyImmersive(dialog)
        return dialog
    }

    fun showImportConfirm(
        activity: Activity,
        backupSummary: BackupSummary,
        onMerge: () -> Unit,
        onOverwrite: () -> Unit
    ): Dialog {
        val dialog = createBaseDialog(activity)
        val card = buildCardContainer(activity, maxWidthDp = 460)

        val titleTv = TextView(activity).apply {
            text = "📥 IMPORTAR PROGRESO (.sllbackup)"
            setTextColor(Color.parseColor(TrinidadTheme.GOLD_BRIGHT))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        card.addView(titleTv, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        card.addView(View(activity).apply {
            background = TrinidadTheme.ornamentDivider(activity)
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(activity, 2)
        ).apply { topMargin = dp(activity, 8); bottomMargin = dp(activity, 10) })

        val previewBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12), dp(activity, 10))
            background = TrinidadTheme.stoneButtonDrawable(
                activity,
                topHex = "#141C2E",
                bottomHex = "#0E1422",
                borderHex = "#44D4AF37",
                radiusDp = 10f
            )
        }
        previewBox.addView(TextView(activity).apply {
            text = "Contenido del archivo (${backupSummary.handle}):"
            setTextColor(Color.parseColor(TrinidadTheme.GOLD_BRIGHT))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(typeface, Typeface.BOLD)
        })
        previewBox.addView(TextView(activity).apply {
            text = "• Fecha: ${backupSummary.formattedDate()}\n" +
                "• Partidas SRAM: ${backupSummary.sramCount}/3 juegos\n" +
                "• Save States: ${backupSummary.saveStateCount} ranuras\n" +
                "• Logros: ${backupSummary.achievementCount}/156 (${backupSummary.shotCount} capturas)"
            setTextColor(Color.parseColor(TrinidadTheme.TEXT_IVORY))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(0, dp(activity, 4), 0, 0)
        })
        previewBox.addView(TextView(activity).apply {
            text = "«Fusionar» suma tus logros sin borrar los que ya tengas aquí y conserva ranuras locales libres."
            setTextColor(Color.parseColor(TrinidadTheme.TEXT_MUTED))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setPadding(0, dp(activity, 6), 0, 0)
        })
        card.addView(previewBox, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(activity, 12) })

        val mergeBtn = makeActionButton(activity, "✨ Fusionar progreso (Recomendado)")
        val overwriteBtn = makeActionButton(activity, "♻️ Restaurar todo (Sobrescribir)")
        val cancelBtn = makeActionButton(activity, "Cancelar")
        val buttons = listOf(mergeBtn, overwriteBtn, cancelBtn)

        buttons.forEachIndexed { idx, btn ->
            card.addView(btn, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(activity, 40)
            ).apply {
                if (idx > 0) topMargin = dp(activity, 8)
            })
        }

        var selectedIdx = 0

        fun refreshFocus() {
            buttons.forEachIndexed { idx, btn ->
                val sel = (idx == selectedIdx)
                val isCancel = (idx == 2)
                btn.background = when {
                    sel && isCancel -> TrinidadTheme.stoneButtonDrawable(
                        activity, topHex = "#B91C1C", bottomHex = "#7F1D1D",
                        borderHex = TrinidadTheme.GOLD_BRIGHT, radiusDp = 10f
                    )
                    sel -> TrinidadTheme.goldSelectedButtonDrawable(activity, radiusDp = 10f)
                    isCancel -> TrinidadTheme.stoneButtonDrawable(
                        activity, topHex = "#6B1D22", bottomHex = "#421014",
                        borderHex = "#B85A5A", radiusDp = 10f
                    )
                    else -> TrinidadTheme.stoneButtonDrawable(
                        activity, topHex = "#1E263B", bottomHex = "#131929",
                        borderHex = "#5A4B2B", radiusDp = 10f
                    )
                }
                btn.setTextColor(
                    Color.parseColor(
                        when {
                            sel && !isCancel -> "#1A1205"
                            isCancel -> "#FDE2E2"
                            else -> TrinidadTheme.TEXT_IVORY
                        }
                    )
                )
            }
        }

        fun triggerSelected() {
            when (selectedIdx) {
                0 -> {
                    dialog.dismiss()
                    onMerge()
                }
                1 -> {
                    dialog.dismiss()
                    onOverwrite()
                }
                2 -> dialog.dismiss()
            }
        }

        buttons.forEachIndexed { idx, btn ->
            btn.setOnClickListener {
                selectedIdx = idx
                refreshFocus()
                triggerSelected()
            }
        }

        attachVerticalGamepadNav(
            dialog = dialog,
            itemCount = buttons.size,
            getIndex = { selectedIdx },
            setIndex = {
                selectedIdx = it
                refreshFocus()
            },
            onConfirm = { triggerSelected() }
        )

        refreshFocus()
        dialog.setContentView(card)
        dialog.show()
        applyImmersive(dialog)
        return dialog
    }

    private fun attachVerticalGamepadNav(
        dialog: Dialog,
        itemCount: Int,
        getIndex: () -> Int,
        setIndex: (Int) -> Unit,
        onConfirm: () -> Unit
    ) {
        var lastStickDir = 0
        dialog.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> {
                    setIndex((getIndex() - 1 + itemCount) % itemCount)
                    true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    setIndex((getIndex() + 1) % itemCount)
                    true
                }
                KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_CENTER -> {
                    onConfirm()
                    true
                }
                KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> {
                    dialog.dismiss()
                    true
                }
                else -> false
            }
        }
        dialog.window?.decorView?.setOnGenericMotionListener { _, ev ->
            if (ev.action != MotionEvent.ACTION_MOVE) return@setOnGenericMotionListener false
            val ay = ev.getAxisValue(MotionEvent.AXIS_Y)
            val hy = ev.getAxisValue(MotionEvent.AXIS_HAT_Y)
            val y = if (kotlin.math.abs(hy) > 0.5f) hy else ay
            val dir = when {
                y < -0.55f -> -1
                y > 0.55f -> 1
                else -> 0
            }
            if (dir != 0 && dir != lastStickDir) {
                lastStickDir = dir
                setIndex((getIndex() + dir + itemCount) % itemCount)
                return@setOnGenericMotionListener true
            }
            if (dir == 0) lastStickDir = 0
            false
        }
    }

    private fun createBaseDialog(activity: Activity): Dialog {
        return Dialog(activity).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            window?.setFlags(
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            )
            setCanceledOnTouchOutside(true)
        }
    }

    private fun applyImmersive(dialog: Dialog) {
        val win = dialog.window ?: return
        win.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            )
        win.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
    }

    private fun buildCardContainer(activity: Activity, maxWidthDp: Int): LinearLayout {
        val dm = activity.resources.displayMetrics
        val targetW = ((dm.widthPixels * 0.90f).toInt()).coerceAtMost(dp(activity, maxWidthDp))
        return LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = TrinidadTheme.grimoireModalBackground(activity, radiusDp = 16f)
            setPadding(dp(activity, 16), dp(activity, 14), dp(activity, 16), dp(activity, 14))
            minimumWidth = targetW
        }
    }

    private fun makeActionButton(activity: Activity, label: String): Button {
        return Button(activity).apply {
            text = label
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(activity, 12), 0, dp(activity, 12), 0)
            minHeight = 0
            minimumHeight = 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                defaultFocusHighlightEnabled = false
            }
        }
    }

    private fun dp(activity: Activity, v: Int): Int =
        (v * activity.resources.displayMetrics.density + 0.5f).toInt()
}
