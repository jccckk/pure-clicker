package com.pure.clicker

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.pure.clicker.data.TaskStore
import com.pure.clicker.model.ActionType
import com.pure.clicker.model.ClickTask
import com.pure.clicker.service.ClickerAccessibilityService
import com.pure.clicker.ui.AppleIconType
import com.pure.clicker.ui.AppleIconView
import com.pure.clicker.ui.AppleMotion
import com.pure.clicker.ui.ClickTestCanvasView
import com.pure.clicker.ui.TouchStats
import com.pure.clicker.ui.UiKit
import java.util.Locale

class TestActivity : Activity() {

    private lateinit var orientPill: TextView
    private lateinit var tvCountMain: TextView
    private lateinit var tvCountTotal: TextView
    private lateinit var tvTpsMain: TextView
    private lateinit var tvMicroTelemetry: TextView
    private lateinit var progressBar: GlowingProgressBar
    private lateinit var canvasView: ClickTestCanvasView

    private lateinit var capsuleDot: View
    private lateinit var capsuleStatusTv: TextView
    private lateinit var capsuleSubTv: TextView
    private lateinit var capsulePlayIcon: AppleIconView
    private lateinit var playPauseCircle: FrameLayout
    private lateinit var stopCircle: FrameLayout

    private var latestCanvasCount = 0
    private var wasEngineActive = false
    private var lastFastStopMs = 0L
    private var lastFastPauseMs = 0L
    private var interceptedPointerId = MotionEvent.INVALID_POINTER_ID
    private var activeDialog: AlertDialog? = null
    private var overlayHiddenByDialog: Boolean = false
    private var transitioningToEditor: Boolean = false
    private var pendingOverlayTaskId: String? = null
    private var pendingAutoStartAfterOrient: Boolean = false
    private var trialOverlayConsumed: Boolean = false
    private var orientationAutoSwitched: Boolean = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingRotateFallback: Runnable? = null

    private val serviceListener: () -> Unit = {
        runOnUiThread {
            if (!isFinishing && !isDestroyed) {
                refreshLiveStatus()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        UiKit.applySystemBarAppearance(this, lightBars = false, barColor = UiKit.DARK_BG_TOP)

        val (sw, sh) = TaskStore.screenSize(this)
        val isLandscape = sw > sh
        val narrowPortrait = !isLandscape && (sw / resources.displayMetrics.density.coerceAtLeast(1f) < 400f)

        if (savedInstanceState != null) {
            pendingOverlayTaskId = savedInstanceState.getString(STATE_PENDING_TASK_ID)
            pendingAutoStartAfterOrient = savedInstanceState.getBoolean(STATE_PENDING_AUTO_START, false)
            trialOverlayConsumed = savedInstanceState.getBoolean(STATE_TRIAL_CONSUMED, false)
            orientationAutoSwitched = savedInstanceState.getBoolean(STATE_ORIENT_AUTO_SWITCHED, false)
        } else if (intent.getBooleanExtra(EXTRA_AUTO_LAUNCH_OVERLAY, false)) {
            val explicitId = intent.getStringExtra(EXTRA_TRIAL_TASK_ID)
            pendingOverlayTaskId = explicitId ?: TaskStore.getActiveTask(this)?.id
            trialOverlayConsumed = false
        }

        // If entering Trial Run for a scheme whose orientation differs from current display, auto-rotate first!
        val pendingTask = if (!trialOverlayConsumed) {
            pendingOverlayTaskId?.let { TaskStore.getTask(this, it) }
        } else null
        var waitingForOrientationFlip = false
        if (pendingTask != null) {
            val desired = resolveTrialOrientation(pendingTask, sw, sh)
            if (needsOrientationFlip(desired, sw, sh) && !orientationAutoSwitched) {
                waitingForOrientationFlip = true
                requestOrientationForTask(pendingTask, desired, autoStart = pendingAutoStartAfterOrient)
            }
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiKit.gradientPillBg(UiKit.DARK_BG_TOP, UiKit.DARK_BG_BOTTOM, 0f)
        }
        UiKit.applySystemBarPadding(
            root,
            extraHorizDp = if (isLandscape) 20 else 16,
            extraTopDp = if (isLandscape) 6 else 10,
            extraBottomDp = if (isLandscape) 8 else 14
        )

        // 1. Minimal Dark Glass Navigation Header (< + orient toggle ... "点击测试" ... 清空 + 呼出浮窗 + ···)
        val header = FrameLayout(this).apply {
            setPadding(0, 0, 0, UiKit.dp(this@TestActivity, if (isLandscape) 6 else 12))
        }
        val backCircle = UiKit.makeIosCircleButton(
            context = this,
            icon = AppleIconType.CHEVRON_LEFT,
            sizeDp = 36,
            iconDp = 18,
            fillColor = 0x1EFFFFFF,
            iconColor = Color.WHITE,
            strokeColor = 0x26FFFFFF,
            elevationDp = 0f
        ) {
            finish()
        }
        val titleTv = TextView(this).apply {
            text = "点击测试"
            textSize = if (narrowPortrait) 15.5f else 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        fun darkPill(label: String, bg: Int, fg: Int, onClick: () -> Unit): TextView = TextView(this).apply {
            text = label
            textSize = if (narrowPortrait) 11f else 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(fg)
            background = UiKit.roundedBg(bg, UiKit.dpF(this@TestActivity, 16f), UiKit.dp(this@TestActivity, 1), 0x26FFFFFF)
            val ph = UiKit.dp(this@TestActivity, if (narrowPortrait) 7 else 9)
            setPadding(ph, UiKit.dp(this@TestActivity, 5), ph, UiKit.dp(this@TestActivity, 5))
            UiKit.attachPressBounce(this, pressedScale = 0.92f)
            setOnClickListener { onClick() }
        }
        val leftActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        orientPill = darkPill(if (isLandscape) "切竖屏" else "切横屏", 0x1EFFFFFF, 0xFFE2E8F0.toInt()) {
            toggleCanvasOrientation()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = UiKit.dp(this@TestActivity, 6)
            }
        }
        leftActions.addView(backCircle, LinearLayout.LayoutParams(UiKit.dp(this, 36), UiKit.dp(this, 36)))
        leftActions.addView(orientPill)

        val rightActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val clearPill = darkPill("清空", 0x1EFFFFFF, 0xFFE2E8F0.toInt()) {
            canvasView.resetStats()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = UiKit.dp(this@TestActivity, 5)
            }
        }
        val overlayPill = darkPill(if (narrowPortrait) "浮窗" else "呼出浮窗", 0x44007AFF, 0xFF7DD3FC.toInt()) {
            onOpenOverlayClicked()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = UiKit.dp(this@TestActivity, 5)
            }
        }
        val moreCircle = UiKit.makeIosCircleButton(
            context = this,
            icon = AppleIconType.MORE_DOTS,
            sizeDp = 36,
            iconDp = 18,
            fillColor = 0x1EFFFFFF,
            iconColor = Color.WHITE,
            strokeColor = 0x26FFFFFF,
            elevationDp = 0f
        ) {
            showMoreMenu()
        }
        rightActions.addView(clearPill)
        rightActions.addView(overlayPill)
        rightActions.addView(moreCircle)

        header.addView(leftActions, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.START or Gravity.CENTER_VERTICAL))
        header.addView(titleTv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        header.addView(rightActions, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.END or Gravity.CENTER_VERTICAL))

        // 2. Pro Telemetry HUD (已完成手势 24 / 40   |   实时频率 10.5 次/秒) + Glowing Progress Bar
        val metricsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            setPadding(UiKit.dp(this@TestActivity, 4), 0, UiKit.dp(this@TestActivity, 4), UiKit.dp(this@TestActivity, if (isLandscape) 6 else 10))
        }

        val leftMetric = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        leftMetric.addView(TextView(this).apply {
            text = "已完成手势"
            textSize = 12.5f
            setTextColor(0xFFAAB8CC.toInt())
        })
        val leftValRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
        }
        tvCountMain = TextView(this).apply {
            text = "0"
            textSize = if (isLandscape) 26f else 34f
            typeface = Typeface.DEFAULT_BOLD
            fontFeatureSettings = "tnum"
            setTextColor(Color.WHITE)
        }
        tvCountTotal = TextView(this).apply {
            text = " 次"
            textSize = if (isLandscape) 14f else 16f
            fontFeatureSettings = "tnum"
            setTextColor(0xFF8FA3BF.toInt())
            setPadding(UiKit.dp(this@TestActivity, 4), 0, 0, UiKit.dp(this@TestActivity, 4))
        }
        leftValRow.addView(tvCountMain)
        leftValRow.addView(tvCountTotal)
        leftMetric.addView(leftValRow)

        val rightMetric = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.START
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = UiKit.dp(this@TestActivity, 16)
            }
        }
        rightMetric.addView(TextView(this).apply {
            text = "实时频率"
            textSize = 12.5f
            setTextColor(0xFFAAB8CC.toInt())
        })
        val rightValRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
        }
        tvTpsMain = TextView(this).apply {
            text = "0.0"
            textSize = if (isLandscape) 26f else 34f
            typeface = Typeface.DEFAULT_BOLD
            fontFeatureSettings = "tnum"
            setTextColor(Color.WHITE)
        }
        rightValRow.addView(tvTpsMain)
        rightValRow.addView(TextView(this).apply {
            text = "次/秒"
            textSize = 13f
            setTextColor(0xFFAAB8CC.toInt())
            setPadding(UiKit.dp(this@TestActivity, 4), 0, 0, UiKit.dp(this@TestActivity, 5))
        })
        rightMetric.addView(rightValRow)

        metricsRow.addView(leftMetric)
        metricsRow.addView(rightMetric)

        progressBar = GlowingProgressBar(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                UiKit.dp(this@TestActivity, 10)
            )
        }

        tvMicroTelemetry = TextView(this).apply {
            text = "坐标: (0, 0) · 按下: 0 ms · 间隔: 0 ms · 最近: 等待点击"
            textSize = 12f
            setTextColor(0xFF9FB0C8.toInt())
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(UiKit.dp(this@TestActivity, 4), UiKit.dp(this@TestActivity, 4), UiKit.dp(this@TestActivity, 4), UiKit.dp(this@TestActivity, 6))
        }

        // 3. Precision Dark Dot-Matrix Canvas
        val canvasStage = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        canvasView = ClickTestCanvasView(this) { stats -> updateHud(stats) }
        canvasStage.addView(canvasView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        // 4. Floating Dark Frosted Glass Control Capsule (Screen 3 Bottom Dock)
        val controlCapsule = buildBottomGlassCapsule(isLandscape)

        root.addView(header)
        root.addView(metricsRow)
        root.addView(progressBar)
        root.addView(tvMicroTelemetry)
        root.addView(canvasStage)
        root.addView(controlCapsule)
        setContentView(root)

        refreshLiveStatus()

        if (pendingTask != null && !waitingForOrientationFlip) {
            // After an auto-rotation flip, let Android finish the ~320ms rotation transition before attaching overlay
            val launchDelayMs = if (orientationAutoSwitched) 360L else 60L
            root.postDelayed({
                if (!isFinishing && !isDestroyed) {
                    launchPendingTrialOverlay(pendingTask)
                }
            }, launchDelayMs)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_PENDING_TASK_ID, pendingOverlayTaskId)
        outState.putBoolean(STATE_PENDING_AUTO_START, pendingAutoStartAfterOrient)
        outState.putBoolean(STATE_TRIAL_CONSUMED, trialOverlayConsumed)
        outState.putBoolean(STATE_ORIENT_AUTO_SWITCHED, orientationAutoSwitched)
    }

    override fun onResume() {
        super.onResume()
        val svc = ClickerAccessibilityService.instance
        wasEngineActive = svc?.isTaskRunning == true || svc?.isTaskPaused == true
        transitioningToEditor = false
        if (activeDialog?.isShowing == true && !overlayHiddenByDialog &&
            svc != null && svc.isOverlayShowing && !svc.isTaskRunning && !svc.isTaskPaused
        ) {
            overlayHiddenByDialog = svc.setOverlayTemporarilyHidden(true)
        }
        ClickerAccessibilityService.addStateListener(serviceListener)
        refreshLiveStatus()
    }

    override fun onPause() {
        ClickerAccessibilityService.removeStateListener(serviceListener)
        if (overlayHiddenByDialog && !transitioningToEditor && !isChangingConfigurations) {
            overlayHiddenByDialog = false
            ClickerAccessibilityService.instance?.setOverlayTemporarilyHidden(false)
        }
        super.onPause()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val action = ev.actionMasked
        if (interceptedPointerId != MotionEvent.INVALID_POINTER_ID) {
            when (action) {
                MotionEvent.ACTION_MOVE -> {
                    if (ev.pointerCount == 1 && ev.getPointerId(0) == interceptedPointerId) return true
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    if (ev.getPointerId(ev.actionIndex) == interceptedPointerId) {
                        interceptedPointerId = MotionEvent.INVALID_POINTER_ID
                        return true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val idx = ev.findPointerIndex(interceptedPointerId)
                    interceptedPointerId = MotionEvent.INVALID_POINTER_ID
                    if (idx >= 0) return true
                }
            }
        }
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
            val svc = ClickerAccessibilityService.instance
            if (svc != null && svc.isTaskRunning && ::stopCircle.isInitialized && ::playPauseCircle.isInitialized) {
                val idx = ev.actionIndex
                val px = ev.getX(idx)
                val py = ev.getY(idx)
                // 3dp touch pad keeps a 4dp dead-zone between Pause and Stop (10dp marginEnd) so hitboxes never overlap
                val pad = UiKit.dpF(this, 3f)
                val now = SystemClock.uptimeMillis()
                when {
                    isTouchInView(stopCircle, px, py, pad) -> {
                        interceptedPointerId = ev.getPointerId(idx)
                        if (now - lastFastStopMs >= 300L) {
                            lastFastStopMs = now
                            pulseCircle(stopCircle)
                            onCapsuleStopClicked()
                        }
                        return true
                    }
                    isTouchInView(playPauseCircle, px, py, pad) -> {
                        interceptedPointerId = ev.getPointerId(idx)
                        if (now - lastFastPauseMs >= 300L) {
                            lastFastPauseMs = now
                            pulseCircle(playPauseCircle)
                            onCapsulePlayPauseClicked()
                        }
                        return true
                    }
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun isTouchInView(view: View, windowX: Float, windowY: Float, padPx: Float): Boolean {
        if (view.visibility != View.VISIBLE || view.width <= 0 || view.height <= 0) return false
        val loc = IntArray(2)
        view.getLocationInWindow(loc)
        val left = loc[0] - padPx
        val top = loc[1] - padPx
        val right = loc[0] + view.width + padPx
        val bottom = loc[1] + view.height + padPx
        return windowX in left..right && windowY in top..bottom
    }

    private fun pulseCircle(view: View) {
        view.animate().cancel()
        if (AppleMotion.isReducedMotion(this)) {
            view.scaleX = 1f
            view.scaleY = 1f
            view.alpha = 1f
            return
        }
        view.scaleX = 0.96f
        view.scaleY = 0.96f
        view.alpha = 0.90f
        view.animate()
            .scaleX(1f)
            .scaleY(1f)
            .alpha(1f)
            .setDuration(AppleMotion.DURATION_MICRO_MS)
            .setInterpolator(AppleMotion.springInterpolator())
            .start()
    }

    override fun finish() {
        super.finish()
        AppleMotion.applyPopTransition(this)
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        pendingRotateFallback = null
        runCatching { activeDialog?.dismiss() }
        activeDialog = null
        AppleMotion.resetDepthBackdropImmediately(this)
        if (overlayHiddenByDialog && !transitioningToEditor && !isChangingConfigurations) {
            overlayHiddenByDialog = false
            ClickerAccessibilityService.instance?.setOverlayTemporarilyHidden(false)
        }
        super.onDestroy()
    }

    private fun buildBottomGlassCapsule(isLandscape: Boolean): LinearLayout {
        val capsule = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiKit.roundedBg(UiKit.DARK_GLASS, UiKit.dpF(this@TestActivity, 32f), UiKit.dp(this@TestActivity, 1), UiKit.DARK_GLASS_STROKE)
            val ph = UiKit.dp(this@TestActivity, 14)
            val pv = UiKit.dp(this@TestActivity, if (isLandscape) 8 else 11)
            setPadding(ph, pv, UiKit.dp(this@TestActivity, 11), pv)
            layoutParams = LinearLayout.LayoutParams(
                if (isLandscape) UiKit.dp(this@TestActivity, 460) else LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = UiKit.dp(this@TestActivity, 6)
            }
        }

        val grip = AppleIconView(this, AppleIconType.GRIP_DOTS, 0xFF64748B.toInt(), 1.8f)
        capsule.addView(grip, LinearLayout.LayoutParams(UiKit.dp(this, 18), UiKit.dp(this, 22)).apply {
            marginEnd = UiKit.dp(this@TestActivity, 10)
        })

        val statusCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val statusTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        capsuleDot = View(this).apply {
            val sz = UiKit.dp(this@TestActivity, 7)
            layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = UiKit.dp(this@TestActivity, 6) }
            background = UiKit.circleBg(UiKit.IOS_BLUE)
        }
        capsuleStatusTv = TextView(this).apply {
            text = "就绪"
            textSize = 14.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        }
        statusTop.addView(capsuleDot)
        statusTop.addView(capsuleStatusTv)

        capsuleSubTv = TextView(this).apply {
            text = "点击右侧 ▶ 直接运行当前方案"
            textSize = 12f
            setTextColor(0xFF94A3B8.toInt())
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, UiKit.dp(this@TestActivity, 2), 0, 0)
        }
        statusCol.addView(statusTop)
        statusCol.addView(capsuleSubTv)

        // Pure White circular Play/Pause button
        playPauseCircle = FrameLayout(this).apply {
            val sz = UiKit.dp(this@TestActivity, if (isLandscape) 40 else 44)
            layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = UiKit.dp(this@TestActivity, 10) }
            background = UiKit.circleBg(Color.WHITE)
            capsulePlayIcon = AppleIconView(this@TestActivity, AppleIconType.PLAY, 0xFF0F172A.toInt(), 2.0f)
            addView(capsulePlayIcon, FrameLayout.LayoutParams(UiKit.dp(this@TestActivity, 20), UiKit.dp(this@TestActivity, 20), Gravity.CENTER))
            UiKit.attachPressBounce(this, pressedScale = 0.88f)
            setOnClickListener {
                if (SystemClock.uptimeMillis() - lastFastPauseMs < 300L) return@setOnClickListener
                onCapsulePlayPauseClicked()
            }
        }

        // Vibrant Apple Red circular Stop / Clear button
        stopCircle = FrameLayout(this).apply {
            val sz = UiKit.dp(this@TestActivity, if (isLandscape) 40 else 44)
            layoutParams = LinearLayout.LayoutParams(sz, sz)
            background = UiKit.circleBg(UiKit.IOS_RED)
            addView(AppleIconView(this@TestActivity, AppleIconType.STOP, Color.WHITE, 2.0f), FrameLayout.LayoutParams(
                UiKit.dp(this@TestActivity, 18), UiKit.dp(this@TestActivity, 18), Gravity.CENTER
            ))
            UiKit.attachPressBounce(this, pressedScale = 0.88f)
            setOnClickListener {
                if (SystemClock.uptimeMillis() - lastFastStopMs < 300L) return@setOnClickListener
                onCapsuleStopClicked()
            }
        }

        capsule.addView(statusCol)
        capsule.addView(playPauseCircle)
        capsule.addView(stopCircle)
        return capsule
    }

    private fun expectedTotalForTask(task: ClickTask?): Int = expectedCanvasGestures(task)

    enum class TrialOrientation { LANDSCAPE, PORTRAIT, CURRENT }

    companion object {
        const val EXTRA_TRIAL_TASK_ID = "trial_task_id"
        const val EXTRA_AUTO_LAUNCH_OVERLAY = "auto_launch_overlay"
        private const val STATE_PENDING_TASK_ID = "state_pending_task_id"
        private const val STATE_PENDING_AUTO_START = "state_pending_auto_start"
        private const val STATE_TRIAL_CONSUMED = "state_trial_consumed"
        private const val STATE_ORIENT_AUTO_SWITCHED = "state_orient_auto_switched"

        /**
         * Determines the ideal canvas orientation for testing a scheme:
         * 1. Explicit reference resolution (refWidth vs refHeight) when recorded.
         * 2. Coordinate inference fallback when refWidth/refHeight is unset.
         */
        fun resolveTrialOrientation(task: ClickTask?, screenW: Int, screenH: Int): TrialOrientation {
            if (task == null) return TrialOrientation.CURRENT
            if (task.refWidth > 0 && task.refHeight > 0 && task.refWidth != task.refHeight) {
                return if (task.refWidth > task.refHeight) TrialOrientation.LANDSCAPE else TrialOrientation.PORTRAIT
            }
            val pts = mutableListOf<Pair<Float, Float>>()
            for (a in task.actions) {
                if (!a.type.needsMarker) continue
                when (a.type) {
                    ActionType.MULTI_TOUCH -> {
                        if (a.multiPoints.isEmpty()) pts.add(a.x to a.y)
                        else a.multiPoints.forEach { pts.add(it.x to it.y) }
                    }
                    ActionType.SWIPE -> {
                        pts.add(a.x to a.y)
                        pts.add(a.endX to a.endY)
                    }
                    else -> pts.add(a.x to a.y)
                }
            }
            if (pts.isEmpty()) return TrialOrientation.CURRENT
            val shortSide = minOf(screenW, screenH).toFloat()
            val maxX = pts.maxOf { it.first }
            val maxY = pts.maxOf { it.second }
            return when {
                maxX > shortSide && maxY <= shortSide -> TrialOrientation.LANDSCAPE
                maxY > shortSide && maxX <= shortSide -> TrialOrientation.PORTRAIT
                else -> TrialOrientation.CURRENT
            }
        }

        fun resolveTargetScreenSize(orientation: TrialOrientation, screenW: Int, screenH: Int): Pair<Int, Int> = when (orientation) {
            TrialOrientation.LANDSCAPE -> maxOf(screenW, screenH) to minOf(screenW, screenH)
            TrialOrientation.PORTRAIT -> minOf(screenW, screenH) to maxOf(screenW, screenH)
            TrialOrientation.CURRENT -> screenW to screenH
        }

        fun needsOrientationFlip(orientation: TrialOrientation, screenW: Int, screenH: Int): Boolean = when (orientation) {
            TrialOrientation.LANDSCAPE -> screenW < screenH
            TrialOrientation.PORTRAIT -> screenW > screenH
            TrialOrientation.CURRENT -> false
        }

        /**
         * Calculates expected touch events received by ClickTestCanvasView for a finite-loop task:
         * DOUBLE_CLICK dispatches 2 touches per repeat; GLOBAL_BACK/GLOBAL_HOME dispatch 0 canvas touches.
         */
        fun expectedCanvasGestures(task: ClickTask?): Int {
            if (task == null || task.loopCount <= 0 || task.actions.isEmpty()) return 0
            var perLoop = 0L
            for (a in task.actions) {
                val rep = a.repeatCount.coerceAtLeast(1).toLong()
                perLoop += when (a.type) {
                    ActionType.DOUBLE_CLICK -> rep * 2L
                    ActionType.GLOBAL_BACK,
                    ActionType.GLOBAL_HOME -> 0L
                    else -> rep
                }
            }
            val total = perLoop * task.loopCount.toLong()
            return total.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        }
    }

    private fun requestOrientationForTask(task: ClickTask, desired: TrialOrientation, autoStart: Boolean) {
        pendingOverlayTaskId = task.id
        pendingAutoStartAfterOrient = autoStart
        trialOverlayConsumed = false
        orientationAutoSwitched = true

        val targetOrient = if (desired == TrialOrientation.LANDSCAPE) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        }
        requestedOrientation = targetOrient

        // Fallback if host emulator / split-screen window refuses orientation change
        pendingRotateFallback?.let { mainHandler.removeCallbacks(it) }
        val fallback = Runnable {
            if (isFinishing || isDestroyed || isChangingConfigurations || trialOverlayConsumed) return@Runnable
            val (curW, curH) = TaskStore.screenSize(this)
            if (!needsOrientationFlip(desired, curW, curH)) {
                launchPendingTrialOverlay(task)
            } else {
                handleLockedOrientationFallback(task, desired)
            }
        }
        pendingRotateFallback = fallback
        mainHandler.postDelayed(fallback, 700L)
    }

    private fun handleLockedOrientationFallback(task: ClickTask, desired: TrialOrientation) {
        pendingOverlayTaskId = null
        val wantAutoStart = pendingAutoStartAfterOrient
        pendingAutoStartAfterOrient = false
        trialOverlayConsumed = true
        val svc = ClickerAccessibilityService.instance
        val wantLabel = if (desired == TrialOrientation.LANDSCAPE) "横屏" else "竖屏"
        val (curW, curH) = TaskStore.screenSize(this)
        val dialog = AlertDialog.Builder(this)
            .setTitle("当前窗口未自动切换$wantLabel")
            .setMessage("「${task.name}」为${wantLabel}键位方案（${task.refWidth}×${task.refHeight}），当前窗口被系统或模拟器锁定在 ${curW}×${curH}。你可以手动旋转设备，或按当前画面比例临时试运行（不会修改原保存方案）。")
            .setPositiveButton("临时按比例试运行") { _, _ ->
                val tempScaled = task.scaledTo(curW, curH)
                if (svc != null) {
                    if (wantAutoStart) {
                        svc.startTask(tempScaled)
                    } else {
                        svc.showTaskOverlay(tempScaled)
                    }
                    refreshLiveStatus()
                }
            }
            .setNeutralButton("仍直接打开浮窗") { _, _ ->
                if (svc != null) {
                    svc.showTaskOverlay(task)
                    refreshLiveStatus()
                }
            }
            .setNegativeButton("取消", null)
            .create()
        showDialogWithOverlayHidden(dialog)
    }

    private fun launchPendingTrialOverlay(task: ClickTask) {
        if (trialOverlayConsumed) return
        pendingRotateFallback?.let { mainHandler.removeCallbacks(it) }
        pendingRotateFallback = null
        pendingOverlayTaskId = null
        val wantAutoStart = pendingAutoStartAfterOrient
        pendingAutoStartAfterOrient = false
        trialOverlayConsumed = true

        val svc = ClickerAccessibilityService.instance
        if (svc == null) {
            Toast.makeText(this, "请先在首页开启无障碍服务", Toast.LENGTH_SHORT).show()
            return
        }
        svc.setOverlayTemporarilyHidden(false)
        if (wantAutoStart) {
            svc.startTask(task)
        } else {
            svc.showTaskOverlay(task)
            val (curW, curH) = TaskStore.screenSize(this)
            val orientNote = if (orientationAutoSwitched) {
                "已自动切换${if (curW > curH) "横屏" else "竖屏"}并加载"
            } else {
                "已加载"
            }
            Toast.makeText(this, "${orientNote}「${task.name}」浮窗，点击 ▶ 开始试运行", Toast.LENGTH_SHORT).show()
        }
        refreshLiveStatus()
    }

    private fun toggleCanvasOrientation() {
        val svc = ClickerAccessibilityService.instance
        if (svc != null && (svc.isTaskRunning || svc.isTaskPaused)) {
            svc.stopTask()
        }
        val (sw, sh) = TaskStore.screenSize(this)
        val targetIsLandscape = sw <= sh
        requestedOrientation = if (targetIsLandscape) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        }
        mainHandler.postDelayed({
            if (isFinishing || isDestroyed || isChangingConfigurations) return@postDelayed
            val (nw, nh) = TaskStore.screenSize(this)
            if ((nw > nh) != targetIsLandscape) {
                Toast.makeText(this, "当前模拟器/分屏窗口不支持强制旋转", Toast.LENGTH_SHORT).show()
            }
        }, 650L)
    }

    private fun refreshLiveStatus() {
        val svc = ClickerAccessibilityService.instance
        val nowRunning = svc?.isTaskRunning == true
        val nowPaused = svc?.isTaskPaused == true
        val nowActive = nowRunning || nowPaused
        if (!wasEngineActive && nowRunning && latestCanvasCount > 0 && ::canvasView.isInitialized) {
            wasEngineActive = true
            canvasView.resetStats()
            return
        }
        wasEngineActive = nowActive
        val activeTask = (if (svc?.isOverlayShowing == true) svc.currentOverlayTask else null)
            ?: TaskStore.getActiveTask(this)
        val (sw, sh) = TaskStore.screenSize(this)
        val isLandscape = sw > sh
        if (::orientPill.isInitialized) {
            val desired = resolveTrialOrientation(activeTask, sw, sh)
            val mismatch = needsOrientationFlip(desired, sw, sh)
            val targetLabel = if (isLandscape) "切竖屏" else "切横屏"
            orientPill.text = if (mismatch) "↻ $targetLabel" else targetLabel
            orientPill.setTextColor(if (mismatch) 0xFFFDE68A.toInt() else 0xFFE2E8F0.toInt())
            orientPill.background = UiKit.roundedBg(
                if (mismatch) 0x55F59E0B else 0x1EFFFFFF,
                UiKit.dpF(this, 16f),
                UiKit.dp(this, 1),
                if (mismatch) 0x88F59E0B.toInt() else 0x26FFFFFF
            )
        }
        val expected = expectedTotalForTask(activeTask)
        tvCountTotal.text = if (expected > 0) " / $expected" else " 次"

        val ratio = if (expected > 0) {
            (latestCanvasCount.toFloat() / expected.toFloat()).coerceIn(0f, 1f)
        } else if (latestCanvasCount > 0) {
            ((latestCanvasCount % 20) / 20f).coerceAtLeast(0.15f)
        } else {
            0f
        }
        progressBar.setProgress(ratio)

        when {
            svc?.isTaskRunning == true -> {
                capsuleDot.background = UiKit.circleBg(UiKit.IOS_GREEN)
                capsuleStatusTv.text = "运行中"
                val loopNum = svc.currentLoopNumber.coerceAtLeast(1)
                val totalLoops = activeTask?.loopCount ?: 0
                capsuleSubTv.text = if (totalLoops > 0) "第 $loopNum 轮 / 共 $totalLoops 轮" else "第 $loopNum 轮 · 无限循环"
                capsulePlayIcon.setIcon(AppleIconType.PAUSE, 0xFF0F172A.toInt())
            }
            svc?.isTaskPaused == true -> {
                capsuleDot.background = UiKit.circleBg(UiKit.IOS_ORANGE)
                capsuleStatusTv.text = "已暂停"
                val loopNum = svc.currentLoopNumber.coerceAtLeast(1)
                val totalLoops = activeTask?.loopCount ?: 0
                capsuleSubTv.text = if (totalLoops > 0) "第 $loopNum 轮 / 共 $totalLoops 轮 · 点击 ▶ 继续" else "第 $loopNum 轮 · 点击 ▶ 继续"
                capsulePlayIcon.setIcon(AppleIconType.PLAY, 0xFF0F172A.toInt())
            }
            else -> {
                capsuleDot.background = UiKit.circleBg(UiKit.IOS_BLUE)
                capsuleStatusTv.text = if (svc == null) "无障碍未开启" else "就绪"
                capsuleSubTv.text = if (activeTask != null) {
                    val loopLabel = if (activeTask.loopCount == 0) "无限" else "共 ${activeTask.loopCount} 轮"
                    val desired = resolveTrialOrientation(activeTask, sw, sh)
                    val orientHint = if (needsOrientationFlip(desired, sw, sh)) {
                        " · 将自动切${if (desired == TrialOrientation.LANDSCAPE) "横屏" else "竖屏"}"
                    } else ""
                    "${activeTask.name} · $loopLabel$orientHint"
                } else {
                    "暂无方案，请先返回首页创建"
                }
                capsulePlayIcon.setIcon(AppleIconType.PLAY, 0xFF0F172A.toInt())
            }
        }
    }

    private fun onOpenOverlayClicked() {
        val svc = ClickerAccessibilityService.instance
        if (svc == null) {
            Toast.makeText(this, "请先在首页开启无障碍服务", Toast.LENGTH_SHORT).show()
            return
        }
        if (svc.isRecording) {
            Toast.makeText(this, "当前正在手势录制中，请先完成或取消录制", Toast.LENGTH_SHORT).show()
            return
        }
        if (svc.isTaskRunning) {
            val runningName = svc.currentOverlayTask?.name ?: "当前方案"
            Toast.makeText(this, "「$runningName」正在运行中，未中断执行", Toast.LENGTH_SHORT).show()
            return
        }
        val (sw, sh) = TaskStore.screenSize(this)
        if (svc.isOverlayShowing) {
            val cur = svc.currentOverlayTask
            val desired = resolveTrialOrientation(cur, sw, sh)
            if (cur != null && needsOrientationFlip(desired, sw, sh)) {
                requestOrientationForTask(cur, desired, autoStart = false)
                return
            }
            svc.setOverlayTemporarilyHidden(false)
            svc.expandOverlayIfCollapsed()
            val curName = cur?.name ?: "当前方案"
            Toast.makeText(this, "悬浮窗已开启（$curName）", Toast.LENGTH_SHORT).show()
            refreshLiveStatus()
            return
        }
        val active = TaskStore.getActiveTask(this)
        if (active != null) {
            val desired = resolveTrialOrientation(active, sw, sh)
            if (needsOrientationFlip(desired, sw, sh)) {
                requestOrientationForTask(active, desired, autoStart = false)
                return
            }
            if (svc.isTaskPaused && svc.currentOverlayTask?.id == active.id) {
                Toast.makeText(this, "「${active.name}」已暂停，可点击浮窗或下方 ▶ 继续", Toast.LENGTH_SHORT).show()
            } else {
                svc.showTaskOverlay(active)
                Toast.makeText(this, "已加载当前方案「${active.name}」，点击悬浮窗或下方 ▶ 开始测试", Toast.LENGTH_SHORT).show()
            }
        } else {
            Toast.makeText(this, "暂无方案，请先返回首页创建方案", Toast.LENGTH_SHORT).show()
        }
        refreshLiveStatus()
    }

    private fun onCapsulePlayPauseClicked() {
        val svc = ClickerAccessibilityService.instance
        if (svc == null) {
            Toast.makeText(this, "请先在首页开启无障碍服务", Toast.LENGTH_SHORT).show()
            return
        }
        when {
            svc.isTaskRunning -> svc.pauseTask()
            svc.isTaskPaused -> svc.resumeTask(svc.currentOverlayTask)
            else -> {
                val target = svc.currentOverlayTask ?: TaskStore.getActiveTask(this)
                if (target == null) {
                    Toast.makeText(this, "暂无方案，请先创建方案", Toast.LENGTH_SHORT).show()
                    return
                }
                val (sw, sh) = TaskStore.screenSize(this)
                val desired = resolveTrialOrientation(target, sw, sh)
                if (needsOrientationFlip(desired, sw, sh)) {
                    requestOrientationForTask(target, desired, autoStart = true)
                    return
                }
                svc.startTask(target)
            }
        }
        refreshLiveStatus()
    }

    private fun onCapsuleStopClicked() {
        val svc = ClickerAccessibilityService.instance
        if (svc != null && (svc.isTaskRunning || svc.isTaskPaused)) {
            svc.stopTask()
            Toast.makeText(this, "已停止任务", Toast.LENGTH_SHORT).show()
        } else {
            canvasView.resetStats()
            Toast.makeText(this, "已清空测试统计", Toast.LENGTH_SHORT).show()
        }
        refreshLiveStatus()
    }

    private fun showDialogWithOverlayHidden(
        dialog: AlertDialog,
        shouldRestoreOnDismiss: () -> Boolean = { true }
    ) {
        activeDialog?.takeIf { it.isShowing }?.dismiss()
        activeDialog = dialog
        val svc = ClickerAccessibilityService.instance
        overlayHiddenByDialog = svc != null && svc.isOverlayShowing && !svc.isTaskRunning && !svc.isTaskPaused &&
            svc.setOverlayTemporarilyHidden(true)
        val shown = AppleMotion.showDepthDialog(this, dialog) {
            if (activeDialog === dialog) activeDialog = null
            if (overlayHiddenByDialog) {
                overlayHiddenByDialog = false
                if (shouldRestoreOnDismiss()) {
                    ClickerAccessibilityService.instance?.setOverlayTemporarilyHidden(false)
                }
            }
        }
        if (!shown) {
            if (activeDialog === dialog) activeDialog = null
            if (overlayHiddenByDialog) {
                overlayHiddenByDialog = false
                ClickerAccessibilityService.instance?.setOverlayTemporarilyHidden(false)
            }
        }
    }

    private fun showMoreMenu() {
        val items = arrayOf("编辑当前方案", "关闭悬浮窗")
        var keepOverlayHidden = false
        val dialog = AlertDialog.Builder(this)
            .setTitle("更多操作")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> {
                        val active = TaskStore.getActiveTask(this)
                        if (active != null) {
                            keepOverlayHidden = true
                            transitioningToEditor = true
                            startActivity(Intent(this, TaskEditorActivity::class.java).putExtra(TaskEditorActivity.EXTRA_TASK_ID, active.id))
                            AppleMotion.applyPushTransition(this)
                        } else {
                            Toast.makeText(this, "暂无方案可编辑", Toast.LENGTH_SHORT).show()
                        }
                    }
                    1 -> {
                        keepOverlayHidden = true
                        ClickerAccessibilityService.instance?.hideOverlay()
                        refreshLiveStatus()
                    }
                }
            }
            .setNegativeButton("取消", null)
            .create()
        showDialogWithOverlayHidden(dialog) { !keepOverlayHidden }
    }

    private fun updateHud(stats: TouchStats) {
        latestCanvasCount = stats.totalEvents
        tvCountMain.text = "${stats.totalEvents}"
        tvTpsMain.text = String.format(Locale.US, "%.1f", stats.tps)
        tvMicroTelemetry.text = "坐标: (${stats.lastX.toInt()}, ${stats.lastY.toInt()}) · 按下: ${stats.pressDurationMs} ms · 间隔: ${stats.intervalMs} ms · 最近: ${stats.lastGestureLabel}"
        refreshLiveStatus()
    }

    /**
     * Slim Apple Pro glowing cyan-blue progress bar matching Screen 3.
     */
    private class GlowingProgressBar(context: Context) : View(context) {
        private var progress = 0f
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF1A2942.toInt()
            style = Paint.Style.FILL
        }
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x4438BDF8
            style = Paint.Style.FILL
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }

        fun setProgress(value: Float) {
            val clamped = value.coerceIn(0f, 1f)
            if (progress != clamped) {
                progress = clamped
                invalidate()
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val cy = height / 2f
            val barH = UiKit.dpF(context, 4.2f)
            val r = barH / 2f
            canvas.drawRoundRect(0f, cy - r, w, cy + r, r, r, trackPaint)
            if (progress > 0.005f) {
                val fillW = (w * progress).coerceAtLeast(barH * 2f)
                canvas.drawRoundRect(0f, cy - r * 1.9f, fillW, cy + r * 1.9f, r * 1.9f, r * 1.9f, glowPaint)
                fillPaint.shader = LinearGradient(
                    0f, 0f, fillW, 0f,
                    0xFF38BDF8.toInt(), 0xFF0A84FF.toInt(),
                    Shader.TileMode.CLAMP
                )
                canvas.drawRoundRect(0f, cy - r, fillW, cy + r, r, r, fillPaint)
            }
        }
    }
}
