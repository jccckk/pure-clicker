package com.pure.clicker

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.pure.clicker.data.TaskStore
import com.pure.clicker.model.ActionType
import com.pure.clicker.model.ClickAction
import com.pure.clicker.model.ClickTask
import com.pure.clicker.service.AlarmReceiver
import com.pure.clicker.service.ClickerAccessibilityService
import com.pure.clicker.shizuku.ShizukuManager
import com.pure.clicker.ui.UiKit
import com.pure.clicker.util.BuildInfo
import com.pure.clicker.util.InputBounds
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    private lateinit var permBanner: LinearLayout
    private lateinit var bannerTitleTv: TextView
    private lateinit var bannerSubTv: TextView
    private lateinit var bannerBtnTv: TextView
    private lateinit var activeTaskChip: TextView
    private lateinit var heroButton: StartHeroCircleView
    private lateinit var undoBar: LinearLayout
    private lateinit var undoLabelTv: TextView

    private var lastDeletedTask: ClickTask? = null
    private var undoHideRunnable: Runnable? = null

    private var autoPromptDialog: AlertDialog? = null
    private var hasAutoPromptedThisSession = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingAutoPromptRunnable: Runnable? = null

    private val serviceListener: () -> Unit = {
        runOnUiThread {
            refreshActiveTaskChip()
            syncAccessibilityState(allowAutoDialog = false)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ShizukuManager.ensureCallbacksRegistered(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(UiKit.BG_PRIMARY)
        }
        UiKit.applySystemBarPadding(root)

        // 1. Minimalist Deep-Navy Top Bar (☰ 纯净连点器       测试演示  设置)
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(TOP_BAR_BG)
            setPadding(
                UiKit.dp(this@MainActivity, 14),
                UiKit.dp(this@MainActivity, 12),
                UiKit.dp(this@MainActivity, 14),
                UiKit.dp(this@MainActivity, 12)
            )
        }
        val menuBtn = TextView(this).apply {
            text = "☰"
            textSize = 21f
            setTextColor(UiKit.TEXT_PRIMARY)
            gravity = Gravity.CENTER
            setPadding(
                UiKit.dp(this@MainActivity, 4),
                UiKit.dp(this@MainActivity, 2),
                UiKit.dp(this@MainActivity, 12),
                UiKit.dp(this@MainActivity, 2)
            )
            UiKit.attachPressBounce(this, pressedScale = 0.88f)
            setOnClickListener { showMenuDialog() }
        }
        val titleTv = TextView(this).apply {
            text = "纯净连点器"
            textSize = 18.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(UiKit.TEXT_PRIMARY)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val testLink = TextView(this).apply {
            text = "测试演示"
            textSize = 14f
            setTextColor(SKY_BLUE)
            setPadding(
                UiKit.dp(this@MainActivity, 10),
                UiKit.dp(this@MainActivity, 6),
                UiKit.dp(this@MainActivity, 10),
                UiKit.dp(this@MainActivity, 6)
            )
            UiKit.attachPressBounce(this, pressedScale = 0.92f)
            setOnClickListener { openActivityAnimated(Intent(this@MainActivity, TestActivity::class.java)) }
        }
        val settingsLink = TextView(this).apply {
            text = "设置"
            textSize = 14f
            setTextColor(SKY_BLUE)
            setPadding(
                UiKit.dp(this@MainActivity, 10),
                UiKit.dp(this@MainActivity, 6),
                UiKit.dp(this@MainActivity, 4),
                UiKit.dp(this@MainActivity, 6)
            )
            UiKit.attachPressBounce(this, pressedScale = 0.92f)
            setOnClickListener { openActivityAnimated(Intent(this@MainActivity, SettingsActivity::class.java)) }
        }
        topBar.addView(menuBtn)
        topBar.addView(titleTv)
        topBar.addView(testLink)
        topBar.addView(settingsLink)

        val divider = View(this).apply {
            setBackgroundColor(UiKit.BG_CARD)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                UiKit.dp(this@MainActivity, 1)
            )
        }

        // 2. Auto-showing / Auto-hiding Accessibility Warning Banner with smooth fade/slide
        permBanner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiKit.roundedBg(
                UiKit.BG_CARD,
                UiKit.dpF(this@MainActivity, 12f),
                UiKit.dp(this@MainActivity, 1),
                UiKit.BORDER
            )
            val ph = UiKit.dp(this@MainActivity, 14)
            val pv = UiKit.dp(this@MainActivity, 12)
            setPadding(ph, pv, ph, pv)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                val m = UiKit.dp(this@MainActivity, 16)
                setMargins(m, UiKit.dp(this@MainActivity, 14), m, 0)
            }
            UiKit.attachPressBounce(this, pressedScale = 0.97f)
            setOnClickListener { tryAutoEnableOrOpenA11ySettings() }
        }

        val warnIcon = TextView(this).apply {
            text = "!"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = UiKit.circleBg(UiKit.ACCENT_AMBER)
            val s = UiKit.dp(this@MainActivity, 22)
            layoutParams = LinearLayout.LayoutParams(s, s).apply {
                marginEnd = UiKit.dp(this@MainActivity, 12)
            }
        }

        val bannerTextCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        bannerTitleTv = TextView(this).apply {
            text = "无障碍权限未开启"
            textSize = 14.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(UiKit.TEXT_PRIMARY)
        }
        bannerSubTv = TextView(this).apply {
            text = "请开启无障碍服务以允许手势派发"
            textSize = 11.5f
            setTextColor(UiKit.TEXT_SECONDARY)
            setPadding(0, UiKit.dp(this@MainActivity, 2), 0, 0)
        }
        bannerTextCol.addView(bannerTitleTv)
        bannerTextCol.addView(bannerSubTv)

        bannerBtnTv = TextView(this).apply {
            text = "立即开启"
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = UiKit.roundedBg(UiKit.ACCENT_BLUE, UiKit.dpF(this@MainActivity, 8f))
            setPadding(
                UiKit.dp(this@MainActivity, 14),
                UiKit.dp(this@MainActivity, 7),
                UiKit.dp(this@MainActivity, 14),
                UiKit.dp(this@MainActivity, 7)
            )
            UiKit.attachPressBounce(this, pressedScale = 0.92f)
            setOnClickListener { tryAutoEnableOrOpenA11ySettings() }
        }
        permBanner.addView(warnIcon)
        permBanner.addView(bannerTextCol)
        permBanner.addView(bannerBtnTv)

        // 3. Center Hero Stage (Bright Glowing Blue Circular Button with Elastic Bounce + ▶↔|| Morph)
        val centerStage = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            setPadding(
                UiKit.dp(this@MainActivity, 24),
                UiKit.dp(this@MainActivity, 16),
                UiKit.dp(this@MainActivity, 24),
                UiKit.dp(this@MainActivity, 16)
            )
        }

        val heroSize = UiKit.dp(this, 178)
        heroButton = StartHeroCircleView(this).apply {
            layoutParams = LinearLayout.LayoutParams(heroSize, heroSize)
            setOnClickListener { onHeroStartClicked() }
        }

        activeTaskChip = TextView(this).apply {
            text = "方案：加载中 ▾"
            textSize = 13f
            setTextColor(0xFFCBD5E1.toInt())
            gravity = Gravity.CENTER
            background = UiKit.roundedBg(
                UiKit.BG_CARD,
                UiKit.dpF(this@MainActivity, 99f),
                UiKit.dp(this@MainActivity, 1),
                UiKit.BORDER
            )
            setPadding(
                UiKit.dp(this@MainActivity, 16),
                UiKit.dp(this@MainActivity, 8),
                UiKit.dp(this@MainActivity, 16),
                UiKit.dp(this@MainActivity, 8)
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = UiKit.dp(this@MainActivity, 20) }
            UiKit.attachPressBounce(this, pressedScale = 0.94f)
            setOnClickListener { showTaskManagerDialog() }
        }

        centerStage.addView(heroButton)
        centerStage.addView(activeTaskChip)

        // 4. Undo Delete Banner (hidden by default; shown 5s after task deletion)
        undoBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            background = UiKit.roundedBg(UiKit.BG_CARD, UiKit.dpF(this@MainActivity, 12f), UiKit.dp(this@MainActivity, 1), UiKit.BORDER)
            val ph = UiKit.dp(this@MainActivity, 14)
            val pv = UiKit.dp(this@MainActivity, 9)
            setPadding(ph, pv, ph, pv)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                val m = UiKit.dp(this@MainActivity, 16)
                setMargins(m, 0, m, UiKit.dp(this@MainActivity, 4))
            }
        }
        undoLabelTv = TextView(this).apply {
            textSize = 12.5f
            setTextColor(UiKit.TEXT_PRIMARY)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val undoBtn = UiKit.makePillButton(this, "撤销删除", UiKit.ACCENT_BLUE, Color.WHITE, 12f, 12, 5) {
            val restore = lastDeletedTask
            if (restore != null) {
                TaskStore.upsertTask(this, restore)
                TaskStore.setActiveTaskId(this, restore.id)
                lastDeletedTask = null
                hideUndoBar()
                refreshActiveTaskChip()
                Toast.makeText(this, "已恢复方案「${restore.name}」", Toast.LENGTH_SHORT).show()
            }
        }
        undoBar.addView(undoLabelTv)
        undoBar.addView(undoBtn)

        // 5. Minimal Footer Quick Links (Zero Ads)
        val apkSizeKb = runCatching { File(applicationInfo.sourceDir).length() / 1024.0 }.getOrDefault(0.0)
        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(
                UiKit.dp(this@MainActivity, 16),
                UiKit.dp(this@MainActivity, 10),
                UiKit.dp(this@MainActivity, 16),
                UiKit.dp(this@MainActivity, 16)
            )
        }
        fun footerLink(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
            text = label
            textSize = 12.5f
            setTextColor(UiKit.TEXT_SECONDARY)
            setPadding(
                UiKit.dp(this@MainActivity, 12),
                UiKit.dp(this@MainActivity, 6),
                UiKit.dp(this@MainActivity, 12),
                UiKit.dp(this@MainActivity, 6)
            )
            UiKit.attachPressBounce(this, pressedScale = 0.92f)
            setOnClickListener { onClick() }
        }
        val dot1 = TextView(this).apply { text = "·"; setTextColor(UiKit.BORDER) }
        val dot2 = TextView(this).apply { text = "·"; setTextColor(UiKit.BORDER) }

        footer.addView(footerLink("新建任务") {
            openActivityAnimated(Intent(this, TaskEditorActivity::class.java))
        })
        footer.addView(dot1)
        footer.addView(footerLink("直接录制") {
            ensureService { svc ->
                svc.startRecording { recorded ->
                    TaskStore.setActiveTaskId(this, recorded.id)
                    runOnUiThread { refreshActiveTaskChip() }
                }
            }
        })
        footer.addView(dot2)
        footer.addView(footerLink(String.format(Locale.US, "任务管理 (%.0f KB)", apkSizeKb)) {
            showTaskManagerDialog()
        })

        root.addView(topBar)
        root.addView(divider)
        root.addView(permBanner)
        root.addView(centerStage)
        root.addView(undoBar)
        root.addView(footer)
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        ClickerAccessibilityService.addStateListener(serviceListener)
        val settings = TaskStore.loadSettings(this)
        val expectShizukuAutoEnable = ClickerAccessibilityService.instance == null &&
            (ShizukuManager.hasWriteSecureSettings(this) ||
                (settings.useShizukuElevation && ShizukuManager.isShizukuInstalled(this)))
        if (expectShizukuAutoEnable && ShizukuManager.canAutoEnableAccessibility(this)) {
            ShizukuManager.autoEnsureAccessibilityIfNeeded(this)
        } else if (settings.useShizukuElevation && ShizukuManager.hasPermission() && !ShizukuManager.isReady()) {
            ShizukuManager.bindUserService(this, autoGrantA11y = ClickerAccessibilityService.instance == null)
        }
        refreshActiveTaskChip()
        if (expectShizukuAutoEnable) {
            syncAccessibilityState(allowAutoDialog = false)
            pendingAutoPromptRunnable?.let { mainHandler.removeCallbacks(it) }
            val r = Runnable {
                if (!isFinishing && !isDestroyed && ClickerAccessibilityService.instance == null) {
                    syncAccessibilityState(allowAutoDialog = true)
                }
            }
            pendingAutoPromptRunnable = r
            mainHandler.postDelayed(r, 1800L)
        } else {
            syncAccessibilityState(allowAutoDialog = true)
        }
    }

    override fun onPause() {
        pendingAutoPromptRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingAutoPromptRunnable = null
        ClickerAccessibilityService.removeStateListener(serviceListener)
        super.onPause()
    }

    override fun onDestroy() {
        pendingAutoPromptRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingAutoPromptRunnable = null
        undoHideRunnable?.let { mainHandler.removeCallbacks(it) }
        undoHideRunnable = null
        autoPromptDialog?.dismiss()
        autoPromptDialog = null
        super.onDestroy()
    }

    private fun showUndoBar(deleted: ClickTask) {
        lastDeletedTask = deleted
        undoLabelTv.text = "已删除方案「${deleted.name}」"
        undoBar.visibility = View.VISIBLE
        undoHideRunnable?.let { mainHandler.removeCallbacks(it) }
        val r = Runnable { hideUndoBar() }
        undoHideRunnable = r
        mainHandler.postDelayed(r, 6000L)
    }

    private fun hideUndoBar() {
        undoHideRunnable?.let { mainHandler.removeCallbacks(it) }
        undoHideRunnable = null
        undoBar.visibility = View.GONE
    }

    private fun openActivityAnimated(intent: Intent) {
        startActivity(intent)
        @Suppress("DEPRECATION")
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    private fun animateBannerVisibility(show: Boolean) {
        permBanner.animate().cancel()
        if (show) {
            if (permBanner.visibility != View.VISIBLE) {
                permBanner.alpha = 0f
                permBanner.translationY = -UiKit.dpF(this, 12f)
                permBanner.visibility = View.VISIBLE
            }
            permBanner.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(240L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        } else if (permBanner.visibility == View.VISIBLE) {
            permBanner.animate()
                .alpha(0f)
                .translationY(-UiKit.dpF(this, 10f))
                .setDuration(200L)
                .withEndAction { permBanner.visibility = View.GONE }
                .start()
        }
    }

    private fun syncAccessibilityState(allowAutoDialog: Boolean) {
        val svc = ClickerAccessibilityService.instance
        val a11yConnected = svc != null
        val enabledInSettings = !a11yConnected && ClickerAccessibilityService.isEnabledInSystemSettings(this)

        if (!a11yConnected) {
            if (enabledInSettings) {
                bannerTitleTv.text = "无障碍服务未连接"
                bannerSubTv.text = "系统已授权但服务异常断开，请关闭后再重新开启「纯净连点器」"
                bannerBtnTv.text = "重新开关"
            } else {
                bannerTitleTv.text = "无障碍权限未开启"
                bannerSubTv.text = "请开启无障碍服务以允许连点与手势派发"
                bannerBtnTv.text = "立即开启"
            }
        }
        animateBannerVisibility(!a11yConnected)

        val active = svc != null && (svc.isOverlayShowing || svc.isTaskRunning || svc.isTaskPaused)
        val running = svc?.isTaskRunning == true
        heroButton.setActiveState(active = active, running = running, animate = true)

        if (a11yConnected) {
            pendingAutoPromptRunnable?.let { mainHandler.removeCallbacks(it) }
            pendingAutoPromptRunnable = null
            autoPromptDialog?.dismiss()
            autoPromptDialog = null
            hasAutoPromptedThisSession = false
        } else if (allowAutoDialog && !hasAutoPromptedThisSession) {
            hasAutoPromptedThisSession = true
            showAccessibilityAutoPrompt(enabledInSettings)
        }
    }

    private fun showAccessibilityAutoPrompt(enabledButUnbound: Boolean = ClickerAccessibilityService.isEnabledInSystemSettings(this)) {
        if (isFinishing || isDestroyed) return
        autoPromptDialog?.dismiss()
        val title = if (enabledButUnbound) "无障碍服务已授权但未连接" else "需要开启无障碍权限"
        val msg = if (enabledButUnbound) {
            "系统设置中「纯净连点器」显示已开启，但服务进程当前未绑定（可能被系统回收或异常挂起）。请在无障碍设置中先关闭开关，再重新开启即可恢复。"
        } else {
            "检测到无障碍服务尚未开启。纯净连点器仅申请「手势派发」能力，不读取任何屏幕隐私信息；开启后提示将自动消失。"
        }
        val posBtn = if (enabledButUnbound) "去关闭再开启" else "立即开启"
        autoPromptDialog = AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(msg)
            .setPositiveButton(posBtn) { _, _ -> tryAutoEnableOrOpenA11ySettings() }
            .setNegativeButton("稍后", null)
            .show()
    }

    private fun tryAutoEnableOrOpenA11ySettings() {
        if (ShizukuManager.canAutoEnableAccessibility(this)) {
            Toast.makeText(this, "正在通过 Shizuku 自动开启无障碍...", Toast.LENGTH_SHORT).show()
            ShizukuManager.autoEnsureAccessibilityIfNeeded(this, force = true) { ok ->
                if (!isFinishing && !isDestroyed && !ok && ClickerAccessibilityService.instance == null) {
                    Toast.makeText(this, "自动开启失败，已跳转系统无障碍设置", Toast.LENGTH_SHORT).show()
                    openAccessibilitySettings()
                }
            }
        } else {
            openAccessibilitySettings()
        }
    }

    private fun openAccessibilitySettings() {
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    private fun refreshActiveTaskChip() {
        val svc = ClickerAccessibilityService.instance
        val overlayTask = if (svc?.isOverlayShowing == true) svc.currentOverlayTask else null
        val task = overlayTask ?: TaskStore.getActiveTask(this)
        activeTaskChip.text = if (task != null) {
            val loopText = if (task.loopCount == 0) "无限" else "${task.loopCount}轮"
            val prefix = if (overlayTask != null) "浮窗方案：" else "方案："
            "$prefix${task.name}（${task.actions.size}步 · $loopText）▾"
        } else {
            "暂无方案 · 点击新建 ▾"
        }
    }

    private fun onHeroStartClicked() {
        heroButton.triggerPulseRipple()
        val svc = ClickerAccessibilityService.instance
        if (svc == null) {
            showAccessibilityAutoPrompt()
            return
        }
        // Video-player style toggle: Play (▶) launches overlay -> morphs to Pause (||); tap again to pause/close -> morphs back to ▶
        if (svc.isOverlayShowing || svc.isTaskRunning || svc.isTaskPaused) {
            svc.hideOverlay()
            heroButton.setActiveState(active = false, running = false, animate = true)
            Toast.makeText(this, "已停止并关闭悬浮窗", Toast.LENGTH_SHORT).show()
            return
        }
        var task = TaskStore.getActiveTask(this)
        if (task == null) {
            val (w, h) = TaskStore.screenSize(this)
            task = ClickTask(
                name = "快捷连点",
                loopCount = 0,
                refWidth = w,
                refHeight = h,
                actions = mutableListOf(
                    ClickAction(type = ActionType.SINGLE_CLICK, x = w * 0.5f, y = h * 0.5f)
                )
            )
            TaskStore.upsertTask(this, task)
            TaskStore.setActiveTaskId(this, task.id)
            refreshActiveTaskChip()
        }
        val ok = svc.showTaskOverlay(task)
        heroButton.setActiveState(active = ok, running = false, animate = true)
        if (ok) {
            Toast.makeText(this, "已启动悬浮控制条（${task.name}）", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "悬浮窗未弹出：请在无障碍设置里重新开关「纯净连点器」或授予悬浮窗权限", Toast.LENGTH_LONG).show()
        }
    }

    private fun showMenuDialog() {
        val items = arrayOf(
            "任务列表管理",
            "新建连点任务",
            "直接录制手势",
            "点击测试演示",
            "全局参数设置",
            "导入任务 JSON",
            "悬浮窗权限设置（可选）",
            "关于与构建信息"
        )
        AlertDialog.Builder(this)
            .setTitle("纯净连点器")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> showTaskManagerDialog()
                    1 -> openActivityAnimated(Intent(this, TaskEditorActivity::class.java))
                    2 -> ensureService { svc ->
                        svc.startRecording { recorded ->
                            TaskStore.setActiveTaskId(this, recorded.id)
                            runOnUiThread { refreshActiveTaskChip() }
                        }
                    }
                    3 -> openActivityAnimated(Intent(this, TestActivity::class.java))
                    4 -> openActivityAnimated(Intent(this, SettingsActivity::class.java))
                    5 -> showImportDialog()
                    6 -> startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                    7 -> BuildInfo.showAboutDialog(this)
                }
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun showTaskManagerDialog() {
        val tasks = TaskStore.loadTasks(this)
        val activeId = TaskStore.getActiveTask(this)?.id
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiKit.dp(this@MainActivity, 14)
            setPadding(p, UiKit.dp(this@MainActivity, 8), p, UiKit.dp(this@MainActivity, 8))
        }

        var dialogRef: AlertDialog? = null
        val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

        if (tasks.isEmpty()) {
            container.addView(TextView(this).apply {
                text = "暂无任务，点击下方「新建任务」创建。"
                textSize = 13f
                setTextColor(UiKit.TEXT_SECONDARY)
                setPadding(0, UiKit.dp(this@MainActivity, 12), 0, UiKit.dp(this@MainActivity, 12))
            })
        } else {
            for (task in tasks) {
                val isSelected = task.id == activeId
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = UiKit.roundedBg(
                        if (isSelected) 0xFF172554.toInt() else UiKit.BG_CARD,
                        UiKit.dpF(this@MainActivity, 10f),
                        UiKit.dp(this@MainActivity, 1),
                        if (isSelected) SKY_BLUE else UiKit.BORDER
                    )
                    val cp = UiKit.dp(this@MainActivity, 10)
                    setPadding(cp, cp, cp, cp)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = UiKit.dp(this@MainActivity, 8) }
                }

                val nameTv = TextView(this).apply {
                    text = if (isSelected) "● ${task.name}" else task.name
                    textSize = 14f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(if (isSelected) SKY_BLUE else UiKit.TEXT_PRIMARY)
                }
                val loopLabel = if (task.loopCount == 0) "无限循环" else "循环 ${task.loopCount} 次"
                val sched = if (task.scheduledAtMillis > System.currentTimeMillis()) {
                    " · 定时 ${timeFmt.format(Date(task.scheduledAtMillis))}"
                } else ""
                val metaTv = TextView(this).apply {
                    text = "${task.actions.size} 个动作 · $loopLabel$sched"
                    textSize = 11.5f
                    setTextColor(UiKit.TEXT_SECONDARY)
                    setPadding(0, UiKit.dp(this@MainActivity, 2), 0, UiKit.dp(this@MainActivity, 8))
                }

                val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                fun smBtn(label: String, bg: Int, fg: Int = Color.WHITE, onClick: () -> Unit) =
                    UiKit.makePillButton(this, label, bg, fg, 11f, 8, 5, onClick).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { marginEnd = UiKit.dp(this@MainActivity, 5) }
                    }

                btnRow.addView(smBtn("启用", UiKit.ACCENT_BLUE) {
                    TaskStore.setActiveTaskId(this, task.id)
                    refreshActiveTaskChip()
                    dialogRef?.dismiss()
                    ensureService { svc ->
                        if ((svc.isTaskRunning || svc.isTaskPaused) && svc.currentOverlayTask?.id == task.id) {
                            Toast.makeText(this, "「${task.name}」已在运行/暂停中", Toast.LENGTH_SHORT).show()
                        } else {
                            svc.showTaskOverlay(task)
                        }
                    }
                })
                btnRow.addView(smBtn("编辑", UiKit.BG_SURFACE) {
                    TaskStore.setActiveTaskId(this, task.id)
                    dialogRef?.dismiss()
                    openActivityAnimated(Intent(this, TaskEditorActivity::class.java).putExtra(TaskEditorActivity.EXTRA_TASK_ID, task.id))
                })
                btnRow.addView(smBtn("定时", UiKit.BG_SURFACE) {
                    dialogRef?.dismiss()
                    showScheduleDialog(task)
                })
                btnRow.addView(smBtn("复制", UiKit.BG_SURFACE) {
                    TaskStore.duplicateTask(this, task.id)
                    dialogRef?.dismiss()
                    showTaskManagerDialog()
                })
                btnRow.addView(smBtn("分享", UiKit.BG_SURFACE) {
                    val json = TaskStore.exportTaskJson(task)
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("pure_clicker_task", json))
                    Toast.makeText(this, "任务 JSON 已复制到剪贴板", Toast.LENGTH_SHORT).show()
                })
                btnRow.addView(smBtn("删", 0xFF7F1D1D.toInt()) {
                    AlertDialog.Builder(this)
                        .setTitle("确认删除方案")
                        .setMessage("确定要删除「${task.name}」（${task.actions.size} 个动作）吗？删除后也可通过主页底部撤销条恢复。")
                        .setPositiveButton("确认删除") { _, _ ->
                            val backup = task.deepCopy()
                            AlarmReceiver.cancelTask(this, task.id)
                            TaskStore.deleteTask(this, task.id)
                            val svc = ClickerAccessibilityService.instance
                            if (svc?.currentOverlayTask?.id == task.id) {
                                svc.hideOverlay()
                            }
                            refreshActiveTaskChip()
                            dialogRef?.dismiss()
                            showUndoBar(backup)
                        }
                        .setNegativeButton("取消", null)
                        .show()
                })

                card.addView(nameTv)
                card.addView(metaTv)
                card.addView(btnRow)
                container.addView(card)
            }
        }

        val scroll = ScrollView(this).apply { addView(container) }
        dialogRef = AlertDialog.Builder(this)
            .setTitle("任务管理")
            .setView(scroll)
            .setPositiveButton("新建任务") { _, _ ->
                openActivityAnimated(Intent(this, TaskEditorActivity::class.java))
            }
            .setNeutralButton("导入 JSON") { _, _ -> showImportDialog() }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun ensureService(block: (ClickerAccessibilityService) -> Unit) {
        val svc = ClickerAccessibilityService.instance
        if (svc == null) {
            showAccessibilityAutoPrompt()
            return
        }
        block(svc)
    }

    private fun showScheduleDialog(task: ClickTask) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = UiKit.dp(this@MainActivity, 16)
            setPadding(pad, UiKit.dp(this@MainActivity, 10), pad, UiKit.dp(this@MainActivity, 10))
        }
        val exactReady = AlarmReceiver.canScheduleExactAlarms(this)
        val permHint = TextView(this).apply {
            text = if (exactReady) {
                "✓ 精确闹钟权限已就绪（按秒准时触发）"
            } else {
                "⚠ 尚未授予「闹钟和提醒」精确权限，定时可能延迟数分钟，建议先授权"
            }
            textSize = 12f
            setTextColor(if (exactReady) 0xFF6EE7B7.toInt() else 0xFFFCD34D.toInt())
            setPadding(0, 0, 0, UiKit.dp(this@MainActivity, 8))
        }
        box.addView(permHint)
        if (!exactReady) {
            val grantBtn = UiKit.makePillButton(this, "去授予精确闹钟权限", UiKit.ACCENT_AMBER, 0xFF0F172A.toInt(), 12f, 12, 7) {
                runCatching { startActivity(AlarmReceiver.buildExactAlarmSettingsIntent(this)) }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = UiKit.dp(this@MainActivity, 10) }
            }
            box.addView(grantBtn)
        }

        val (row, etSec) = UiKit.makeNumberInputRow(this, "多少秒后自动启动", "10")
        box.addView(row)

        AlertDialog.Builder(this)
            .setTitle("定时启动 · ${task.name}")
            .setView(box)
            .setPositiveButton("设置定时") { _, _ ->
                val sec = InputBounds.parseClampedLong(etSec.text.toString(), 3L, 86400L, 10L).value
                val triggerAt = System.currentTimeMillis() + sec * 1000L
                task.scheduledAtMillis = triggerAt
                TaskStore.upsertTask(this, task)
                val usedExact = AlarmReceiver.scheduleTask(this, task.id, triggerAt)
                val msg = if (usedExact) {
                    "已设定 ${sec} 秒后精确启动"
                } else {
                    "已设定 ${sec} 秒后启动（未授精确闹钟权限，可能略有延迟）"
                }
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            }
            .setNeutralButton("取消定时") { _, _ ->
                task.scheduledAtMillis = 0L
                TaskStore.upsertTask(this, task)
                AlarmReceiver.cancelTask(this, task.id)
                Toast.makeText(this, "已取消定时任务", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun showImportDialog() {
        val et = EditText(this).apply {
            hint = "粘贴分享的任务 JSON 文本"
            minLines = 4
            textSize = 12f
            setTextColor(UiKit.TEXT_PRIMARY)
            setHintTextColor(UiKit.TEXT_SECONDARY)
            UiKit.applyInlineImeFlags(this, singleLine = false)
        }
        val box = LinearLayout(this).apply {
            val p = UiKit.dp(this@MainActivity, 16)
            setPadding(p, p, p, p)
            addView(et, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        AlertDialog.Builder(this)
            .setTitle("导入任务 JSON")
            .setView(box)
            .setPositiveButton("导入") { _, _ ->
                try {
                    val res = TaskStore.importTaskJsonDetailed(this, et.text.toString())
                    TaskStore.setActiveTaskId(this, res.task.id)
                    refreshActiveTaskChip()
                    val msg = if (res.autoScaled) {
                        val (sw, sh) = TaskStore.screenSize(this)
                        "已导入「${res.task.name}」（已从 ${res.sourceResolution} 按比例适配至 ${sw}×${sh}）"
                    } else {
                        "已导入「${res.task.name}」"
                    }
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                } catch (e: Exception) {
                    Toast.makeText(this, "JSON 格式无效：${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /**
     * Glowing bright-blue circular hero button featuring:
     * - Elastic spring press-down + overshoot rebound
     * - Luminous expanding outer pulse ring on click
     * - Video-player style smooth ▶ <-> || polygon morph + color transition
     */
    @SuppressLint("ClickableViewAccessibility")
    private class StartHeroCircleView(context: Context) : FrameLayout(context) {
        private var isActive = false
        private var isRunning = false
        private var morphProgress = 0f // 0 = ▶ (Play), 1 = || (Pause)
        private var rippleProgress = 1f // 0..1 expanding outer pulse ring
        private var colorBlend = 0f // 0 = bright blue, 1 = active cyan-indigo / running coral

        private var morphAnim: ValueAnimator? = null
        private var rippleAnim: ValueAnimator? = null

        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = UiKit.dpF(context, 1.8f)
        }
        private val pulseRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = UiKit.dpF(context, 2.6f)
        }
        private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = UiKit.dpF(context, 16f)
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }

        init {
            setWillNotDraw(false)
            isClickable = true
            isFocusable = true
            setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        v.animate().cancel()
                        v.animate()
                            .scaleX(0.89f)
                            .scaleY(0.89f)
                            .setDuration(90L)
                            .setInterpolator(DecelerateInterpolator())
                            .start()
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        v.animate().cancel()
                        v.animate()
                            .scaleX(1f)
                            .scaleY(1f)
                            .setDuration(380L)
                            .setInterpolator(OvershootInterpolator(3.2f))
                            .start()
                    }
                }
                false
            }
        }

        fun triggerPulseRipple() {
            rippleAnim?.cancel()
            rippleAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 460L
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    rippleProgress = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        fun setActiveState(active: Boolean, running: Boolean, animate: Boolean) {
            val changed = (isActive != active) || (isRunning != running)
            isActive = active
            isRunning = running
            val targetMorph = if (active) 1f else 0f

            if (!animate) {
                morphAnim?.cancel()
                morphProgress = targetMorph
                colorBlend = targetMorph
                invalidate()
                return
            }

            if (changed || morphProgress != targetMorph) {
                morphAnim?.cancel()
                val startM = morphProgress
                val startC = colorBlend
                morphAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 300L
                    interpolator = AccelerateDecelerateInterpolator()
                    addUpdateListener {
                        val f = it.animatedValue as Float
                        morphProgress = startM + (targetMorph - startM) * f
                        colorBlend = startC + (targetMorph - startC) * f
                        invalidate()
                    }
                    start()
                }
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val outerR = width * 0.48f
            val innerR = width * 0.365f

            val activeStart = if (isRunning) 0xFFFB7185.toInt() else 0xFF0EA5E9.toInt()
            val activeEnd = if (isRunning) 0xFFEF4444.toInt() else 0xFF1D4ED8.toInt()
            val cStart = UiKit.blendColor(HERO_BLUE_START, activeStart, colorBlend)
            val cEnd = UiKit.blendColor(HERO_BLUE_END, activeEnd, colorBlend)

            val glowCenter = UiKit.blendColor(
                0x7038BDF8,
                if (isRunning) 0x70EF4444 else 0x8038BDF8.toInt(),
                colorBlend
            )
            val glowEdge = glowCenter and 0x00FFFFFF

            glowPaint.shader = RadialGradient(
                cx, cy, outerR,
                intArrayOf(glowCenter, glowEdge),
                floatArrayOf(0.58f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, outerR, glowPaint)

            // Expanding click pulse wave ring
            if (rippleProgress < 1f) {
                val r = innerR + (outerR - innerR) * rippleProgress
                val alpha = ((1f - rippleProgress) * 210).toInt().coerceIn(0, 255)
                pulseRingPaint.color = (cStart and 0x00FFFFFF) or (alpha shl 24)
                canvas.drawCircle(cx, cy, r, pulseRingPaint)
            }

            circlePaint.shader = LinearGradient(
                cx - innerR, cy - innerR,
                cx + innerR, cy + innerR,
                cStart,
                cEnd,
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, innerR, circlePaint)

            rimPaint.color = if (isRunning) 0x88FECACA.toInt() else 0x88BAE6FD.toInt()
            canvas.drawCircle(cx, cy, innerR - rimPaint.strokeWidth / 2f, rimPaint)

            // Smooth ▶ <-> || video-player style morph icon
            val iconCy = cy - UiKit.dpF(context, 12f)
            UiKit.drawPlayPauseMorph(canvas, cx, iconCy, UiKit.dpF(context, 15.5f), morphProgress, iconPaint)

            val label = when {
                isRunning -> "连点运行中"
                isActive -> "已启动浮窗"
                else -> "启动连点器"
            }
            canvas.drawText(label, cx, cy + UiKit.dpF(context, 24f), labelPaint)
        }
    }

    companion object {
        private const val TOP_BAR_BG = 0xFF0F172A.toInt()
        private const val SKY_BLUE = 0xFF38BDF8.toInt()
        private const val HERO_BLUE_START = 0xFF38BDF8.toInt()
        private const val HERO_BLUE_END = 0xFF2563EB.toInt()
    }
}
