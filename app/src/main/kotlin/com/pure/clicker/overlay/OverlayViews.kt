package com.pure.clicker.overlay

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.FrameLayout
import android.widget.TextView
import com.pure.clicker.model.Point2D
import com.pure.clicker.ui.UiKit
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Circular draggable target point (for single/double/long/multi/swipe start & end).
 */
@SuppressLint("ViewConstructor")
class TargetPointView(
    context: Context,
    label: String,
    private val accentColor: Int,
    sizePx: Int
) : FrameLayout(context) {

    private val ringView: View
    private val labelView: TextView

    init {
        ringView = View(context)
        labelView = TextView(context).apply {
            text = label
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setShadowLayer(3f, 0f, 1f, Color.BLACK)
        }
        addView(ringView)
        addView(labelView)
        updateSize(sizePx)
    }

    fun updateSize(sizePx: Int) {
        val density = context.resources.displayMetrics.density
        val sizeDp = (sizePx / density).coerceIn(24f, 64f)
        val stroke = (sizeDp * 0.056f * density).toInt().coerceAtLeast(2)
        val fill = (accentColor and 0x00FFFFFF) or 0x55000000
        ringView.background = UiKit.circleBg(fill, stroke, accentColor)
        ringView.layoutParams = LayoutParams(sizePx, sizePx)
        labelView.textSize = (sizeDp * 0.27f).coerceIn(8.5f, 16f)
        labelView.layoutParams = LayoutParams(sizePx, sizePx)
        requestLayout()
    }

    fun setLabel(text: String) {
        labelView.text = text
    }
}

/**
 * Draggable rectangular target region for AREA_CLICK.
 */
@SuppressLint("ViewConstructor")
class AreaTargetView(
    context: Context,
    private val label: String,
    private val accentColor: Int
) : View(context) {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = (accentColor and 0x00FFFFFF) or 0x2E000000
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = accentColor
        strokeWidth = UiKit.dpF(context, 2.2f)
        pathEffect = DashPathEffect(floatArrayOf(16f, 10f), 0f)
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = UiKit.dpF(context, 12f)
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
        setShadowLayer(3f, 0f, 1f, Color.BLACK)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val pad = borderPaint.strokeWidth
        canvas.drawRoundRect(pad, pad, width - pad, height - pad, 16f, 16f, fillPaint)
        canvas.drawRoundRect(pad, pad, width - pad, height - pad, 16f, 16f, borderPaint)
        canvas.drawText(label, width / 2f, height / 2f + textPaint.textSize * 0.35f, textPaint)
    }
}

/**
 * Full-screen non-touchable canvas drawing swipe arrows between swipe start & end points.
 */
class SwipeLinesOverlayView(context: Context) : View(context) {

    data class SwipeSegment(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val color: Int)

    private var segments: List<SwipeSegment> = emptyList()

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = UiKit.dpF(context, 3f)
        pathEffect = DashPathEffect(floatArrayOf(18f, 10f), 0f)
    }
    private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    fun updateSegments(list: List<SwipeSegment>) {
        segments = list
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        for (seg in segments) {
            linePaint.color = seg.color
            arrowPaint.color = seg.color
            canvas.drawLine(seg.x1, seg.y1, seg.x2, seg.y2, linePaint)

            val angle = atan2((seg.y2 - seg.y1).toDouble(), (seg.x2 - seg.x1).toDouble())
            val headLen = UiKit.dpF(context, 13f)
            val path = Path().apply {
                moveTo(seg.x2, seg.y2)
                lineTo(
                    (seg.x2 - headLen * cos(angle - 0.45)).toFloat(),
                    (seg.y2 - headLen * sin(angle - 0.45)).toFloat()
                )
                lineTo(
                    (seg.x2 - headLen * cos(angle + 0.45)).toFloat(),
                    (seg.y2 - headLen * sin(angle + 0.45)).toFloat()
                )
                close()
            }
            canvas.drawPath(path, arrowPaint)
        }
    }
}

/**
 * Full-screen non-touchable flash indicator showing dispatched click/swipe locations.
 */
class TouchIndicatorOverlayView(context: Context) : View(context) {

    private data class Flash(val points: List<Point2D>, val swipeEnd: Point2D?, val createdAt: Long)

    private val flashes = mutableListOf<Flash>()
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = UiKit.dpF(context, 2.5f)
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = UiKit.dpF(context, 3f)
    }

    fun addFlash(points: List<Point2D>, swipeEnd: Point2D?) {
        val now = System.currentTimeMillis()
        flashes.add(Flash(points, swipeEnd, now))
        if (flashes.size > 20) flashes.removeAt(0)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = System.currentTimeMillis()
        val lifeMs = 300L
        flashes.removeAll { now - it.createdAt > lifeMs }
        for (f in flashes) {
            val progress = ((now - f.createdAt).toFloat() / lifeMs).coerceIn(0f, 1f)
            val alpha = ((1f - progress) * 230).toInt().coerceIn(0, 255)
            dotPaint.color = Color.argb(alpha, 250, 204, 21)
            ringPaint.color = Color.argb(alpha, 56, 189, 248)
            linePaint.color = Color.argb(alpha, 20, 184, 166)

            val rDot = UiKit.dpF(context, 7f)
            val rRing = UiKit.dpF(context, 9f + progress * 18f)
            for (pt in f.points) {
                canvas.drawCircle(pt.x, pt.y, rDot, dotPaint)
                canvas.drawCircle(pt.x, pt.y, rRing, ringPaint)
            }
            if (f.swipeEnd != null && f.points.isNotEmpty()) {
                val s = f.points.first()
                canvas.drawLine(s.x, s.y, f.swipeEnd.x, f.swipeEnd.y, linePaint)
                canvas.drawCircle(f.swipeEnd.x, f.swipeEnd.y, rDot, dotPaint)
            }
        }
        if (flashes.isNotEmpty()) {
            postInvalidateOnAnimation()
        }
    }
}

/**
 * Full-screen gesture capture overlay used by "直接录制" mode.
 */
@SuppressLint("ViewConstructor")
class GestureCaptureCanvasView(
    context: Context,
    private val onGestureRecorded: (startX: Float, startY: Float, endX: Float, endY: Float, durationMs: Long, delaySinceLastMs: Long) -> Unit
) : View(context) {

    private var downX = 0f
    private var downY = 0f
    private var currX = 0f
    private var currY = 0f
    private var downTime = 0L
    private var lastUpTime = 0L
    private var active = false

    private val trail = mutableListOf<Pair<Point2D, Point2D?>>()
    private val trailEndTimes = mutableListOf<Long>()

    fun undoLast() {
        if (trail.isNotEmpty()) {
            trail.removeAt(trail.lastIndex)
        }
        if (trailEndTimes.isNotEmpty()) {
            trailEndTimes.removeAt(trailEndTimes.lastIndex)
        }
        lastUpTime = trailEndTimes.lastOrNull() ?: 0L
        invalidate()
    }

    fun clearAll() {
        trail.clear()
        trailEndTimes.clear()
        lastUpTime = 0L
        active = false
        invalidate()
    }
    private val bgPaint = Paint().apply { color = 0x220F172A }
    private val activePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFACC15.toInt()
        style = Paint.Style.STROKE
        strokeWidth = UiKit.dpF(context, 3.5f)
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xCC38BDF8.toInt()
        style = Paint.Style.FILL
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = UiKit.dpF(context, 12f)
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
                currX = downX
                currY = downY
                downTime = System.currentTimeMillis()
                active = true
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                currX = event.rawX
                currY = event.rawY
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!active) return true
                active = false
                val upTime = System.currentTimeMillis()
                val duration = (upTime - downTime).coerceAtLeast(25L)
                val delay = if (trailEndTimes.isEmpty()) 0L else (downTime - trailEndTimes.last()).coerceIn(0L, 10000L)
                trailEndTimes.add(upTime)
                lastUpTime = upTime
                val dist = hypot((event.rawX - downX).toDouble(), (event.rawY - downY).toDouble())
                val endPt = if (dist >= 25.0) Point2D(event.rawX, event.rawY) else null
                trail.add(Point2D(downX, downY) to endPt)
                onGestureRecorded(downX, downY, event.rawX, event.rawY, duration, delay)
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
        val r = UiKit.dpF(context, 16f)
        trail.forEachIndexed { idx, (start, end) ->
            canvas.drawCircle(start.x, start.y, r, dotPaint)
            canvas.drawText("${idx + 1}", start.x, start.y + labelPaint.textSize * 0.35f, labelPaint)
            if (end != null) {
                canvas.drawLine(start.x, start.y, end.x, end.y, activePaint)
                canvas.drawCircle(end.x, end.y, r * 0.6f, dotPaint)
            }
        }
        if (active) {
            canvas.drawCircle(downX, downY, r, activePaint)
            canvas.drawLine(downX, downY, currX, currY, activePaint)
        }
    }
}

enum class SidebarIconType {
    PLAY,
    STOP,
    STOP_SQUARE,
    ADD_POINT,
    DEL_POINT,
    SETTINGS,
    RECORD,
    HIDE_TARGETS,
    SHOW_TARGETS,
    SAVE_EXIT,
    FOLD_UP,
    UNFOLD_DOWN
}

/**
 * Compact vertical icon + label button drawn with crisp minimalist vector strokes for the floating sidebar.
 */
@SuppressLint("ViewConstructor")
class SidebarIconButton(
    context: Context,
    private var iconType: SidebarIconType,
    private var label: String,
    private var tileBgColor: Int = Color.TRANSPARENT,
    private var iconColor: Int = 0xFFF1F5F9.toInt(),
    private var labelColor: Int = 0xFFE2E8F0.toInt()
) : View(context) {

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = UiKit.dpF(context, 1.8f)
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = UiKit.dpF(context, 10f)
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    private val pressOverlayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x26FFFFFF
    }

    private var morphProgress = if (iconType == SidebarIconType.STOP) 1f else 0f
    private var morphAnimator: ValueAnimator? = null
    private var colorAnimator: ValueAnimator? = null
    private var pressedVisual = false

    fun setPressedVisual(pressed: Boolean) {
        if (pressedVisual != pressed) {
            pressedVisual = pressed
            invalidate()
        }
    }

    fun updateVisual(
        icon: SidebarIconType = this.iconType,
        text: String = this.label,
        bgColor: Int = this.tileBgColor,
        iColor: Int = this.iconColor,
        tColor: Int = this.labelColor
    ) {
        val isPlayPauseTransition =
            (iconType == SidebarIconType.PLAY || iconType == SidebarIconType.STOP) &&
                (icon == SidebarIconType.PLAY || icon == SidebarIconType.STOP)
        iconType = icon
        label = text
        iconColor = iColor
        labelColor = tColor

        if (isPlayPauseTransition) {
            val targetMorph = if (icon == SidebarIconType.STOP) 1f else 0f
            if (morphProgress != targetMorph) {
                morphAnimator?.cancel()
                morphAnimator = ValueAnimator.ofFloat(morphProgress, targetMorph).apply {
                    duration = 240L
                    interpolator = AccelerateDecelerateInterpolator()
                    addUpdateListener {
                        morphProgress = it.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
            }
        }

        if (tileBgColor != bgColor) {
            val fromColor = tileBgColor
            if (fromColor != Color.TRANSPARENT && bgColor != Color.TRANSPARENT) {
                colorAnimator?.cancel()
                colorAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 240L
                    addUpdateListener {
                        tileBgColor = UiKit.blendColor(fromColor, bgColor, it.animatedValue as Float)
                        invalidate()
                    }
                    start()
                }
            } else {
                tileBgColor = bgColor
            }
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val r = UiKit.dpF(context, 10f)
        if (tileBgColor != Color.TRANSPARENT) {
            bgPaint.color = tileBgColor
            canvas.drawRoundRect(0f, 0f, w, h, r, r, bgPaint)
        }
        if (pressedVisual) {
            canvas.drawRoundRect(0f, 0f, w, h, r, r, pressOverlayPaint)
        }

        val cx = w / 2f
        val cy = h * 0.38f
        val u = UiKit.dpF(context, 1f)
        strokePaint.color = iconColor
        fillPaint.color = iconColor
        textPaint.color = labelColor

        when (iconType) {
            SidebarIconType.PLAY, SidebarIconType.STOP -> {
                UiKit.drawPlayPauseMorph(canvas, cx, cy, 7.6f * u, morphProgress, fillPaint)
            }
            SidebarIconType.STOP_SQUARE -> {
                val half = 5.8f * u
                canvas.drawRoundRect(
                    cx - half, cy - half, cx + half, cy + half,
                    2.2f * u, 2.2f * u, fillPaint
                )
            }
            SidebarIconType.ADD_POINT -> {
                // Pointer triangle tilted left + plus sign at top-right (matching reference icon)
                val p = Path().apply {
                    moveTo(cx - 8f * u, cy - 6f * u)
                    lineTo(cx + 1f * u, cy - 3.5f * u)
                    lineTo(cx - 4.5f * u, cy + 7f * u)
                    close()
                }
                canvas.drawPath(p, strokePaint)
                canvas.drawLine(cx + 2f * u, cy - 2f * u, cx + 9f * u, cy - 2f * u, strokePaint)
                canvas.drawLine(cx + 5.5f * u, cy - 5.5f * u, cx + 5.5f * u, cy + 1.5f * u, strokePaint)
            }
            SidebarIconType.DEL_POINT -> {
                val p = Path().apply {
                    moveTo(cx - 8f * u, cy - 6f * u)
                    lineTo(cx + 1f * u, cy - 3.5f * u)
                    lineTo(cx - 4.5f * u, cy + 7f * u)
                    close()
                }
                canvas.drawPath(p, strokePaint)
                canvas.drawLine(cx + 2f * u, cy - 2f * u, cx + 9f * u, cy - 2f * u, strokePaint)
            }
            SidebarIconType.SETTINGS -> {
                // Hexagon nut + center circle
                val r = 8.2f * u
                val hex = Path()
                for (i in 0 until 6) {
                    val ang = Math.toRadians((60 * i - 30).toDouble())
                    val px = (cx + r * cos(ang)).toFloat()
                    val py = (cy + r * sin(ang)).toFloat()
                    if (i == 0) hex.moveTo(px, py) else hex.lineTo(px, py)
                }
                hex.close()
                canvas.drawPath(hex, strokePaint)
                canvas.drawCircle(cx, cy, 3f * u, strokePaint)
            }
            SidebarIconType.RECORD -> {
                // Rounded camcorder body + small right lens/play triangle
                canvas.drawRoundRect(
                    cx - 9f * u, cy - 6f * u, cx + 4.5f * u, cy + 6f * u,
                    2.5f * u, 2.5f * u, strokePaint
                )
                val lens = Path().apply {
                    moveTo(cx + 5f * u, cy - 2.5f * u)
                    lineTo(cx + 9.5f * u, cy - 5f * u)
                    lineTo(cx + 9.5f * u, cy + 5f * u)
                    lineTo(cx + 5f * u, cy + 2.5f * u)
                    close()
                }
                canvas.drawPath(lens, strokePaint)
                val tri = Path().apply {
                    moveTo(cx - 4f * u, cy - 2.8f * u)
                    lineTo(cx + 1f * u, cy)
                    lineTo(cx - 4f * u, cy + 2.8f * u)
                    close()
                }
                canvas.drawPath(tri, fillPaint)
            }
            SidebarIconType.HIDE_TARGETS -> {
                canvas.drawCircle(cx, cy, 7.5f * u, strokePaint)
                canvas.drawCircle(cx, cy, 3.5f * u, strokePaint)
                canvas.drawLine(cx - 8f * u, cy - 8f * u, cx + 8f * u, cy + 8f * u, strokePaint)
            }
            SidebarIconType.SHOW_TARGETS -> {
                canvas.drawCircle(cx, cy, 7.5f * u, strokePaint)
                canvas.drawCircle(cx, cy, 3.5f * u, strokePaint)
                canvas.drawCircle(cx, cy, 1.4f * u, fillPaint)
            }
            SidebarIconType.SAVE_EXIT -> {
                // Power icon: open circle + top vertical stem
                val oval = android.graphics.RectF(cx - 7.5f * u, cy - 6.5f * u, cx + 7.5f * u, cy + 8.5f * u)
                canvas.drawArc(oval, -52f, 284f, false, strokePaint)
                canvas.drawLine(cx, cy - 9f * u, cx, cy - 1.5f * u, strokePaint)
            }
            SidebarIconType.FOLD_UP -> {
                val p = Path().apply {
                    moveTo(cx - 7f * u, cy + 3f * u)
                    lineTo(cx, cy - 4f * u)
                    lineTo(cx + 7f * u, cy + 3f * u)
                }
                canvas.drawPath(p, strokePaint)
            }
            SidebarIconType.UNFOLD_DOWN -> {
                val p = Path().apply {
                    moveTo(cx - 7f * u, cy - 3f * u)
                    lineTo(cx, cy + 4f * u)
                    lineTo(cx + 7f * u, cy - 3f * u)
                }
                canvas.drawPath(p, strokePaint)
            }
        }

        canvas.drawText(label, cx, h - 5.5f * u, textPaint)
    }
}
