package com.jihoon.safememo

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.View
import android.widget.TextView

/** 다크/라이트 고대비 색상 팔레트 */
data class Palette(
    val dark: Boolean,
    val bg: Int, val surface: Int, val surface2: Int,
    val text: Int, val textSecondary: Int, val textTertiary: Int,
    val accent: Int, val onAccent: Int, val danger: Int,
    val chip: Int, val border: Int, val ripple: Int
)

fun paletteFor(dark: Boolean): Palette =
    if (dark) Palette(
        dark = true,
        bg = 0xFF0E1116.toInt(), surface = 0xFF171C24.toInt(), surface2 = 0xFF222A36.toInt(),
        text = 0xFFF2F5F9.toInt(), textSecondary = 0xFFA7B0BE.toInt(), textTertiary = 0xFF7C8797.toInt(),
        accent = 0xFF4C8DFF.toInt(), onAccent = 0xFFFFFFFF.toInt(), danger = 0xFFFF6B6B.toInt(),
        chip = 0xFF263042.toInt(), border = 0xFF2C3644.toInt(), ripple = 0x33FFFFFF
    ) else Palette(
        dark = false,
        bg = 0xFFF5F7FA.toInt(), surface = 0xFFFFFFFF.toInt(), surface2 = 0xFFE9EEF5.toInt(),
        text = 0xFF14181F.toInt(), textSecondary = 0xFF4C5868.toInt(), textTertiary = 0xFF7C8797.toInt(),
        accent = 0xFF1F6FEB.toInt(), onAccent = 0xFFFFFFFF.toInt(), danger = 0xFFD93025.toInt(),
        chip = 0xFFE3E9F2.toInt(), border = 0xFFD5DCE6.toInt(), ripple = 0x22000000
    )

object Ui {
    fun dp(context: Context, v: Int): Int = (v * context.resources.displayMetrics.density + 0.5f).toInt()
}

fun Context.dp(v: Int): Int = Ui.dp(this, v)

fun Context.tv(text: CharSequence, sizeSp: Float, color: Int, bold: Boolean = false, gravity: Int = Gravity.START): TextView =
    TextView(this).apply {
        this.text = text
        textSize = sizeSp
        setTextColor(color)
        if (bold) setTypeface(null, Typeface.BOLD)
        this.gravity = gravity
        includeFontPadding = true
    }

fun Context.btn(
    text: CharSequence,
    background: Drawable,
    textColor: Int,
    sizeSp: Float = 18f,
    heightDp: Int = 56,
    bold: Boolean = true
): TextView = TextView(this).apply {
    this.text = text
    textSize = sizeSp
    setTextColor(textColor)
    if (bold) setTypeface(null, Typeface.BOLD)
    gravity = Gravity.CENTER
    this.background = background
    isClickable = true
    isFocusable = true
    minHeight = dp(heightDp)
}

fun Context.rounded(color: Int, radiusDp: Float, strokeColor: Int? = null, strokeDp: Float = 1f): GradientDrawable {
    val d = GradientDrawable()
    d.shape = GradientDrawable.RECTANGLE
    d.cornerRadius = dp(0) + radiusDp * resources.displayMetrics.density
    d.setColor(color)
    if (strokeColor != null) d.setStroke(Ui.dp(this, strokeDp.toInt().coerceAtLeast(1)), strokeColor)
    return d
}

fun Context.rippleBg(background: Drawable, ripple: Int): Drawable =
    RippleDrawable(ColorStateList.valueOf(ripple), background, null)
