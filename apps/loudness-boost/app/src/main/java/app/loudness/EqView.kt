package app.loudness

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import app.plait.design.views.R
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The 15-band EQ as one curve: a grid from -[range] to +[range] dB, a smooth line through the band gains with a soft
 * fill to 0 dB, and a handle per band. Drag anywhere in a band's column to set it (0.5 dB steps); the value shows above
 * the handle while dragging.
 */
class EqView(context: Context) : View(context) {

    var bands = FloatArray(Boost.CENTERS.size)
        set(value) { field = value.copyOf(); invalidate() }

    /** Called with the band and its new gain while dragging. */
    var onBandChanged: ((Int, Float) -> Unit)? = null

    private val accent = context.getColor(R.color.plait_primary)
    private val range = Boost.BAND_RANGE_DB
    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private var active = -1
    private var activePointer = MotionEvent.INVALID_POINTER_ID
    private val plot = RectF()
    private val curve = Path()
    private val area = Path()
    private val gridLevels = floatArrayOf(range, range / 2, 0f, -range / 2, -range)

    private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = dp(1f); color = context.getColor(R.color.plait_outline_variant) }
    private val zero = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = dp(1.5f); color = context.getColor(R.color.plait_outline) }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(3f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = accent
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
    private val dotCenter = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.getColor(R.color.plait_surface_container) }
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent; alpha = 50 }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = dp(12f)
        color = context.getColor(R.color.plait_on_surface_variant)
        textAlign = Paint.Align.CENTER
    }
    private val bubble = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
    private val bubbleText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = dp(12f)
        color = context.getColor(R.color.plait_on_primary)
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        // Room on the left for the dB scale, above for the value bubble, below for the frequencies
        plot.set(dp(38f), dp(30f), w - dp(10f), h - dp(26f))
        fill.shader = LinearGradient(
            0f, plot.top, 0f, plot.bottom,
            intArrayOf(accent and 0x00FFFFFF or 0x55000000, accent and 0x00FFFFFF),
            null, Shader.TileMode.CLAMP
        )
    }

    private fun x(i: Int) = plot.left + plot.width() * i / (bands.size - 1)
    private fun y(db: Float) = plot.centerY() - db / range * plot.height() / 2

    override fun onDraw(canvas: Canvas) {
        if (plot.isEmpty) return

        // Grid every 6 dB, the 0 dB line stronger
        label.textAlign = Paint.Align.RIGHT
        for (db in gridLevels) {
            canvas.drawLine(plot.left, y(db), plot.right, y(db), if (db == 0f) zero else grid)
            val text = if (db > 0) "+${db.toInt()}" else "${db.toInt()}"
            canvas.drawText(text, plot.left - dp(14f), y(db) + dp(4f), label)
        }

        // The curve (Catmull-Rom through the band points), filled down to 0 dB
        curve.rewind()
        curve.moveTo(x(0), y(bands[0]))
        for (i in 0 until bands.size - 1) {
            val p0 = maxOf(i - 1, 0)
            val p3 = minOf(i + 2, bands.size - 1)
            curve.cubicTo(
                x(i) + (x(i + 1) - x(p0)) / 6, y(bands[i]) + (y(bands[i + 1]) - y(bands[p0])) / 6,
                x(i + 1) - (x(p3) - x(i)) / 6, y(bands[i + 1]) - (y(bands[p3]) - y(bands[i])) / 6,
                x(i + 1), y(bands[i + 1])
            )
        }
        area.apply {
            set(curve)
            lineTo(x(bands.size - 1), y(0f))
            lineTo(x(0), y(0f))
            close()
        }
        canvas.drawPath(area, fill)
        canvas.drawPath(curve, line)

        // Handles and frequencies
        label.textAlign = Paint.Align.CENTER
        for (i in bands.indices) {
            val cx = x(i)
            val cy = y(bands[i])
            if (i == active) canvas.drawCircle(cx, cy, dp(16f), halo)
            canvas.drawCircle(cx, cy, dp(if (i == active) 8f else 6f), dot)
            canvas.drawCircle(cx, cy, dp(if (i == active) 3.5f else 2.5f), dotCenter)
            // Every other frequency label, so they never crowd on a narrow screen
            if (i % 2 == 0) canvas.drawText(formatEqFrequency(Boost.CENTERS[i]), cx, plot.bottom + dp(20f), label)
        }

        if (active >= 0) {
            val left = plot.left + dp(22f)
            val right = plot.right - dp(22f)
            val cx = if (left <= right) x(active).coerceIn(left, right) else plot.centerX()
            val top = (y(bands[active]) - dp(40f)).coerceAtLeast(0f)
            canvas.drawRoundRect(cx - dp(24f), top, cx + dp(24f), top + dp(22f), dp(11f), dp(11f), bubble)
            canvas.drawText("%+.1f".format(bands[active]), cx, top + dp(15.5f), bubbleText)
        }
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        if (!enabled) endDrag()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled || plot.isEmpty) {
            endDrag()
            return false
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointer = event.getPointerId(0)
                active = nearestBand(event.x)
                // Keep the scroll view from taking a vertical drag
                parent?.requestDisallowInterceptTouchEvent(true)
                drag(event.y)
            }
            MotionEvent.ACTION_MOVE -> {
                val pointerIndex = event.findPointerIndex(activePointer)
                if (pointerIndex >= 0) drag(event.getY(pointerIndex))
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (event.getPointerId(event.actionIndex) == activePointer) endDrag()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> endDrag()
        }
        return true
    }

    private fun endDrag() {
        if (active < 0) return
        active = -1
        activePointer = MotionEvent.INVALID_POINTER_ID
        parent?.requestDisallowInterceptTouchEvent(false)
        invalidate()
    }

    private fun nearestBand(px: Float): Int =
        nearestEqBand(px, plot.left, plot.width(), bands.size)

    private fun drag(py: Float) {
        if (active < 0) return
        val snapped = snappedEqGain(py, plot.centerY(), plot.height())
        if (snapped != bands[active]) {
            bands[active] = snapped
            onBandChanged?.invoke(active, snapped)
        }
        invalidate()
    }
}

internal fun nearestEqBand(px: Float, left: Float, width: Float, bandCount: Int): Int {
    val lastBand = bandCount - 1
    if (px >= left + width) return lastBand
    return (0..lastBand).minBy { abs(left + width * it / lastBand - px) }
}

internal fun snappedEqGain(py: Float, centerY: Float, height: Float): Float {
    val range = Boost.BAND_RANGE_DB
    val db = ((centerY - py) / (height / 2) * range).coerceIn(-range, range)
    return (db * 2).roundToInt() / 2f
}

internal fun formatEqFrequency(hz: Float): String =
    if (hz >= 1000f) "%.1fk".format(hz / 1000f).replace(".0k", "k") else "${hz.toInt()}"
