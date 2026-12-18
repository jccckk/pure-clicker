package com.pure.clicker.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

object UiKit {
    const val BG_PRIMARY = 0xFF0F172A.toInt()
    const val BG_CARD = 0xFF1E293B.toInt()
    const val BG_SURFACE = 0xFF283548.toInt()
    const val BORDER = 0xFF334155.toInt()
    const val TEXT_PRIMARY = 0xFFF8FAFC.toInt()
    const val TEXT_SECONDARY = 0xFFB0BDD1.toInt()
    const val ACCENT_BLUE = 0xFF3B82F6.toInt()
    const val ACCENT_CYAN = 0xFF06B6D4.toInt()
    const val ACCENT_GREEN = 0xFF22C55E.toInt()
    const val ACCENT_AMBER = 0xFFF59E0B.toInt()
    const val ACCENT_RED = 0xFFEF4444.toInt()
    const val ACCENT_PURPLE = 0xFFA855F7.toInt()

    // Apple iOS Light Design Tokens (High-Contrast Retina Crispness)
    const val IOS_BG = 0xFFF2F5FA.toInt()
    const val IOS_CARD = 0xFFFFFFFF.toInt()
    const val IOS_CARD_TINT = 0xFFECF1F8.toInt()
    const val IOS_SEPARATOR = 0xFFDDE5F0.toInt()
    const val IOS_BORDER = 0xFFD6E0EE.toInt()
    const val IOS_TEXT_PRIMARY = 0xFF0F172A.toInt()
    const val IOS_TEXT_SECONDARY = 0xFF5A6577.toInt()
    const val IOS_TEXT_TERTIARY = 0xFF8A94A6.toInt()
    const val IOS_BLUE = 0xFF007AFF.toInt()
    const val IOS_BLUE_LIGHT = 0xFFEAF3FF.toInt()
    const val IOS_GREEN = 0xFF34C759.toInt()
    const val IOS_RED = 0xFFFF3B30.toInt()
    const val IOS_ORANGE = 0xFFFF9500.toInt()
    const val IOS_PURPLE = 0xFF8B5CF6.toInt()
    const val IOS_MINT = 0xFF10B981.toInt()

    // Apple Pro Dark Observatory Tokens (TestActivity)
    const val DARK_BG_TOP = 0xFF091020.toInt()
    const val DARK_BG_BOTTOM = 0xFF0E192D.toInt()
    const val DARK_GLASS = 0xD9162033.toInt()
    const val DARK_GLASS_STROKE = 0x26FFFFFF

    fun applySystemBarAppearance(activity: Activity, lightBars: Boolean, barColor: Int) {
        val window = activity.window ?: return
        // Force full 32-bit true-color surface to avoid 16-bit gradient banding
        window.setFormat(PixelFormat.RGBA_8888)
        // Force PhoneWindow.installDecor() before touching insetsController (avoids Android 15 NPE before setContentView)
        val decor = window.decorView
        @Suppress("DEPRECATION")
        window.statusBarColor = barColor
        @Suppress("DEPRECATION")
        window.navigationBarColor = barColor
        decor.post {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                        WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                    (decor.windowInsetsController ?: window.insetsController)?.setSystemBarsAppearance(
                        if (lightBars) mask else 0,
                        mask
                    )
                } else {
                    @Suppress("DEPRECATION")
                    var flags = decor.systemUiVisibility
                    @Suppress("DEPRECATION")
                    flags = if (lightBars) {
                        flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                    } else {
                        flags and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
                    }
                    @Suppress("DEPRECATION")
                    decor.systemUiVisibility = flags
                }
            }
        }
    }

    fun gradientPillBg(
        startColor: Int,
        endColor: Int,
        radiusPx: Float,
        strokeWidthPx: Int = 0,
        strokeColor: Int = Color.TRANSPARENT
    ): GradientDrawable = GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        intArrayOf(startColor, endColor)
    ).apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusPx
        if (strokeWidthPx > 0) setStroke(strokeWidthPx, strokeColor)
    }

    fun applySoftShadow(view: View, elevationDp: Float = 6f, shadowTint: Int = 0xFF64748B.toInt()) {
        view.elevation = dpF(view.context, elevationDp)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            view.outlineAmbientShadowColor = shadowTint
            view.outlineSpotShadowColor = shadowTint
        }
    }

    fun makeIosCard(
        context: Context,
        radiusDp: Float = 20f,
        padH: Int = 16,
        padV: Int = 14,
        elevationDp: Float = 4f
    ): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = roundedBg(IOS_CARD, dpF(context, radiusDp), dp(context, 1), 0xFFDCE5F2.toInt())
        setPadding(dp(context, padH), dp(context, padV), dp(context, padH), dp(context, padV))
        applySoftShadow(this, elevationDp = elevationDp, shadowTint = 0xFF94A3B8.toInt())
    }

    fun makeIosDivider(context: Context, insetStartDp: Int = 16, insetEndDp: Int = 0): View = View(context).apply {
        setBackgroundColor(IOS_SEPARATOR)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(context, 1).coerceAtLeast(1)
        ).apply {
            marginStart = dp(context, insetStartDp)
            marginEnd = dp(context, insetEndDp)
        }
    }

    fun makeIosCircleButton(
        context: Context,
        icon: AppleIconType,
        sizeDp: Int = 40,
        iconDp: Int = 20,
        fillColor: Int = IOS_CARD,
        iconColor: Int = IOS_TEXT_PRIMARY,
        strokeColor: Int = 0xFFE6ECF5.toInt(),
        elevationDp: Float = 4f,
        onClick: () -> Unit
    ): FrameLayout = FrameLayout(context).apply {
        val sz = dp(context, sizeDp)
        layoutParams = LinearLayout.LayoutParams(sz, sz)
        background = circleBg(fillColor, if (strokeColor != Color.TRANSPARENT) dp(context, 1) else 0, strokeColor)
        if (elevationDp > 0f) {
            applySoftShadow(this, elevationDp = elevationDp, shadowTint = 0xFF94A3B8.toInt())
        }
        val iv = AppleIconView(context, icon, iconColor, strokeWidthDp = 2.0f)
        val isz = dp(context, iconDp)
        addView(iv, FrameLayout.LayoutParams(isz, isz, Gravity.CENTER))
        attachPressBounce(this, pressedScale = 0.90f)
        setOnClickListener { onClick() }
    }

    fun makeIosPrimaryCta(
        context: Context,
        label: String,
        icon: AppleIconType? = null,
        onClick: () -> Unit
    ): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        background = gradientPillBg(0xFF1F93FF.toInt(), 0xFF0066FF.toInt(), dpF(context, 26f))
        minimumHeight = dp(context, 52)
        setPadding(dp(context, 22), dp(context, 13), dp(context, 22), dp(context, 13))
        applySoftShadow(this, elevationDp = 8f, shadowTint = 0xFF007AFF.toInt())
        if (icon != null) {
            val iv = AppleIconView(context, icon, Color.WHITE, strokeWidthDp = 2.0f)
            val isz = dp(context, 16)
            addView(iv, LinearLayout.LayoutParams(isz, isz).apply { marginEnd = dp(context, 8) })
        }
        addView(TextView(context).apply {
            text = label
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        })
        attachPressBounce(this, pressedScale = 0.95f)
        setOnClickListener { onClick() }
    }

    fun makeIosSwitch(context: Context, checked: Boolean = false): Switch = Switch(context).apply {
        isChecked = checked
        val trackW = dp(context, 48)
        val trackH = dp(context, 28)
        val thumbSz = dp(context, 24)
        val onTrack = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = trackH / 2f
            setColor(IOS_GREEN)
            setSize(trackW, trackH)
        }
        val offTrack = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = trackH / 2f
            setColor(0xFFE2E8F0.toInt())
            setSize(trackW, trackH)
        }
        trackDrawable = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_checked), onTrack)
            addState(intArrayOf(), offTrack)
        }
        thumbDrawable = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.WHITE)
            setStroke(dp(context, 2), Color.TRANSPARENT)
            setSize(thumbSz, thumbSz)
        }
        showText = false
    }

    fun makeIosFormRow(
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
            val pv = dp(context, if (compact) 8 else 12)
            setPadding(dp(context, 16), pv, dp(context, 16), pv)
        }
        val tv = TextView(context).apply {
            text = label
            textSize = if (compact) 13.5f else 15f
            setTextColor(IOS_TEXT_PRIMARY)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.15f)
        }
        val et = EditText(context).apply {
            setText(initialValue)
            hint = hintText
            textSize = if (compact) 13.5f else 15f
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setTextColor(0xFF1F2937.toInt())
            fontFeatureSettings = "tnum"
            setHintTextColor(IOS_TEXT_TERTIARY)
            background = null
            if (isNumber) inputType = InputType.TYPE_CLASS_NUMBER
            applyInlineImeFlags(this, singleLine = true)
            setPadding(dp(context, 8), dp(context, 2), 0, dp(context, 2))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.9f)
        }
        row.addView(tv)
        row.addView(et)
        row.setOnClickListener {
            et.requestFocus()
            et.setSelection(et.text.length)
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
            imm?.showSoftInput(et, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
        }
        return row to et
    }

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
        row.setOnClickListener {
            et.requestFocus()
            et.setSelection(et.text.length)
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
            imm?.showSoftInput(et, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
        }
        return row to et
    }
}
