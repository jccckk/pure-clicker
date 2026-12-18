package com.pure.clicker

import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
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
    private lateinit var etMarkerSize: EditText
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
            setBackgroundColor(UiKit.BG_PRIMARY)
        }
        UiKit.applySystemBarPadding(
            root,
            extraHorizDp = if (isLandscape) 18 else 14,
            extraTopDp = if (isLandscape) 6 else 10,
            extraBottomDp = if (isLandscape) 8 else 14
        )

        val columnWidth = if (isLandscape) {
            (sw * 0.82f).toInt().coerceIn(UiKit.dp(this, 480).coerceAtMost(sw - UiKit.dp(this, 36)), UiKit.dp(this, 720))
        } else {
            LinearLayout.LayoutParams.MATCH_PARENT
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, UiKit.dp(this@SettingsActivity, if (isLandscape) 6 else 10))
            layoutParams = LinearLayout.LayoutParams(columnWidth, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val backBtn = UiKit.makePillButton(this, "← 返回", UiKit.BG_SURFACE, textSizeSp = 12f, padH = 10, padV = 6) {
            finish()
        }
        val titleTv = TextView(this).apply {
            text = "全局参数设置"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(UiKit.TEXT_PRIMARY)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = UiKit.dp(this@SettingsActivity, 10)
            }
        }
        val resetBtn = UiKit.makePillButton(this, "恢复默认", UiKit.BG_SURFACE, textSizeSp = 12f, padH = 10, padV = 6) {
            bindValues(GlobalSettings())
            Toast.makeText(this, "已恢复默认值（点底部保存生效）", Toast.LENGTH_SHORT).show()
        }
        header.addView(backBtn)
        header.addView(titleTv)
        header.addView(resetBtn)

        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        // 0. Shizuku Privilege Elevation Card
        val shizukuCard = UiKit.makeCard(this, padDp = 12)
        val shizukuHead = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val shizukuTitle = sectionTitle("Shizuku 提权").apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(0, 0, 0, 0)
        }
        tvShizukuStatus = TextView(this).apply {
            text = "检测中"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(
                UiKit.dp(this@SettingsActivity, 8),
                UiKit.dp(this@SettingsActivity, 3),
                UiKit.dp(this@SettingsActivity, 8),
                UiKit.dp(this@SettingsActivity, 3)
            )
        }
        shizukuHead.addView(shizukuTitle)
        shizukuHead.addView(tvShizukuStatus)
        shizukuCard.addView(shizukuHead)

        val shizukuDesc = TextView(this).apply {
            text = "通过 Shizuku 以 Shell/Root 权限底层注入点击与滑动，兼容防无障碍检测场景，并可一键开启无障碍与悬浮窗权限。"
            textSize = 11.5f
            setTextColor(UiKit.TEXT_SECONDARY)
            setPadding(0, UiKit.dp(this@SettingsActivity, 6), 0, UiKit.dp(this@SettingsActivity, 6))
        }
        shizukuCard.addView(shizukuDesc)

        val (shizukuSwitchRow, shizukuSwitch) = makeSwitchRow("启用 Shizuku 提权模式")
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
        btnShizukuAuth = UiKit.makePillButton(this, "Shizuku 提权授权", UiKit.ACCENT_BLUE, textSizeSp = 12f, padH = 10, padV = 8) {
            onShizukuAuthButtonClicked()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        btnShizukuGrantA11y = UiKit.makePillButton(this, "提权开启无障碍", UiKit.BG_SURFACE, textSizeSp = 12f, padH = 10, padV = 8) {
            onShizukuGrantA11yClicked()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = UiKit.dp(this@SettingsActivity, 8)
            }
        }
        shizukuBtnRow.addView(btnShizukuAuth)
        shizukuBtnRow.addView(btnShizukuGrantA11y)
        shizukuCard.addView(shizukuBtnRow)

        // 1. Speed presets card
        val presetCard = UiKit.makeCard(this, padDp = 12).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = UiKit.dp(this@SettingsActivity, 10) }
        }
        presetCard.addView(sectionTitle("快捷点击频率预设"))
        val presetRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, UiKit.dp(this@SettingsActivity, 8), 0, 0)
        }
        val presets = listOf(
            "1次/秒" to 1000L,
            "5次/秒" to 200L,
            "10次/秒" to 100L,
            "20次/秒" to 50L,
            "极速20ms" to 20L
        )
        presets.forEachIndexed { idx, (label, ms) ->
            val btn = UiKit.makePillButton(this, label, UiKit.BG_SURFACE, textSizeSp = 11f, padH = 6, padV = 6) {
                etInterval.setText(ms.toString())
                Toast.makeText(this, "默认间隔已设为 ${ms}ms", Toast.LENGTH_SHORT).show()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) marginStart = UiKit.dp(this@SettingsActivity, 4)
                }
            }
            presetRow.addView(btn)
        }
        presetCard.addView(presetRow)

        // 2. Timing & Anti-detection Card
        val numCard = UiKit.makeCard(this, padDp = if (isLandscape) 10 else 12).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = UiKit.dp(this@SettingsActivity, if (isLandscape) 8 else 10) }
        }
        numCard.addView(sectionTitle("动作默认参数与防检测"))
        numCard.addView(TextView(this).apply {
            text = "注：以下默认间隔与时长仅作用于新建步骤；已有任务步骤可在「任务编辑」或浮窗「快捷设置」中单独/批量调整。"
            textSize = 11f
            setTextColor(UiKit.TEXT_SECONDARY)
            setPadding(0, 0, 0, UiKit.dp(this@SettingsActivity, 4))
        })
        val numRows = mutableListOf<LinearLayout>()
        UiKit.makeNumberInputRow(this, if (isLandscape) "新步间隔 (ms)" else "全局默认间隔 (新步, ms)", "", compact = isLandscape).let { numRows.add(it.first); etInterval = it.second }
        UiKit.makeNumberInputRow(this, if (isLandscape) "新步按下 (ms)" else "全局默认按下 (新步, ms)", "", compact = isLandscape).let { numRows.add(it.first); etPress = it.second }
        UiKit.makeNumberInputRow(this, if (isLandscape) "默认长按 (ms)" else "默认长按时长 (ms)", "", compact = isLandscape).let { numRows.add(it.first); etLongPress = it.second }
        UiKit.makeNumberInputRow(this, if (isLandscape) "默认滑动 (ms)" else "默认滑动时长 (ms)", "", compact = isLandscape).let { numRows.add(it.first); etSwipe = it.second }
        UiKit.makeNumberInputRow(this, if (isLandscape) "默认循环 (0=无限)" else "新建任务默认循环 (0=无限)", "", compact = isLandscape).let { numRows.add(it.first); etLoop = it.second }
        UiKit.makeNumberInputRow(this, if (isLandscape) "最长运行 (秒,0=不限)" else "单次最长运行时长 (秒, 0=不限)", "", compact = isLandscape).let { numRows.add(it.first); etMaxRunSec = it.second }
        UiKit.makeNumberInputRow(this, if (isLandscape) "坐标偏移 (±px)" else "随机坐标偏移 (±px)", "", compact = isLandscape).let { numRows.add(it.first); etOffset = it.second }
        UiKit.makeNumberInputRow(this, if (isLandscape) "随机间隔 (0~N ms)" else "随机间隔增量 (0~N ms)", "", compact = isLandscape).let { numRows.add(it.first); etRandDelay = it.second }
        UiKit.makeNumberInputRow(this, if (isLandscape) "靶点大小 (32~64)" else "悬浮靶点大小 (32~64 dp)", "", compact = isLandscape).let { numRows.add(it.first); etMarkerSize = it.second }
        if (isLandscape) {
            val cols = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val leftCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val rightCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = UiKit.dp(this@SettingsActivity, 14)
                }
            }
            numRows.forEachIndexed { idx, r -> if (idx % 2 == 0) leftCol.addView(r) else rightCol.addView(r) }
            cols.addView(leftCol)
            cols.addView(rightCol)
            numCard.addView(cols)
        } else {
            numRows.forEach { numCard.addView(it) }
        }

        // 3. Toggles card
        val toggleCard = UiKit.makeCard(this, padDp = if (isLandscape) 10 else 12).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = UiKit.dp(this@SettingsActivity, if (isLandscape) 8 else 10) }
        }
        toggleCard.addView(sectionTitle("运行与显示开关"))
        val toggleRows = mutableListOf<LinearLayout>()
        makeSwitchRow(if (isLandscape) "随机延迟防检测" else "启用随机延迟（防固定频率检测）").let { toggleRows.add(it.first); swRandDelay = it.second }
        makeSwitchRow(if (isLandscape) "显示黄点/滑动轨迹" else "执行时显示黄点/滑动轨迹提示").let { toggleRows.add(it.first); swIndicator = it.second }
        makeSwitchRow(if (isLandscape) "运行自动贴边收起" else "运行时悬浮控制条自动贴边收起").let { toggleRows.add(it.first); swAutoCollapse = it.second }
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
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = UiKit.dp(this@SettingsActivity, 14)
                }
            }
            toggleRows.forEachIndexed { idx, r -> if (idx % 2 == 0) leftCol.addView(r) else rightCol.addView(r) }
            cols.addView(leftCol)
            cols.addView(rightCol)
            toggleCard.addView(cols)
        } else {
            toggleRows.forEach { toggleCard.addView(it) }
        }

        // 4. About & Copyable Build Info Card
        val aboutCard = UiKit.makeCard(this, padDp = if (isLandscape) 10 else 12).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = UiKit.dp(this@SettingsActivity, if (isLandscape) 8 else 10) }
        }
        aboutCard.addView(sectionTitle("关于与构建信息"))
        val buildIdTv = TextView(this).apply {
            text = BuildInfo.buildIdSummary(this@SettingsActivity)
            textSize = 11.5f
            setTextColor(UiKit.TEXT_SECONDARY)
            setPadding(0, UiKit.dp(this@SettingsActivity, 2), 0, UiKit.dp(this@SettingsActivity, 8))
        }
        aboutCard.addView(buildIdTv)
        val aboutBtnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val copyBuildBtn = UiKit.makePillButton(this, "复制构建编号", UiKit.BG_SURFACE, textSizeSp = 12f, padH = 10, padV = 7) {
            BuildInfo.copyBuildInfo(this)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val detailAboutBtn = UiKit.makePillButton(this, "完整指纹与详情", UiKit.BG_SURFACE, textSizeSp = 12f, padH = 10, padV = 7) {
            BuildInfo.showAboutDialog(this)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = UiKit.dp(this@SettingsActivity, 8)
            }
        }
        aboutBtnRow.addView(copyBuildBtn)
        aboutBtnRow.addView(detailAboutBtn)
        aboutCard.addView(aboutBtnRow)

        content.addView(shizukuCard)
        content.addView(presetCard)
        content.addView(numCard)
        content.addView(toggleCard)
        content.addView(aboutCard)

        val saveBtn = UiKit.makePillButton(this, "保存设置", UiKit.ACCENT_BLUE, textSizeSp = if (isLandscape) 14f else 15f, padV = if (isLandscape) 9 else 12) {
            val loopParsed = InputBounds.parseClampedInt(etLoop.text.toString(), 0, InputBounds.MAX_LOOP_COUNT, 0)
            if (loopParsed.invalid || loopParsed.overflowed) {
                etLoop.error = "支持 0~${InputBounds.MAX_LOOP_COUNT}"
                etLoop.requestFocus()
                Toast.makeText(this, "默认循环次数超出范围（支持 0~${InputBounds.MAX_LOOP_COUNT}，0 表示无限循环）", Toast.LENGTH_LONG).show()
                return@makePillButton
            }
            val maxRunParsed = InputBounds.parseClampedInt(etMaxRunSec.text.toString(), 0, InputBounds.MAX_RUN_SECONDS, 0)
            if (maxRunParsed.invalid || maxRunParsed.overflowed) {
                etMaxRunSec.error = "支持 0~${InputBounds.MAX_RUN_SECONDS}"
                etMaxRunSec.requestFocus()
                Toast.makeText(this, "最长运行时长超出范围（支持 0~${InputBounds.MAX_RUN_SECONDS} 秒，0=不限）", Toast.LENGTH_LONG).show()
                return@makePillButton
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
                markerSizeDp = InputBounds.parseClampedInt(etMarkerSize.text.toString(), 32, 64, 44).value,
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
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                columnWidth,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = UiKit.dp(this@SettingsActivity, if (isLandscape) 8 else 12) }
        }

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(columnWidth, 0, 1f)
            addView(content)
        }

        root.addView(header)
        root.addView(scroll)
        root.addView(saveBtn)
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
            savedInstanceState.getString("etMarkerSize")?.let { etMarkerSize.setText(it) }
        }
        refreshShizukuUi()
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
        if (::etMarkerSize.isInitialized) outState.putString("etMarkerSize", etMarkerSize.text.toString())
    }

    override fun onResume() {
        super.onResume()
        refreshShizukuUi()
    }

    override fun onDestroy() {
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
                0xFF451A1A.toInt() to 0xFFFCA5A5.toInt()
            ShizukuState.UNAUTHORIZED ->
                0xFF452B0A.toInt() to 0xFFFCD34D.toInt()
            ShizukuState.AUTHORIZED_BINDING ->
                0xFF172554.toInt() to 0xFF7DD3FC.toInt()
            ShizukuState.READY ->
                0xFF064E3B.toInt() to 0xFF6EE7B7.toInt()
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
        etMarkerSize.setText(s.markerSizeDp.toString())
        swRandDelay.isChecked = s.enableRandomDelay
        swIndicator.isChecked = s.showTouchIndicator
        swAutoCollapse.isChecked = s.autoCollapseOnRun
        swAutoCollapseLandscape.isChecked = s.autoCollapseOnLandscape
        swVolDownStop.isChecked = s.volumeDownLongPressStop
        swCountdown.isChecked = s.countdownBeforeRun
        val canBeOn = s.useShizukuElevation && ShizukuManager.isAvailable(this) && ShizukuManager.hasPermission()
        setShizukuSwitchQuietly(canBeOn)
    }

    private fun sectionTitle(title: String): TextView = TextView(this).apply {
        text = title
        textSize = 14f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(0xFF38BDF8.toInt())
        setPadding(0, 0, 0, UiKit.dp(this@SettingsActivity, 4))
    }

    private fun makeSwitchRow(label: String): Pair<LinearLayout, Switch> {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, UiKit.dp(this@SettingsActivity, 6), 0, UiKit.dp(this@SettingsActivity, 6))
        }
        val tv = TextView(this).apply {
            text = label
            textSize = 13f
            setTextColor(UiKit.TEXT_PRIMARY)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val sw = Switch(this)
        row.addView(tv)
        row.addView(sw)
        return row to sw
    }
}
