package com.pure.clicker.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Apple-style interactive "滑动修改坐标点大小" card featuring:
 * - Real-time scaling crosshair target preview ("1") on the top right
 * - Precision notched slider with hollow-center blue thumb
 * - Tappable "小 / 默认 / 大" preset labels underneath
 */
@SuppressLint("ViewConstructor")
class MarkerSizeControlView(
    context: Context,
    initialSizeDp: Int = DEFAULT_SIZE_DP,
    private val darkMode: Boolean = false,
    private val compact: Boolean = false,
    private val onSizeChanged: (Int) -> Unit = {}
) : LinearLayout(context) {

    var currentSizeDp: Int = initialSizeDp.coerceIn(MIN_SIZE_DP, MAX_SIZE_DP)
        private set

    private val valueBadgeTv: TextView
    private val previewView: CrosshairPreviewView
    private val sliderView: NotchedAppleSliderView
    private val labelSmall: TextView
    private val labelDefault: TextView
    private val labelLarge: TextView

    init {
        orientation = VERTICAL
        val padH = UiKit.dp(context, if (compact) 12 else 16)
        val padV = UiKit.dp(context, if (compact) 8 else 14)
        setPadding(padH, padV, padH, padV)

        if (darkMode) {
            background = UiKit.roundedBg(0xFF1A263C.toInt(), UiKit.dpF(context, 16f), UiKit.dp(context, 1), 0x24FFFFFF)
        } else {
            background = UiKit.roundedBg(UiKit.IOS_CARD, UiKit.dpF(context, 20f), UiKit.dp(context, 1), 0xCCF0F4F9.toInt())
            UiKit.applySoftShadow(this, elevationDp = 4f, shadowTint = 0xFF94A3B8.toInt())
        }

        val primaryText = if (darkMode) UiKit.TEXT_PRIMARY else 0xFF4B5563.toInt()
        val secondaryText = if (darkMode) 0xFF94A3B8.toInt() else UiKit.IOS_TEXT_SECONDARY
        val activeColor = if (darkMode) 0xFF38BDF8.toInt() else UiKit.IOS_BLUE

        // 1. Header row: Title + live dp badge on left, scaling crosshair target preview on right
        val topRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val leftTitleCol = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleTv = TextView(context).apply {
            text = "滑动修改坐标点大小"
            textSize = if (compact) 13f else 15.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(primaryText)
        }
        valueBadgeTv = TextView(context).apply {
            textSize = if (compact) 11f else 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(activeColor)
            background = UiKit.roundedBg(
                if (darkMode) 0x2638BDF8 else UiKit.IOS_BLUE_LIGHT,
                UiKit.dpF(context, 99f)
            )
            setPadding(UiKit.dp(context, 8), UiKit.dp(context, 2), UiKit.dp(context, 8), UiKit.dp(context, 2))
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginStart = UiKit.dp(context, 8)
            }
        }
        leftTitleCol.addView(titleTv)
        leftTitleCol.addView(valueBadgeTv)

        val previewBoxPx = UiKit.dp(context, 74)
        previewView = CrosshairPreviewView(context, darkMode).apply {
            layoutParams = LayoutParams(previewBoxPx, previewBoxPx)
        }

        topRow.addView(leftTitleCol)
        topRow.addView(previewView)
        addView(topRow)

        // 2. Precision Notched Slider
        sliderView = NotchedAppleSliderView(context, darkMode) { newDp ->
            if (newDp != currentSizeDp) {
                currentSizeDp = newDp
                refreshVisuals()
                onSizeChanged(newDp)
            }
        }.apply {
            layoutParams = LayoutParams(
                LayoutParams.MATCH_PARENT,
                UiKit.dp(context, if (compact) 30 else 36)
            ).apply {
                topMargin = UiKit.dp(context, if (compact) 2 else 6)
            }
        }
        addView(sliderView)

        // 3. Bottom labels: 小 | 默认 | 大 (each tappable for 1-tap preset!)
        val labelsRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, UiKit.dp(context, 2), 0, 0)
        }
        fun makePresetLabel(text: String, gravity: Int, targetDp: Int): TextView = TextView(context).apply {
            this.text = text
            textSize = if (compact) 11.5f else 13f
            this.gravity = gravity
            setTextColor(secondaryText)
            setPadding(UiKit.dp(context, 2), UiKit.dp(context, 4), UiKit.dp(context, 2), UiKit.dp(context, 2))
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { setSizeDp(targetDp, notify = true) }
        }
        labelSmall = makePresetLabel("小", Gravity.START, MIN_SIZE_DP)
        labelDefault = makePresetLabel("默认", Gravity.CENTER, DEFAULT_SIZE_DP)
        labelLarge = makePresetLabel("大", Gravity.END, MAX_SIZE_DP)
        labelsRow.addView(labelSmall)
        labelsRow.addView(labelDefault)
        labelsRow.addView(labelLarge)
        addView(labelsRow)

        refreshVisuals()
    }

    fun setSizeDp(sizeDp: Int, notify: Boolean = false) {
        val clamped = sizeDp.coerceIn(MIN_SIZE_DP, MAX_SIZE_DP)
        currentSizeDp = clamped
        sliderView.setValueDp(clamped)
        refreshVisuals()
        if (notify) onSizeChanged(clamped)
    }

    private fun refreshVisuals() {
        valueBadgeTv.text = "${currentSizeDp} dp"
        previewView.setPreviewSizeDp(currentSizeDp, compact)
        sliderView.setValueDp(currentSizeDp)

        val muted = if (darkMode) 0xFF94A3B8.toInt() else UiKit.IOS_TEXT_SECONDARY
        val active = if (darkMode) 0xFF38BDF8.toInt() else UiKit.IOS_BLUE
        labelSmall.setTextColor(if (currentSizeDp <= MIN_SIZE_DP + 2) active else muted)
        labelSmall.typeface = if (currentSizeDp <= MIN_SIZE_DP + 2) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        labelDefault.setTextColor(if (abs(currentSizeDp - DEFAULT_SIZE_DP) <= 1) active else muted)
        labelDefault.typeface = if (abs(currentSizeDp - DEFAULT_SIZE_DP) <= 1) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        labelLarge.setTextColor(if (currentSizeDp >= MAX_SIZE_DP - 2) active else muted)
        labelLarge.typeface = if (currentSizeDp >= MAX_SIZE_DP - 2) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }

    /**
     * Live scaling crosshair target preview ("1") matching the reference card.
     */
    @SuppressLint("ViewConstructor")
    private class CrosshairPreviewView(
        context: Context,
        private val darkMode: Boolean
    ) : View(context) {
        private var sizeDp = DEFAULT_SIZE_DP
        private var scaleFactor = 1f

        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = if (darkMode) 0x3338BDF8 else 0xFFF5F7FA.toInt()
        }
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = UiKit.dpF(context, 2.35f)
            color = if (darkMode) 0xFF38BDF8.toInt() else 0xFF334155.toInt()
        }
        private val numPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
            color = if (darkMode) Color.WHITE else 0xFF0F172A.toInt()
        }

        fun setPreviewSizeDp(dpVal: Int, compact: Boolean) {
            sizeDp = dpVal.coerceIn(MIN_SIZE_DP, MAX_SIZE_DP)
            // Exact 1:1 physical dp diameter matching the real floating TargetPointView on screen
            scaleFactor = 1.0f
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val tickLen = UiKit.dpF(context, 3.4f)
            val maxR = minOf(width, height) / 2f - tickLen - UiKit.dpF(context, 1.5f)
            val rawR = (UiKit.dpF(context, sizeDp.toFloat()) * scaleFactor) / 2f
            val r = rawR.coerceIn(UiKit.dpF(context, 10f), maxR)

            canvas.drawCircle(cx, cy, r, fillPaint)
            canvas.drawCircle(cx, cy, r, ringPaint)

            // 4 crisp cardinal crosshair notches matching reference preview
            canvas.drawLine(cx, cy - r - tickLen, cx, cy - r, ringPaint)
            canvas.drawLine(cx, cy + r, cx, cy + r + tickLen, ringPaint)
            canvas.drawLine(cx - r - tickLen, cy, cx - r, cy, ringPaint)
            canvas.drawLine(cx + r, cy, cx + r + tickLen, cy, ringPaint)

            numPaint.textSize = (r * 0.85f).coerceIn(UiKit.dpF(context, 9f), UiKit.dpF(context, 17f))
            val fm = numPaint.fontMetrics
            val baseline = cy - (fm.ascent + fm.descent) / 2f
            canvas.drawText("1", cx, baseline, numPaint)
        }
    }

    /**
     * Precision notched slider with hollow-center blue thumb ring.
     */
    @SuppressLint("ViewConstructor")
    private class NotchedAppleSliderView(
        context: Context,
        private val darkMode: Boolean,
        private val onChange: (Int) -> Unit
    ) : View(context) {

        private var valueDp = DEFAULT_SIZE_DP
        private var dragging = false

        private val inactiveTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = if (darkMode) 0xFF334155.toInt() else 0xFFE5EAF2.toInt()
        }
        private val activeTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = if (darkMode) 0xFF38BDF8.toInt() else 0xFF4794E8.toInt()
        }
        private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = if (darkMode) 0xCC0F172A.toInt() else 0xE6FFFFFF.toInt()
        }
        private val thumbOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = if (darkMode) 0xFF38BDF8.toInt() else 0xFF4794E8.toInt()
        }
        private val thumbInnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.WHITE
        }
        private val thumbHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = if (darkMode) 0x3838BDF8 else 0x2E007AFF
        }

        fun setValueDp(dpVal: Int) {
            val clamped = dpVal.coerceIn(MIN_SIZE_DP, MAX_SIZE_DP)
            if (valueDp != clamped) {
                valueDp = clamped
                invalidate()
            }
        }

        private fun padX(): Float = UiKit.dpF(context, 13f)

        private fun updateFromTouchX(x: Float) {
            val left = padX()
            val right = (width - padX()).coerceAtLeast(left + 1f)
            val frac = ((x - left) / (right - left)).coerceIn(0f, 1f)
            var next = MIN_SIZE_DP + (frac * (MAX_SIZE_DP - MIN_SIZE_DP)).roundToInt()
            // Gentle tactile detent at default (44dp)
            if (abs(next - DEFAULT_SIZE_DP) <= 1) next = DEFAULT_SIZE_DP
            if (next != valueDp) {
                valueDp = next
                invalidate()
                onChange(next)
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    dragging = true
                    updateFromTouchX(event.x)
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    updateFromTouchX(event.x)
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    parent?.requestDisallowInterceptTouchEvent(false)
                    dragging = false
                    invalidate()
                    return true
                }
            }
            return super.onTouchEvent(event)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val cy = height / 2f
            val left = padX()
            val right = (w - padX()).coerceAtLeast(left + 1f)
            val trackH = UiKit.dpF(context, 3.6f)
            val trackR = trackH / 2f
            val frac = (valueDp - MIN_SIZE_DP).toFloat() / (MAX_SIZE_DP - MIN_SIZE_DP).toFloat()
            val thumbX = left + (right - left) * frac

            // Inactive background track
            canvas.drawRoundRect(left, cy - trackR, right, cy + trackR, trackR, trackR, inactiveTrackPaint)
            // Active filled track
            if (thumbX > left) {
                canvas.drawRoundRect(left, cy - trackR, thumbX, cy + trackR, trackR, trackR, activeTrackPaint)
            }

            // 5 clean divider notches (0%, 25%, 50%, 75%, 100%)
            val notchR = UiKit.dpF(context, 1.8f)
            for (i in 0..4) {
                val nx = left + (right - left) * (i / 4f)
                canvas.drawCircle(nx, cy, notchR, tickPaint)
            }

            // Hollow-center Apple Blue thumb circle
            val outerR = UiKit.dpF(context, if (dragging) 10.5f else 9.2f)
            val innerR = UiKit.dpF(context, if (dragging) 3.8f else 3.3f)
            if (dragging) {
                canvas.drawCircle(thumbX, cy, outerR * 1.55f, thumbHaloPaint)
            }
            canvas.drawCircle(thumbX, cy, outerR, thumbOuterPaint)
            canvas.drawCircle(thumbX, cy, innerR, thumbInnerPaint)
        }
    }

    companion object {
        const val MIN_SIZE_DP = 24
        const val DEFAULT_SIZE_DP = 44
        const val MAX_SIZE_DP = 64
    }
}
