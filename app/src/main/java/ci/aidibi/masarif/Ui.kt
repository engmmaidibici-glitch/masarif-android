package ci.aidibi.masarif

import android.app.Activity
import android.content.Context
import android.graphics.drawable.InsetDrawable
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** The colours the person can choose in Settings: accent day/night, soft day/night, hero day/night. */
object Themes {
    val all: List<LongArray> = listOf(
        longArrayOf(0xFF0B7A4B, 0xFF52CE8B, 0xFFDDF1E6, 0xFF173426, 0xFF0B5F3C, 0xFF123A29),   // green
        longArrayOf(0xFF1F5FA8, 0xFF7FB3F5, 0xFFE0ECFA, 0xFF18293D, 0xFF174A85, 0xFF14304F),   // blue
        longArrayOf(0xFF6B3FB8, 0xFFB79CF2, 0xFFECE4FA, 0xFF2A2140, 0xFF53308F, 0xFF2C2147),   // purple
        longArrayOf(0xFF0B7C86, 0xFF5CCFD9, 0xFFDAF1F3, 0xFF15343A, 0xFF095F67, 0xFF123A40),   // teal
        longArrayOf(0xFFB8560A, 0xFFF2A65A, 0xFFFBE9D7, 0xFF3A2816, 0xFF94450A, 0xFF45301A),   // orange
        longArrayOf(0xFFB5356B, 0xFFF28DB6, 0xFFFAE1EC, 0xFF3D1D2B, 0xFF8F2A55, 0xFF47202F),   // rose
    )
    fun name(i: Int): String = listOf(L("Green", "أخضر"), L("Blue", "أزرق"), L("Purple", "بنفسجي"), L("Teal", "فيروزي"), L("Orange", "برتقالي"), L("Rose", "وردي"))[i]
}

/** The colours of the app, for day and night. Green = personal spending, blue = company money. */
class Pal(ctx: Context) {
    /** Dark follows the phone unless the person chose light or dark in Settings. */
    val night: Boolean = when (Prefs.dark(ctx)) { 1 -> false; 2 -> true; else -> (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES }
    private fun c(day: Long, dark: Long): Int = (if (night) dark else day).toInt()
    val bg = c(0xFFF2F6F3, 0xFF0D1411)
    val card = c(0xFFFFFFFF, 0xFF17211C)
    val ink = c(0xFF10231B, 0xFFE8F2EC)
    val soft = c(0xFF5B6F66, 0xFF9DB0A6)
    val track = c(0xFFE1E9E4, 0xFF27352E)
    private val th = Themes.all[Prefs.theme(ctx)]
    val accent = c(th[0], th[1])
    val onAccent = c(0xFFFFFFFF, 0xFF0B1512)
    val accentSoft = c(th[2], th[3])
    val company = c(0xFF1F5FA8, 0xFF7FB3F5)
    val companySoft = c(0xFFE0ECFA, 0xFF18293D)
    val warn = c(0xFFC2570C, 0xFFF2A65A)
    val danger = c(0xFFC93636, 0xFFF07F7F)
    val hero = c(th[4], th[5])
    val plus = c(0xFF0B7A4B, 0xFF52CE8B)
    val onHero = c(0xFFFFFFFF, 0xFFE8F2EC)
    val onHeroSoft = c(0xFFBFE3D0, 0xFF9DC7B0)
}

fun Context.dp(v: Float): Int = (v * resources.displayMetrics.density + 0.5f).toInt()
fun Context.dp(v: Int): Int = dp(v.toFloat())

fun shape(color: Int, radius: Float, strokeColor: Int = 0, strokeW: Int = 0): GradientDrawable = GradientDrawable().apply {
    setColor(color); cornerRadius = radius
    if (strokeW > 0) setStroke(strokeW, strokeColor)
}

fun alpha(color: Int, a: Int): Int = (color and 0x00FFFFFF) or (a shl 24)

/** A colour between two: t = 0 gives a, t = 1 gives b. */
fun mix(a: Int, b: Int, t: Float): Int {
    fun ch(shift: Int): Int = (((a shr shift) and 0xFF) * (1 - t) + ((b shr shift) and 0xFF) * t).toInt().coerceIn(0, 255)
    return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
}

/** Call before super.onCreate: when the person chose light or dark in Settings, dialogs and pickers follow it too, not the phone. */
fun Activity.applyLook(sheet: Boolean) {
    when (Prefs.dark(this)) {
        1 -> setTheme(if (sheet) R.style.AddLight else R.style.AppLight)
        2 -> setTheme(if (sheet) R.style.AddDark else R.style.AppDark)
    }
}

/** The rounded card behind a sheet (the add screen, the share screen), in the app's own light or dark. */
fun Activity.sheetBackground(pal: Pal) { window.setBackgroundDrawable(InsetDrawable(shape(pal.card, dp(28).toFloat()), dp(12), 0, dp(12), 0)) }

/** A line icon from res/drawable, in one colour. */
fun Context.icon(res: Int, color: Int, size: Int = 20): ImageView = ImageView(this).apply {
    setImageResource(res); setColorFilter(color, PorterDuff.Mode.SRC_IN)
    layoutParams = ViewGroup.LayoutParams(dp(size), dp(size))
}

/** An icon on a soft rounded square of its own colour: what stands for an account, a party or an action. */
fun Context.iconChip(pal: Pal, res: Int, color: Int, box: Int = 36, glyph: Int = 18): FrameLayout = FrameLayout(this).apply {
    background = shape(mix(color, pal.card, if (pal.night) 0.78f else 0.84f), dp(box / 3).toFloat())
    addView(icon(res, mix(color, pal.ink, if (pal.night) 0.35f else 0.25f), glyph), FrameLayout.LayoutParams(dp(glyph), dp(glyph), Gravity.CENTER))
    layoutParams = ViewGroup.LayoutParams(dp(box), dp(box))
}

/** The icon of an account: a bank, a card, cash, or a wallet. */
fun accIcon(a: Account): Int {
    val n = a.name.lowercase()
    return when {
        a.key == "cash" -> R.drawable.ic_cash
        a.isCard -> R.drawable.ic_card
        n.contains("bni") || n.contains("bank") || n.contains("banque") || n.contains("بنك") -> R.drawable.ic_bank
        else -> R.drawable.ic_wallet
    }
}

fun Context.label(text: CharSequence, sp: Float, color: Int, bold: Boolean = false, lines: Int = 1): TextView = TextView(this).apply {
    this.text = text
    setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
    setTextColor(color)
    if (bold) typeface = Typeface.DEFAULT_BOLD
    maxLines = lines
    ellipsize = TextUtils.TruncateAt.END
    textAlignment = View.TEXT_ALIGNMENT_VIEW_START
    includeFontPadding = false
}

fun lp(w: Int, h: Int, weight: Float = 0f, l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0): LinearLayout.LayoutParams =
    LinearLayout.LayoutParams(w, h, weight).apply { marginStart = l; topMargin = t; marginEnd = r; bottomMargin = b }

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun Context.column(pad: Int = 0): LinearLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad) }
fun Context.row(): LinearLayout = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }

fun Context.card(pal: Pal, color: Int = pal.card): LinearLayout = column(dp(16)).apply { background = shape(color, dp(20).toFloat()) }

/** White or dark ink, whichever reads on this fill (a yellow chip takes dark ink). */
fun inkOn(color: Int): Int {
    val lum = (0.299 * ((color shr 16) and 0xFF) + 0.587 * ((color shr 8) and 0xFF) + 0.114 * (color and 0xFF)) / 255.0
    return if (lum > 0.62) 0xFF10231B.toInt() else 0xFFFFFFFF.toInt()
}

/** A filled or outlined pill button made of a TextView. */
fun Context.pill(text: String, fill: Int, ink: Int, sp: Float = 15f, stroke: Int = 0): TextView = label(text, sp, ink, true).apply {
    gravity = Gravity.CENTER
    textAlignment = View.TEXT_ALIGNMENT_CENTER
    background = shape(fill, dp(100).toFloat(), stroke, if (stroke != 0) dp(1) else 0)
    setPadding(dp(18), dp(12), dp(18), dp(12))
    isClickable = true
}

/** A track with a fill: a budget, or the share of a category. */
fun Context.meter(share: Float, color: Int, track: Int, h: Int = 8): LinearLayout = LinearLayout(this).apply {
    val s = share.coerceIn(0f, 1f)
    background = shape(track, dp(h).toFloat())
    clipToOutline = true
    weightSum = 1f
    addView(View(context).apply { background = shape(color, dp(h).toFloat()) }, LinearLayout.LayoutParams(0, dp(h), if (s > 0f) s.coerceAtLeast(0.02f) else 0f))
}

/** Bars on one base line: a day with nothing is a dot, a day with spending a bar that grows out of it. */
class BarsView(ctx: Context, private val pal: Pal) : View(ctx) {
    var values: LongArray = LongArray(0)
    var labels: Array<String> = emptyArray()
    var highlight: Int = -1
    var color: Int = pal.accent
    var future: Int = Int.MAX_VALUE   // indexes from here on are days to come: fainter dots
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()

    override fun onDraw(c: Canvas) {
        val n = values.size
        if (n == 0 || width == 0) return
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val labelH = context.dp(18)
        val h = (height - labelH - context.dp(4)).toFloat()
        val slot = width.toFloat() / n
        val bw = Math.min(slot * 0.6f, context.dp(16).toFloat()).coerceAtLeast(context.dp(3).toFloat())
        val most = Math.max(1L, values.maxOrNull() ?: 1L)
        p.textSize = context.dp(11).toFloat()
        p.textAlign = Paint.Align.CENTER
        val every = Math.max(1, Math.ceil(n / (width / context.dp(26).toDouble())).toInt())
        for (i in 0 until n) {
            val cx = if (rtl) width - slot * (i + 0.5f) else slot * (i + 0.5f)
            val v = values[i]
            val bh = if (v > 0) Math.max(bw, v.toFloat() / most * h) else bw * 0.6f
            val w = if (v > 0) bw else bw * 0.6f
            p.color = when {
                i == highlight -> color
                i >= future -> alpha(pal.soft, 50)
                v > 0 -> alpha(color, if (pal.night) 130 else 110)
                else -> pal.track
            }
            r.set(cx - w / 2, h - bh, cx + w / 2, h)
            c.drawRoundRect(r, w / 2, w / 2, p)
            if (i < labels.size && (i == highlight || (i % every == 0 && Math.abs(i - highlight) >= every) || highlight < 0 && i % every == 0)) {
                p.color = if (i == highlight) color else pal.soft
                p.isFakeBoldText = i == highlight
                c.drawText(labels[i], cx, height - context.dp(3).toFloat(), p)
            }
        }
    }
}

/** A running total: the line climbs with each day (or month) of spending. */
class LineView(ctx: Context, private val pal: Pal) : View(ctx) {
    var values: LongArray = LongArray(0)   // already cumulative
    var labels: Array<String> = emptyArray()
    var color: Int = pal.accent
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = android.graphics.Path()
    private val area = android.graphics.Path()

    override fun onDraw(c: Canvas) {
        val n = values.size
        if (n == 0 || width == 0) return
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val top = context.dp(10).toFloat()
        val h = height - context.dp(22) - top
        val pad = context.dp(8).toFloat()
        val w = width - 2 * pad
        val most = Math.max(1L, values.maxOrNull() ?: 1L).toFloat()
        val xs = FloatArray(n) { i -> val f = if (n == 1) 0.5f else i.toFloat() / (n - 1); if (rtl) width - pad - f * w else pad + f * w }
        val ys = FloatArray(n) { i -> top + h - values[i] / most * h }
        line.reset(); area.reset()
        line.moveTo(xs[0], ys[0]); area.moveTo(xs[0], top + h); area.lineTo(xs[0], ys[0])
        for (i in 1 until n) { line.lineTo(xs[i], ys[i]); area.lineTo(xs[i], ys[i]) }
        area.lineTo(xs[n - 1], top + h); area.close()
        p.style = Paint.Style.FILL; p.color = alpha(color, if (pal.night) 60 else 40)
        c.drawPath(area, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = context.dp(3).toFloat(); p.strokeCap = Paint.Cap.ROUND; p.strokeJoin = Paint.Join.ROUND; p.color = color
        c.drawPath(line, p)
        p.style = Paint.Style.FILL
        c.drawCircle(xs[n - 1], ys[n - 1], context.dp(5).toFloat(), p)
        p.color = pal.soft; p.textSize = context.dp(11).toFloat()
        val base = height - context.dp(4).toFloat()
        if (labels.isNotEmpty()) {
            p.textAlign = if (rtl) Paint.Align.RIGHT else Paint.Align.LEFT
            c.drawText(labels[0], xs[0], base, p)
            if (n > 2) { p.textAlign = Paint.Align.CENTER; c.drawText(labels[n / 2], xs[n / 2], base, p) }
            if (n > 1) { p.textAlign = if (rtl) Paint.Align.LEFT else Paint.Align.RIGHT; c.drawText(labels[n - 1], xs[n - 1], base, p) }
        }
    }
}

/** Shares of a whole: one arc for each group, the total in the middle. */
class DonutView(ctx: Context, private val pal: Pal) : View(ctx) {
    var values: LongArray = LongArray(0)
    var colors: IntArray = IntArray(0)
    var center: String = ""
    var sub: String = ""
    var centerSp: Int = 20
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()

    override fun onDraw(c: Canvas) {
        val total = values.sum()
        if (width == 0) return
        val size = Math.min(width, height).toFloat()
        val stroke = size * 0.15f
        val cx = width / 2f; val cy = height / 2f
        r.set(cx - size / 2 + stroke / 2, cy - size / 2 + stroke / 2, cx + size / 2 - stroke / 2, cy + size / 2 - stroke / 2)
        p.style = Paint.Style.STROKE; p.strokeWidth = stroke; p.strokeCap = Paint.Cap.BUTT
        var start = -90f
        if (total <= 0L) { p.color = pal.track; c.drawArc(r, 0f, 360f, false, p) }   // nothing spent yet: the empty ring
        else for (i in values.indices) {
            val sweep = values[i].toFloat() / total * 360f
            p.color = colors.getOrElse(i) { pal.soft }
            val gap = if (sweep > 4f && values.size > 1) 1.5f else 0f
            c.drawArc(r, start + gap, sweep - 2 * gap, false, p)
            start += sweep
        }
        p.style = Paint.Style.FILL; p.textAlign = Paint.Align.CENTER
        p.color = pal.ink; p.textSize = context.dp(centerSp).toFloat(); p.isFakeBoldText = true
        c.drawText(center, cx, cy + context.dp(2), p)
        p.color = pal.soft; p.textSize = context.dp(12).toFloat(); p.isFakeBoldText = false
        c.drawText(sub, cx, cy + context.dp(22), p)
    }
}
