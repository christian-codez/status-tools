package com.statustools.app

import android.content.Context
import android.content.res.AssetManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.PathParser

/** The app's colours: WhatsApp-style dark greens. */
object C {
    val BG = Color.parseColor("#0B141A")
    val CARD = Color.parseColor("#111B21")
    val SURFACE = Color.parseColor("#1F2C34")
    val LINE = Color.parseColor("#1C272E")
    val TEXT = Color.parseColor("#E9EDEF")
    val MUTED = Color.parseColor("#8696A0")
    val ACCENT = Color.parseColor("#00A884")
    val MINT = Color.parseColor("#2FD3A6")
    val PALE = Color.parseColor("#D9FDD3")
    val ACCENT_DIM = Color.parseColor("#0F2E2A")
    val NAV = Color.parseColor("#0F181E")
    val NAV_ON = Color.parseColor("#12362F")
    val POSTER = Color.parseColor("#15252E")
    val DANGER = Color.parseColor("#FF8A98")
    val DANGER_BG = Color.parseColor("#33191E")
    val SCRIM = Color.argb(199, 11, 20, 26)

    /** Greens for the sliced strip, darkest first. */
    val RAMP = intArrayOf(
        Color.parseColor("#0F3A33"), Color.parseColor("#11463C"), Color.parseColor("#135246"),
        Color.parseColor("#155E50"), Color.parseColor("#176A5A"), Color.parseColor("#197664")
    )
}

/**
 * The two typefaces: Bricolage Grotesque for headlines, Onest for everything
 * else. Both are variable fonts kept in assets/fonts. If a file is missing the
 * app falls back to the phone's own font.
 */
object Fonts {
    private var assets: AssetManager? = null
    private val cache = HashMap<String, Typeface>()

    fun load(a: AssetManager) {
        assets = a
    }

    private fun get(file: String, settings: String, fallback: Typeface): Typeface {
        val key = file + settings
        cache[key]?.let { return it }
        val made = try {
            val a = assets
            if (a == null) fallback
            else Typeface.Builder(a, "fonts/$file").setFontVariationSettings(settings).build() ?: fallback
        } catch (e: Exception) {
            fallback
        }
        cache[key] = made
        return made
    }

    val display: Typeface
        get() = get("bricolage.ttf", "'wght' 600, 'wdth' 100, 'opsz' 32", Typeface.create("sans-serif-medium", Typeface.NORMAL))

    fun text(weight: Int): Typeface =
        get(
            "onest.ttf", "'wght' $weight",
            if (weight >= 500) Typeface.create("sans-serif-medium", Typeface.NORMAL) else Typeface.DEFAULT
        )
}

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

/** A rounded rectangle background, optionally outlined. */
fun Context.box(color: Int, radius: Int, strokeColor: Int = Color.TRANSPARENT, strokeWidth: Int = 0): GradientDrawable {
    val d = GradientDrawable()
    d.setColor(color)
    d.cornerRadius = dp(radius).toFloat()
    if (strokeWidth > 0) d.setStroke(dp(strokeWidth), strokeColor)
    return d
}

fun oval(color: Int, strokeColor: Int = Color.TRANSPARENT, strokeWidthPx: Int = 0): GradientDrawable {
    val d = GradientDrawable()
    d.shape = GradientDrawable.OVAL
    d.setColor(color)
    if (strokeWidthPx > 0) d.setStroke(strokeWidthPx, strokeColor)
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
    t.typeface = Fonts.text(if (bold) 600 else 400)
    return t
}

/** A headline in the display typeface. */
fun Context.headline(text: CharSequence, size: Float): TextView {
    val t = TextView(this)
    t.text = text
    t.textSize = size
    t.setTextColor(C.TEXT)
    t.typeface = Fonts.display
    t.letterSpacing = -0.01f
    t.setLineSpacing(0f, 0.95f)
    return t
}

class Pill(val view: LinearLayout, val text: TextView)

/** The one big green action on a screen. */
fun Context.pill(text: CharSequence, iconRes: Int, onClick: () -> Unit): Pill {
    val row = LinearLayout(this)
    row.orientation = LinearLayout.HORIZONTAL
    row.gravity = Gravity.CENTER
    row.background = pressable(box(C.ACCENT, 28))
    row.minimumHeight = dp(56)
    row.setPadding(dp(26), 0, dp(26), 0)
    row.isClickable = true
    row.isFocusable = true
    row.setOnClickListener { onClick() }
    if (iconRes != 0) {
        val p = LinearLayout.LayoutParams(dp(20), dp(20))
        p.rightMargin = dp(10)
        row.addView(icon(iconRes, C.BG), p)
    }
    val t = label(text, 16f, C.BG, true)
    row.addView(t)
    return Pill(row, t)
}

/** A plain text action. */
fun Context.textButton(text: CharSequence, color: Int, onClick: () -> Unit): TextView {
    val t = label(text, 15f, color, true)
    t.gravity = Gravity.CENTER
    t.minHeight = dp(44)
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

/** A video drawn as a strip sliced into clips, each as wide as it is long. */
class StripView(ctx: Context, private val numbered: Boolean) : View(ctx) {
    private var parts: List<Float> = listOf(1f)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val number = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    init {
        number.color = C.PALE
        number.textSize = 13f * resources.displayMetrics.scaledDensity
        number.typeface = Fonts.text(600)
    }

    fun setParts(p: List<Float>) {
        parts = if (p.isEmpty()) listOf(1f) else p
        contentDescription = "" + parts.size + (if (parts.size == 1) " clip" else " clips")
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val n = parts.size
        val total = parts.sum()
        if (n == 0 || total <= 0f || width == 0) return
        val gap = minOf(context.dp(4).toFloat(), width / (n * 3f))
        val usable = width - gap * (n - 1)
        val radius = context.dp(8).toFloat()
        val pad = context.dp(8).toFloat()
        var x = 0f
        for (i in 0 until n) {
            val w = usable * parts[i] / total
            fill.color = C.RAMP[i % C.RAMP.size]
            rect.set(x, 0f, x + w, height.toFloat())
            val r = minOf(radius, w / 2f)
            canvas.drawRoundRect(rect, r, r, fill)
            if (numbered) {
                val s = (i + 1).toString()
                if (w > number.measureText(s) + pad * 2) canvas.drawText(s, x + pad, height - pad - number.descent(), number)
            }
            x += w + gap
        }
    }
}

/** The app background: small chat-themed doodles, tiled and very faint. */
class DoodleDrawable(ctx: Context) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        val d = ctx.resources.displayMetrics.density
        val size = (132 * d).toInt()
        val tile = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(tile)
        c.scale(d, d)
        val pen = Paint(Paint.ANTI_ALIAS_FLAG)
        pen.style = Paint.Style.STROKE
        pen.strokeWidth = 1.4f
        pen.strokeCap = Paint.Cap.ROUND
        pen.strokeJoin = Paint.Join.ROUND
        pen.color = C.TEXT
        val shapes = arrayOf(
            "M10 10h14a3 3 0 0 1 3 3v7a3 3 0 0 1-3 3h-8l-5 4v-4h-1a3 3 0 0 1-3-3v-7a3 3 0 0 1 3-3z", // speech bubble
            "M66 20l4 4 8-9M74 23l1 1 8-9", // double tick
            "M107 41.5v9l7.5-4.5z", // play
            "M22.5 68l14 11M22.5 78l14-11", // scissors
            "M58 66l22-8-8 22-4-10z", // paper plane
            "M100 104c-6-5-10-8-10-12a5 5 0 0 1 10-2 5 5 0 0 1 10 2c0 4-4 7-10 12z", // heart
            "M52 102h12a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2h-12a2 2 0 0 1-2-2v-8a2 2 0 0 1 2-2zM66 106l6-3v10l-6-3", // camera
            "M20 109v5l3 2" // clock hands
        )
        for (s in shapes) {
            try {
                c.drawPath(PathParser.createPathFromPathData(s), pen)
            } catch (e: Exception) {
                // Skip a shape that can't be drawn rather than lose the whole background.
            }
        }
        c.drawCircle(110f, 46f, 9f, pen)
        c.drawCircle(20f, 66f, 3f, pen)
        c.drawCircle(20f, 80f, 3f, pen)
        c.drawCircle(20f, 114f, 8f, pen)
        val shader = BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        val m = Matrix()
        m.setRotate(-10f)
        shader.setLocalMatrix(m)
        paint.shader = shader
        paint.alpha = 15
    }

    override fun draw(canvas: Canvas) {
        canvas.drawColor(C.BG)
        canvas.drawRect(bounds, paint)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
}
