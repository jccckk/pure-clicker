package com.pure.clicker.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

object UiKit {
    const val BG_PRIMARY = 0xFF0F172A.toInt()
    const val BG_CARD = 0xFF1E293B.toInt()
    const val BG_SURFACE = 0xFF283548.toInt()
    const val BORDER = 0xFF334155.toInt()
    const val TEXT_PRIMARY = 0xFFF8FAFC.toInt()
    const val TEXT_SECONDARY = 0xFF94A3B8.toInt()
    const val ACCENT_BLUE = 0xFF3B82F6.toInt()
    const val ACCENT_CYAN = 0xFF06B6D4.toInt()
    const val ACCENT_GREEN = 0xFF22C55E.toInt()
    const val ACCENT_AMBER = 0xFFF59E0B.toInt()
    const val ACCENT_RED = 0xFFEF4444.toInt()
    const val ACCENT_PURPLE = 0xFFA855F7.toInt()

    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density + 0.5f).toInt()

    fun dpF(context: Context, value: Float): Float =
        value * context.resources.displayMetrics.density

    fun roundedBg(
        fillColor: Int,
        radiusPx: Float,
        strokeWidthPx: Int = 0,
        strokeColor: Int = Color.TRANSPARENT
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setColor(fillColor)
        cornerRadius = radiusPx
        if (strokeWidthPx > 0) setStroke(strokeWidthPx, strokeColor)
    }

    fun circleBg(
        fillColor: Int,
        strokeWidthPx: Int = 0,
        strokeColor: Int = Color.TRANSPARENT
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(fillColor)
        if (strokeWidthPx > 0) setStroke(strokeWidthPx, strokeColor)
    }

    fun applySystemBarPadding(view: View, extraHorizDp: Int = 0, extraTopDp: Int = 0, extraBottomDp: Int = 0) {
        val ctx = view.context
        val eh = dp(ctx, extraHorizDp)
        val et = dp(ctx, extraTopDp)
        val eb = dp(ctx, extraBottomDp)
        view.setOnApplyWindowInsetsListener { v, insets ->
            val top: Int
            val bottom: Int
            val left: Int
            val right: Int
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                top = bars.top
                bottom = bars.bottom
                left = bars.left
                right = bars.right
            } else {
                @Suppress("DEPRECATION")
                top = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                bottom = insets.systemWindowInsetBottom
                @Suppress("DEPRECATION")
                left = insets.systemWindowInsetLeft
                @Suppress("DEPRECATION")
                right = insets.systemWindowInsetRight
            }
            v.setPadding(left + eh, top + et, right + eh, bottom + eb)
            insets
        }
    }

    fun makeCard(context: Context, padDp: Int = 14): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = roundedBg(BG_CARD, dpF(context, 14f), dp(context, 1), BORDER)
        val p = dp(context, padDp)
        setPadding(p, p, p, p)
    }

    fun makePillButton(
        context: Context,
        label: String,
        bgColor: Int = ACCENT_BLUE,
        textColor: Int = Color.WHITE,
        textSizeSp: Float = 13f,
        padH: Int = 12,
        padV: Int = 8,
        onClick: () -> Unit
    ): Button = Button(context).apply {
        text = label
        isAllCaps = false
        textSize = textSizeSp
        setTextColor(textColor)
        typeface = Typeface.DEFAULT_BOLD
        minHeight = 0
        minimumHeight = 0
        minWidth = 0
        minimumWidth = 0
        background = roundedBg(bgColor, dpF(context, 10f))
        setPadding(dp(context, padH), dp(context, padV), dp(context, padH), dp(context, padV))
        attachPressBounce(this, pressedScale = 0.93f)
        setOnClickListener { onClick() }
    }

    /**
     * Tactile press-down + spring overshoot bounce-back micro-interaction for any clickable view.
     */
    @SuppressLint("ClickableViewAccessibility")
    fun attachPressBounce(
        view: View,
        pressedScale: Float = 0.93f,
        overshootTension: Float = 2.4f
    ) {
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().cancel()
                    v.animate()
                        .scaleX(pressedScale)
                        .scaleY(pressedScale)
                        .alpha(0.90f)
                        .setDuration(85L)
                        .setInterpolator(DecelerateInterpolator())
                        .start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().cancel()
                    v.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .alpha(1f)
                        .setDuration(260L)
                        .setInterpolator(OvershootInterpolator(overshootTension))
                        .start()
                }
            }
            false
        }
    }

    /**
     * Draws a smooth video-player style Play (▶, morph=0f) <-> Pause (||, morph=1f) icon
     * by interpolating two 4-vertex polygons cleanly.
     */
    fun drawPlayPauseMorph(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        halfSize: Float,
        morph: Float,
        paint: Paint
    ) {
        val t = morph.coerceIn(0f, 1f)
        fun lerp(a: Float, b: Float) = a + (b - a) * t

        // Left polygon: left half of ▶ -> left vertical bar of ||
        val l1x = cx + halfSize * lerp(-0.72f, -0.78f)
        val l1y = cy + halfSize * lerp(-0.92f, -0.84f)
        val l2x = cx + halfSize * lerp(0.06f, -0.22f)
        val l2y = cy + halfSize * lerp(-0.46f, -0.84f)
        val l3x = cx + halfSize * lerp(0.06f, -0.22f)
        val l3y = cy + halfSize * lerp(0.46f, 0.84f)
        val l4x = cx + halfSize * lerp(-0.72f, -0.78f)
        val l4y = cy + halfSize * lerp(0.92f, 0.84f)

        val leftPath = Path().apply {
            moveTo(l1x, l1y)
            lineTo(l2x, l2y)
            lineTo(l3x, l3y)
            lineTo(l4x, l4y)
            close()
        }
        canvas.drawPath(leftPath, paint)

        // Right polygon: right tip of ▶ -> right vertical bar of ||
        val r1x = cx + halfSize * lerp(0.00f, 0.22f)
        val r1y = cy + halfSize * lerp(-0.49f, -0.84f)
        val r2x = cx + halfSize * lerp(0.92f, 0.78f)
        val r2y = cy + halfSize * lerp(0.00f, -0.84f)
        val r3x = cx + halfSize * lerp(0.92f, 0.78f)
        val r3y = cy + halfSize * lerp(0.00f, 0.84f)
        val r4x = cx + halfSize * lerp(0.00f, 0.22f)
        val r4y = cy + halfSize * lerp(0.49f, 0.84f)

        val rightPath = Path().apply {
            moveTo(r1x, r1y)
            lineTo(r2x, r2y)
            lineTo(r3x, r3y)
            lineTo(r4x, r4y)
            close()
        }
        canvas.drawPath(rightPath, paint)
    }

    /**
     * Type-safe ARGB color linear interpolation (avoids ArgbEvaluator Object/Long cast pitfalls).
     */
    fun blendColor(from: Int, to: Int, fraction: Float): Int {
        val t = fraction.coerceIn(0f, 1f)
        val a = (Color.alpha(from) + ((Color.alpha(to) - Color.alpha(from)) * t)).toInt().coerceIn(0, 255)
        val r = (Color.red(from) + ((Color.red(to) - Color.red(from)) * t)).toInt().coerceIn(0, 255)
        val g = (Color.green(from) + ((Color.green(to) - Color.green(from)) * t)).toInt().coerceIn(0, 255)
        val b = (Color.blue(from) + ((Color.blue(to) - Color.blue(from)) * t)).toInt().coerceIn(0, 255)
        return Color.argb(a, r, g, b)
    }

    fun makeChip(context: Context, label: String, bgColor: Int, textColor: Int = Color.WHITE): TextView =
        TextView(context).apply {
            text = label
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(textColor)
            gravity = Gravity.CENTER
            background = roundedBg(bgColor, dpF(context, 99f))
            setPadding(dp(context, 9), dp(context, 3), dp(context, 9), dp(context, 3))
        }

    /**
     * Prevents Android IME from entering fullscreen extract mode in landscape orientation.
     */
    fun applyInlineImeFlags(editText: EditText, singleLine: Boolean = true) {
        if (singleLine) {
            editText.isSingleLine = true
            editText.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or
                EditorInfo.IME_FLAG_NO_FULLSCREEN or
                EditorInfo.IME_ACTION_DONE
        } else {
            editText.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or
                EditorInfo.IME_FLAG_NO_FULLSCREEN
        }
    }

    class MaxHeightScrollView(context: Context, private val maxHeightPx: Int) : ScrollView(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val capped = MeasureSpec.makeMeasureSpec(maxHeightPx, MeasureSpec.AT_MOST)
            super.onMeasure(widthMeasureSpec, capped)
        }
    }

    fun makeNumberInputRow(
        context: Context,
        label: String,
        initialValue: String,
        hintText: String = "",
        isNumber: Boolean = true,
        compact: Boolean = false
    ): Pair<LinearLayout, EditText> {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val pv = dp(context, if (compact) 3 else 5)
            setPadding(0, pv, 0, pv)
        }
        val tv = TextView(context).apply {
            text = label
            textSize = if (compact) 12f else 13f
            setTextColor(TEXT_PRIMARY)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, if (compact) 1.05f else 1.15f)
        }
        val et = EditText(context).apply {
            setText(initialValue)
            hint = hintText
            textSize = if (compact) 12f else 13f
            setTextColor(TEXT_PRIMARY)
            setHintTextColor(TEXT_SECONDARY)
            if (isNumber) inputType = InputType.TYPE_CLASS_NUMBER
            applyInlineImeFlags(this, singleLine = true)
            background = roundedBg(BG_SURFACE, dpF(context, 8f), dp(context, 1), BORDER)
            setPadding(
                dp(context, if (compact) 8 else 10),
                dp(context, if (compact) 4 else 6),
                dp(context, if (compact) 8 else 10),
                dp(context, if (compact) 4 else 6)
            )
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, if (compact) 0.85f else 1f)
        }
        row.addView(tv)
        row.addView(et)
        return row to et
    }
}
