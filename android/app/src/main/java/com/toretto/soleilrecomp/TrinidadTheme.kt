package com.toretto.soleilrecomp

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.util.TypedValue

/**
 * Paleta y utilidades visuales de la Edición Definitiva «La Trinidad Dorada».
 * Mantiene paneles oscuros semitransparentes, bordes dorados limpios (sin esquinas interiores)
 * y auras dinámicas del color de la gema de cada juego.
 */
object TrinidadTheme {

    const val BG_VOID = "#080B12"
    const val GOLD_BRIGHT = "#F5D06B"
    const val GOLD_MID = "#D4AF37"
    const val GOLD_MUTED = "#C8A96A"
    const val GOLD_BORDER_IDLE = "#66B8924A"
    const val TEXT_IVORY = "#FAF3E0"
    const val TEXT_MUTED = "#B8B0A0"
    const val STATUS_READY = "#4ADE80"

    fun medallionDrawableRes(slot: GameSlot): Int = when (slot) {
        GameSlot.SOLEIL -> R.drawable.medallion_soleil
        GameSlot.STORY_OF_THOR -> R.drawable.medallion_thor
        GameSlot.LIGHT_CRUSADER -> R.drawable.medallion_crusader
    }

    fun gemGlowColor(slot: GameSlot): Int = when (slot) {
        GameSlot.SOLEIL -> Color.parseColor("#88F59E0B")
        GameSlot.STORY_OF_THOR -> Color.parseColor("#88EF4444")
        GameSlot.LIGHT_CRUSADER -> Color.parseColor("#883B82F6")
    }

    fun gemButtonColors(slot: GameSlot): IntArray = when (slot) {
        GameSlot.SOLEIL -> intArrayOf(Color.parseColor("#F7C948"), Color.parseColor("#C68616"))
        GameSlot.STORY_OF_THOR -> intArrayOf(Color.parseColor("#E04F4F"), Color.parseColor("#991B1B"))
        GameSlot.LIGHT_CRUSADER -> intArrayOf(Color.parseColor("#4F8DF5"), Color.parseColor("#1D4ED8"))
    }

    fun gemButtonTextColor(slot: GameSlot): Int = when (slot) {
        GameSlot.SOLEIL -> Color.parseColor("#1A1205")
        GameSlot.STORY_OF_THOR -> Color.parseColor("#FFF5F5")
        GameSlot.LIGHT_CRUSADER -> Color.parseColor("#F0F7FF")
    }

    fun launcherScrimDrawable(): Drawable = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(
            Color.parseColor("#A8070A10"),
            Color.parseColor("#6E090D16"),
            Color.parseColor("#C8070A10")
        )
    )

    fun cardBackground(ctx: Context, slot: GameSlot, selected: Boolean): Drawable {
        val radius = dpF(ctx, 14f)
        val strokePx = dp(ctx, if (selected) 2 else 1)
        return GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            if (selected) {
                intArrayOf(Color.parseColor("#E0181F30"), Color.parseColor("#E60D121E"))
            } else {
                intArrayOf(Color.parseColor("#C4101624"), Color.parseColor("#CC0A0E18"))
            }
        ).apply {
            cornerRadius = radius
            setStroke(
                strokePx,
                if (selected) Color.parseColor(slot.accentHex) else Color.parseColor(GOLD_BORDER_IDLE)
            )
        }
    }

    fun medallionAura(ctx: Context, slot: GameSlot, selected: Boolean, radiusDp: Float = 54f): Drawable {
        val centerColor = if (selected) gemGlowColor(slot) else (gemGlowColor(slot) and 0x00FFFFFF) or 0x33000000
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            gradientType = GradientDrawable.RADIAL_GRADIENT
            colors = intArrayOf(centerColor, Color.TRANSPARENT)
            setGradientCenter(0.5f, 0.5f)
            gradientRadius = dpF(ctx, radiusDp)
        }
    }

    fun playButtonDrawable(ctx: Context, slot: GameSlot, romReady: Boolean): Drawable {
        val radius = dpF(ctx, 10f)
        return if (romReady) {
            GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, gemButtonColors(slot)).apply {
                cornerRadius = radius
                setStroke(dp(ctx, 1), Color.parseColor("#88FFF3C4"))
            }
        } else {
            GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#252D40"), Color.parseColor("#161C2A"))
            ).apply {
                cornerRadius = radius
                setStroke(dp(ctx, 1), Color.parseColor(GOLD_BORDER_IDLE))
            }
        }
    }

    fun stoneButtonDrawable(
        ctx: Context,
        topHex: String = "#222A3C",
        bottomHex: String = "#141A27",
        borderHex: String = GOLD_BORDER_IDLE,
        radiusDp: Float = 9f
    ): Drawable = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(Color.parseColor(topHex), Color.parseColor(bottomHex))
    ).apply {
        cornerRadius = dpF(ctx, radiusDp)
        setStroke(dp(ctx, 1), Color.parseColor(borderHex))
    }

    fun goldSelectedButtonDrawable(ctx: Context, radiusDp: Float = 9f): Drawable = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(Color.parseColor("#F5D06B"), Color.parseColor("#C48A1E"))
    ).apply {
        cornerRadius = dpF(ctx, radiusDp)
        setStroke(dp(ctx, 1), Color.parseColor("#FFF4CC"))
    }

    fun grimoireBarBackground(ctx: Context, borderOnBottom: Boolean): Drawable {
        val bg = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.parseColor("#EA121724"), Color.parseColor("#E60A0E17"))
        )
        val border = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(
                Color.parseColor("#33D4AF37"),
                Color.parseColor("#FFD4AF37"),
                Color.parseColor("#33D4AF37")
            )
        )
        val layer = LayerDrawable(arrayOf(bg, border))
        val lineH = dp(ctx, 2)
        if (borderOnBottom) {
            layer.setLayerInset(1, 0, 0, 0, 0)
            layer.setLayerGravity(1, android.view.Gravity.BOTTOM)
            layer.setLayerHeight(1, lineH)
        } else {
            layer.setLayerInset(1, 0, 0, 0, 0)
            layer.setLayerGravity(1, android.view.Gravity.TOP)
            layer.setLayerHeight(1, lineH)
        }
        return layer
    }

    fun ornamentDivider(ctx: Context): Drawable = GradientDrawable(
        GradientDrawable.Orientation.LEFT_RIGHT,
        intArrayOf(
            Color.TRANSPARENT,
            Color.parseColor("#B8D4AF37"),
            Color.parseColor("#FFF5D06B"),
            Color.parseColor("#B8D4AF37"),
            Color.TRANSPARENT
        )
    )

    fun grimoirePanelDrawable(ctx: Context, slot: GameSlot): Drawable = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(
            Color.parseColor("#F4131928"),
            Color.parseColor("#F70B0F1A")
        )
    ).apply {
        cornerRadius = dpF(ctx, 18f)
        setStroke(dp(ctx, 2), Color.parseColor(GOLD_MID))
    }

    fun grimoireActionRowDrawable(ctx: Context, selected: Boolean = false, accentHex: String = GOLD_MID): Drawable =
        GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            if (selected) {
                intArrayOf(Color.parseColor("#2A334B"), Color.parseColor("#1A2236"))
            } else {
                intArrayOf(Color.parseColor("#1D2436"), Color.parseColor("#131826"))
            }
        ).apply {
            cornerRadius = dpF(ctx, 11f)
            setStroke(
                dp(ctx, if (selected) 2 else 1),
                Color.parseColor(if (selected) accentHex else GOLD_BORDER_IDLE)
            )
        }

    private fun dp(ctx: Context, value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            ctx.resources.displayMetrics
        ).toInt().coerceAtLeast(1)

    private fun dpF(ctx: Context, value: Float): Float =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value,
            ctx.resources.displayMetrics
        )
}
