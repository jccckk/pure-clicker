package com.pure.clicker

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import com.pure.clicker.data.TaskStore
import com.pure.clicker.model.GlobalSettings
import com.pure.clicker.service.ClickerAccessibilityService
import com.pure.clicker.shizuku.ShizukuManager
import com.pure.clicker.shizuku.ShizukuState
import com.pure.clicker.ui.AppleIconType
import com.pure.clicker.ui.AppleMotion
import com.pure.clicker.ui.MarkerSizeControlView
import com.pure.clicker.ui.UiKit
import com.pure.clicker.util.BuildInfo
import com.pure.clicker.util.InputBounds
import org.json.JSONObject
import rikka.shizuku.Shizuku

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
    private lateinit var swPauseOnScreenOff: Switch
    private lateinit var swCountdown: Switch

    private lateinit var swShizuku: Switch
    private lateinit var swA11y: Switch
    private lateinit var tvShizukuStatus: TextView
    private lateinit var randDelayRow: LinearLayout
    private val presetChips = mutableListOf<Pair<TextView, Long>>()

    private var updatingShizukuSwitch = false
    private var updatingA11ySwitch = false
    private var pendingGrantA11y = false
    private var grantingA11yInFlight = false
    private var overlayHiddenByDialog = false
    private data class SettingsSnapshot(
        val interval: String = "",
        val press: String = "",
        val longPress: String = "",
        val swipe: String = "",
        val loop: String = "",
        val maxRunSec: String = "",
        val offset: String = "",
        val randDelay: String = "",
        val markerSizeDp: Int = MarkerSizeControlView.DEFAULT_SIZE_DP,
        val randDelayEnabled: Boolean = false,
        val indicator: Boolean = true,
        val autoCollapse: Boolean = true,
        val autoCollapseLandscape: Boolean = true,
        val pauseOnScreenOff: Boolean = true,
        val countdown: Boolean = false
    ) {
        fun toJson(): String = JSONObject().apply {
            put("interval", interval)
            put("press", press)
            put("longPress", longPress)
            put("swipe", swipe)
            put("loop", loop)
            put("maxRunSec", maxRunSec)
            put("offset", offset)
            put("randDelay", randDelay)
            put("markerSizeDp", markerSizeDp)
            put("randDelayEnabled", randDelayEnabled)
            put("indicator", indicator)
            put("autoCollapse", autoCollapse)
            put("autoCollapseLandscape", autoCollapseLandscape)
            put("pauseOnScreenOff", pauseOnScreenOff)
            put("countdown", countdown)
        }.toString()

        companion object {
            fun fromJson(raw: String): SettingsSnapshot? = runCatching {
                val o = JSONObject(raw)
                SettingsSnapshot(
                    interval = o.optString("interval", ""),
                    press = o.optString("press", ""),
                    longPress = o.optString("longPress", ""),
                    swipe = o.optString("swipe", ""),
                    loop = o.optString("loop", ""),
                    maxRunSec = o.optString("maxRunSec", ""),
                    offset = o.optString("offset", ""),
                    randDelay = o.optString("randDelay", ""),
                    markerSizeDp = o.optInt("markerSizeDp", MarkerSizeControlView.DEFAULT_SIZE_DP),
                    randDelayEnabled = o.optBoolean("randDelayEnabled", false),
                    indicator = o.optBoolean("indicator", true),
                    autoCollapse = o.optBoolean("autoCollapse", true),
                    autoCollapseLandscape = o.optBoolean("autoCollapseLandscape", true),
                    pauseOnScreenOff = o.optBoolean("pauseOnScreenOff", true),
                    countdown = o.optBoolean("countdown", false)
                )
            }.getOrNull()
        }
    }

    private var markerSizeDirty = false
    private var lastSyncedMarkerSizeDp = MarkerSizeControlView.DEFAULT_SIZE_DP
    private var initialSnapshot: SettingsSnapshot? = null
    private var backCallback: Any? = null
    private var activeDialog: AlertDialog? = null

    private fun updateInitialSnapshotMarkerSize(newSizeDp: Int) {
        initialSnapshot = initialSnapshot?.copy(markerSizeDp = newSizeDp)
    }

    private val overlaySyncListener: () -> Unit = {
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            if (::markerSizeControl.isInitialized && !markerSizeDirty) {
                val latestDp = TaskStore.loadSettings(this).markerSizeDp
                if (latestDp != lastSyncedMarkerSizeDp) {
                    lastSyncedMarkerSizeDp = latestDp
                    if (markerSizeControl.currentSizeDp != latestDp) {
                        markerSizeControl.setSizeDp(latestDp, notify = false)
                        updateInitialSnapshotMarkerSize(latestDp)
                    }
                }
            }
            if (::swA11y.isInitialized) {
                refreshShizukuUi()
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
                setA11ySwitchQuietly(true)
                val deferToPendingGrant = pendingGrantA11y
                ShizukuManager.bindUserService(this, autoGrantA11y = !deferToPendingGrant)
                Toast.makeText(this, "Shizuku 已授权，正在自动开启无障碍...", Toast.LENGTH_SHORT).show()
                if (deferToPendingGrant && ShizukuManager.isReady()) {
                    pendingGrantA11y = false
                    runGrantPermissionsViaShizuku()
                }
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
        lastSyncedMarkerSizeDp = settings.markerSizeDp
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
            handleBackRequest()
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
                val keepShizuku = TaskStore.loadSettings(this@SettingsActivity).useShizukuElevation
                val defaults = GlobalSettings(useShizukuElevation = keepShizuku)
                bindValues(defaults)
                markerSizeDirty = defaults.markerSizeDp != lastSyncedMarkerSizeDp
                updatePresetHighlights()
                updateRandomDelayRowState()
                ClickerAccessibilityService.instance?.previewOverlayMarkerSize(defaults.markerSizeDp)
                Toast.makeText(this@SettingsActivity, "已恢复默认参数（保留 Shizuku 设置，点击底部保存生效）", Toast.LENGTH_SHORT).show()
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
            text = "权限与 Shizuku 提权"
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
            text = "开启 Shizuku 后将自动授权并打开无障碍服务；也可单独开关无障碍服务。"
            textSize = 12f
            setTextColor(UiKit.IOS_TEXT_SECONDARY)
            setPadding(0, UiKit.dp(this@SettingsActivity, 6), 0, UiKit.dp(this@SettingsActivity, 10))
        })

        shizukuCard.addView(UiKit.makeIosDivider(this, insetStartDp = 0))
        val (shizukuSwitchRow, shizukuSwitch) = makeSwitchRow("启用 Shizuku", padH = 0)
        swShizuku = shizukuSwitch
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

        shizukuCard.addView(UiKit.makeIosDivider(this, insetStartDp = 0))
        val (a11ySwitchRow, a11ySwitch) = makeSwitchRow("启用无障碍", padH = 0)
        swA11y = a11ySwitch
        swA11y.setOnCheckedChangeListener { _, isChecked ->
            if (updatingA11ySwitch) return@setOnCheckedChangeListener
            if (isChecked) {
                onEnableA11yRequested()
            } else {
                onDisableA11yRequested()
            }
        }
        shizukuCard.addView(a11ySwitchRow)
        content.addView(shizukuCard)

        // Section 2: Speed Presets Card
        content.addView(sectionHeader("快捷点击间隔预设"))
        val presetCard = UiKit.makeIosCard(this, radiusDp = 18f, padH = 10, padV = 10, elevationDp = 3f)
        val presetRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val presets = listOf(
            "1000ms" to 1000L,
            "200ms" to 200L,
            "100ms" to 100L,
            "50ms" to 50L,
            "极速20ms" to 20L
        )
        presetChips.clear()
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
                    etInterval.error = null
                    updatePresetHighlights()
                }
            }
            presetChips.add(chip to ms)
            presetRow.addView(chip)
        }
        presetCard.addView(presetRow)
        presetCard.addView(TextView(this).apply {
            text = "单次周期 = 按下时长 + 点击间隔（含随机延迟），仅作用于新步骤"
            textSize = 12f
            setTextColor(UiKit.IOS_TEXT_SECONDARY)
            setPadding(0, UiKit.dp(context, 8), 0, 0)
        })
        content.addView(presetCard)

        // Section 3: Timing & Anti-detection Bento Micro-Cards (Option A)
        content.addView(sectionHeader("动作默认参数与防检测"))
        val numCard = UiKit.makeIosCard(this, radiusDp = 20f, padH = 12, padV = 12, elevationDp = 4f)
        val numTiles = mutableListOf<LinearLayout>()
        makeBentoParamTile("点击间隔", "新步骤默认间隔", "ms").let { numTiles.add(it.first); etInterval = it.second }
        makeBentoParamTile("按下时长", "单次触摸按住", "ms").let { numTiles.add(it.first); etPress = it.second }
        makeBentoParamTile("默认长按", "长按动作时长", "ms").let { numTiles.add(it.first); etLongPress = it.second }
        makeBentoParamTile("默认滑动", "滑动轨迹耗时", "ms").let { numTiles.add(it.first); etSwipe = it.second }
        makeBentoParamTile("默认循环", "0 = 无限循环", "轮").let { numTiles.add(it.first); etLoop = it.second }
        makeBentoParamTile("最长运行", "0 = 不限时长", "秒").let { numTiles.add(it.first); etMaxRunSec = it.second }
        makeBentoParamTile("坐标偏移", "防检测随机落点", "±px").let { numTiles.add(it.first); etOffset = it.second }
        makeBentoParamTile("随机间隔", "每次随机追加 0~N", "ms").let { numTiles.add(it.first); randDelayRow = it.first; etRandDelay = it.second }
        etInterval.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) { updatePresetHighlights() }
        })

        val tileGapPx = UiKit.dp(this, if (isLandscape) 10 else 8)
        if (isLandscape) {
            var rowIdx = 0
            while (rowIdx < numTiles.size) {
                val pairRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        if (rowIdx > 0) topMargin = tileGapPx
                    }
                }
                val leftTile = numTiles[rowIdx].apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
                }
                pairRow.addView(leftTile)
                if (rowIdx + 1 < numTiles.size) {
                    val rightTile = numTiles[rowIdx + 1].apply {
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                            marginStart = tileGapPx
                        }
                    }
                    pairRow.addView(rightTile)
                }
                numCard.addView(pairRow)
                rowIdx += 2
            }
        } else {
            numTiles.forEachIndexed { idx, tile ->
                tile.layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (idx > 0) topMargin = tileGapPx
                }
                numCard.addView(tile)
            }
        }
        content.addView(numCard)
        content.addView(TextView(this).apply {
            text = "以上参数仅作用于新建方案与新步骤；已有方案请在浮窗「快捷设置」或「编辑方案」中单独调整。"
            textSize = 11.5f
            setTextColor(UiKit.IOS_TEXT_SECONDARY)
            setPadding(UiKit.dp(this@SettingsActivity, 6), UiKit.dp(this@SettingsActivity, 6), UiKit.dp(this@SettingsActivity, 6), 0)
        })

        // Section 4: Behavior & Display Switches
        content.addView(sectionHeader("运行与显示开关"))
        val toggleCard = UiKit.makeIosCard(this, radiusDp = 20f, padH = 0, padV = 2, elevationDp = 4f)
        val toggleRows = mutableListOf<LinearLayout>()
        makeSwitchRow(if (isLandscape) "随机延迟防检测" else "启用随机延迟（防固定频率检测）").let { toggleRows.add(it.first); swRandDelay = it.second }
        swRandDelay.setOnCheckedChangeListener { _, _ -> updateRandomDelayRowState() }
        makeSwitchRow(if (isLandscape) "显示黄点/滑动轨迹" else "执行时显示点击与滑动轨迹提示").let { toggleRows.add(it.first); swIndicator = it.second }
        makeSwitchRow(if (isLandscape) "运行自动贴边收起" else "运行时悬浮控制条自动折叠").let { toggleRows.add(it.first); swAutoCollapse = it.second }
        makeSwitchRow(if (isLandscape) "横屏自动折叠悬浮窗" else "检测到横屏时自动折叠悬浮窗").let { toggleRows.add(it.first); swAutoCollapseLandscape = it.second }
        makeSwitchRow(if (isLandscape) "息屏自动暂停连点" else "息屏/黑屏时自动暂停连点").let { toggleRows.add(it.first); swPauseOnScreenOff = it.second }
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

        // Section 4b: Live-Preview Marker Size Slider Card placed cleanly at the bottom of settings
        content.addView(sectionHeader("悬浮坐标点外观"))
        markerSizeControl = MarkerSizeControlView(
            context = this,
            initialSizeDp = settings.markerSizeDp,
            darkMode = false,
            compact = isLandscape
        ) { newDp ->
            markerSizeDirty = true
            ClickerAccessibilityService.instance?.previewOverlayMarkerSize(newDp)
        }
        content.addView(markerSizeControl)

        // Section 5: About, User Guide & Build Fingerprint
        content.addView(sectionHeader("关于与构建信息"))
        val aboutCard = UiKit.makeIosCard(this, radiusDp = 20f, padH = 16, padV = 14, elevationDp = 4f)

        val guideRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, UiKit.dp(this@SettingsActivity, 2), 0, UiKit.dp(this@SettingsActivity, 10))
            UiKit.attachPressBounce(this, pressedScale = 0.98f)
            setOnClickListener { showUserGuideDialog() }
        }
        val guideTextCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        guideTextCol.addView(TextView(this).apply {
            text = "使用说明文档"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(UiKit.IOS_TEXT_PRIMARY)
        })
        guideTextCol.addView(TextView(this).apply {
            text = "权限开启、悬浮窗操作、参数关系与常见问题"
            textSize = 12f
            setTextColor(UiKit.IOS_TEXT_SECONDARY)
            setPadding(0, UiKit.dp(this@SettingsActivity, 2), 0, 0)
        })
        val guidePill = TextView(this).apply {
            text = "查看 ›"
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(UiKit.IOS_BLUE)
            background = UiKit.roundedBg(UiKit.IOS_BLUE_LIGHT, UiKit.dpF(this@SettingsActivity, 99f))
            setPadding(UiKit.dp(this@SettingsActivity, 12), UiKit.dp(this@SettingsActivity, 5), UiKit.dp(this@SettingsActivity, 12), UiKit.dp(this@SettingsActivity, 5))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = UiKit.dp(this@SettingsActivity, 10) }
        }
        guideRow.addView(guideTextCol)
        guideRow.addView(guidePill)
        aboutCard.addView(guideRow)
        aboutCard.addView(UiKit.makeIosDivider(this, insetStartDp = 0))

        aboutCard.addView(TextView(this).apply {
            text = BuildInfo.buildIdSummary(this@SettingsActivity)
            textSize = 12f
            setTextColor(UiKit.IOS_TEXT_SECONDARY)
            setPadding(0, UiKit.dp(this@SettingsActivity, 10), 0, UiKit.dp(this@SettingsActivity, 10))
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
        initialSnapshot = buildCurrentSnapshot()
        if (savedInstanceState != null) {
            savedInstanceState.getString("etInterval")?.let { etInterval.setText(it) }
            savedInstanceState.getString("etPress")?.let { etPress.setText(it) }
            savedInstanceState.getString("etLongPress")?.let { etLongPress.setText(it) }
            savedInstanceState.getString("etSwipe")?.let { etSwipe.setText(it) }
            savedInstanceState.getString("etLoop")?.let { etLoop.setText(it) }
            savedInstanceState.getString("etMaxRunSec")?.let { etMaxRunSec.setText(it) }
            savedInstanceState.getString("etOffset")?.let { etOffset.setText(it) }
            savedInstanceState.getString("etRandDelay")?.let { etRandDelay.setText(it) }
            if (savedInstanceState.containsKey("swRandDelay")) swRandDelay.isChecked = savedInstanceState.getBoolean("swRandDelay", settings.enableRandomDelay)
            if (savedInstanceState.containsKey("swIndicator")) swIndicator.isChecked = savedInstanceState.getBoolean("swIndicator", settings.showTouchIndicator)
            if (savedInstanceState.containsKey("swAutoCollapse")) swAutoCollapse.isChecked = savedInstanceState.getBoolean("swAutoCollapse", settings.autoCollapseOnRun)
            if (savedInstanceState.containsKey("swAutoCollapseLandscape")) swAutoCollapseLandscape.isChecked = savedInstanceState.getBoolean("swAutoCollapseLandscape", settings.autoCollapseOnLandscape)
            if (savedInstanceState.containsKey("swPauseOnScreenOff")) swPauseOnScreenOff.isChecked = savedInstanceState.getBoolean("swPauseOnScreenOff", settings.pauseOnScreenOff)
            if (savedInstanceState.containsKey("swCountdown")) swCountdown.isChecked = savedInstanceState.getBoolean("swCountdown", settings.countdownBeforeRun)
            markerSizeDirty = savedInstanceState.getBoolean("markerSizeDirty", false)
            if (savedInstanceState.containsKey("markerSizeDp")) {
                val restoredDp = savedInstanceState.getInt("markerSizeDp", settings.markerSizeDp)
                markerSizeControl.setSizeDp(restoredDp, notify = false)
                if (markerSizeDirty) {
                    ClickerAccessibilityService.instance?.previewOverlayMarkerSize(restoredDp)
                }
            }
            savedInstanceState.getString("initialSnapshotJson")?.let { raw ->
                SettingsSnapshot.fromJson(raw)?.let { initialSnapshot = it }
            }
        }
        updatePresetHighlights()
        updateRandomDelayRowState()
        refreshShizukuUi()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val cb = OnBackInvokedCallback { handleBackRequest() }
            backCallback = cb
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb)
        }
    }

    override fun finish() {
        super.finish()
        AppleMotion.applyPopTransition(this)
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        handleBackRequest()
    }

    private fun buildCurrentSnapshot(): SettingsSnapshot = SettingsSnapshot(
        interval = etInterval.text.toString().trim(),
        press = etPress.text.toString().trim(),
        longPress = etLongPress.text.toString().trim(),
        swipe = etSwipe.text.toString().trim(),
        loop = etLoop.text.toString().trim(),
        maxRunSec = etMaxRunSec.text.toString().trim(),
        offset = etOffset.text.toString().trim(),
        randDelay = etRandDelay.text.toString().trim(),
        markerSizeDp = markerSizeControl.currentSizeDp,
        randDelayEnabled = swRandDelay.isChecked,
        indicator = swIndicator.isChecked,
        autoCollapse = swAutoCollapse.isChecked,
        autoCollapseLandscape = swAutoCollapseLandscape.isChecked,
        pauseOnScreenOff = swPauseOnScreenOff.isChecked,
        countdown = swCountdown.isChecked
    )

    private fun hasUnsavedChanges(): Boolean =
        ::etInterval.isInitialized && initialSnapshot != null && buildCurrentSnapshot() != initialSnapshot

    private fun handleBackRequest() {
        if (!hasUnsavedChanges()) {
            finish()
            return
        }
        activeDialog?.dismiss()
        val dlg = AlertDialog.Builder(this)
            .setTitle("有未保存的设置")
            .setMessage("当前设置更改尚未保存，直接离开将放弃本次修改。")
            .setPositiveButton("保存并退出") { _, _ -> saveSettingsAndFinish() }
            .setNeutralButton("继续编辑", null)
            .setNegativeButton("放弃改动") { _, _ -> finish() }
            .create()
        activeDialog = dlg
        AppleMotion.showDepthDialog(this, dlg) {
            if (activeDialog === dlg) activeDialog = null
        }
    }

    private fun showUserGuideDialog() {
        val sections = listOf(
            "一、快速上手" to listOf(
                "1. 在「设置 → 权限与 Shizuku 提权」打开「启用无障碍」；如已安装并启动 Shizuku，直接打开「启用 Shizuku」会自动授权并拉起无障碍。",
                "2. 返回首页点击中央蓝色按钮「启动浮窗」，切换到目标应用或游戏画面。",
                "3. 点击悬浮条「添加」放置坐标点（支持单击、双击、长按、滑动、随机区域、多指同步），拖动到目标位置后点绿色「启动」即可运行。"
            ),
            "二、悬浮控制条说明" to listOf(
                "• 启动 / 暂停 / 停止：开始或暂停执行；暂停时会显示红色「停止」按钮用于重置进度。",
                "• 添加 / 删除：新增动作点；短按「删除」删最后一步，长按「删除」可一键清空当前方案全部动作点。",
                "• 设置（快捷设置）：弹窗内直接切换方案或新建空白方案，并调整当前方案的循环轮数、点击间隔与坐标点大小，也可一键进入「编辑方案」。",
                "• 录制：在当前画面直接录制手指点击与滑动轨迹，停止后自动保存为新方案并加载。",
                "• 隐藏 / 折叠 / 退出：隐藏坐标点、贴边收起控制条、停止任务并关闭悬浮窗。"
            ),
            "三、单步编辑与排序" to listOf(
                "• 停止状态下，直接点击屏幕上的任意坐标点（如 1、2起）即可修改该步的动作类型、延迟、间隔、按下时长、每轮次数或删除该步。",
                "• 在首页点击当前方案卡片，或在「快捷设置 → 编辑方案」中可查看完整步骤列表，长按右侧手柄可拖动调整执行顺序。"
            ),
            "四、「主设置」与「快捷设置」区别" to listOf(
                "• 主设置（本页面）：配置新建方案与新增步骤的默认参数（默认间隔、按下/长按/滑动时长、随机偏移与随机延迟等），不会覆盖已有方案。",
                "• 快捷设置（悬浮窗内）：与当前方案的「编辑方案」实时互通，只调整当前方案的循环轮数与各步间隔，不影响其他方案和主设置；坐标点大小滑块全局生效。"
            ),
            "五、防检测与息屏暂停" to listOf(
                "• 防检测：开启「随机延迟」并设置「随机坐标偏移（±px）」，每次点击都会在范围内微调时间与落点。",
                "• 息屏自动暂停连点默认开启，可在设置中关闭。亮屏后任务保持暂停，点继续即可恢复。"
            ),
            "六、隐私与常见问题" to listOf(
                "• 纯净无广告：零联网权限、零 .so 动态库，仅申请手势派发能力，不读取任何屏幕隐私内容。",
                "• 点击无反应：确认无障碍已开启且未被系统杀后台；可点击首页右上角「测试」画布实测触发频率与落点。",
                "• 切应用后无障碍掉线：建议在系统电池优化中将「纯净连点器」设为不受限制，或配合 Shizuku 自动拉起。"
            )
        )

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val padH = UiKit.dp(this@SettingsActivity, 18)
            val padV = UiKit.dp(this@SettingsActivity, 10)
            setPadding(padH, padV, padH, padV)
        }

        sections.forEachIndexed { idx, (heading, items) ->
            val secCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = UiKit.roundedBg(UiKit.IOS_CARD_TINT, UiKit.dpF(this@SettingsActivity, 14f))
                val p = UiKit.dp(this@SettingsActivity, 12)
                setPadding(p, UiKit.dp(this@SettingsActivity, 10), p, UiKit.dp(this@SettingsActivity, 10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (idx > 0) topMargin = UiKit.dp(this@SettingsActivity, 10)
                }
            }
            secCard.addView(TextView(this).apply {
                text = heading
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(UiKit.IOS_BLUE)
                setPadding(0, 0, 0, UiKit.dp(this@SettingsActivity, 6))
            })
            items.forEachIndexed { itemIdx, line ->
                secCard.addView(TextView(this).apply {
                    text = line
                    textSize = 13f
                    setTextColor(UiKit.IOS_TEXT_PRIMARY)
                    setLineSpacing(UiKit.dpF(this@SettingsActivity, 3f), 1.0f)
                    if (itemIdx > 0) {
                        setPadding(0, UiKit.dp(this@SettingsActivity, 5), 0, 0)
                    }
                })
            }
            body.addView(secCard)
        }

        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = true
            addView(body)
        }

        activeDialog?.dismiss()
        ClickerAccessibilityService.instance?.let { svc ->
            if (svc.setOverlayTemporarilyHidden(true)) {
                overlayHiddenByDialog = true
            }
        }
        val dlg = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
            .setTitle("纯净连点器 · 使用说明")
            .setView(scroll)
            .setPositiveButton("我知道了", null)
            .create()
        activeDialog = dlg
        AppleMotion.showDepthDialog(this, dlg) {
            if (activeDialog === dlg) activeDialog = null
            if (overlayHiddenByDialog) {
                overlayHiddenByDialog = false
                ClickerAccessibilityService.instance?.setOverlayTemporarilyHidden(false)
            }
        }
    }

    private fun updatePresetHighlights() {
        val currentMs = etInterval.text.toString().trim().toLongOrNull()
        for ((chip, ms) in presetChips) {
            val active = currentMs == ms
            chip.background = UiKit.roundedBg(
                if (active) UiKit.IOS_BLUE else UiKit.IOS_CARD_TINT,
                UiKit.dpF(this, 12f)
            )
            chip.setTextColor(if (active) Color.WHITE else UiKit.IOS_TEXT_PRIMARY)
        }
    }

    private fun updateRandomDelayRowState() {
        if (!::randDelayRow.isInitialized || !::swRandDelay.isInitialized) return
        val targetAlpha = if (swRandDelay.isChecked) 1f else 0.42f
        randDelayRow.animate().cancel()
        val dur = AppleMotion.effectiveDuration(this, AppleMotion.DURATION_MICRO_MS)
        if (dur <= 0L || !randDelayRow.isAttachedToWindow) {
            randDelayRow.alpha = targetAlpha
        } else {
            randDelayRow.animate()
                .alpha(targetAlpha)
                .setDuration(dur)
                .setInterpolator(AppleMotion.appleCurve())
                .start()
        }
    }

    private fun buildValidatedSettings(): GlobalSettings? {
        listOf(etInterval, etPress, etLongPress, etSwipe, etLoop, etMaxRunSec, etOffset, etRandDelay).forEach {
            it.error = null
        }
        val validation = validateNumericSettings(
            intervalRaw = etInterval.text.toString(),
            pressRaw = etPress.text.toString(),
            longPressRaw = etLongPress.text.toString(),
            swipeRaw = etSwipe.text.toString(),
            loopRaw = etLoop.text.toString(),
            maxRunSecRaw = etMaxRunSec.text.toString(),
            offsetRaw = etOffset.text.toString(),
            randDelayRaw = etRandDelay.text.toString()
        )
        if (validation.error != null) {
            val err = validation.error
            val targetField = when (err.field) {
                SettingsField.INTERVAL -> etInterval
                SettingsField.PRESS -> etPress
                SettingsField.LONG_PRESS -> etLongPress
                SettingsField.SWIPE -> etSwipe
                SettingsField.LOOP -> etLoop
                SettingsField.MAX_RUN_SEC -> etMaxRunSec
                SettingsField.OFFSET -> etOffset
                SettingsField.RANDOM_DELAY -> etRandDelay
            }
            targetField.error = err.inlineHint
            targetField.requestFocus()
            Toast.makeText(this, err.toastMessage, Toast.LENGTH_LONG).show()
            return null
        }
        val nums = validation.values!!
        // Preserve Shizuku preference managed by its dedicated card so saving unrelated settings
        // never wipes Shizuku when the daemon is temporarily offline (e.g., after reboot).
        val shizukuOn = TaskStore.loadSettings(this).useShizukuElevation
        return GlobalSettings(
            defaultClickIntervalMs = nums.intervalMs,
            defaultPressDurationMs = nums.pressMs,
            defaultLongPressMs = nums.longPressMs,
            defaultSwipeDurationMs = nums.swipeMs,
            defaultLoopCount = nums.loopCount,
            randomOffsetPx = nums.offsetPx,
            randomDelayMs = nums.randomDelayMs,
            enableRandomDelay = swRandDelay.isChecked,
            showTouchIndicator = swIndicator.isChecked,
            autoCollapseOnRun = swAutoCollapse.isChecked,
            autoCollapseOnLandscape = swAutoCollapseLandscape.isChecked,
            pauseOnScreenOff = swPauseOnScreenOff.isChecked,
            markerSizeDp = markerSizeControl.currentSizeDp.coerceIn(MarkerSizeControlView.MIN_SIZE_DP, MarkerSizeControlView.MAX_SIZE_DP),
            countdownBeforeRun = swCountdown.isChecked,
            useShizukuElevation = shizukuOn,
            maxRunSeconds = nums.maxRunSeconds
        )
    }

    private fun persistSettings(updated: GlobalSettings) {
        TaskStore.saveSettings(this, updated)
        lastSyncedMarkerSizeDp = updated.markerSizeDp
        markerSizeDirty = false
        initialSnapshot = buildCurrentSnapshot()
        ClickerAccessibilityService.instance?.onSettingsUpdated(updated)
        if (updated.useShizukuElevation && ShizukuManager.isAvailable(this) && ShizukuManager.hasPermission() && !ShizukuManager.isReady()) {
            ShizukuManager.bindUserService(this)
        } else if (!updated.useShizukuElevation) {
            ShizukuManager.unbindUserService(this)
        }
    }

    private fun saveSettingsAndFinish() {
        val updated = buildValidatedSettings() ?: return
        persistSettings(updated)
        Toast.makeText(this, "设置已保存（仅作用于新建方案）", Toast.LENGTH_SHORT).show()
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
        if (::swRandDelay.isInitialized) outState.putBoolean("swRandDelay", swRandDelay.isChecked)
        if (::swIndicator.isInitialized) outState.putBoolean("swIndicator", swIndicator.isChecked)
        if (::swAutoCollapse.isInitialized) outState.putBoolean("swAutoCollapse", swAutoCollapse.isChecked)
        if (::swAutoCollapseLandscape.isInitialized) outState.putBoolean("swAutoCollapseLandscape", swAutoCollapseLandscape.isChecked)
        if (::swPauseOnScreenOff.isInitialized) outState.putBoolean("swPauseOnScreenOff", swPauseOnScreenOff.isChecked)
        if (::swCountdown.isInitialized) outState.putBoolean("swCountdown", swCountdown.isChecked)
        if (::markerSizeControl.isInitialized) outState.putInt("markerSizeDp", markerSizeControl.currentSizeDp)
        outState.putBoolean("markerSizeDirty", markerSizeDirty)
        initialSnapshot?.let { outState.putString("initialSnapshotJson", it.toJson()) }
    }

    override fun onResume() {
        super.onResume()
        ClickerAccessibilityService.addStateListener(overlaySyncListener)
        if (::markerSizeControl.isInitialized && !markerSizeDirty) {
            val latestDp = TaskStore.loadSettings(this).markerSizeDp
            if (latestDp != lastSyncedMarkerSizeDp) {
                lastSyncedMarkerSizeDp = latestDp
                markerSizeControl.setSizeDp(latestDp, notify = false)
                updateInitialSnapshotMarkerSize(latestDp)
            }
        }
        refreshShizukuUi()
    }

    override fun onPause() {
        ClickerAccessibilityService.removeStateListener(overlaySyncListener)
        super.onPause()
    }

    override fun onDestroy() {
        runCatching { activeDialog?.dismiss() }
        activeDialog = null
        AppleMotion.resetDepthBackdropImmediately(this)
        if (overlayHiddenByDialog) {
            overlayHiddenByDialog = false
            ClickerAccessibilityService.instance?.setOverlayTemporarilyHidden(false)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            (backCallback as? OnBackInvokedCallback)?.let {
                runCatching { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it) }
            }
        }
        ClickerAccessibilityService.instance?.previewOverlayMarkerSize(TaskStore.loadSettings(this).markerSizeDp)
        ShizukuManager.removeStateListener(shizukuStateListener)
        runCatching { Shizuku.removeRequestPermissionResultListener(shizukuPermListener) }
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
            pendingGrantA11y = true
            setShizukuSwitchQuietly(false)
            ShizukuManager.requestPermission()
            refreshShizukuUi()
            return
        }
        persistShizukuEnabled(true)
        setShizukuSwitchQuietly(true)
        setA11ySwitchQuietly(true)
        if (ShizukuManager.isReady()) {
            val needA11y = ClickerAccessibilityService.instance == null || !ShizukuManager.hasWriteSecureSettings(this)
            if (needA11y) {
                runGrantPermissionsViaShizuku()
            } else {
                Toast.makeText(this, "已启用 Shizuku（无障碍已就绪）", Toast.LENGTH_SHORT).show()
            }
        } else {
            pendingGrantA11y = true
            ShizukuManager.bindUserService(this, autoGrantA11y = false)
            Toast.makeText(this, "正在连接 Shizuku 并自动开启无障碍...", Toast.LENGTH_SHORT).show()
        }
        refreshShizukuUi()
    }

    private fun onEnableA11yRequested() {
        if (ClickerAccessibilityService.instance != null) {
            setA11ySwitchQuietly(true)
            return
        }
        if (ShizukuManager.canAutoEnableAccessibility(this)) {
            runGrantPermissionsViaShizuku()
            return
        }
        if (ShizukuManager.isAvailable(this) && ShizukuManager.hasPermission()) {
            pendingGrantA11y = true
            ShizukuManager.bindUserService(this, autoGrantA11y = false)
            Toast.makeText(this, "正在通过 Shizuku 自动开启无障碍...", Toast.LENGTH_SHORT).show()
            return
        }
        // Without Shizuku, guide directly to system Accessibility Settings
        setA11ySwitchQuietly(false)
        runCatching {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            Toast.makeText(this, "请在系统无障碍列表中开启「纯净连点器」", Toast.LENGTH_LONG).show()
        }.onFailure {
            Toast.makeText(this, "无法打开无障碍设置，请手动前往系统设置开启", Toast.LENGTH_LONG).show()
        }
    }

    private fun onDisableA11yRequested() {
        val svc = ClickerAccessibilityService.instance
        if (svc != null) {
            if (swShizuku.isChecked || TaskStore.loadSettings(this).useShizukuElevation) {
                pendingGrantA11y = false
                persistShizukuEnabled(false)
                ShizukuManager.unbindUserService(this)
                setShizukuSwitchQuietly(false)
            }
            svc.hideOverlay()
            svc.disableSelf()
            setA11ySwitchQuietly(false)
            return
        }
        if (ClickerAccessibilityService.isEnabledInSystemSettings(this)) {
            setA11ySwitchQuietly(true)
            runCatching {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                Toast.makeText(this, "请在系统无障碍设置中关闭「纯净连点器」", Toast.LENGTH_LONG).show()
            }.onFailure {
                Toast.makeText(this, "请前往系统无障碍设置关闭服务", Toast.LENGTH_LONG).show()
            }
        } else {
            if (swShizuku.isChecked || TaskStore.loadSettings(this).useShizukuElevation) {
                pendingGrantA11y = false
                persistShizukuEnabled(false)
                ShizukuManager.unbindUserService(this)
                setShizukuSwitchQuietly(false)
            }
            setA11ySwitchQuietly(false)
        }
    }

    private fun runGrantPermissionsViaShizuku() {
        if (grantingA11yInFlight) return
        grantingA11yInFlight = true
        setA11ySwitchQuietly(true)
        ShizukuManager.autoEnsureAccessibilityIfNeeded(this, force = true) { ok ->
            if (isFinishing || isDestroyed) return@autoEnsureAccessibilityIfNeeded
            grantingA11yInFlight = false
            Toast.makeText(
                this,
                if (ok) "已通过 Shizuku 自动开启无障碍服务" else "无障碍自动开启失败，请检查 Shizuku 状态",
                Toast.LENGTH_SHORT
            ).show()
            refreshShizukuUi()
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

    private fun setA11ySwitchQuietly(checked: Boolean) {
        if (!::swA11y.isInitialized) return
        updatingA11ySwitch = true
        swA11y.isChecked = checked
        updatingA11ySwitch = false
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

        val storedEnabled = TaskStore.loadSettings(this).useShizukuElevation
        val effectiveShizukuOn = storedEnabled && ShizukuManager.isAvailable(this) && ShizukuManager.hasPermission()
        if (swShizuku.isChecked != effectiveShizukuOn) {
            setShizukuSwitchQuietly(effectiveShizukuOn)
        }
        val a11yOn = grantingA11yInFlight ||
            effectiveShizukuOn ||
            ClickerAccessibilityService.instance != null ||
            ClickerAccessibilityService.isEnabledInSystemSettings(this)
        if (::swA11y.isInitialized && swA11y.isChecked != a11yOn) {
            setA11ySwitchQuietly(a11yOn)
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
        markerSizeControl.setSizeDp(s.markerSizeDp, notify = false)
        swRandDelay.isChecked = s.enableRandomDelay
        swIndicator.isChecked = s.showTouchIndicator
        swAutoCollapse.isChecked = s.autoCollapseOnRun
        swAutoCollapseLandscape.isChecked = s.autoCollapseOnLandscape
        swPauseOnScreenOff.isChecked = s.pauseOnScreenOff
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

    private fun makeBentoParamTile(title: String, subtitle: String, unit: String): Pair<LinearLayout, EditText> {
        val stroke1 = UiKit.dp(this, 1).coerceAtLeast(1)
        val strokeFocus = UiKit.dp(this, 2).coerceAtLeast(2)
        val tileRadius = UiKit.dpF(this, 14f)
        val pillRadius = UiKit.dpF(this, 10f)

        val tile = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiKit.roundedBg(0xFFF7F9FC.toInt(), tileRadius, strokeWidthPx = stroke1, strokeColor = 0xFFEDF1F7.toInt())
            setPadding(UiKit.dp(this@SettingsActivity, 14), UiKit.dp(this@SettingsActivity, 11), UiKit.dp(this@SettingsActivity, 12), UiKit.dp(this@SettingsActivity, 11))
        }

        val leftCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = UiKit.dp(this@SettingsActivity, 8)
            }
        }
        leftCol.addView(TextView(this).apply {
            text = title
            textSize = 14.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(UiKit.IOS_TEXT_PRIMARY)
            maxLines = 1
        })
        leftCol.addView(TextView(this).apply {
            text = subtitle
            textSize = 11.5f
            setTextColor(0xFF94A3B8.toInt())
            maxLines = 1
            setPadding(0, UiKit.dp(this@SettingsActivity, 1), 0, 0)
        })

        val et = EditText(this).apply {
            textSize = 14.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(UiKit.IOS_TEXT_PRIMARY)
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            inputType = InputType.TYPE_CLASS_NUMBER
            isSingleLine = true
            minWidth = UiKit.dp(this@SettingsActivity, 66)
            minimumWidth = UiKit.dp(this@SettingsActivity, 66)
            minHeight = UiKit.dp(this@SettingsActivity, 34)
            minimumHeight = UiKit.dp(this@SettingsActivity, 34)
            setPadding(UiKit.dp(this@SettingsActivity, 10), UiKit.dp(this@SettingsActivity, 5), UiKit.dp(this@SettingsActivity, 10), UiKit.dp(this@SettingsActivity, 5))
            background = UiKit.roundedBg(Color.WHITE, pillRadius, strokeWidthPx = stroke1, strokeColor = 0xFFE2E8F0.toInt())
            elevation = UiKit.dpF(this@SettingsActivity, 1f)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val unitTv = TextView(this).apply {
            text = unit
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF94A3B8.toInt())
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            minWidth = UiKit.dp(this@SettingsActivity, 26)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = UiKit.dp(this@SettingsActivity, 6)
            }
        }

        et.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                tile.background = UiKit.roundedBg(0xFFF4F9FF.toInt(), tileRadius, strokeWidthPx = stroke1, strokeColor = 0xFFBFDBFE.toInt())
                et.background = UiKit.roundedBg(Color.WHITE, pillRadius, strokeWidthPx = strokeFocus, strokeColor = UiKit.IOS_BLUE)
                et.setTextColor(UiKit.IOS_BLUE)
            } else {
                tile.background = UiKit.roundedBg(0xFFF7F9FC.toInt(), tileRadius, strokeWidthPx = stroke1, strokeColor = 0xFFEDF1F7.toInt())
                et.background = UiKit.roundedBg(Color.WHITE, pillRadius, strokeWidthPx = stroke1, strokeColor = 0xFFE2E8F0.toInt())
                et.setTextColor(UiKit.IOS_TEXT_PRIMARY)
            }
        }

        tile.setOnClickListener {
            et.requestFocus()
            et.setSelection(et.text.length)
            val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showSoftInput(et, InputMethodManager.SHOW_IMPLICIT)
        }

        tile.addView(leftCol)
        tile.addView(et)
        tile.addView(unitTv)
        return tile to et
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

    enum class SettingsField {
        INTERVAL, PRESS, LONG_PRESS, SWIPE, LOOP, MAX_RUN_SEC, OFFSET, RANDOM_DELAY
    }

    data class SettingsValidationError(
        val field: SettingsField,
        val inlineHint: String,
        val toastMessage: String
    )

    data class ValidatedNumericSettings(
        val intervalMs: Long,
        val pressMs: Long,
        val longPressMs: Long,
        val swipeMs: Long,
        val loopCount: Int,
        val maxRunSeconds: Int,
        val offsetPx: Int,
        val randomDelayMs: Int
    )

    data class SettingsValidationResult(
        val values: ValidatedNumericSettings? = null,
        val error: SettingsValidationError? = null
    )

    companion object {
        fun validateNumericSettings(
            intervalRaw: String,
            pressRaw: String,
            longPressRaw: String,
            swipeRaw: String,
            loopRaw: String,
            maxRunSecRaw: String,
            offsetRaw: String,
            randDelayRaw: String
        ): SettingsValidationResult {
            val interval = InputBounds.parseClampedLong(intervalRaw, InputBounds.MIN_INTERVAL_MS, InputBounds.MAX_INTERVAL_MS, 100L)
            if (interval.invalid || interval.overflowed) {
                return SettingsValidationResult(
                    error = SettingsValidationError(
                        SettingsField.INTERVAL,
                        "支持 ${InputBounds.MIN_INTERVAL_MS}~${InputBounds.MAX_INTERVAL_MS}",
                        "全局默认间隔超出范围（支持 ${InputBounds.MIN_INTERVAL_MS}~${InputBounds.MAX_INTERVAL_MS} ms）"
                    )
                )
            }
            val press = InputBounds.parseClampedLong(pressRaw, InputBounds.MIN_PRESS_MS, InputBounds.MAX_PRESS_MS, 50L)
            if (press.invalid || press.overflowed) {
                return SettingsValidationResult(
                    error = SettingsValidationError(
                        SettingsField.PRESS,
                        "支持 ${InputBounds.MIN_PRESS_MS}~${InputBounds.MAX_PRESS_MS}",
                        "全局默认按下时长超出范围（支持 ${InputBounds.MIN_PRESS_MS}~${InputBounds.MAX_PRESS_MS} ms）"
                    )
                )
            }
            val longPress = InputBounds.parseClampedLong(longPressRaw, InputBounds.MIN_LONG_PRESS_MS, InputBounds.MAX_LONG_PRESS_MS, 800L)
            if (longPress.invalid || longPress.overflowed) {
                return SettingsValidationResult(
                    error = SettingsValidationError(
                        SettingsField.LONG_PRESS,
                        "支持 ${InputBounds.MIN_LONG_PRESS_MS}~${InputBounds.MAX_LONG_PRESS_MS}",
                        "默认长按时长超出范围（支持 ${InputBounds.MIN_LONG_PRESS_MS}~${InputBounds.MAX_LONG_PRESS_MS} ms）"
                    )
                )
            }
            val swipe = InputBounds.parseClampedLong(swipeRaw, InputBounds.MIN_SWIPE_MS, InputBounds.MAX_SWIPE_MS, 300L)
            if (swipe.invalid || swipe.overflowed) {
                return SettingsValidationResult(
                    error = SettingsValidationError(
                        SettingsField.SWIPE,
                        "支持 ${InputBounds.MIN_SWIPE_MS}~${InputBounds.MAX_SWIPE_MS}",
                        "默认滑动时长超出范围（支持 ${InputBounds.MIN_SWIPE_MS}~${InputBounds.MAX_SWIPE_MS} ms）"
                    )
                )
            }
            val loop = InputBounds.parseClampedInt(loopRaw, 0, InputBounds.MAX_LOOP_COUNT, 0)
            if (loop.invalid || loop.overflowed) {
                return SettingsValidationResult(
                    error = SettingsValidationError(
                        SettingsField.LOOP,
                        "支持 0~${InputBounds.MAX_LOOP_COUNT}",
                        "默认循环次数超出范围（支持 0~${InputBounds.MAX_LOOP_COUNT}，0 表示无限循环）"
                    )
                )
            }
            val maxRun = InputBounds.parseClampedInt(maxRunSecRaw, 0, InputBounds.MAX_RUN_SECONDS, 0)
            if (maxRun.invalid || maxRun.overflowed) {
                return SettingsValidationResult(
                    error = SettingsValidationError(
                        SettingsField.MAX_RUN_SEC,
                        "支持 0~${InputBounds.MAX_RUN_SECONDS}",
                        "单次最长运行时长超出范围（支持 0~${InputBounds.MAX_RUN_SECONDS} 秒，0=不限）"
                    )
                )
            }
            val offset = InputBounds.parseClampedInt(offsetRaw, InputBounds.MIN_OFFSET_PX, InputBounds.MAX_OFFSET_PX, 5)
            if (offset.invalid || offset.overflowed) {
                return SettingsValidationResult(
                    error = SettingsValidationError(
                        SettingsField.OFFSET,
                        "支持 ${InputBounds.MIN_OFFSET_PX}~${InputBounds.MAX_OFFSET_PX}",
                        "随机坐标偏移超出范围（支持 ${InputBounds.MIN_OFFSET_PX}~${InputBounds.MAX_OFFSET_PX} px）"
                    )
                )
            }
            val randDelay = InputBounds.parseClampedInt(randDelayRaw, InputBounds.MIN_RANDOM_DELAY_MS, InputBounds.MAX_RANDOM_DELAY_MS, 5)
            if (randDelay.invalid || randDelay.overflowed) {
                return SettingsValidationResult(
                    error = SettingsValidationError(
                        SettingsField.RANDOM_DELAY,
                        "支持 ${InputBounds.MIN_RANDOM_DELAY_MS}~${InputBounds.MAX_RANDOM_DELAY_MS}",
                        "随机间隔增量超出范围（支持 ${InputBounds.MIN_RANDOM_DELAY_MS}~${InputBounds.MAX_RANDOM_DELAY_MS} ms）"
                    )
                )
            }
            return SettingsValidationResult(
                values = ValidatedNumericSettings(
                    intervalMs = interval.value,
                    pressMs = press.value,
                    longPressMs = longPress.value,
                    swipeMs = swipe.value,
                    loopCount = loop.value,
                    maxRunSeconds = maxRun.value,
                    offsetPx = offset.value,
                    randomDelayMs = randDelay.value
                )
            )
        }
    }
}
