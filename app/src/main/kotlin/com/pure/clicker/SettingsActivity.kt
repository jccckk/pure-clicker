package com.pure.clicker

import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.pure.clicker.data.TaskStore
import com.pure.clicker.model.GlobalSettings
import com.pure.clicker.service.ClickerAccessibilityService
import com.pure.clicker.shizuku.ShizukuManager
import com.pure.clicker.shizuku.ShizukuState
import com.pure.clicker.ui.AppleIconType
import com.pure.clicker.ui.MarkerSizeControlView
import com.pure.clicker.ui.UiKit
import com.pure.clicker.util.BuildInfo
import com.pure.clicker.util.InputBounds
import rikka.shizuku.Shizuku
import java.util.concurrent.Executors

class SettingsActivity : Activity() {

    private lateinit var etInterval: EditText
    private lateinit var etPress: EditText
    private lateinit var etLongPress: EditText
    private lateinit var etSwipe: EditText
    private lateinit var etLoop: EditText
    private lateinit var etOffset: EditText
    private lateinit var etRandDelay: EditText
    private lateinit var markerSizeControl: MarkerSizeControlView
    private lateinit var etMaxRunSec: EditText
    private lateinit var swRandDelay: Switch
    private lateinit var swIndicator: Switch
    private lateinit var swAutoCollapse: Switch
    private lateinit var swAutoCollapseLandscape: Switch
    private lateinit var swVolDownStop: Switch
    private lateinit var swCountdown: Switch

    private lateinit var swShizuku: Switch
    private lateinit var tvShizukuStatus: TextView
    private lateinit var btnShizukuAuth: Button
    private lateinit var btnShizukuGrantA11y: Button

    private var updatingShizukuSwitch = false
    private var pendingGrantA11y = false
    private val bgExecutor = Executors.newSingleThreadExecutor()

    private val overlaySyncListener: () -> Unit = {
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            if (::markerSizeControl.isInitialized) {
                val latestDp = TaskStore.loadSettings(this).markerSizeDp
                if (markerSizeControl.currentSizeDp != latestDp) {
                    markerSizeControl.setSizeDp(latestDp, notify = false)
                }
            }
        }
    }

    private val shizukuStateListener: () -> Unit = {
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            refreshShizukuUi()
            if (pendingGrantA11y && ShizukuManager.isReady()) {
                pendingGrantA11y = false
                runGrantPermissionsViaShizuku()
            }
        }
    }

    private val shizukuPermListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode != ShizukuManager.REQ_CODE_PERMISSION) return@OnRequestPermissionResultListener
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                persistShizukuEnabled(true)
                setShizukuSwitchQuietly(true)
                ShizukuManager.bindUserService(this, autoGrantA11y = true)
                Toast.makeText(this, "Shizuku 已授权，正在自动开启无障碍与浮窗...", Toast.LENGTH_SHORT).show()
            } else {
                pendingGrantA11y = false
                persistShizukuEnabled(false)
                setShizukuSwitchQuietly(false)
                Toast.makeText(this, "Shizuku 授权被拒绝", Toast.LENGTH_SHORT).show()
            }
            refreshShizukuUi()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        UiKit.applySystemBarAppearance(this, lightBars = true, barColor = UiKit.IOS_BG)
        ShizukuManager.ensureCallbacksRegistered(this)
        ShizukuManager.addStateListener(shizukuStateListener)
        runCatching { Shizuku.addRequestPermissionResultListener(shizukuPermListener) }

        val settings = TaskStore.loadSettings(this)
        val (sw, sh) = TaskStore.screenSize(this)
        val isLandscape = sw > sh

        window.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN or
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        )

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            isFocusableInTouchMode = true
            setBackgroundColor(UiKit.IOS_BG)
        }
        UiKit.applySystemBarPadding(
            root,
            extraHorizDp = if (isLandscape) 20 else 16,
            extraTopDp = if (isLandscape) 6 else 10,
            extraBottomDp = if (isLandscape) 8 else 16
        )

        val columnWidth = if (isLandscape) {
            (sw * 0.80f).toInt().coerceIn(UiKit.dp(this, 480).coerceAtMost(sw - UiKit.dp(this, 40)), UiKit.dp(this, 720))
        } else {
            LinearLayout.LayoutParams.MATCH_PARENT
        }

        // 1. Apple Navigation Bar (< circular white back ... 恢复默认 pill)
        val navRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(columnWidth, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val backCircle = UiKit.makeIosCircleButton(
            context = this,
            icon = AppleIconType.CHEVRON_LEFT,
            sizeDp = 38,
            iconDp = 19,
            fillColor = UiKit.IOS_CARD,
            iconColor = UiKit.IOS_TEXT_PRIMARY,
            strokeColor = 0xFFE6ECF5.toInt(),
            elevationDp = 4f
        ) {
            finish()
        }
        val navSpacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }
        val resetPill = TextView(this).apply {
            text = "恢复默认"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(UiKit.IOS_BLUE)
            background = UiKit.roundedBg(UiKit.IOS_BLUE_LIGHT, UiKit.dpF(this@SettingsActivity, 16f))
            setPadding(UiKit.dp(this@SettingsActivity, 12), UiKit.dp(this@SettingsActivity, 7), UiKit.dp(this@SettingsActivity, 12), UiKit.dp(this@SettingsActivity, 7))
            UiKit.attachPressBounce(this, pressedScale = 0.92f)
            setOnClickListener {
                val defaults = GlobalSettings()
                bindValues(defaults)
                ClickerAccessibilityService.instance?.previewOverlayMarkerSize(defaults.markerSizeDp)
                Toast.makeText(this@SettingsActivity, "已恢复默认值（点击底部保存生效）", Toast.LENGTH_SHORT).show()
            }
        }
        navRow.addView(backCircle)
        navRow.addView(navSpacer)
        navRow.addView(resetPill)

        val largeTitle = TextView(this).apply {
            text = "设置"
            textSize = if (isLandscape) 23f else 28f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(UiKit.IOS_TEXT_PRIMARY)
            letterSpacing = -0.02f
            setPadding(UiKit.dp(this@SettingsActivity, 2), UiKit.dp(this@SettingsActivity, if (isLandscape) 4 else 10), 0, UiKit.dp(this@SettingsActivity, if (isLandscape) 6 else 12))
            layoutParams = LinearLayout.LayoutParams(columnWidth, LinearLayout.LayoutParams.WRAP_CONTENT)
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, UiKit.dp(this@SettingsActivity, 12))
        }

        // Section 1: Shizuku Privilege Elevation Card
        content.addView(sectionHeader("SHIZUKU 提权增强"))
        val shizukuCard = UiKit.makeIosCard(this, radiusDp = 20f, padH = 16, padV = 14, elevationDp = 4f)
        val shizukuHead = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        shizukuHead.addView(TextView(this).apply {
            text = "Shizuku 底层注入"
            textSize = 15.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(UiKit.IOS_TEXT_PRIMARY)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        tvShizukuStatus = TextView(this).apply {
            text = "检测中"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(UiKit.dp(this@SettingsActivity, 10), UiKit.dp(this@SettingsActivity, 4), UiKit.dp(this@SettingsActivity, 10), UiKit.dp(this@SettingsActivity, 4))
        }
        shizukuHead.addView(tvShizukuStatus)
        shizukuCard.addView(shizukuHead)

        shizukuCard.addView(TextView(this).apply {
            text = "通过 Shizuku 以 Shell/Root 权限底层注入点击与无感穿透录制，并可一键开启无障碍与悬浮窗权限。"
            textSize = 12f
            setTextColor(UiKit.IOS_TEXT_SECONDARY)
            setPadding(0, UiKit.dp(this@SettingsActivity, 6), 0, UiKit.dp(this@SettingsActivity, 10))
        })

        shizukuCard.addView(UiKit.makeIosDivider(this, insetStartDp = 0))
        val (shizukuSwitchRow, shizukuSwitch) = makeSwitchRow("启用 Shizuku 提权模式", padH = 0)
        swShizuku = shizukuSwitch
        shizukuSwitchRow.setOnClickListener { swShizuku.toggle() }
        swShizuku.setOnCheckedChangeListener { _, isChecked ->
            if (updatingShizukuSwitch) return@setOnCheckedChangeListener
            if (isChecked) {
                onEnableShizukuRequested()
            } else {
                pendingGrantA11y = false
                persistShizukuEnabled(false)
                ShizukuManager.unbindUserService(this)
                refreshShizukuUi()
                Toast.makeText(this, "已关闭 Shizuku 提权模式", Toast.LENGTH_SHORT).show()
            }
        }
        shizukuCard.addView(shizukuSwitchRow)

        val shizukuBtnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, UiKit.dp(this@SettingsActivity, 6), 0, 0)
        }
        btnShizukuAuth = UiKit.makePillButton(this, "Shizuku 提权授权", UiKit.IOS_BLUE, Color.WHITE, 12.5f, 10, 9) {
            onShizukuAuthButtonClicked()
        }.apply {
            background = UiKit.roundedBg(UiKit.IOS_BLUE, UiKit.dpF(this@SettingsActivity, 13f))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        btnShizukuGrantA11y = UiKit.makePillButton(this, "提权开启无障碍", UiKit.IOS_BLUE_LIGHT, UiKit.IOS_BLUE, 12.5f, 10, 9) {
            onShizukuGrantA11yClicked()
        }.apply {
            background = UiKit.roundedBg(UiKit.IOS_BLUE_LIGHT, UiKit.dpF(this@SettingsActivity, 13f))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = UiKit.dp(this@SettingsActivity, 8)
            }
        }
        shizukuBtnRow.addView(btnShizukuAuth)
        shizukuBtnRow.addView(btnShizukuGrantA11y)
        shizukuCard.addView(shizukuBtnRow)
        content.addView(shizukuCard)

        // Section 2: Speed Presets Card
        content.addView(sectionHeader("快捷点击频率预设"))
        val presetCard = UiKit.makeIosCard(this, radiusDp = 18f, padH = 10, padV = 10, elevationDp = 3f)
        val presetRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val presets = listOf(
            "1次/秒" to 1000L,
            "5次/秒" to 200L,
            "10次/秒" to 100L,
            "20次/秒" to 50L,
            "极速20ms" to 20L
        )
        presets.forEachIndexed { idx, (label, ms) ->
            val chip = TextView(this).apply {
                text = label
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(UiKit.IOS_TEXT_PRIMARY)
                gravity = Gravity.CENTER
                background = UiKit.roundedBg(UiKit.IOS_CARD_TINT, UiKit.dpF(this@SettingsActivity, 12f))
                setPadding(UiKit.dp(this@SettingsActivity, 4), UiKit.dp(this@SettingsActivity, 9), UiKit.dp(this@SettingsActivity, 4), UiKit.dp(this@SettingsActivity, 9))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) marginStart = UiKit.dp(this@SettingsActivity, 5)
                }
                UiKit.attachPressBounce(this, pressedScale = 0.92f)
                setOnClickListener {
                    etInterval.setText(ms.toString())
                    Toast.makeText(this@SettingsActivity, "默认间隔已设为 ${ms}ms", Toast.LENGTH_SHORT).show()
                }
            }
            presetRow.addView(chip)
        }
        presetCard.addView(presetRow)
        content.addView(presetCard)

        // Section 2b: Live-Preview Marker Size Slider Card (persists immediately so newly added markers always stay 100% synced)
        content.addView(sectionHeader("悬浮坐标点外观"))
        markerSizeControl = MarkerSizeControlView(
            context = this,
            initialSizeDp = settings.markerSizeDp,
            darkMode = false,
            compact = isLandscape
        ) { newDp ->
            val cur = TaskStore.loadSettings(this)
            if (cur.markerSizeDp != newDp) {
                cur.markerSizeDp = newDp
                TaskStore.saveSettings(this, cur)
            }
            ClickerAccessibilityService.instance?.previewOverlayMarkerSize(newDp)
        }
        content.addView(markerSizeControl)

        // Section 3: Timing & Anti-detection Grouped Inset Card
        content.addView(sectionHeader("动作默认参数与防检测"))
        val numCard = UiKit.makeIosCard(this, radiusDp = 20f, padH = 0, padV = 2, elevationDp = 4f)
        val numRows = mutableListOf<LinearLayout>()
        UiKit.makeIosFormRow(this, if (isLandscape) "新步间隔 (ms)" else "全局默认间隔 (新步, ms)", "", compact = isLandscape).let { numRows.add(it.first); etInterval = it.second }
        UiKit.makeIosFormRow(this, if (isLandscape) "新步按下 (ms)" else "全局默认按下 (新步, ms)", "", compact = isLandscape).let { numRows.add(it.first); etPress = it.second }
        UiKit.makeIosFormRow(this, if (isLandscape) "默认长按 (ms)" else "默认长按时长 (ms)", "", compact = isLandscape).let { numRows.add(it.first); etLongPress = it.second }
        UiKit.makeIosFormRow(this, if (isLandscape) "默认滑动 (ms)" else "默认滑动时长 (ms)", "", compact = isLandscape).let { numRows.add(it.first); etSwipe = it.second }
        UiKit.makeIosFormRow(this, if (isLandscape) "默认循环 (0=无限)" else "新建方案默认循环 (0=无限)", "", compact = isLandscape).let { numRows.add(it.first); etLoop = it.second }
        UiKit.makeIosFormRow(this, if (isLandscape) "最长运行 (秒,0=不限)" else "单次最长运行 (秒, 0=不限)", "", compact = isLandscape).let { numRows.add(it.first); etMaxRunSec = it.second }
        UiKit.makeIosFormRow(this, if (isLandscape) "坐标偏移 (±px)" else "随机坐标偏移 (±px)", "", compact = isLandscape).let { numRows.add(it.first); etOffset = it.second }
        UiKit.makeIosFormRow(this, if (isLandscape) "随机间隔 (0~N ms)" else "随机间隔增量 (0~N ms)", "", compact = isLandscape).let { numRows.add(it.first); etRandDelay = it.second }

        if (isLandscape) {
            val cols = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val leftCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val rightCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            var lIdx = 0; var rIdx = 0
            numRows.forEachIndexed { idx, r ->
                if (idx % 2 == 0) {
                    if (lIdx > 0) leftCol.addView(UiKit.makeIosDivider(this, insetStartDp = 16))
                    leftCol.addView(r); lIdx++
                } else {
                    if (rIdx > 0) rightCol.addView(UiKit.makeIosDivider(this, insetStartDp = 16))
                    rightCol.addView(r); rIdx++
                }
            }
            cols.addView(leftCol)
            cols.addView(View(this).apply {
                setBackgroundColor(UiKit.IOS_SEPARATOR)
                layoutParams = LinearLayout.LayoutParams(UiKit.dp(this@SettingsActivity, 1), LinearLayout.LayoutParams.MATCH_PARENT)
            })
            cols.addView(rightCol)
            numCard.addView(cols)
        } else {
            numRows.forEachIndexed { idx, r ->
                if (idx > 0) numCard.addView(UiKit.makeIosDivider(this, insetStartDp = 16))
                numCard.addView(r)
            }
        }
        content.addView(numCard)
        content.addView(TextView(this).apply {
            text = "注：默认间隔与时长仅作用于新建步骤；已有方案步骤可在「编辑方案」或浮窗「快捷设置」中调整。"
            textSize = 11.5f
            setTextColor(UiKit.IOS_TEXT_SECONDARY)
            setPadding(UiKit.dp(this@SettingsActivity, 6), UiKit.dp(this@SettingsActivity, 6), UiKit.dp(this@SettingsActivity, 6), 0)
        })

        // Section 4: Behavior & Display Switches
        content.addView(sectionHeader("运行与显示开关"))
        val toggleCard = UiKit.makeIosCard(this, radiusDp = 20f, padH = 0, padV = 2, elevationDp = 4f)
        val toggleRows = mutableListOf<LinearLayout>()
        makeSwitchRow(if (isLandscape) "随机延迟防检测" else "启用随机延迟（防固定频率检测）").let { toggleRows.add(it.first); swRandDelay = it.second }
        makeSwitchRow(if (isLandscape) "显示黄点/滑动轨迹" else "执行时显示点击与滑动轨迹提示").let { toggleRows.add(it.first); swIndicator = it.second }
        makeSwitchRow(if (isLandscape) "运行自动贴边收起" else "运行时悬浮控制条自动折叠").let { toggleRows.add(it.first); swAutoCollapse = it.second }
        makeSwitchRow(if (isLandscape) "横屏自动折叠悬浮窗" else "检测到横屏时自动折叠悬浮窗").let { toggleRows.add(it.first); swAutoCollapseLandscape = it.second }
        makeSwitchRow(if (isLandscape) "长按音量减紧急停止" else "长按音量减键（0.5秒）紧急停止连点").let { toggleRows.add(it.first); swVolDownStop = it.second }
        makeSwitchRow(if (isLandscape) "启动前倒计时 3 秒" else "启动任务前倒计时 3 秒").let { toggleRows.add(it.first); swCountdown = it.second }

        if (isLandscape) {
            val cols = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val leftCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val rightCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            var lIdx = 0; var rIdx = 0
            toggleRows.forEachIndexed { idx, r ->
                if (idx % 2 == 0) {
                    if (lIdx > 0) leftCol.addView(UiKit.makeIosDivider(this, insetStartDp = 16))
                    leftCol.addView(r); lIdx++
                } else {
                    if (rIdx > 0) rightCol.addView(UiKit.makeIosDivider(this, insetStartDp = 16))
                    rightCol.addView(r); rIdx++
                }
            }
            cols.addView(leftCol)
            cols.addView(View(this).apply {
                setBackgroundColor(UiKit.IOS_SEPARATOR)
                layoutParams = LinearLayout.LayoutParams(UiKit.dp(this@SettingsActivity, 1), LinearLayout.LayoutParams.MATCH_PARENT)
            })
            cols.addView(rightCol)
            toggleCard.addView(cols)
        } else {
            toggleRows.forEachIndexed { idx, r ->
                if (idx > 0) toggleCard.addView(UiKit.makeIosDivider(this, insetStartDp = 16))
                toggleCard.addView(r)
            }
        }
        content.addView(toggleCard)

        // Section 5: About & Build Fingerprint
        content.addView(sectionHeader("关于与构建信息"))
        val aboutCard = UiKit.makeIosCard(this, radiusDp = 20f, padH = 16, padV = 14, elevationDp = 4f)
        aboutCard.addView(TextView(this).apply {
            text = BuildInfo.buildIdSummary(this@SettingsActivity)
            textSize = 12f
            setTextColor(UiKit.IOS_TEXT_SECONDARY)
            setPadding(0, 0, 0, UiKit.dp(this@SettingsActivity, 10))
        })
        val aboutBtnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun softBtn(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
            text = label
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(UiKit.IOS_BLUE)
            gravity = Gravity.CENTER
            background = UiKit.roundedBg(UiKit.IOS_BLUE_LIGHT, UiKit.dpF(this@SettingsActivity, 12f))
            setPadding(UiKit.dp(this@SettingsActivity, 10), UiKit.dp(this@SettingsActivity, 9), UiKit.dp(this@SettingsActivity, 10), UiKit.dp(this@SettingsActivity, 9))
            UiKit.attachPressBounce(this, pressedScale = 0.94f)
            setOnClickListener { onClick() }
        }
        aboutBtnRow.addView(softBtn("复制构建编号") { BuildInfo.copyBuildInfo(this) }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        aboutBtnRow.addView(softBtn("完整指纹与详情") { BuildInfo.showAboutDialog(this) }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = UiKit.dp(this@SettingsActivity, 8)
            }
        })
        aboutCard.addView(aboutBtnRow)
        content.addView(aboutCard)

        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(columnWidth, 0, 1f)
            addView(content)
        }

        // Bottom Apple Blue Primary CTA
        val saveCta = UiKit.makeIosPrimaryCta(this, "保存设置", AppleIconType.CHECK) {
            saveSettingsAndFinish()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(columnWidth, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = UiKit.dp(this@SettingsActivity, if (isLandscape) 6 else 10)
            }
        }

        root.addView(navRow)
        root.addView(largeTitle)
        root.addView(scroll)
        root.addView(saveCta)
        setContentView(root)
        root.requestFocus()

        bindValues(settings)
        if (savedInstanceState != null) {
            savedInstanceState.getString("etInterval")?.let { etInterval.setText(it) }
            savedInstanceState.getString("etPress")?.let { etPress.setText(it) }
            savedInstanceState.getString("etLongPress")?.let { etLongPress.setText(it) }
            savedInstanceState.getString("etSwipe")?.let { etSwipe.setText(it) }
            savedInstanceState.getString("etLoop")?.let { etLoop.setText(it) }
            savedInstanceState.getString("etMaxRunSec")?.let { etMaxRunSec.setText(it) }
            savedInstanceState.getString("etOffset")?.let { etOffset.setText(it) }
            savedInstanceState.getString("etRandDelay")?.let { etRandDelay.setText(it) }
            if (savedInstanceState.containsKey("markerSizeDp")) {
                markerSizeControl.setSizeDp(savedInstanceState.getInt("markerSizeDp", settings.markerSizeDp))
            }
        }
        refreshShizukuUi()
    }

    private fun saveSettingsAndFinish() {
        val loopParsed = InputBounds.parseClampedInt(etLoop.text.toString(), 0, InputBounds.MAX_LOOP_COUNT, 0)
        if (loopParsed.invalid || loopParsed.overflowed) {
            etLoop.error = "支持 0~${InputBounds.MAX_LOOP_COUNT}"
            etLoop.requestFocus()
            Toast.makeText(this, "默认循环次数超出范围（支持 0~${InputBounds.MAX_LOOP_COUNT}，0 表示无限循环）", Toast.LENGTH_LONG).show()
            return
        }
        val maxRunParsed = InputBounds.parseClampedInt(etMaxRunSec.text.toString(), 0, InputBounds.MAX_RUN_SECONDS, 0)
        if (maxRunParsed.invalid || maxRunParsed.overflowed) {
            etMaxRunSec.error = "支持 0~${InputBounds.MAX_RUN_SECONDS}"
            etMaxRunSec.requestFocus()
            Toast.makeText(this, "最长运行时长超出范围（支持 0~${InputBounds.MAX_RUN_SECONDS} 秒，0=不限）", Toast.LENGTH_LONG).show()
            return
        }
        val shizukuOn = swShizuku.isChecked && ShizukuManager.isAvailable(this) && ShizukuManager.hasPermission()
        val updated = GlobalSettings(
            defaultClickIntervalMs = InputBounds.parseClampedLong(etInterval.text.toString(), InputBounds.MIN_INTERVAL_MS, InputBounds.MAX_INTERVAL_MS, 100L).value,
            defaultPressDurationMs = InputBounds.parseClampedLong(etPress.text.toString(), 10L, 60000L, 50L).value,
            defaultLongPressMs = InputBounds.parseClampedLong(etLongPress.text.toString(), 200L, 60000L, 800L).value,
            defaultSwipeDurationMs = InputBounds.parseClampedLong(etSwipe.text.toString(), 50L, 10000L, 300L).value,
            defaultLoopCount = loopParsed.value,
            randomOffsetPx = InputBounds.parseClampedInt(etOffset.text.toString(), 0, 100, 5).value,
            randomDelayMs = InputBounds.parseClampedInt(etRandDelay.text.toString(), 0, 1000, 5).value,
            enableRandomDelay = swRandDelay.isChecked,
            showTouchIndicator = swIndicator.isChecked,
            autoCollapseOnRun = swAutoCollapse.isChecked,
            autoCollapseOnLandscape = swAutoCollapseLandscape.isChecked,
            volumeDownLongPressStop = swVolDownStop.isChecked,
            markerSizeDp = markerSizeControl.currentSizeDp.coerceIn(MarkerSizeControlView.MIN_SIZE_DP, MarkerSizeControlView.MAX_SIZE_DP),
            countdownBeforeRun = swCountdown.isChecked,
            useShizukuElevation = shizukuOn,
            maxRunSeconds = maxRunParsed.value
        )
        TaskStore.saveSettings(this, updated)
        ClickerAccessibilityService.instance?.onSettingsUpdated(updated)
        if (shizukuOn && !ShizukuManager.isReady()) {
            ShizukuManager.bindUserService(this)
        } else if (!shizukuOn) {
            ShizukuManager.unbindUserService(this)
        }
        Toast.makeText(this, "设置已保存", Toast.LENGTH_SHORT).show()
        finish()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::etInterval.isInitialized) outState.putString("etInterval", etInterval.text.toString())
        if (::etPress.isInitialized) outState.putString("etPress", etPress.text.toString())
        if (::etLongPress.isInitialized) outState.putString("etLongPress", etLongPress.text.toString())
        if (::etSwipe.isInitialized) outState.putString("etSwipe", etSwipe.text.toString())
        if (::etLoop.isInitialized) outState.putString("etLoop", etLoop.text.toString())
        if (::etMaxRunSec.isInitialized) outState.putString("etMaxRunSec", etMaxRunSec.text.toString())
        if (::etOffset.isInitialized) outState.putString("etOffset", etOffset.text.toString())
        if (::etRandDelay.isInitialized) outState.putString("etRandDelay", etRandDelay.text.toString())
        if (::markerSizeControl.isInitialized) outState.putInt("markerSizeDp", markerSizeControl.currentSizeDp)
    }

    override fun onResume() {
        super.onResume()
        ClickerAccessibilityService.addStateListener(overlaySyncListener)
        if (::markerSizeControl.isInitialized) {
            markerSizeControl.setSizeDp(TaskStore.loadSettings(this).markerSizeDp, notify = false)
        }
        refreshShizukuUi()
    }

    override fun onPause() {
        ClickerAccessibilityService.removeStateListener(overlaySyncListener)
        super.onPause()
    }

    override fun onDestroy() {
        ClickerAccessibilityService.instance?.previewOverlayMarkerSize(TaskStore.loadSettings(this).markerSizeDp)
        ShizukuManager.removeStateListener(shizukuStateListener)
        runCatching { Shizuku.removeRequestPermissionResultListener(shizukuPermListener) }
        bgExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun onEnableShizukuRequested() {
        if (!ShizukuManager.isAvailable(this)) {
            setShizukuSwitchQuietly(false)
            persistShizukuEnabled(false)
            refreshShizukuUi()
            Toast.makeText(this, "Shizuku不可用", Toast.LENGTH_SHORT).show()
            return
        }
        if (!ShizukuManager.hasPermission()) {
            setShizukuSwitchQuietly(false)
            ShizukuManager.requestPermission()
            refreshShizukuUi()
            return
        }
        persistShizukuEnabled(true)
        if (ShizukuManager.isReady()) {
            val needA11y = ClickerAccessibilityService.instance == null || !ShizukuManager.hasWriteSecureSettings(this)
            if (needA11y) {
                Toast.makeText(this, "已启用 Shizuku，正在自动开启无障碍与浮窗...", Toast.LENGTH_SHORT).show()
                ShizukuManager.autoEnsureAccessibilityIfNeeded(this, force = true) { ok ->
                    if (!isFinishing && !isDestroyed) {
                        Toast.makeText(
                            this,
                            if (ok) "已通过 Shizuku 自动开启无障碍与浮窗权限" else "已启用 Shizuku（无障碍自动开启失败）",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            } else {
                Toast.makeText(this, "已启用 Shizuku 提权模式（${ShizukuManager.statusLabel(this)}）", Toast.LENGTH_SHORT).show()
            }
        } else {
            ShizukuManager.bindUserService(this, autoGrantA11y = true)
            Toast.makeText(this, "正在连接 Shizuku 并自动开启无障碍...", Toast.LENGTH_SHORT).show()
        }
        refreshShizukuUi()
    }

    private fun onShizukuAuthButtonClicked() {
        if (!ShizukuManager.isAvailable(this)) {
            setShizukuSwitchQuietly(false)
            refreshShizukuUi()
            Toast.makeText(this, "Shizuku不可用", Toast.LENGTH_SHORT).show()
            return
        }
        if (!ShizukuManager.hasPermission()) {
            ShizukuManager.requestPermission()
            return
        }
        persistShizukuEnabled(true)
        setShizukuSwitchQuietly(true)
        if (!ShizukuManager.isReady()) {
            ShizukuManager.bindUserService(this, autoGrantA11y = true)
            Toast.makeText(this, "正在连接 Shizuku 并自动开启无障碍...", Toast.LENGTH_SHORT).show()
        } else if (ClickerAccessibilityService.instance == null || !ShizukuManager.hasWriteSecureSettings(this)) {
            runGrantPermissionsViaShizuku()
        } else {
            Toast.makeText(this, "Shizuku 已提权运行（${ShizukuManager.statusLabel(this)}）", Toast.LENGTH_SHORT).show()
        }
        refreshShizukuUi()
    }

    private fun onShizukuGrantA11yClicked() {
        if (!ShizukuManager.isAvailable(this)) {
            setShizukuSwitchQuietly(false)
            refreshShizukuUi()
            Toast.makeText(this, "Shizuku不可用", Toast.LENGTH_SHORT).show()
            return
        }
        if (!ShizukuManager.hasPermission()) {
            pendingGrantA11y = true
            ShizukuManager.requestPermission()
            return
        }
        if (!ShizukuManager.isReady()) {
            pendingGrantA11y = true
            persistShizukuEnabled(true)
            setShizukuSwitchQuietly(true)
            ShizukuManager.bindUserService(this)
            Toast.makeText(this, "正在连接 Shizuku，连接后自动授权...", Toast.LENGTH_SHORT).show()
            refreshShizukuUi()
            return
        }
        runGrantPermissionsViaShizuku()
    }

    private fun runGrantPermissionsViaShizuku() {
        btnShizukuGrantA11y.isEnabled = false
        bgExecutor.execute {
            val ok = ShizukuManager.grantPermissionsAndEnableA11y(this)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                btnShizukuGrantA11y.isEnabled = true
                Toast.makeText(
                    this,
                    if (ok) "已通过 Shizuku 自动开启无障碍与悬浮窗权限" else "Shizuku 授权失败，请检查 Shizuku 运行状态",
                    Toast.LENGTH_SHORT
                ).show()
                refreshShizukuUi()
            }
        }
    }

    private fun persistShizukuEnabled(enabled: Boolean) {
        val current = TaskStore.loadSettings(this)
        if (current.useShizukuElevation != enabled) {
            current.useShizukuElevation = enabled
            TaskStore.saveSettings(this, current)
        }
    }

    private fun setShizukuSwitchQuietly(checked: Boolean) {
        updatingShizukuSwitch = true
        swShizuku.isChecked = checked
        updatingShizukuSwitch = false
    }

    private fun refreshShizukuUi() {
        val state = ShizukuManager.getState(this)
        tvShizukuStatus.text = ShizukuManager.statusLabel(this)
        val (bgColor, textColor) = when (state) {
            ShizukuState.NOT_INSTALLED, ShizukuState.NOT_RUNNING ->
                0xFFFFECEB.toInt() to UiKit.IOS_RED
            ShizukuState.UNAUTHORIZED ->
                0xFFFFF4E5.toInt() to UiKit.IOS_ORANGE
            ShizukuState.AUTHORIZED_BINDING ->
                UiKit.IOS_BLUE_LIGHT to UiKit.IOS_BLUE
            ShizukuState.READY ->
                0xFFE7F8EC.toInt() to UiKit.IOS_GREEN
        }
        tvShizukuStatus.setTextColor(textColor)
        tvShizukuStatus.background = UiKit.roundedBg(bgColor, UiKit.dpF(this, 99f))

        btnShizukuAuth.text = when (state) {
            ShizukuState.READY -> "已提权运行"
            ShizukuState.AUTHORIZED_BINDING -> "连接 Shizuku 服务"
            else -> "Shizuku 提权授权"
        }

        val storedEnabled = TaskStore.loadSettings(this).useShizukuElevation
        val effectiveOn = storedEnabled && ShizukuManager.isAvailable(this) && ShizukuManager.hasPermission()
        if (swShizuku.isChecked != effectiveOn) {
            setShizukuSwitchQuietly(effectiveOn)
        }
    }

    private fun bindValues(s: GlobalSettings) {
        etInterval.setText(s.defaultClickIntervalMs.toString())
        etPress.setText(s.defaultPressDurationMs.toString())
        etLongPress.setText(s.defaultLongPressMs.toString())
        etSwipe.setText(s.defaultSwipeDurationMs.toString())
        etLoop.setText(s.defaultLoopCount.toString())
        etMaxRunSec.setText(s.maxRunSeconds.toString())
        etOffset.setText(s.randomOffsetPx.toString())
        etRandDelay.setText(s.randomDelayMs.toString())
        markerSizeControl.setSizeDp(s.markerSizeDp, notify = true)
        swRandDelay.isChecked = s.enableRandomDelay
        swIndicator.isChecked = s.showTouchIndicator
        swAutoCollapse.isChecked = s.autoCollapseOnRun
        swAutoCollapseLandscape.isChecked = s.autoCollapseOnLandscape
        swVolDownStop.isChecked = s.volumeDownLongPressStop
        swCountdown.isChecked = s.countdownBeforeRun
        val canBeOn = s.useShizukuElevation && ShizukuManager.isAvailable(this) && ShizukuManager.hasPermission()
        setShizukuSwitchQuietly(canBeOn)
    }

    private fun sectionHeader(title: String): TextView = TextView(this).apply {
        text = title
        textSize = 12f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(UiKit.IOS_TEXT_SECONDARY)
        setPadding(UiKit.dp(this@SettingsActivity, 8), UiKit.dp(this@SettingsActivity, 14), 0, UiKit.dp(this@SettingsActivity, 6))
    }

    private fun makeSwitchRow(label: String, padH: Int = 16): Pair<LinearLayout, Switch> {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(UiKit.dp(this@SettingsActivity, padH), UiKit.dp(this@SettingsActivity, 10), UiKit.dp(this@SettingsActivity, padH), UiKit.dp(this@SettingsActivity, 10))
        }
        val tv = TextView(this).apply {
            text = label
            textSize = 14.5f
            setTextColor(UiKit.IOS_TEXT_PRIMARY)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val sw = UiKit.makeIosSwitch(this)
        row.setOnClickListener { sw.toggle() }
        row.addView(tv)
        row.addView(sw)
        return row to sw
    }
}
