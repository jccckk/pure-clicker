package com.pure.clicker.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import com.pure.clicker.model.ActionType
import kotlin.math.cos
import kotlin.math.sin

enum class AppleIconType {
    SLIDERS,
    CHEVRON_LEFT,
    CHEVRON_RIGHT,
    CHECK,
    MORE_DOTS,
    TAB_CLICKER,
    TAB_PLANS,
    TAB_TEST,
    TAB_SETTINGS,
    PLUS,
    RECORD_DOT,
    ACTION_TAP,
    ACTION_DOUBLE_TAP,
    ACTION_LONG_PRESS,
    ACTION_AREA,
    ACTION_SWIPE,
    ACTION_MULTI,
    ACTION_BACK,
    ACTION_HOME,
    DRAG_HANDLE,
    GRIP_DOTS,
    PLAY,
    PAUSE,
    STOP,
    ALERT
}

/**
 * Ultra-lightweight SF Symbols inspired minimalist vector icon renderer.
 */
@SuppressLint("ViewConstructor")
class AppleIconView(
    context: Context,
    private var iconType: AppleIconType,
    private var tintColor: Int = UiKit.IOS_TEXT_PRIMARY,
    private var strokeWidthDp: Float = 2.05f
) : View(context) {

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val dashPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    fun setIcon(type: AppleIconType, color: Int = tintColor) {
        iconType = type
        tintColor = color
        invalidate()
    }

    fun setTint(color: Int) {
        if (tintColor != color) {
            tintColor = color
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val cx = w / 2f
        val cy = h / 2f
        val s = minOf(w, h) / 24f // normalized 24x24 SF grid

        strokePaint.color = tintColor
        strokePaint.strokeWidth = UiKit.dpF(context, strokeWidthDp.coerceAtLeast(1.85f))
        fillPaint.color = tintColor

        when (iconType) {
            AppleIconType.SLIDERS -> {
                // Two horizontal slider tracks with crisp circular knobs
                val y1 = cy - 3.6f * s
                val y2 = cy + 3.6f * s
                canvas.drawLine(cx - 7.5f * s, y1, cx + 7.5f * s, y1, strokePaint)
                canvas.drawLine(cx - 7.5f * s, y2, cx + 7.5f * s, y2, strokePaint)
                canvas.drawCircle(cx - 2.6f * s, y1, 2.2f * s, fillPaint)
                canvas.drawCircle(cx + 2.8f * s, y2, 2.2f * s, fillPaint)
            }
            AppleIconType.CHEVRON_LEFT -> {
                val p = Path().apply {
                    moveTo(cx + 2.5f * s, cy - 5.8f * s)
                    lineTo(cx - 3.2f * s, cy)
                    lineTo(cx + 2.5f * s, cy + 5.8f * s)
                }
                canvas.drawPath(p, strokePaint)
            }
            AppleIconType.CHEVRON_RIGHT -> {
                val p = Path().apply {
                    moveTo(cx - 2.2f * s, cy - 5.2f * s)
                    lineTo(cx + 3.0f * s, cy)
                    lineTo(cx - 2.2f * s, cy + 5.2f * s)
                }
                canvas.drawPath(p, strokePaint)
            }
            AppleIconType.CHECK -> {
                strokePaint.strokeWidth = UiKit.dpF(context, 2.3f)
                val p = Path().apply {
                    moveTo(cx - 5.8f * s, cy + 0.3f * s)
                    lineTo(cx - 1.6f * s, cy + 4.6f * s)
                    lineTo(cx + 6.2f * s, cy - 4.4f * s)
                }
                canvas.drawPath(p, strokePaint)
            }
            AppleIconType.MORE_DOTS -> {
                val r = 1.6f * s
                canvas.drawCircle(cx - 5.2f * s, cy, r, fillPaint)
                canvas.drawCircle(cx, cy, r, fillPaint)
                canvas.drawCircle(cx + 5.2f * s, cy, r, fillPaint)
            }
            AppleIconType.TAB_CLICKER -> {
                canvas.drawCircle(cx, cy, 8.2f * s, strokePaint)
                canvas.drawCircle(cx, cy, 4.7f * s, strokePaint)
                canvas.drawCircle(cx, cy, 1.8f * s, fillPaint)
            }
            AppleIconType.TAB_PLANS -> {
                // 3 stacked Apple layers
                val top = Path().apply {
                    moveTo(cx, cy - 7.5f * s)
                    lineTo(cx + 8.0f * s, cy - 3.2f * s)
                    lineTo(cx, cy + 1.0f * s)
                    lineTo(cx - 8.0f * s, cy - 3.2f * s)
                    close()
                }
                canvas.drawPath(top, strokePaint)
                val mid = Path().apply {
                    moveTo(cx - 7.5f * s, cy + 1.2f * s)
                    lineTo(cx, cy + 5.0f * s)
                    lineTo(cx + 7.5f * s, cy + 1.2f * s)
                }
                canvas.drawPath(mid, strokePaint)
                val bot = Path().apply {
                    moveTo(cx - 7.5f * s, cy + 5.0f * s)
                    lineTo(cx, cy + 8.8f * s)
                    lineTo(cx + 7.5f * s, cy + 5.0f * s)
                }
                canvas.drawPath(bot, strokePaint)
            }
            AppleIconType.TAB_TEST -> {
                // Viewfinder corners + center dot
                val d = 7.6f * s
                val leg = 3.6f * s
                val p = Path().apply {
                    // TL
                    moveTo(cx - d, cy - d + leg); lineTo(cx - d, cy - d); lineTo(cx - d + leg, cy - d)
                    // TR
                    moveTo(cx + d - leg, cy - d); lineTo(cx + d, cy - d); lineTo(cx + d, cy - d + leg)
                    // BR
                    moveTo(cx + d, cy + d - leg); lineTo(cx + d, cy + d); lineTo(cx + d - leg, cy + d)
                    // BL
                    moveTo(cx - d + leg, cy + d); lineTo(cx - d, cy + d); lineTo(cx - d, cy + d - leg)
                }
                canvas.drawPath(p, strokePaint)
                canvas.drawCircle(cx, cy, 3.0f * s, strokePaint)
            }
            AppleIconType.TAB_SETTINGS -> {
                // Clean 8-tooth Apple gear
                val innerR = 3.2f * s
                val baseR = 6.2f * s
                val tipR = 8.4f * s
                val gear = Path()
                val steps = 16
                for (i in 0 until steps) {
                    val ang = Math.toRadians(i * (360.0 / steps) - 90.0)
                    val r = if (i % 2 == 0) tipR else baseR
                    val px = (cx + r * cos(ang)).toFloat()
                    val py = (cy + r * sin(ang)).toFloat()
                    if (i == 0) gear.moveTo(px, py) else gear.lineTo(px, py)
                }
                gear.close()
                canvas.drawPath(gear, strokePaint)
                canvas.drawCircle(cx, cy, innerR, strokePaint)
            }
            AppleIconType.PLUS -> {
                strokePaint.strokeWidth = UiKit.dpF(context, 2.2f)
                canvas.drawLine(cx - 6.2f * s, cy, cx + 6.2f * s, cy, strokePaint)
                canvas.drawLine(cx, cy - 6.2f * s, cx, cy + 6.2f * s, strokePaint)
            }
            AppleIconType.RECORD_DOT -> {
                canvas.drawCircle(cx, cy, 7.6f * s, strokePaint)
                canvas.drawCircle(cx, cy, 3.8f * s, fillPaint)
            }
            AppleIconType.ACTION_TAP -> {
                // Tap ripple arc + stylized index pointer
                val arc = RectF(cx - 6.2f * s, cy - 8.2f * s, cx + 3.4f * s, cy + 1.4f * s)
                canvas.drawArc(arc, 195f, 150f, false, strokePaint)
                // Finger stem + rounded palm
                val hand = Path().apply {
                    moveTo(cx - 1.4f * s, cy - 4.2f * s)
                    lineTo(cx - 1.4f * s, cy + 4.2f * s)
                    moveTo(cx - 1.4f * s, cy - 4.2f * s)
                    lineTo(cx + 0.8f * s, cy - 4.2f * s)
                    lineTo(cx + 0.8f * s, cy + 1.0f * s)
                    lineTo(cx + 5.6f * s, cy + 2.0f * s)
                    lineTo(cx + 5.2f * s, cy + 6.8f * s)
                    lineTo(cx - 2.6f * s, cy + 6.8f * s)
                    lineTo(cx - 5.0f * s, cy + 2.6f * s)
                    lineTo(cx - 1.4f * s, cy + 2.6f * s)
                }
                canvas.drawPath(hand, strokePaint)
            }
            AppleIconType.ACTION_DOUBLE_TAP -> {
                canvas.drawCircle(cx - 1.5f * s, cy - 1.5f * s, 6.2f * s, strokePaint)
                canvas.drawCircle(cx - 1.5f * s, cy - 1.5f * s, 2.8f * s, strokePaint)
                canvas.drawCircle(cx + 4.8f * s, cy + 4.8f * s, 2.2f * s, fillPaint)
            }
            AppleIconType.ACTION_LONG_PRESS -> {
                val oval = RectF(cx - 7.0f * s, cy - 7.0f * s, cx + 7.0f * s, cy + 7.0f * s)
                canvas.drawArc(oval, -90f, 265f, false, strokePaint)
                canvas.drawCircle(cx, cy, 3.0f * s, fillPaint)
            }
            AppleIconType.ACTION_AREA -> {
                dashPaint.color = tintColor
                dashPaint.strokeWidth = UiKit.dpF(context, 1.8f)
                dashPaint.pathEffect = DashPathEffect(floatArrayOf(3.4f * s, 2.6f * s), 0f)
                val rect = RectF(cx - 7.0f * s, cy - 7.0f * s, cx + 7.0f * s, cy + 7.0f * s)
                canvas.drawRoundRect(rect, 3.2f * s, 3.2f * s, dashPaint)
                canvas.drawCircle(cx, cy, 2.2f * s, fillPaint)
            }
            AppleIconType.ACTION_SWIPE -> {
                val p = Path().apply {
                    moveTo(cx - 6.0f * s, cy + 5.2f * s)
                    cubicTo(
                        cx - 1.0f * s, cy + 5.2f * s,
                        cx - 2.0f * s, cy - 4.8f * s,
                        cx + 5.8f * s, cy - 4.8f * s
                    )
                }
                canvas.drawPath(p, strokePaint)
                canvas.drawCircle(cx - 6.0f * s, cy + 5.2f * s, 1.9f * s, fillPaint)
                val head = Path().apply {
                    moveTo(cx + 2.4f * s, cy - 7.6f * s)
                    lineTo(cx + 6.4f * s, cy - 4.8f * s)
                    lineTo(cx + 2.6f * s, cy - 1.8f * s)
                }
                canvas.drawPath(head, strokePaint)
            }
            AppleIconType.ACTION_MULTI -> {
                canvas.drawCircle(cx - 5.2f * s, cy - 2.5f * s, 2.5f * s, strokePaint)
                canvas.drawCircle(cx + 5.2f * s, cy - 2.5f * s, 2.5f * s, strokePaint)
                canvas.drawCircle(cx, cy + 5.0f * s, 2.5f * s, fillPaint)
            }
            AppleIconType.ACTION_BACK -> {
                val p = Path().apply {
                    moveTo(cx + 5.8f * s, cy)
                    lineTo(cx - 5.2f * s, cy)
                    moveTo(cx - 0.8f * s, cy - 4.6f * s)
                    lineTo(cx - 5.6f * s, cy)
                    lineTo(cx - 0.8f * s, cy + 4.6f * s)
                }
                canvas.drawPath(p, strokePaint)
            }
            AppleIconType.ACTION_HOME -> {
                val p = Path().apply {
                    moveTo(cx - 6.8f * s, cy - 0.4f * s)
                    lineTo(cx, cy - 6.6f * s)
                    lineTo(cx + 6.8f * s, cy - 0.4f * s)
                    moveTo(cx - 4.8f * s, cy + 1.0f * s)
                    lineTo(cx - 4.8f * s, cy + 6.6f * s)
                    lineTo(cx + 4.8f * s, cy + 6.6f * s)
                    lineTo(cx + 4.8f * s, cy + 1.0f * s)
                }
                canvas.drawPath(p, strokePaint)
            }
            AppleIconType.DRAG_HANDLE -> {
                strokePaint.strokeWidth = UiKit.dpF(context, 1.7f)
                val half = 6.2f * s
                canvas.drawLine(cx - half, cy - 3.6f * s, cx + half, cy - 3.6f * s, strokePaint)
                canvas.drawLine(cx - half, cy, cx + half, cy, strokePaint)
                canvas.drawLine(cx - half, cy + 3.6f * s, cx + half, cy + 3.6f * s, strokePaint)
            }
            AppleIconType.GRIP_DOTS -> {
                val r = 1.25f * s
                for (row in -1..1) {
                    for (col in listOf(-1, 1)) {
                        canvas.drawCircle(cx + col * 2.4f * s, cy + row * 4.0f * s, r, fillPaint)
                    }
                }
            }
            AppleIconType.PLAY -> {
                val p = Path().apply {
                    moveTo(cx - 4.2f * s, cy - 6.2f * s)
                    lineTo(cx + 6.5f * s, cy)
                    lineTo(cx - 4.2f * s, cy + 6.2f * s)
                    close()
                }
                canvas.drawPath(p, fillPaint)
            }
            AppleIconType.PAUSE -> {
                val barW = 3.0f * s
                val barH = 6.2f * s
                val gap = 2.0f * s
                canvas.drawRoundRect(cx - gap - barW, cy - barH, cx - gap, cy + barH, 1.2f * s, 1.2f * s, fillPaint)
                canvas.drawRoundRect(cx + gap, cy - barH, cx + gap + barW, cy + barH, 1.2f * s, 1.2f * s, fillPaint)
            }
            AppleIconType.STOP -> {
                val half = 5.2f * s
                canvas.drawRoundRect(cx - half, cy - half, cx + half, cy + half, 2.2f * s, 2.2f * s, fillPaint)
            }
            AppleIconType.ALERT -> {
                canvas.drawCircle(cx, cy, 8.0f * s, strokePaint)
                canvas.drawLine(cx, cy - 4.2f * s, cx, cy + 1.0f * s, strokePaint)
                canvas.drawCircle(cx, cy + 4.3f * s, 1.1f * s, fillPaint)
            }
        }
    }

    companion object {
        fun forActionType(type: ActionType): Triple<AppleIconType, Int, Int> = when (type) {
            ActionType.SINGLE_CLICK -> Triple(AppleIconType.ACTION_TAP, 0xFF007AFF.toInt(), 0xFFEBF4FF.toInt())
            ActionType.DOUBLE_CLICK -> Triple(AppleIconType.ACTION_DOUBLE_TAP, 0xFF0EA5E9.toInt(), 0xFFE6F7FF.toInt())
            ActionType.LONG_PRESS -> Triple(AppleIconType.ACTION_LONG_PRESS, 0xFFFF9500.toInt(), 0xFFFFF4E5.toInt())
            ActionType.AREA_CLICK -> Triple(AppleIconType.ACTION_AREA, 0xFF10B981.toInt(), 0xFFE6FAF5.toInt())
            ActionType.MULTI_TOUCH -> Triple(AppleIconType.ACTION_MULTI, 0xFF06B6D4.toInt(), 0xFFE5FAFD.toInt())
            ActionType.SWIPE -> Triple(AppleIconType.ACTION_SWIPE, 0xFF8B5CF6.toInt(), 0xFFF3ECFF.toInt())
            ActionType.GLOBAL_BACK -> Triple(AppleIconType.ACTION_BACK, 0xFF64748B.toInt(), 0xFFF1F5F9.toInt())
            ActionType.GLOBAL_HOME -> Triple(AppleIconType.ACTION_HOME, 0xFF475569.toInt(), 0xFFF1F5F9.toInt())
        }
    }
}
