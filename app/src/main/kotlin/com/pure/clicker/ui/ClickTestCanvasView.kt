package com.pure.clicker.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import com.pure.clicker.model.Point2D
import kotlin.math.hypot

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

    private data class VisualMark(
        val id: Int,
        val points: List<Point2D>,
        val swipeEnd: Point2D?,
        val createdAt: Long,
        val color: Int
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
    private val gestureStartPoints = mutableListOf<Point2D>()
    private var lastStats = TouchStats()

    private val tpsDecayRunnable = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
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

    private val gridPaint = Paint().apply {
        color = 0x18FFFFFF
        strokeWidth = 1f
    }
    private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = UiKit.dpF(context, 2.5f)
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val swipePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = UiKit.dpF(context, 3.5f)
    }
    private val numPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = UiKit.dpF(context, 11f)
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x5594A3B8
        textSize = UiKit.dpF(context, 16f)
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
        val now = System.currentTimeMillis()
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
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
                if (event.pointerCount > maxPointerCountInGesture) {
                    maxPointerCountInGesture = event.pointerCount
                }
                val pIdx = event.actionIndex
                gestureStartPoints.add(Point2D(event.getX(pIdx), event.getY(pIdx)))
                return true
            }
            MotionEvent.ACTION_UP -> {
                val pressDur = (now - lastDownTime).coerceAtLeast(1L)
                val interval = if (prevDownTime > 0L) (lastDownTime - prevDownTime).coerceAtLeast(0L) else 0L
                val dist = hypot((event.x - downLocalX).toDouble(), (event.y - downLocalY).toDouble())

                totalCount++
                recentTimestamps.addLast(now)
                while (recentTimestamps.isNotEmpty() && now - recentTimestamps.first() > 2000L) {
                    recentTimestamps.removeFirst()
                }
                val tps = if (recentTimestamps.size >= 2) {
                    val spanSec = ((recentTimestamps.last() - recentTimestamps.first()).coerceAtLeast(100L)) / 1000.0
                    (recentTimestamps.size - 1) / spanSec
                } else if (recentTimestamps.size == 1) 1.0 else 0.0

                val (label, color, endPt) = when {
                    maxPointerCountInGesture >= 2 -> Triple(
                        "多点(${maxPointerCountInGesture}指)",
                        UiKit.ACCENT_GREEN,
                        null
                    )
                    dist >= 30.0 -> Triple(
                        "滑动(${dist.toInt()}px)",
                        UiKit.ACCENT_CYAN,
                        Point2D(event.x, event.y)
                    )
                    pressDur >= 350L -> Triple("长按", UiKit.ACCENT_PURPLE, null)
                    else -> Triple("点击", UiKit.ACCENT_BLUE, null)
                }

                marks.add(
                    VisualMark(
                        id = totalCount,
                        points = gestureStartPoints.map { it.copyPoint() },
                        swipeEnd = endPt,
                        createdAt = now,
                        color = color
                    )
                )
                if (marks.size > 40) marks.removeAt(0)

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
        val step = UiKit.dpF(context, 36f)
        var x = step
        while (x < width) {
            canvas.drawLine(x, 0f, x, height.toFloat(), gridPaint)
            x += step
        }
        var y = step
        while (y < height) {
            canvas.drawLine(0f, y, width.toFloat(), y, gridPaint)
            y += step
        }

        if (marks.isEmpty()) {
            canvas.drawText(
                "触控测试画布 · 手动点击或启动悬浮窗连点测试",
                width / 2f,
                height / 2f,
                hintPaint
            )
            return
        }

        val now = System.currentTimeMillis()
        var animating = false
        for (m in marks) {
            val age = now - m.createdAt
            val baseAlpha = if (age < 4000L) 220 else 95
            val rgb = m.color and 0x00FFFFFF
            dotPaint.color = rgb or (baseAlpha shl 24)
            swipePaint.color = rgb or (baseAlpha shl 24)

            for (pt in m.points) {
                canvas.drawCircle(pt.x, pt.y, UiKit.dpF(context, 12f), dotPaint)
                canvas.drawText("${m.id}", pt.x, pt.y + numPaint.textSize * 0.35f, numPaint)
                if (age < 450L) {
                    animating = true
                    val p = age / 450f
                    val ra = ((1f - p) * 210).toInt().coerceIn(0, 255)
                    ripplePaint.color = rgb or (ra shl 24)
                    canvas.drawCircle(pt.x, pt.y, UiKit.dpF(context, 12f + p * 28f), ripplePaint)
                }
            }
            if (m.swipeEnd != null && m.points.isNotEmpty()) {
                val s = m.points.first()
                canvas.drawLine(s.x, s.y, m.swipeEnd.x, m.swipeEnd.y, swipePaint)
                canvas.drawCircle(m.swipeEnd.x, m.swipeEnd.y, UiKit.dpF(context, 7f), dotPaint)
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
