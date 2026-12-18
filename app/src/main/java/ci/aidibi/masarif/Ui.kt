package ci.aidibi.masarif

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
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
    val night: Boolean = (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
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
