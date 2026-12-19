package com.pure.clicker.ui

import android.animation.LayoutTransition
import android.animation.TimeInterpolator
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.database.ContentObserver
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import com.pure.clicker.R
import java.util.WeakHashMap
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Apple iOS / macOS native motion system for Pure Clicker.
 *
 * Principles enforced centrally:
 * 1. Tool-first speed: micro interactions 150-220ms, modals & page transitions 280-380ms.
 * 2. Crisp Apple curves: cubic-bezier(0.32, 0.72, 0, 1) and high-response critically-damped
 *    spring (stiffness 420, damping 35, mass 0.8) with zero excess wobble.
 * 3. Always interruptible: every transition cancels in-flight animators and starts from the
 *    live current frame.
 * 4. GPU-only properties (transform / opacity) and full system reduced-motion respect.
 */
object AppleMotion {

    // Efficiency-first timing tokens
    const val DURATION_PRESS_DOWN_MS = 70L
    const val DURATION_MICRO_MS = 185L
    const val DURATION_TAB_MS = 200L
    const val DURATION_LIST_REFLOW_MS = 210L
    const val DURATION_MODAL_ENTER_MS = 300L
    const val DURATION_MODAL_EXIT_MS = 220L
    const val DURATION_PAGE_MS = 320L

    // Tactile press tokens (subtle Apple scale 0.96-0.98 + instant opacity micro-dip)
    const val DEFAULT_PRESSED_SCALE = 0.97f
    const val MIN_PRESSED_SCALE = 0.96f
    const val MAX_PRESSED_SCALE = 0.985f
    const val PRESSED_ALPHA = 0.90f

    // Depth recede token when modal / sheet overlays an Activity
    const val MODAL_BACKDROP_SCALE = 0.955f
    const val MODAL_BACKDROP_ALPHA = 0.88f
    const val MODAL_BACKDROP_BLUR_PX = 10f

    // High-response Apple spring parameters (stiffness 380-450, damping 32-38, mass 0.8)
    const val SPRING_STIFFNESS = 420f
    const val SPRING_DAMPING = 35f
    const val SPRING_MASS = 0.8f

    // Per-Activity active depth-modal reference count so chained dialogs (e.g. menu -> editor)
    // keep the backdrop smoothly receded without flickering or prematurely restoring.
    private val activeDepthModalCounts = WeakHashMap<Activity, Int>()

    // Cached singletons to avoid allocating native PathInterpolator LUTs on every touch/frame
    private val cachedAppleCurve: PathInterpolator by lazy { PathInterpolator(0.32f, 0.72f, 0f, 1f) }
    private val cachedDefaultSpring: TimeInterpolator = TimeInterpolator { fraction ->
        evaluateSpring(fraction, SPRING_STIFFNESS, SPRING_DAMPING, SPRING_MASS)
    }

    // Cached reduced-motion flag updated instantly via ContentObserver (zero Binder IPC on touch/draw)
    @Volatile
    private var cachedReducedMotion: Boolean? = null
    @Volatile
    private var reducedMotionObserverRegistered: Boolean = false

    /**
     * Exact Apple iOS / macOS ease curve: cubic-bezier(0.32, 0.72, 0, 1).
     */
    fun appleCurve(): PathInterpolator = cachedAppleCurve

    /**
     * High-response critically-near-damped spring interpolator (crisp start, velvety settle, no wobble).
     */
    fun springInterpolator(
        stiffness: Float = SPRING_STIFFNESS,
        damping: Float = SPRING_DAMPING,
        mass: Float = SPRING_MASS
    ): TimeInterpolator {
        if (stiffness == SPRING_STIFFNESS && damping == SPRING_DAMPING && mass == SPRING_MASS) {
            return cachedDefaultSpring
        }
        return TimeInterpolator { fraction ->
            evaluateSpring(fraction, stiffness, damping, mass)
        }
    }

    /**
     * Pure deterministic analytical damped harmonic spring normalized so f(0)=0 and f(1)=1.
     */
    fun evaluateSpring(
        fraction: Float,
        stiffness: Float = SPRING_STIFFNESS,
        damping: Float = SPRING_DAMPING,
        mass: Float = SPRING_MASS,
        settleWindowSec: Float = 0.36f
    ): Float {
        if (fraction <= 0f) return 0f
        if (fraction >= 1f) return 1f
        val k = stiffness.coerceAtLeast(1f).toDouble()
        val c = damping.coerceAtLeast(1f).toDouble()
        val m = mass.coerceAtLeast(0.1f).toDouble()

        val omega0 = sqrt(k / m)
        val zeta = c / (2.0 * sqrt(k * m))

        fun rawAt(t: Double): Double = when {
            zeta < 0.999 -> {
                val omegaD = omega0 * sqrt(1.0 - zeta * zeta)
                val decay = exp(-zeta * omega0 * t)
                1.0 - decay * (cos(omegaD * t) + (zeta * omega0 / omegaD) * sin(omegaD * t))
            }
            zeta <= 1.001 -> {
                val decay = exp(-omega0 * t)
                1.0 - decay * (1.0 + omega0 * t)
            }
            else -> {
                val sq = sqrt(zeta * zeta - 1.0)
                val r1 = -omega0 * (zeta - sq)
                val r2 = -omega0 * (zeta + sq)
                val c1 = r2 / (r2 - r1)
                val c2 = -r1 / (r2 - r1)
                1.0 - (c1 * exp(r1 * t) + c2 * exp(r2 * t))
            }
        }

        val t = fraction.toDouble() * settleWindowSec.toDouble()
        val endVal = rawAt(settleWindowSec.toDouble())
        if (endVal <= 1e-6) return fraction
        return (rawAt(t) / endVal).toFloat()
    }

    /**
     * Respects Android system reduced-motion / animator-off accessibility setting.
     * Cached in memory and invalidated live via ContentObserver so touch/draw paths never block on Settings Binder IPC.
     */
    fun isReducedMotion(context: Context): Boolean {
        ensureReducedMotionObserver(context)
        cachedReducedMotion?.let { return it }
        val value = readReducedMotion(context)
        cachedReducedMotion = value
        return value
    }

    private fun readReducedMotion(context: Context): Boolean = runCatching {
        val resolver = context.contentResolver
        val animScale = Settings.Global.getFloat(
            resolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        )
        val transScale = Settings.Global.getFloat(
            resolver,
            Settings.Global.TRANSITION_ANIMATION_SCALE,
            1f
        )
        animScale <= 0f || transScale <= 0f
    }.getOrDefault(false)

    private fun ensureReducedMotionObserver(context: Context) {
        if (reducedMotionObserverRegistered) return
        synchronized(this) {
            if (reducedMotionObserverRegistered) return
            val appCtx = context.applicationContext ?: context
            runCatching {
                val resolver = appCtx.contentResolver
                val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
                    override fun onChange(selfChange: Boolean) {
                        cachedReducedMotion = readReducedMotion(appCtx)
                    }
                }
                resolver.registerContentObserver(
                    Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
                    false,
                    observer
                )
                resolver.registerContentObserver(
                    Settings.Global.getUriFor(Settings.Global.TRANSITION_ANIMATION_SCALE),
                    false,
                    observer
                )
                reducedMotionObserverRegistered = true
            }
        }
    }

    fun effectiveDuration(context: Context, durationMs: Long): Long =
        if (isReducedMotion(context)) 0L else durationMs

    /**
     * Interruptible Apple tactile press micro-interaction:
     * - Press down: subtle scale (clamped to 0.96-0.985) + opacity micro-dip (0.90) in 70ms.
     * - Release/Cancel: spring return to 1.0 in 185ms from current frame, zero wobble.
     * - Reduced motion: skips spatial scale and uses clean opacity feedback only.
     */
    @SuppressLint("ClickableViewAccessibility")
    fun attachTactilePress(
        view: View,
        pressedScale: Float = DEFAULT_PRESSED_SCALE
    ) {
        val clampedScale = pressedScale.coerceIn(MIN_PRESSED_SCALE, MAX_PRESSED_SCALE)
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().cancel()
                    if (isReducedMotion(v.context)) {
                        v.alpha = PRESSED_ALPHA
                    } else {
                        v.animate()
                            .scaleX(clampedScale)
                            .scaleY(clampedScale)
                            .alpha(PRESSED_ALPHA)
                            .setDuration(DURATION_PRESS_DOWN_MS)
                            .setInterpolator(appleCurve())
                            .start()
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().cancel()
                    if (isReducedMotion(v.context)) {
                        v.scaleX = 1f
                        v.scaleY = 1f
                        v.alpha = 1f
                    } else {
                        v.animate()
                            .scaleX(1f)
                            .scaleY(1f)
                            .alpha(1f)
                            .setDuration(DURATION_MICRO_MS)
                            .setInterpolator(springInterpolator())
                            .start()
                    }
                }
            }
            false
        }
    }

    /**
     * Directional iOS push transition: new screen slides in from right, underlying screen
     * subtly recedes left and dims slightly (320ms cubic-bezier(0.32, 0.72, 0, 1)).
     */
    fun applyPushTransition(activity: Activity) {
        if (isReducedMotion(activity)) {
            applyInstantTransition(activity, isOpen = true)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            activity.overrideActivityTransition(
                Activity.OVERRIDE_TRANSITION_OPEN,
                R.anim.ios_push_enter,
                R.anim.ios_push_exit
            )
        } else {
            @Suppress("DEPRECATION")
            activity.overridePendingTransition(R.anim.ios_push_enter, R.anim.ios_push_exit)
        }
    }

    /**
     * Directional iOS pop transition: current screen glides out to right while underlying screen
     * smoothly returns from left and brightens back to 100%.
     */
    fun applyPopTransition(activity: Activity) {
        if (isReducedMotion(activity)) {
            applyInstantTransition(activity, isOpen = false)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            activity.overrideActivityTransition(
                Activity.OVERRIDE_TRANSITION_CLOSE,
                R.anim.ios_pop_enter,
                R.anim.ios_pop_exit
            )
        } else {
            @Suppress("DEPRECATION")
            activity.overridePendingTransition(R.anim.ios_pop_enter, R.anim.ios_pop_exit)
        }
    }

    private fun applyInstantTransition(activity: Activity, isOpen: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            activity.overrideActivityTransition(
                if (isOpen) Activity.OVERRIDE_TRANSITION_OPEN else Activity.OVERRIDE_TRANSITION_CLOSE,
                0,
                0
            )
        } else {
            @Suppress("DEPRECATION")
            activity.overridePendingTransition(0, 0)
        }
    }

    /**
     * Smooth, GPU-friendly LayoutTransition for dynamic lists (Plans, Steps) so additions/deletions
     * smoothly reflow siblings without abrupt visual jumps. Returns null when reduced motion is on.
     */
    fun createSmoothListLayoutTransition(context: Context): LayoutTransition? {
        if (isReducedMotion(context)) return null
        val curve = appleCurve()
        return LayoutTransition().apply {
            setDuration(DURATION_LIST_REFLOW_MS)
            setDuration(LayoutTransition.APPEARING, DURATION_MICRO_MS)
            setDuration(LayoutTransition.DISAPPEARING, 160L)
            setDuration(LayoutTransition.CHANGE_APPEARING, DURATION_LIST_REFLOW_MS)
            setDuration(LayoutTransition.CHANGE_DISAPPEARING, DURATION_LIST_REFLOW_MS)
            setStartDelay(LayoutTransition.APPEARING, 0L)
            setStartDelay(LayoutTransition.CHANGE_DISAPPEARING, 40L)
            setInterpolator(LayoutTransition.APPEARING, curve)
            setInterpolator(LayoutTransition.DISAPPEARING, curve)
            setInterpolator(LayoutTransition.CHANGE_APPEARING, curve)
            setInterpolator(LayoutTransition.CHANGE_DISAPPEARING, curve)
            setAnimateParentHierarchy(false)
        }
    }

    /**
     * Depth & continuity backdrop animation for Activity-hosted modal dialogs:
     * Gently scales the underlying Activity content back (0.955x) with subtle dimming
     * (and soft frosted blur on Android 12+), then springs cleanly back to 1.0x on dismiss.
     * Fully interruptible if another dialog opens before the previous restore completes.
     */
    fun animateDepthBackdrop(activity: Activity, recede: Boolean) {
        val contentRoot = activity.findViewById<ViewGroup>(android.R.id.content)?.getChildAt(0) ?: return
        contentRoot.animate().cancel()
        if (isReducedMotion(activity)) {
            contentRoot.scaleX = 1f
            contentRoot.scaleY = 1f
            contentRoot.alpha = 1f
            clearBlurEffect(contentRoot)
            return
        }
        if (contentRoot.width > 0 && contentRoot.height > 0) {
            contentRoot.pivotX = contentRoot.width * 0.5f
            contentRoot.pivotY = contentRoot.height * 0.5f
        }
        if (recede) {
            applySoftBlurEffect(contentRoot)
            contentRoot.animate()
                .scaleX(MODAL_BACKDROP_SCALE)
                .scaleY(MODAL_BACKDROP_SCALE)
                .alpha(MODAL_BACKDROP_ALPHA)
                .setDuration(DURATION_MODAL_ENTER_MS)
                .setInterpolator(appleCurve())
                .start()
        } else {
            clearBlurEffect(contentRoot)
            contentRoot.animate()
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(DURATION_MODAL_EXIT_MS)
                .setInterpolator(springInterpolator())
                .start()
        }
    }

    /**
     * Immediately resets any depth scale/blur on Activity teardown without stray animators.
     */
    fun resetDepthBackdropImmediately(activity: Activity) {
        activeDepthModalCounts.remove(activity)
        val contentRoot = activity.findViewById<ViewGroup>(android.R.id.content)?.getChildAt(0) ?: return
        contentRoot.animate().cancel()
        contentRoot.scaleX = 1f
        contentRoot.scaleY = 1f
        contentRoot.alpha = 1f
        clearBlurEffect(contentRoot)
    }

    /**
     * Shows an AlertDialog with Apple modal depth continuity:
     * - Underlying Activity recedes (scale 0.955 + frosted blur on API 31+).
     * - Modal card enters via GPU transform/opacity (scale 0.94->1, translationY +10dp->0, alpha 0->1).
     * - Reference-counted so chained dialogs never prematurely un-blur the backdrop.
     * - Restores cleanly on dismiss (chains caller's onDismiss).
     */
    fun showDepthDialog(
        activity: Activity,
        dialog: AlertDialog,
        onDismiss: (() -> Unit)? = null
    ): Boolean {
        val reduced = isReducedMotion(activity)
        dialog.window?.apply {
            setDimAmount(if (reduced) 0.35f else 0.28f)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !reduced) {
                runCatching { setBackgroundBlurRadius(24) }
            }
        }
        var dismissed = false
        dialog.setOnDismissListener {
            if (!dismissed) {
                dismissed = true
                val next = ((activeDepthModalCounts[activity] ?: 1) - 1).coerceAtLeast(0)
                if (next == 0) {
                    activeDepthModalCounts.remove(activity)
                    if (!activity.isDestroyed) {
                        animateDepthBackdrop(activity, recede = false)
                    }
                } else {
                    activeDepthModalCounts[activity] = next
                }
            }
            onDismiss?.invoke()
        }
        val prevCount = activeDepthModalCounts[activity] ?: 0
        activeDepthModalCounts[activity] = prevCount + 1
        if (prevCount == 0) {
            animateDepthBackdrop(activity, recede = true)
        }
        val shown = runCatching { dialog.show() }.isSuccess
        if (!shown) {
            val next = ((activeDepthModalCounts[activity] ?: 1) - 1).coerceAtLeast(0)
            if (next == 0) {
                activeDepthModalCounts.remove(activity)
                if (!activity.isDestroyed) {
                    animateDepthBackdrop(activity, recede = false)
                }
            } else {
                activeDepthModalCounts[activity] = next
            }
            return false
        }
        if (!reduced) {
            dialog.window?.decorView?.let { decor ->
                decor.animate().cancel()
                decor.alpha = 0f
                decor.scaleX = 0.94f
                decor.scaleY = 0.94f
                decor.translationY = UiKit.dpF(activity, 10f)
                decor.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .translationY(0f)
                    .setDuration(DURATION_MODAL_ENTER_MS)
                    .setInterpolator(appleCurve())
                    .start()
            }
        }
        return true
    }

    /**
     * Animates an overlay card/sheet entrance using GPU transform & opacity only.
     */
    fun animateOverlaySheetEnter(view: View) {
        view.animate().cancel()
        if (isReducedMotion(view.context)) {
            view.alpha = 1f
            view.scaleX = 1f
            view.scaleY = 1f
            view.translationY = 0f
            return
        }
        view.alpha = 0f
        view.scaleX = 0.95f
        view.scaleY = 0.95f
        view.translationY = UiKit.dpF(view.context, 10f)
        view.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .translationY(0f)
            .setDuration(DURATION_MODAL_ENTER_MS)
            .setInterpolator(appleCurve())
            .start()
    }

    /**
     * Interruptible cross-fade + subtle vertical reveal for in-place panel switches.
     */
    fun animateInlineReveal(view: View, fromOffsetDp: Float = 6f) {
        view.animate().cancel()
        if (isReducedMotion(view.context)) {
            view.alpha = 1f
            view.translationY = 0f
            return
        }
        view.alpha = 0f
        view.translationY = UiKit.dpF(view.context, fromOffsetDp)
        view.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(DURATION_MICRO_MS)
            .setInterpolator(appleCurve())
            .start()
    }

    private fun applySoftBlurEffect(view: View) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                view.setRenderEffect(
                    RenderEffect.createBlurEffect(
                        MODAL_BACKDROP_BLUR_PX,
                        MODAL_BACKDROP_BLUR_PX,
                        Shader.TileMode.CLAMP
                    )
                )
            }
        }
    }

    private fun clearBlurEffect(view: View) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { view.setRenderEffect(null) }
        }
    }
}
