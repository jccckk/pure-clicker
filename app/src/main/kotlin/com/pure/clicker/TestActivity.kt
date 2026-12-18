package com.pure.clicker

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.pure.clicker.data.TaskStore
import com.pure.clicker.model.ClickTask
import com.pure.clicker.service.ClickerAccessibilityService
import com.pure.clicker.ui.AppleIconType
import com.pure.clicker.ui.AppleIconView
import com.pure.clicker.ui.ClickTestCanvasView
import com.pure.clicker.ui.TouchStats
import com.pure.clicker.ui.UiKit
import java.util.Locale

class TestActivity : Activity() {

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

    private var latestCanvasCount = 0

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

        // 1. Minimal Dark Glass Navigation Header (true dead-center "点击测试" + frosted right controls)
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
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        fun darkPill(label: String, bg: Int, fg: Int, onClick: () -> Unit): TextView = TextView(this).apply {
            text = label
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(fg)
            background = UiKit.roundedBg(bg, UiKit.dpF(this@TestActivity, 16f), UiKit.dp(this@TestActivity, 1), 0x26FFFFFF)
            setPadding(UiKit.dp(this@TestActivity, 9), UiKit.dp(this@TestActivity, 5), UiKit.dp(this@TestActivity, 9), UiKit.dp(this@TestActivity, 5))
            UiKit.attachPressBounce(this, pressedScale = 0.92f)
            setOnClickListener { onClick() }
        }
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
        val overlayPill = darkPill("呼出浮窗", 0x44007AFF, 0xFF7DD3FC.toInt()) {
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

        header.addView(backCircle, FrameLayout.LayoutParams(UiKit.dp(this, 36), UiKit.dp(this, 36), Gravity.START or Gravity.CENTER_VERTICAL))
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
            textSize = 12f
            setTextColor(0xFF8E9BB0.toInt())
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
            setTextColor(0xFF64748B.toInt())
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
            textSize = 12f
            setTextColor(0xFF8E9BB0.toInt())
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
            setTextColor(0xFF8E9BB0.toInt())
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
            textSize = 11.5f
            setTextColor(0xFF7B8CA6.toInt())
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
    }

    override fun onResume() {
        super.onResume()
        ClickerAccessibilityService.addStateListener(serviceListener)
        refreshLiveStatus()
    }

    override fun onPause() {
        ClickerAccessibilityService.removeStateListener(serviceListener)
        super.onPause()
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
        val playPauseCircle = FrameLayout(this).apply {
            val sz = UiKit.dp(this@TestActivity, if (isLandscape) 40 else 44)
            layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = UiKit.dp(this@TestActivity, 10) }
            background = UiKit.circleBg(Color.WHITE)
            capsulePlayIcon = AppleIconView(this@TestActivity, AppleIconType.PLAY, 0xFF0F172A.toInt(), 2.0f)
            addView(capsulePlayIcon, FrameLayout.LayoutParams(UiKit.dp(this@TestActivity, 20), UiKit.dp(this@TestActivity, 20), Gravity.CENTER))
            UiKit.attachPressBounce(this, pressedScale = 0.88f)
            setOnClickListener { onCapsulePlayPauseClicked() }
        }

        // Vibrant Apple Red circular Stop / Clear button
        val stopCircle = FrameLayout(this).apply {
            val sz = UiKit.dp(this@TestActivity, if (isLandscape) 40 else 44)
            layoutParams = LinearLayout.LayoutParams(sz, sz)
            background = UiKit.circleBg(UiKit.IOS_RED)
            addView(AppleIconView(this@TestActivity, AppleIconType.STOP, Color.WHITE, 2.0f), FrameLayout.LayoutParams(
                UiKit.dp(this@TestActivity, 18), UiKit.dp(this@TestActivity, 18), Gravity.CENTER
            ))
            UiKit.attachPressBounce(this, pressedScale = 0.88f)
            setOnClickListener { onCapsuleStopClicked() }
        }

        capsule.addView(statusCol)
        capsule.addView(playPauseCircle)
        capsule.addView(stopCircle)
        return capsule
    }

    private fun expectedTotalForTask(task: ClickTask?): Int = expectedCanvasGestures(task)

    companion object {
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
                    com.pure.clicker.model.ActionType.DOUBLE_CLICK -> rep * 2L
                    com.pure.clicker.model.ActionType.GLOBAL_BACK,
                    com.pure.clicker.model.ActionType.GLOBAL_HOME -> 0L
                    else -> rep
                }
            }
            val total = perLoop * task.loopCount.toLong()
            return total.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        }
    }

    private fun refreshLiveStatus() {
        val svc = ClickerAccessibilityService.instance
        val activeTask = (if (svc?.isOverlayShowing == true) svc.currentOverlayTask else null)
            ?: TaskStore.getActiveTask(this)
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
                    "${activeTask.name} · $loopLabel"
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
        if (svc.isOverlayShowing) {
            svc.expandOverlayIfCollapsed()
            val curName = svc.currentOverlayTask?.name ?: "当前方案"
            Toast.makeText(this, "悬浮窗已开启（$curName）", Toast.LENGTH_SHORT).show()
            refreshLiveStatus()
            return
        }
        val active = TaskStore.getActiveTask(this)
        if (active != null) {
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

    private fun showMoreMenu() {
        val items = arrayOf("清空测试统计", "呼出当前方案悬浮窗", "编辑当前方案", "关闭悬浮窗")
        AlertDialog.Builder(this)
            .setTitle("点击测试选项")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> canvasView.resetStats()
                    1 -> onOpenOverlayClicked()
                    2 -> {
                        val active = TaskStore.getActiveTask(this)
                        if (active != null) {
                            startActivity(Intent(this, TaskEditorActivity::class.java).putExtra(TaskEditorActivity.EXTRA_TASK_ID, active.id))
                        }
                    }
                    3 -> {
                        ClickerAccessibilityService.instance?.hideOverlay()
                        refreshLiveStatus()
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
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
