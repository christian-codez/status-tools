package com.statustools.app

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** The app's colours: WhatsApp-style dark greens. */
object C {
    val BG = Color.parseColor("#0B141A")
    val CARD = Color.parseColor("#111B21")
    val SURFACE = Color.parseColor("#1F2C34")
    val LINE = Color.parseColor("#2A3942")
    val OUTLINE = Color.parseColor("#3B4A54")
    val TEXT = Color.parseColor("#E9EDEF")
    val MUTED = Color.parseColor("#8696A0")
    val ACCENT = Color.parseColor("#00A884")
    val ACCENT_DIM = Color.parseColor("#0F2E2A")
    val DANGER = Color.parseColor("#F15C6D")
}

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

/** A rounded rectangle background, optionally outlined. */
fun Context.box(
    color: Int,
    radius: Int,
    strokeColor: Int = Color.TRANSPARENT,
    strokeWidth: Int = 0,
    dashed: Boolean = false
): GradientDrawable {
    val d = GradientDrawable()
    d.setColor(color)
    d.cornerRadius = dp(radius).toFloat()
    if (strokeWidth > 0) {
        if (dashed) {
            d.setStroke(dp(strokeWidth), strokeColor, dp(6).toFloat(), dp(4).toFloat())
        } else {
            d.setStroke(dp(strokeWidth), strokeColor)
        }
    }
    return d
}

/** Wraps a background so it shows a touch ripple. */
fun pressable(background: Drawable): Drawable =
    RippleDrawable(ColorStateList.valueOf(Color.argb(60, 255, 255, 255)), background, null)

fun Context.label(text: CharSequence, size: Float, color: Int = C.TEXT, bold: Boolean = false): TextView {
    val t = TextView(this)
    t.text = text
    t.textSize = size
    t.setTextColor(color)
    t.typeface = if (bold) Typeface.create("sans-serif-medium", Typeface.NORMAL) else Typeface.DEFAULT
    return t
}

fun Context.button(text: CharSequence, filled: Boolean, onClick: () -> Unit): TextView {
    val t = label(text, 16f, if (filled) C.BG else C.TEXT, true)
    t.gravity = Gravity.CENTER
    t.background = pressable(
        if (filled) box(C.ACCENT, 12) else box(Color.TRANSPARENT, 12, C.OUTLINE, 1)
    )
    t.minHeight = dp(52)
    t.isClickable = true
    t.isFocusable = true
    t.setOnClickListener { onClick() }
    return t
}

fun Context.icon(resId: Int, color: Int): ImageView {
    val v = ImageView(this)
    v.setImageResource(resId)
    v.setColorFilter(color)
    return v
}

/** LinearLayout params with margins given in dp. */
fun Context.lin(
    width: Int,
    height: Int,
    weight: Float = 0f,
    top: Int = 0,
    left: Int = 0,
    right: Int = 0,
    bottom: Int = 0
): LinearLayout.LayoutParams {
    val p = LinearLayout.LayoutParams(width, height, weight)
    p.setMargins(dp(left), dp(top), dp(right), dp(bottom))
    return p
}

fun Context.column(left: Int, top: Int, right: Int, bottom: Int): LinearLayout {
    val l = LinearLayout(this)
    l.orientation = LinearLayout.VERTICAL
    l.setPadding(dp(left), dp(top), dp(right), dp(bottom))
    return l
}

/** 95 000 000 microseconds becomes "1:35". */
fun fmtClock(us: Long): String {
    val total = (us / 1_000_000L).toInt()
    val s = total % 60
    return "" + (total / 60) + ":" + (if (s < 10) "0" else "") + s
}

/** 154 000 000 microseconds becomes "2 min 34 s". */
fun fmtDuration(us: Long): String {
    val total = ((us + 500_000L) / 1_000_000L).toInt()
    val m = total / 60
    val s = total % 60
    return if (m == 0) "$s s" else "$m min $s s"
}
