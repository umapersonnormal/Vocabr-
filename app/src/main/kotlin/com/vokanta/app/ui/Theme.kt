package com.vokanta.app.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable

/** Visual identity: graphite dark theme, soft panels, coral accent. */
object Theme {
    val bg = Color.parseColor("#17181C")
    val panel = Color.parseColor("#202228")
    val panel2 = Color.parseColor("#2A2D35")
    val panel3 = Color.parseColor("#343843")
    val stroke = Color.parseColor("#3A3E4A")
    val text = Color.parseColor("#ECEDF1")
    val text2 = Color.parseColor("#A4A8B5")
    val text3 = Color.parseColor("#6E7381")
    val accent = Color.parseColor("#FF7A66")
    val accentDark = Color.parseColor("#C9574A")
    val accent2 = Color.parseColor("#7AA7FF")
    val ok = Color.parseColor("#6BD39B")
    val warn = Color.parseColor("#FFC062")
    val error = Color.parseColor("#FF5A6A")
    val keyWhite = Color.parseColor("#C9CBD3")
    val keyBlack = Color.parseColor("#2B2E36")
    val rowWhite = Color.parseColor("#1F2127")
    val rowBlack = Color.parseColor("#1A1B20")
    val grid = Color.parseColor("#2C2F38")
    val gridBar = Color.parseColor("#454A57")

    fun dp(c: Context, v: Float): Float = v * c.resources.displayMetrics.density
    fun dpi(c: Context, v: Float): Int = Math.round(dp(c, v))

    fun rounded(color: Int, radius: Float, strokeColor: Int = 0, strokeW: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            setColor(color); cornerRadius = radius
            if (strokeW > 0) setStroke(strokeW, strokeColor)
        }

    fun button(c: Context, color: Int = panel2, radius: Float = dp(c, 12f), pressed: Int = panel3): RippleDrawable {
        val content = rounded(color, radius)
        val mask = rounded(Color.WHITE, radius)
        return RippleDrawable(ColorStateList.valueOf(Color.argb(60, 255, 255, 255)), content, mask)
    }

    fun selectable(c: Context, normal: Int, selected: Int, radius: Float): StateListDrawable = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_selected), rounded(selected, radius))
        addState(intArrayOf(), rounded(normal, radius))
    }

    fun withAlpha(color: Int, a: Int) = Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
}
