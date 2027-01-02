package app.centinela

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.*
import android.view.*
import android.widget.*

const val BG = 0xFF0C1620.toInt()
const val SURFACE = 0xFF142430.toInt()
const val INK = 0xFFEAF2F5.toInt()
const val MUTED = 0xFF8CA3B1.toInt()
const val TEAL = 0xFF5ED3C6.toInt()
const val AMBER = 0xFFE8B45A.toInt()
const val CORAL = 0xFFFF6B5E.toInt()

fun Context.dp(v: Int) = (v * resources.displayMetrics.density).toInt()

fun Context.shape(color: Int, radius: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }

fun Context.label(s: String, size: Float, color: Int = INK, medium: Boolean = false) = TextView(this).apply {
    text = s; textSize = size; setTextColor(color); setLineSpacing(0f, 1.15f)
    if (medium) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
}

fun Context.tappable(s: String, fill: Int, color: Int, action: () -> Unit) = label(s, 16f, color, true).apply {
    gravity = Gravity.CENTER; minHeight = dp(56); setPadding(dp(16), dp(12), dp(16), dp(12))
    background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), shape(fill, 16), null)
    isClickable = true; isFocusable = true; setOnClickListener { action() }
}

/** Dial de 60 marcas: cada una es 1 dB-Hz; durante la calibración muestra el progreso. */
class Dial(c: Context) : View(c) {
    var color = MUTED
    var value = 0f
    var fraction = 0f
    var caption = ""
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    override fun onDraw(cv: Canvas) {
        val r = minOf(width, height) / 2f
        val cx = width / 2f; val cy = height / 2f
        p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND; p.strokeWidth = r * .025f
        for (i in 0 until 60) {
            cv.save(); cv.rotate(-135f + i * 270f / 59, cx, cy)
            p.color = if (i < fraction * 60) color else 0xFF263B49.toInt()
            cv.drawLine(cx, cy - r * .96f, cx, cy - r * .82f, p); cv.restore()
        }
        p.style = Paint.Style.FILL
        p.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        p.color = INK; p.textSize = r * .58f; cv.drawText("${value.toInt()}", cx, cy + r * .17f, p)
        p.typeface = Typeface.DEFAULT
        p.color = MUTED; p.textSize = r * .11f; cv.drawText("dB-Hz", cx, cy + r * .36f, p)
        p.color = color; p.textSize = r * .1f; cv.drawText(caption, cx, cy + r * .74f, p)
    }
}

class Chart(c: Context) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(cv: Canvas) {
        val d = resources.displayMetrics.density
        fun y(v: Float) = height - 2 * d - (v / 50f).coerceIn(0f, 1f) * (height - 16 * d)
        p.shader = null; p.style = Paint.Style.FILL; p.textSize = 11 * d
        for (v in listOf(0f, 20f, 40f)) {
            p.color = 0xFF263B49.toInt(); cv.drawRect(0f, y(v), width.toFloat(), y(v) + d, p)
            p.color = MUTED; cv.drawText("${v.toInt()}", 0f, y(v) - 3 * d, p)
        }
        p.style = Paint.Style.STROKE; p.strokeWidth = 2 * d
        if (Monitor.samples >= 60) {
            p.color = AMBER
            cv.drawLine(0f, y(Monitor.baseline - 10), width.toFloat(), y(Monitor.baseline - 10), p)
        }
        val h = Monitor.history
        if (h.size < 2) return
        val path = Path()
        val start = 120 - h.size
        h.forEachIndexed { i, v ->
            val x = width * (start + i) / 119f
            if (i == 0) path.moveTo(x, y(v)) else path.lineTo(x, y(v))
        }
        val area = Path(path).apply { lineTo(width.toFloat(), y(0f)); lineTo(width * start / 119f, y(0f)); close() }
        p.style = Paint.Style.FILL
        p.shader = LinearGradient(0f, 0f, 0f, height.toFloat(), 0x445ED3C6, 0x005ED3C6, Shader.TileMode.CLAMP)
        cv.drawPath(area, p)
        p.shader = null; p.style = Paint.Style.STROKE; p.color = TEAL; cv.drawPath(path, p)
    }
}
