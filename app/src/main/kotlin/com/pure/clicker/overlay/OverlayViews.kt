package com.pure.clicker.overlay

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import com.pure.clicker.model.Point2D
import com.pure.clicker.ui.AppleMotion
import com.pure.clicker.ui.UiKit
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Circular draggable target point (for single/double/long/multi/swipe start & end).
 * Drawn directly with crisp anti-aliased vector rings, subtle crosshair notches, and
 * outline-backed subpixel numerals for maximum sharpness on both light and dark screens.
 */
@SuppressLint("ViewConstructor")
class TargetPointView(
    context: Context,
    private var label: String,
    private val accentColor: Int,
    sizePx: Int
) : View(context) {

    private var currentSizePx: Int = sizePx

    private val backFillPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val tintFillPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val outerRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val innerHighlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xAAFFFFFF.toInt()
    }
    private val textStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
        color = 0xD90B1222.toInt()
    }
    private val textFillPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        style = Paint.Style.FILL
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
        color = Color.WHITE
    }

    init {
        updateSize(sizePx)
    }

    fun updateSize(sizePx: Int) {
        currentSizePx = sizePx.coerceAtLeast(16)
        invalidate()
    }

    fun setLabel(text: String) {
        if (label != text) {
            label = text
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat().takeIf { it > 0f } ?: currentSizePx.toFloat()
        val h = height.toFloat().takeIf { it > 0f } ?: currentSizePx.toFloat()
        val cx = w / 2f
        val cy = h / 2f
        val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
        val sizeDp = (minOf(w, h) / density).coerceIn(24f, 64f)

        val ringStroke = (sizeDp * 0.056f * density).coerceIn(UiKit.dpF(context, 1.8f), UiKit.dpF(context, 3.2f))
        val r = (minOf(w, h) / 2f - ringStroke * 0.75f).coerceAtLeast(4f)
        val accentRgb = accentColor and 0x00FFFFFF

        // Crisp translucent dark backing + vibrant accent glass fill so white digits pop over any game/page
        backFillPaint.color = 0x620B1324
        canvas.drawCircle(cx, cy, r, backFillPaint)

        tintFillPaint.color = accentRgb or 0xA8000000.toInt()
        canvas.drawCircle(cx, cy, r, tintFillPaint)

        // Inner crisp white specular hairline ring
        innerHighlightPaint.strokeWidth = UiKit.dpF(context, 1.0f)
        canvas.drawCircle(cx, cy, (r - ringStroke * 0.65f).coerceAtLeast(2f), innerHighlightPaint)

        // Sharp outer accent ring + subtle precision center crosshair ticks
        outerRingPaint.strokeWidth = ringStroke
        outerRingPaint.color = accentColor
        canvas.drawCircle(cx, cy, r, outerRingPaint)

        val tickLen = (r * 0.14f).coerceIn(UiKit.dpF(context, 2.2f), UiKit.dpF(context, 4.2f))
        outerRingPaint.strokeWidth = UiKit.dpF(context, 1.3f)
        outerRingPaint.color = 0xCCFFFFFF.toInt()
        canvas.drawLine(cx, cy - r + ringStroke * 0.5f, cx, cy - r + ringStroke * 0.5f + tickLen, outerRingPaint)
        canvas.drawLine(cx, cy + r - ringStroke * 0.5f - tickLen, cx, cy + r - ringStroke * 0.5f, outerRingPaint)
        canvas.drawLine(cx - r + ringStroke * 0.5f, cy, cx - r + ringStroke * 0.5f + tickLen, cy, outerRingPaint)
        canvas.drawLine(cx + r - ringStroke * 0.5f - tickLen, cy, cx + r - ringStroke * 0.5f, cy, outerRingPaint)

        // Razor-sharp outline-backed numeral (auto-fit so multi-char tags like "2长"/"3-1" never clip)
        val baseSp = (sizeDp * 0.30f).coerceIn(9.5f, 17.5f)
        var textPx = baseSp * density
        textFillPaint.textSize = textPx
        val maxTextW = r * 1.62f
        val measured = textFillPaint.measureText(label)
        if (measured > maxTextW && measured > 0f) {
            textPx = (textPx * (maxTextW / measured)).coerceAtLeast(8.5f * density)
            textFillPaint.textSize = textPx
        }
        textStrokePaint.textSize = textPx
        textStrokePaint.strokeWidth = (textPx * 0.17f).coerceIn(UiKit.dpF(context, 1.8f), UiKit.dpF(context, 3.0f))

        val fm = textFillPaint.fontMetrics
        val baseline = cy - (fm.ascent + fm.descent) / 2f
        canvas.drawText(label, cx, baseline, textStrokePaint)
        canvas.drawText(label, cx, baseline, textFillPaint)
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
        color = (accentColor and 0x00FFFFFF) or 0x3D000000
    }
    private val borderCasingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0x770B1222
        strokeWidth = UiKit.dpF(context, 3.6f)
        strokeCap = Paint.Cap.ROUND
        pathEffect = DashPathEffect(floatArrayOf(UiKit.dpF(context, 8f), UiKit.dpF(context, 5f)), 0f)
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = accentColor
        strokeWidth = UiKit.dpF(context, 2.3f)
        strokeCap = Paint.Cap.ROUND
        pathEffect = DashPathEffect(floatArrayOf(UiKit.dpF(context, 8f), UiKit.dpF(context, 5f)), 0f)
    }
    private val textStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeWidth = UiKit.dpF(context, 2.4f)
        color = 0xD90B1222.toInt()
        textSize = UiKit.dpF(context, 13f)
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        color = Color.WHITE
        textSize = UiKit.dpF(context, 13f)
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val pad = borderCasingPaint.strokeWidth
        val corner = UiKit.dpF(context, 12f)
        canvas.drawRoundRect(pad, pad, width - pad, height - pad, corner, corner, fillPaint)
        canvas.drawRoundRect(pad, pad, width - pad, height - pad, corner, corner, borderCasingPaint)
        canvas.drawRoundRect(pad, pad, width - pad, height - pad, corner, corner, borderPaint)
        val fm = textPaint.fontMetrics
        val baseline = height / 2f - (fm.ascent + fm.descent) / 2f
        canvas.drawText(label, width / 2f, baseline, textStrokePaint)
        canvas.drawText(label, width / 2f, baseline, textPaint)
    }
}

/**
 * Full-screen non-touchable canvas drawing swipe arrows between swipe start & end points.
 */
class SwipeLinesOverlayView(context: Context) : View(context) {

    data class SwipeSegment(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val color: Int)

    private var segments: List<SwipeSegment> = emptyList()

    private val lineCasingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0x880B1222.toInt()
        strokeWidth = UiKit.dpF(context, 4.6f)
        strokeCap = Paint.Cap.ROUND
        pathEffect = DashPathEffect(floatArrayOf(UiKit.dpF(context, 9f), UiKit.dpF(context, 5.5f)), 0f)
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = UiKit.dpF(context, 2.8f)
        strokeCap = Paint.Cap.ROUND
        pathEffect = DashPathEffect(floatArrayOf(UiKit.dpF(context, 9f), UiKit.dpF(context, 5.5f)), 0f)
    }
    private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val arrowPath = Path()
    private val screenLoc = IntArray(2)

    fun updateSegments(list: List<SwipeSegment>) {
        segments = list
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (segments.isEmpty()) return
        getLocationOnScreen(screenLoc)
        val ox = screenLoc[0].toFloat()
        val oy = screenLoc[1].toFloat()
        val headLen = UiKit.dpF(context, 13.5f)
        for (seg in segments) {
            val sx1 = seg.x1 - ox
            val sy1 = seg.y1 - oy
            val sx2 = seg.x2 - ox
            val sy2 = seg.y2 - oy
            linePaint.color = seg.color
            arrowPaint.color = seg.color
            canvas.drawLine(sx1, sy1, sx2, sy2, lineCasingPaint)
            canvas.drawLine(sx1, sy1, sx2, sy2, linePaint)

            val angle = atan2((sy2 - sy1).toDouble(), (sx2 - sx1).toDouble())
            arrowPath.reset()
            arrowPath.moveTo(sx2, sy2)
            arrowPath.lineTo(
                (sx2 - headLen * cos(angle - 0.45)).toFloat(),
                (sy2 - headLen * sin(angle - 0.45)).toFloat()
            )
            arrowPath.lineTo(
                (sx2 - headLen * cos(angle + 0.45)).toFloat(),
                (sy2 - headLen * sin(angle + 0.45)).toFloat()
            )
            arrowPath.close()
            canvas.drawPath(arrowPath, arrowPaint)
        }
    }
}

/**
 * Full-screen non-touchable flash indicator showing dispatched click/swipe locations.
 */
class TouchIndicatorOverlayView(context: Context) : View(context) {

    private data class Flash(val points: List<Point2D>, val swipeEnd: Point2D?, val createdAt: Long)

    private val flashes = mutableListOf<Flash>()
    private val screenLoc = IntArray(2)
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
        val now = android.os.SystemClock.uptimeMillis()
        flashes.add(Flash(points, swipeEnd, now))
        if (flashes.size > 20) flashes.removeAt(0)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = android.os.SystemClock.uptimeMillis()
        val lifeMs = 300L
        flashes.removeAll { now - it.createdAt > lifeMs }
        if (flashes.isEmpty()) return
        getLocationOnScreen(screenLoc)
        val ox = screenLoc[0].toFloat()
        val oy = screenLoc[1].toFloat()
        for (f in flashes) {
            val progress = ((now - f.createdAt).toFloat() / lifeMs).coerceIn(0f, 1f)
            val alpha = ((1f - progress) * 230).toInt().coerceIn(0, 255)
            dotPaint.color = Color.argb(alpha, 250, 204, 21)
            ringPaint.color = Color.argb(alpha, 56, 189, 248)
            linePaint.color = Color.argb(alpha, 20, 184, 166)

            val rDot = UiKit.dpF(context, 7f)
            val rRing = UiKit.dpF(context, 9f + progress * 18f)
            for (pt in f.points) {
                canvas.drawCircle(pt.x - ox, pt.y - oy, rDot, dotPaint)
                canvas.drawCircle(pt.x - ox, pt.y - oy, rRing, ringPaint)
            }
            if (f.swipeEnd != null && f.points.isNotEmpty()) {
                val s = f.points.first()
                canvas.drawLine(s.x - ox, s.y - oy, f.swipeEnd.x - ox, f.swipeEnd.y - oy, linePaint)
                canvas.drawCircle(f.swipeEnd.x - ox, f.swipeEnd.y - oy, rDot, dotPaint)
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

    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var downX = 0f
    private var downY = 0f
    private var currX = 0f
    private var currY = 0f
    private var downTime = 0L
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
        if (trailEndTimes.isNotEmpty()) {
            // Re-anchor remaining last step's end timestamp to monotonic now so re-recording doesn't bake in undo UI time
            trailEndTimes[trailEndTimes.lastIndex] = android.os.SystemClock.uptimeMillis()
        }
        invalidate()
    }

    fun advanceLastEndTime(deltaMs: Long) {
        if (deltaMs <= 0L || trailEndTimes.isEmpty()) return
        trailEndTimes[trailEndTimes.lastIndex] = trailEndTimes[trailEndTimes.lastIndex] + deltaMs
    }

    fun clearAll() {
        trail.clear()
        trailEndTimes.clear()
        activePointerId = MotionEvent.INVALID_POINTER_ID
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
        color = 0xE60284C7.toInt()
        style = Paint.Style.FILL
    }
    private val dotRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = UiKit.dpF(context, 1.8f)
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        color = Color.WHITE
        textSize = UiKit.dpF(context, 13f)
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = event.getPointerId(0)
                downX = event.rawX
                downY = event.rawY
                currX = downX
                currY = downY
                downTime = android.os.SystemClock.uptimeMillis()
                active = true
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!active || activePointerId == MotionEvent.INVALID_POINTER_ID) return true
                val idx = event.findPointerIndex(activePointerId)
                if (idx < 0) return true
                getLocationOnScreen(screenLoc)
                currX = if (idx == 0) event.rawX else event.getX(idx) + screenLoc[0]
                currY = if (idx == 0) event.rawY else event.getY(idx) + screenLoc[1]
                invalidate()
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                // If the primary tracked finger lifts while a second finger is still resting, finalize the tracked stroke cleanly
                if (active && event.getPointerId(event.actionIndex) == activePointerId) {
                    val idx = event.actionIndex
                    getLocationOnScreen(screenLoc)
                    val endX = if (idx == 0) event.rawX else event.getX(idx) + screenLoc[0]
                    val endY = if (idx == 0) event.rawY else event.getY(idx) + screenLoc[1]
                    finalizeRecordedStroke(endX, endY)
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                // Never record cancelled system gestures (e.g. edge back swipe or status bar pull)
                activePointerId = MotionEvent.INVALID_POINTER_ID
                if (active) {
                    active = false
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (!active) {
                    activePointerId = MotionEvent.INVALID_POINTER_ID
                    return true
                }
                finalizeRecordedStroke(event.rawX, event.rawY)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun finalizeRecordedStroke(endX: Float, endY: Float) {
        active = false
        activePointerId = MotionEvent.INVALID_POINTER_ID
        val upTime = android.os.SystemClock.uptimeMillis()
        val duration = (upTime - downTime).coerceAtLeast(25L)
        val delay = if (trailEndTimes.isEmpty()) 0L else (downTime - trailEndTimes.last()).coerceIn(0L, 10000L)
        trailEndTimes.add(upTime)
        val dist = hypot((endX - downX).toDouble(), (endY - downY).toDouble())
        val endPt = if (dist >= 25.0) Point2D(endX, endY) else null
        trail.add(Point2D(downX, downY) to endPt)
        onGestureRecorded(downX, downY, endX, endY, duration, delay)
        invalidate()
    }

    private val screenLoc = IntArray(2)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
        getLocationOnScreen(screenLoc)
        val ox = screenLoc[0].toFloat()
        val oy = screenLoc[1].toFloat()
        val r = UiKit.dpF(context, 16f)
        val headLen = UiKit.dpF(context, 11f)
        trail.forEachIndexed { idx, (start, end) ->
            val sx = start.x - ox
            val sy = start.y - oy
            if (end != null) {
                val ex = end.x - ox
                val ey = end.y - oy
                canvas.drawLine(sx, sy, ex, ey, activePaint)
                canvas.drawCircle(ex, ey, r * 0.55f, dotPaint)
                val angle = atan2((ey - sy).toDouble(), (ex - sx).toDouble())
                canvas.drawLine(
                    ex, ey,
                    (ex - headLen * cos(angle - 0.50)).toFloat(),
                    (ey - headLen * sin(angle - 0.50)).toFloat(),
                    activePaint
                )
                canvas.drawLine(
                    ex, ey,
                    (ex - headLen * cos(angle + 0.50)).toFloat(),
                    (ey - headLen * sin(angle + 0.50)).toFloat(),
                    activePaint
                )
            }
            // Draw start circle & step number ON TOP of swipe trail so digits stay crisp and unobstructed
            canvas.drawCircle(sx, sy, r, dotPaint)
            canvas.drawCircle(sx, sy, r, dotRimPaint)
            val fm = labelPaint.fontMetrics
            canvas.drawText("${idx + 1}", sx, sy - (fm.ascent + fm.descent) / 2f, labelPaint)
        }
        if (active) {
            val sx = downX - ox
            val sy = downY - oy
            val cx = currX - ox
            val cy = currY - oy
            canvas.drawLine(sx, sy, cx, cy, activePaint)
            canvas.drawCircle(sx, sy, r, activePaint)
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
    UNFOLD_DOWN,
    FOLD_LEFT,
    UNFOLD_RIGHT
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
    private var iconColor: Int = Color.WHITE,
    private var labelColor: Int = 0xFFF1F5F9.toInt()
) : View(context) {

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply { style = Paint.Style.FILL }
    private val glassSheenPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply { style = Paint.Style.FILL }
    private val glassRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = UiKit.dpF(context, 1.2f)
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = UiKit.dpF(context, 1.78f)
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply { style = Paint.Style.FILL }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        textSize = UiKit.dpF(context, 10.2f)
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    private val pressOverlayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x24FFFFFF
    }
    private val tmpRect = RectF()
    private val clipPath = Path()

    private var morphProgress = if (iconType == SidebarIconType.STOP) 1f else 0f
    private var targetMorph = morphProgress
    private var targetBgColor = tileBgColor
    private var morphAnimator: ValueAnimator? = null
    private var colorAnimator: ValueAnimator? = null
    private var pressedVisual = false

    override fun onDetachedFromWindow() {
        morphAnimator?.cancel()
        colorAnimator?.cancel()
        super.onDetachedFromWindow()
    }

    fun setPressedVisual(pressed: Boolean) {
        if (pressedVisual != pressed) {
            pressedVisual = pressed
            invalidate()
        }
    }

    fun updateVisual(
        icon: SidebarIconType = this.iconType,
        text: String = this.label,
        bgColor: Int = this.targetBgColor,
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
            val nextMorph = if (icon == SidebarIconType.STOP) 1f else 0f
            if (nextMorph != targetMorph) {
                targetMorph = nextMorph
                morphAnimator?.cancel()
                val dur = AppleMotion.effectiveDuration(context, AppleMotion.DURATION_MICRO_MS)
                if (dur <= 0L) {
                    morphProgress = nextMorph
                } else {
                    morphAnimator = ValueAnimator.ofFloat(morphProgress, nextMorph).apply {
                        duration = dur
                        interpolator = AppleMotion.appleCurve()
                        addUpdateListener {
                            morphProgress = it.animatedValue as Float
                            invalidate()
                        }
                        start()
                    }
                }
            }
        }

        if (bgColor != targetBgColor) {
            targetBgColor = bgColor
            val fromColor = tileBgColor
            val dur = AppleMotion.effectiveDuration(context, AppleMotion.DURATION_MICRO_MS)
            if (dur > 0L && fromColor != Color.TRANSPARENT && bgColor != Color.TRANSPARENT) {
                colorAnimator?.cancel()
                colorAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = dur
                    interpolator = AppleMotion.appleCurve()
                    addUpdateListener {
                        tileBgColor = UiKit.blendColor(fromColor, bgColor, it.animatedValue as Float)
                        invalidate()
                    }
                    start()
                }
            } else {
                colorAnimator?.cancel()
                tileBgColor = bgColor
            }
        }
        invalidate()
    }

    private var cachedShaderW = 0
    private var cachedShaderH = 0
    private var cachedShaderColor = Color.TRANSPARENT

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val u = UiKit.dpF(context, 1f)
        val isFilledTile = tileBgColor != Color.TRANSPARENT
        val isCompactTile = w < 46f * u || h < 40f * u
        // Concentric inner corner radius matching outer rail radius - rail padding:
        // Portrait vertical (52x50): 13 + 5 = 18dp | Horizontal landscape (48x46): 12 + 5 = 17dp | Compact vertical (46x40): 11 + 4 = 15dp
        val r = when {
            isFilledTile -> when {
                w >= 50.5f * u -> 13f * u
                w >= 46.5f * u -> 12f * u
                else -> 11f * u
            }
            else -> if (isCompactTile) 9f * u else 11f * u
        }

        if (isFilledTile) {
            if (cachedShaderW != width || cachedShaderH != height || cachedShaderColor != tileBgColor) {
                cachedShaderW = width
                cachedShaderH = height
                cachedShaderColor = tileBgColor
                val topTint = UiKit.blendColor(tileBgColor, Color.WHITE, 0.14f)
                val botTint = UiKit.blendColor(tileBgColor, Color.BLACK, 0.16f)
                bgPaint.shader = LinearGradient(0f, 0f, 0f, h, topTint, botTint, Shader.TileMode.CLAMP)
                glassSheenPaint.shader = RadialGradient(
                    w * 0.5f, -h * 0.18f, w * 0.82f,
                    intArrayOf(0x3EFFFFFF, 0x10FFFFFF, 0x00FFFFFF),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP
                )
                glassRimPaint.shader = LinearGradient(
                    0f, 0f, 0f, h,
                    0x60FFFFFF, 0x1CFFFFFF,
                    Shader.TileMode.CLAMP
                )
            }
            // Liquid Glass 3D squircle preserving exact button color with lush depth + refined specular sheen
            tmpRect.set(0f, 0f, w, h)
            canvas.drawRoundRect(tmpRect, r, r, bgPaint)

            // Clipped upper liquid-glass specular dome (glossy without chalky washout)
            canvas.save()
            clipPath.reset()
            clipPath.addRoundRect(tmpRect, r, r, Path.Direction.CW)
            canvas.clipPath(clipPath)
            canvas.drawRect(0f, 0f, w, h * 0.54f, glassSheenPaint)
            canvas.restore()

            // Crisp hairline frosted glass rim (top brighter, bottom softer)
            val inset = glassRimPaint.strokeWidth / 2f
            canvas.drawRoundRect(inset, inset, w - inset, h - inset, r - inset, r - inset, glassRimPaint)
        }
        if (pressedVisual) {
            canvas.drawRoundRect(0f, 0f, w, h, r, r, pressOverlayPaint)
        }

        val cx = w / 2f
        val isFoldToggle = iconType == SidebarIconType.FOLD_UP ||
            iconType == SidebarIconType.UNFOLD_DOWN ||
            iconType == SidebarIconType.FOLD_LEFT ||
            iconType == SidebarIconType.UNFOLD_RIGHT
        val s = when {
            isFilledTile -> minOf(w / (52f * u), h / (50f * u)).coerceIn(0.78f, 1.0f)
            isFoldToggle -> minOf(w / (42f * u), h / (36f * u)).coerceIn(0.80f, 1.0f)
            else -> minOf(w / (46f * u), h / (42f * u)).coerceIn(0.75f, 1.0f)
        }
        val cy = when {
            isFilledTile -> h * 0.35f
            isFoldToggle -> h * 0.34f
            else -> h * 0.35f
        }
        strokePaint.color = iconColor
        strokePaint.strokeWidth = when (iconType) {
            SidebarIconType.SETTINGS -> (1.58f * s).coerceAtLeast(1.30f) * u
            SidebarIconType.FOLD_UP, SidebarIconType.UNFOLD_DOWN,
            SidebarIconType.FOLD_LEFT, SidebarIconType.UNFOLD_RIGHT -> (1.75f * s).coerceAtLeast(1.42f) * u
            else -> (1.75f * s).coerceAtLeast(1.40f) * u
        }
        fillPaint.color = iconColor
        textPaint.color = labelColor
        textPaint.textSize = when {
            isFilledTile -> (10.6f * s).coerceAtLeast(8.8f) * u
            label.length >= 4 -> (9.2f * s).coerceAtLeast(7.8f) * u
            isFoldToggle -> (9.4f * s).coerceAtLeast(8.0f) * u
            else -> (9.8f * s).coerceAtLeast(8.3f) * u
        }
        if (label.isNotEmpty()) {
            val maxTextW = (w - 6f * u).coerceAtLeast(16f * u)
            val measured = textPaint.measureText(label)
            if (measured > maxTextW) {
                textPaint.textSize = (textPaint.textSize * (maxTextW / measured)).coerceAtLeast(7.2f * u)
            }
        }

        val su = u * s
        when (iconType) {
            SidebarIconType.PLAY, SidebarIconType.STOP -> {
                UiKit.drawPlayPauseMorph(canvas, cx, cy, 8.2f * su, morphProgress, fillPaint)
            }
            SidebarIconType.STOP_SQUARE -> {
                val half = 5.6f * su
                canvas.drawRoundRect(
                    cx - half, cy - half, cx + half, cy + half,
                    2.4f * su, 2.4f * su, fillPaint
                )
            }
            SidebarIconType.ADD_POINT -> {
                // Apple SF-Symbols plus.circle (⊕)
                canvas.drawCircle(cx, cy, 7.2f * su, strokePaint)
                canvas.drawLine(cx - 3.3f * su, cy, cx + 3.3f * su, cy, strokePaint)
                canvas.drawLine(cx, cy - 3.3f * su, cx, cy + 3.3f * su, strokePaint)
            }
            SidebarIconType.DEL_POINT -> {
                // Apple SF-Symbols minus.circle (⊖)
                canvas.drawCircle(cx, cy, 7.2f * su, strokePaint)
                canvas.drawLine(cx - 3.3f * su, cy, cx + 3.3f * su, cy, strokePaint)
            }
            SidebarIconType.SETTINGS -> {
                // Apple SF-Symbols 8-tooth gearshape
                val innerR = 2.8f * su
                val baseR = 5.4f * su
                val tipR = 7.4f * su
                val gear = Path()
                val steps = 16
                for (i in 0 until steps) {
                    val ang = Math.toRadians(i * (360.0 / steps) - 90.0)
                    val rad = if (i % 2 == 0) tipR else baseR
                    val px = (cx + rad * cos(ang)).toFloat()
                    val py = (cy + rad * sin(ang)).toFloat()
                    if (i == 0) gear.moveTo(px, py) else gear.lineTo(px, py)
                }
                gear.close()
                canvas.drawPath(gear, strokePaint)
                canvas.drawCircle(cx, cy, innerR, strokePaint)
            }
            SidebarIconType.RECORD -> {
                // Apple SF-Symbols sleek rounded video camera with centered play glyph
                canvas.drawRoundRect(
                    cx - 7.8f * su, cy - 4.8f * su, cx + 3.6f * su, cy + 4.8f * su,
                    2.6f * su, 2.6f * su, strokePaint
                )
                val lens = Path().apply {
                    moveTo(cx + 4.0f * su, cy - 2.0f * su)
                    lineTo(cx + 7.8f * su, cy - 4.1f * su)
                    lineTo(cx + 7.8f * su, cy + 4.1f * su)
                    lineTo(cx + 4.0f * su, cy + 2.0f * su)
                    close()
                }
                canvas.drawPath(lens, strokePaint)
                val tri = Path().apply {
                    moveTo(cx - 3.4f * su, cy - 2.2f * su)
                    lineTo(cx + 0.6f * su, cy)
                    lineTo(cx - 3.4f * su, cy + 2.2f * su)
                    close()
                }
                canvas.drawPath(tri, fillPaint)
            }
            SidebarIconType.HIDE_TARGETS -> {
                // Apple SF-Symbols eye.slash (almond eye + pupil + clean diagonal slash)
                val eye = Path().apply {
                    moveTo(cx - 8.2f * su, cy)
                    quadTo(cx, cy - 6.8f * su, cx + 8.2f * su, cy)
                    quadTo(cx, cy + 6.8f * su, cx - 8.2f * su, cy)
                }
                canvas.drawPath(eye, strokePaint)
                canvas.drawCircle(cx, cy, 2.5f * su, strokePaint)
                canvas.drawLine(cx - 6.8f * su, cy - 6.4f * su, cx + 6.8f * su, cy + 6.4f * su, strokePaint)
            }
            SidebarIconType.SHOW_TARGETS -> {
                // Apple SF-Symbols open eye
                val eye = Path().apply {
                    moveTo(cx - 8.2f * su, cy)
                    quadTo(cx, cy - 6.8f * su, cx + 8.2f * su, cy)
                    quadTo(cx, cy + 6.8f * su, cx - 8.2f * su, cy)
                }
                canvas.drawPath(eye, strokePaint)
                canvas.drawCircle(cx, cy, 2.7f * su, strokePaint)
                canvas.drawCircle(cx, cy, 1.1f * su, fillPaint)
            }
            SidebarIconType.SAVE_EXIT -> {
                // Apple SF-Symbols power
                tmpRect.set(cx - 6.6f * su, cy - 5.6f * su, cx + 6.6f * su, cy + 7.6f * su)
                canvas.drawArc(tmpRect, -50f, 280f, false, strokePaint)
                canvas.drawLine(cx, cy - 8.0f * su, cx, cy - 1.2f * su, strokePaint)
            }
            SidebarIconType.FOLD_UP -> {
                // Quiet minimalist Apple chevron.up
                val p = Path().apply {
                    moveTo(cx - 4.6f * su, cy + 2.2f * su)
                    lineTo(cx, cy - 2.4f * su)
                    lineTo(cx + 4.6f * su, cy + 2.2f * su)
                }
                canvas.drawPath(p, strokePaint)
            }
            SidebarIconType.UNFOLD_DOWN -> {
                // Quiet minimalist Apple chevron.down
                val p = Path().apply {
                    moveTo(cx - 4.6f * su, cy - 2.2f * su)
                    lineTo(cx, cy + 2.4f * su)
                    lineTo(cx + 4.6f * su, cy - 2.2f * su)
                }
                canvas.drawPath(p, strokePaint)
            }
            SidebarIconType.FOLD_LEFT -> {
                // Sleek Apple chevron.left for horizontal landscape bar collapse
                val p = Path().apply {
                    moveTo(cx + 2.4f * su, cy - 5.2f * su)
                    lineTo(cx - 2.6f * su, cy)
                    lineTo(cx + 2.4f * su, cy + 5.2f * su)
                }
                canvas.drawPath(p, strokePaint)
            }
            SidebarIconType.UNFOLD_RIGHT -> {
                // Sleek Apple chevron.right for horizontal landscape bar expand
                val p = Path().apply {
                    moveTo(cx - 2.4f * su, cy - 5.2f * su)
                    lineTo(cx + 2.6f * su, cy)
                    lineTo(cx - 2.4f * su, cy + 5.2f * su)
                }
                canvas.drawPath(p, strokePaint)
            }
        }

        val textBaselineY = when {
            isFilledTile -> h - (8.0f * s).coerceAtLeast(5.8f) * u
            isFoldToggle -> h - (if (h < 34f * u) 3.8f else 5.8f) * u
            else -> h - (if (h < 38f * u) 3.6f else 5.4f) * u
        }
        canvas.drawText(label, cx, textBaselineY, textPaint)
    }
}

/**
 * Hardware-accelerated pill container for the floating control bar.
 *
 * Animates expand/collapse strictly via GPU-composited pill extent + rounded clip path
 * without resizing the WindowManager Surface per frame, eliminating SurfaceFlinger
 * relayoutWindow jank.
 */
internal class CollapsiblePillLayout(context: Context) : LinearLayout(context) {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0x52FFFFFF
        strokeWidth = UiKit.dpF(context, 1f).coerceAtLeast(1f)
    }
    private val pillRect = RectF()
    private val strokeRect = RectF()
    private val clipPath = Path()

    private var cornerRadiusPx: Float = UiKit.dpF(context, 18f)
    private var animatedExtentPx: Float = -1f
    private var cachedShaderHeight: Int = -1

    init {
        setWillNotDraw(false)
        clipChildren = true
        clipToPadding = false
    }

    fun setPillCornerRadiusPx(radiusPx: Float) {
        if (cornerRadiusPx != radiusPx) {
            cornerRadiusPx = radiusPx
            invalidate()
        }
    }

    /**
     * During expand/collapse animation pass >= 0f (width in HORIZONTAL mode, height in VERTICAL mode)
     * to draw and clip the glass pill smoothly; pass < 0f when idle to use full view bounds.
     */
    fun setAnimatedExtentPx(extentPx: Float) {
        if (animatedExtentPx != extentPx) {
            animatedExtentPx = extentPx
            invalidate()
        }
    }

    private fun currentDrawBounds(): Pair<Float, Float> {
        val fullW = width.toFloat()
        val fullH = height.toFloat()
        if (animatedExtentPx < 0f) return fullW to fullH
        return if (orientation == HORIZONTAL) {
            animatedExtentPx.coerceIn(0f, fullW) to fullH
        } else {
            fullW to animatedExtentPx.coerceIn(0f, fullH)
        }
    }

    override fun onDraw(canvas: Canvas) {
        val (drawW, drawH) = currentDrawBounds()
        if (drawW <= 0f || drawH <= 0f) return
        val shaderH = height.coerceAtLeast(1)
        if (cachedShaderHeight != shaderH) {
            cachedShaderHeight = shaderH
            fillPaint.shader = LinearGradient(
                0f, 0f, 0f, shaderH.toFloat(),
                0xF5111B30.toInt(),
                0xF20A1120.toInt(),
                Shader.TileMode.CLAMP
            )
        }
        val r = cornerRadiusPx.coerceAtMost(minOf(drawW, drawH) * 0.5f)
        pillRect.set(0f, 0f, drawW, drawH)
        canvas.drawRoundRect(pillRect, r, r, fillPaint)

        val inset = strokePaint.strokeWidth * 0.5f
        strokeRect.set(inset, inset, (drawW - inset).coerceAtLeast(inset), (drawH - inset).coerceAtLeast(inset))
        val sr = (r - inset).coerceAtLeast(0f)
        canvas.drawRoundRect(strokeRect, sr, sr, strokePaint)
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (animatedExtentPx >= 0f) {
            val (drawW, drawH) = currentDrawBounds()
            if (drawW <= 0f || drawH <= 0f) return
            val r = cornerRadiusPx.coerceAtMost(minOf(drawW, drawH) * 0.5f)
            pillRect.set(0f, 0f, drawW, drawH)
            clipPath.reset()
            clipPath.addRoundRect(pillRect, r, r, Path.Direction.CW)
            val saveCount = canvas.save()
            canvas.clipPath(clipPath)
            super.dispatchDraw(canvas)
            canvas.restoreToCount(saveCount)
        } else {
            super.dispatchDraw(canvas)
        }
    }
}
