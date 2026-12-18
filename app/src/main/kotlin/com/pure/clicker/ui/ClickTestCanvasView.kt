package com.pure.clicker.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import com.pure.clicker.model.Point2D
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

data class TouchStats(
    val totalEvents: Int = 0,
    val lastX: Float = 0f,
    val lastY: Float = 0f,
    val pressDurationMs: Long = 0L,
    val intervalMs: Long = 0L,
    val tps: Double = 0.0,
    val lastGestureLabel: String = "等待点击"
)

class ClickTestCanvasView(
    context: Context,
    private val onStatsUpdate: (TouchStats) -> Unit
) : View(context) {

    private enum class MarkStyle { CLICK, AREA_OR_MULTI, SWIPE }

    private data class VisualMark(
        val id: Int,
        val points: List<Point2D>,
        val swipeEnd: Point2D?,
        val createdAt: Long,
        val color: Int,
        val style: MarkStyle
    )

    private val marks = mutableListOf<VisualMark>()
    private val recentTimestamps = ArrayDeque<Long>()

    private var totalCount = 0
    private var lastDownTime = 0L
    private var prevDownTime = 0L
    private var downLocalX = 0f
    private var downLocalY = 0f
    private var downRawX = 0f
    private var downRawY = 0f
    private var maxPointerCountInGesture = 1
    private var trackingGesture = false
    private val gestureStartPoints = mutableListOf<Point2D>()
    private var lastStats = TouchStats()

    private val tpsDecayRunnable = object : Runnable {
        override fun run() {
            val now = android.os.SystemClock.uptimeMillis()
            while (recentTimestamps.isNotEmpty() && now - recentTimestamps.first() > TPS_WINDOW_MS) {
                recentTimestamps.removeFirst()
            }
            val decayedTps = when {
                recentTimestamps.isEmpty() -> 0.0
                now - recentTimestamps.last() >= TPS_WINDOW_MS -> {
                    recentTimestamps.clear()
                    0.0
                }
                else -> recentTimestamps.size / (TPS_WINDOW_MS / 1000.0)
            }
            if (kotlin.math.abs(decayedTps - lastStats.tps) >= 0.05 || (decayedTps == 0.0 && lastStats.tps != 0.0)) {
                lastStats = lastStats.copy(tps = decayedTps)
                onStatsUpdate(lastStats)
            }
            if (recentTimestamps.isNotEmpty()) {
                postDelayed(this, TPS_DECAY_TICK_MS)
            }
        }
    }

    private val matrixDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x3494A3B8
        style = Paint.Style.FILL
    }
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val radarRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = UiKit.dpF(context, 1.35f)
    }
    private val dashedBoxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = UiKit.dpF(context, 1.5f)
        pathEffect = DashPathEffect(floatArrayOf(UiKit.dpF(context, 6f), UiKit.dpF(context, 5f)), 0f)
    }
    private val orbFillPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val orbRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = UiKit.dpF(context, 2.0f)
    }
    private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = UiKit.dpF(context, 2.3f)
    }
    private val laserGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = UiKit.dpF(context, 9f)
    }
    private val laserCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = UiKit.dpF(context, 3.0f)
    }
    private val numPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        color = Color.WHITE
        textSize = UiKit.dpF(context, 13.5f)
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        color = 0x88A0B2C8.toInt()
        textSize = UiKit.dpF(context, 14.5f)
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }

    fun resetStats() {
        removeCallbacks(tpsDecayRunnable)
        marks.clear()
        recentTimestamps.clear()
        totalCount = 0
        lastDownTime = 0L
        prevDownTime = 0L
        lastStats = TouchStats()
        onStatsUpdate(lastStats)
        invalidate()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tpsDecayRunnable)
        super.onDetachedFromWindow()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val now = android.os.SystemClock.uptimeMillis()
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (event.x < 0f || event.x > width || event.y < 0f || event.y > height) {
                    trackingGesture = false
                    return false
                }
                trackingGesture = true
                prevDownTime = lastDownTime
                lastDownTime = now
                downLocalX = event.x
                downLocalY = event.y
                downRawX = event.rawX
                downRawY = event.rawY
                maxPointerCountInGesture = 1
                gestureStartPoints.clear()
                gestureStartPoints.add(Point2D(event.x, event.y))
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (!trackingGesture) return false
                if (event.pointerCount > maxPointerCountInGesture) {
                    maxPointerCountInGesture = event.pointerCount
                }
                val pIdx = event.actionIndex
                gestureStartPoints.add(Point2D(event.getX(pIdx), event.getY(pIdx)))
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                trackingGesture = false
                gestureStartPoints.clear()
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (!trackingGesture) return true
                trackingGesture = false
                val edgeTolerance = UiKit.dpF(context, 24f)
                if (event.x < -edgeTolerance || event.x > width + edgeTolerance ||
                    event.y < -edgeTolerance || event.y > height + edgeTolerance
                ) {
                    gestureStartPoints.clear()
                    return true
                }
                val pressDur = (now - lastDownTime).coerceAtLeast(1L)
                val interval = if (prevDownTime > 0L) (lastDownTime - prevDownTime).coerceAtLeast(0L) else 0L
                val dist = hypot((event.x - downLocalX).toDouble(), (event.y - downLocalY).toDouble())

                totalCount++
                recentTimestamps.addLast(now)
                while (recentTimestamps.isNotEmpty() && now - recentTimestamps.first() > TPS_WINDOW_MS) {
                    recentTimestamps.removeFirst()
                }
                val tps = if (recentTimestamps.size >= 2) {
                    val spanSec = ((recentTimestamps.last() - recentTimestamps.first()).coerceAtLeast(100L)) / 1000.0
                    (recentTimestamps.size - 1) / spanSec
                } else if (recentTimestamps.size == 1) 1.0 else 0.0

                val label: String
                val color: Int
                val endPt: Point2D?
                val style: MarkStyle
                when {
                    maxPointerCountInGesture >= 2 -> {
                        label = "多点(${maxPointerCountInGesture}指)"
                        color = UiKit.IOS_MINT
                        endPt = null
                        style = MarkStyle.AREA_OR_MULTI
                    }
                    dist >= 30.0 -> {
                        label = "滑动(${dist.toInt()}px)"
                        color = UiKit.IOS_PURPLE
                        endPt = Point2D(event.x, event.y)
                        style = MarkStyle.SWIPE
                    }
                    pressDur >= 350L -> {
                        label = "长按"
                        color = UiKit.IOS_MINT
                        endPt = null
                        style = MarkStyle.AREA_OR_MULTI
                    }
                    else -> {
                        label = "点击"
                        color = UiKit.IOS_BLUE
                        endPt = null
                        style = MarkStyle.CLICK
                    }
                }

                marks.add(
                    VisualMark(
                        id = totalCount,
                        points = gestureStartPoints.map { it.copyPoint() },
                        swipeEnd = endPt,
                        createdAt = now,
                        color = color,
                        style = style
                    )
                )
                if (marks.size > 32) marks.removeAt(0)

                lastStats = TouchStats(
                    totalEvents = totalCount,
                    lastX = downRawX,
                    lastY = downRawY,
                    pressDurationMs = pressDur,
                    intervalMs = interval,
                    tps = tps,
                    lastGestureLabel = label
                )
                onStatsUpdate(lastStats)
                removeCallbacks(tpsDecayRunnable)
                postDelayed(tpsDecayRunnable, TPS_DECAY_START_MS)
                invalidate()
                return true
            }
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        // Apple Pro subtle precision dot-matrix background
        val step = UiKit.dpF(context, 24f)
        val dotR = UiKit.dpF(context, 1.15f)
        var y = step * 0.7f
        while (y < height) {
            var x = step * 0.7f
            while (x < width) {
                canvas.drawCircle(x, y, dotR, matrixDotPaint)
                x += step
            }
            y += step
        }

        if (marks.isEmpty()) {
            canvas.drawText(
                "点击画布或启动下方控制胶囊开始测试",
                width / 2f,
                height / 2f,
                hintPaint
            )
            return
        }

        val now = android.os.SystemClock.uptimeMillis()
        var animating = false
        val orbR = UiKit.dpF(context, 16f)

        for (m in marks) {
            val age = now - m.createdAt
            val freshness = if (age < 3800L) 1f else 0.42f
            val rgb = m.color and 0x00FFFFFF

            // Draw neon laser swipe arrow first (behind orb)
            if (m.swipeEnd != null && m.points.isNotEmpty()) {
                val s = m.points.first()
                val e = m.swipeEnd
                laserGlowPaint.color = rgb or ((65 * freshness).toInt() shl 24)
                laserCorePaint.color = 0xFFDDD6FE.toInt().let { (it and 0x00FFFFFF) or ((235 * freshness).toInt() shl 24) }
                canvas.drawLine(s.x, s.y, e.x, e.y, laserGlowPaint)
                canvas.drawLine(s.x, s.y, e.x, e.y, laserCorePaint)

                // Translucent endpoint ring + clean arrowhead
                orbFillPaint.color = rgb or ((42 * freshness).toInt() shl 24)
                orbRimPaint.color = rgb or ((150 * freshness).toInt() shl 24)
                canvas.drawCircle(e.x, e.y, orbR * 0.85f, orbFillPaint)
                canvas.drawCircle(e.x, e.y, orbR * 0.85f, orbRimPaint)

                val angle = atan2((e.y - s.y).toDouble(), (e.x - s.x).toDouble())
                val headLen = UiKit.dpF(context, 11f)
                val arrow = Path().apply {
                    moveTo(
                        (e.x - headLen * cos(angle - 0.55)).toFloat(),
                        (e.y - headLen * sin(angle - 0.55)).toFloat()
                    )
                    lineTo(e.x, e.y)
                    lineTo(
                        (e.x - headLen * cos(angle + 0.55)).toFloat(),
                        (e.y - headLen * sin(angle + 0.55)).toFloat()
                    )
                }
                canvas.drawPath(arrow, laserCorePaint)
            }

            for (pt in m.points) {
                // Soft neon radial bloom
                val bloomR = orbR * 2.8f
                haloPaint.shader = RadialGradient(
                    pt.x, pt.y, bloomR,
                    intArrayOf(rgb or ((88 * freshness).toInt() shl 24), rgb),
                    floatArrayOf(0.25f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawCircle(pt.x, pt.y, bloomR, haloPaint)

                // Concentric precision radar rings
                radarRingPaint.color = rgb or ((58 * freshness).toInt() shl 24)
                canvas.drawCircle(pt.x, pt.y, orbR * 1.65f, radarRingPaint)
                radarRingPaint.color = rgb or ((30 * freshness).toInt() shl 24)
                canvas.drawCircle(pt.x, pt.y, orbR * 2.35f, radarRingPaint)

                // Dashed region box for long-press / multi-touch
                if (m.style == MarkStyle.AREA_OR_MULTI) {
                    val halfBox = orbR * 2.35f
                    dashedBoxPaint.color = rgb or ((115 * freshness).toInt() shl 24)
                    canvas.drawRoundRect(
                        pt.x - halfBox, pt.y - halfBox, pt.x + halfBox, pt.y + halfBox,
                        UiKit.dpF(context, 14f), UiKit.dpF(context, 14f),
                        dashedBoxPaint
                    )
                }

                // Glowing core orb + bright rim + number
                orbFillPaint.color = rgb or ((225 * freshness).toInt() shl 24)
                orbRimPaint.color = 0xFFFFFF or ((200 * freshness).toInt() shl 24)
                canvas.drawCircle(pt.x, pt.y, orbR, orbFillPaint)
                canvas.drawCircle(pt.x, pt.y, orbR, orbRimPaint)
                numPaint.alpha = (255 * freshness).toInt().coerceIn(80, 255)
                val fm = numPaint.fontMetrics
                val baseline = pt.y - (fm.ascent + fm.descent) / 2f
                canvas.drawText("${m.id}", pt.x, baseline, numPaint)

                if (age < 460L) {
                    animating = true
                    val p = age / 460f
                    val ra = ((1f - p) * 210).toInt().coerceIn(0, 255)
                    ripplePaint.color = rgb or (ra shl 24)
                    canvas.drawCircle(pt.x, pt.y, orbR + p * UiKit.dpF(context, 34f), ripplePaint)
                }
            }
        }
        if (animating) postInvalidateOnAnimation()
    }

    companion object {
        private const val TPS_WINDOW_MS = 2000L
        private const val TPS_DECAY_START_MS = 600L
        private const val TPS_DECAY_TICK_MS = 350L
    }
}
