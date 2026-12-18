package com.pure.clicker

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import com.pure.clicker.data.TaskStore
import com.pure.clicker.engine.GestureEngine
import com.pure.clicker.model.ActionType
import com.pure.clicker.model.ClickAction
import com.pure.clicker.model.ClickTask
import com.pure.clicker.model.Point2D
import com.pure.clicker.service.ClickerAccessibilityService
import com.pure.clicker.ui.AppleIconType
import com.pure.clicker.ui.AppleIconView
import com.pure.clicker.ui.AppleMotion
import com.pure.clicker.ui.UiKit
import com.pure.clicker.util.InputBounds
import org.json.JSONObject
import kotlin.math.abs

class TaskEditorActivity : Activity() {

    private lateinit var task: ClickTask
    private lateinit var etName: EditText
    private lateinit var etLoop: EditText
    private lateinit var tvLoopUnit: TextView
    private lateinit var tvStepCount: TextView
    private lateinit var stepsContainer: TimelineStepsLayout
    private lateinit var mainScroll: ScrollView
    private var initialSnapshot: String = ""
    private var isNewTask: Boolean = false
    private var backCallback: Any? = null
    private var overlayHiddenByEditor: Boolean = false
    private var launchingTrialRun: Boolean = false
    private var activeDialog: AlertDialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        UiKit.applySystemBarAppearance(this, lightBars = true, barColor = UiKit.IOS_BG)

        val taskId = intent.getStringExtra(EXTRA_TASK_ID)
        val settings = TaskStore.loadSettings(this)
        val (curW, curH) = TaskStore.screenSize(this)
        val isLandscape = curW > curH

        val savedJson = savedInstanceState?.getString(STATE_TASK_JSON)
        val restoredTask = savedJson?.let { runCatching { ClickTask.fromJson(JSONObject(it)) }.getOrNull() }
        if (restoredTask != null) {
            task = restoredTask
            isNewTask = savedInstanceState.getBoolean(STATE_IS_NEW_TASK, false)
            overlayHiddenByEditor = savedInstanceState.getBoolean(STATE_OVERLAY_HIDDEN, false)
            initialSnapshot = savedInstanceState.getString(STATE_INITIAL_SNAPSHOT)
                ?: buildContentSnapshot(task.name, task.loopCount.toString(), task.actions)
        } else {
            val existing = if (taskId != null) TaskStore.getTask(this, taskId)?.deepCopy() else null
            isNewTask = existing == null
            task = existing ?: ClickTask(name = "自定义方案", loopCount = settings.defaultLoopCount, refWidth = curW, refHeight = curH)
            initialSnapshot = buildContentSnapshot(task.name, task.loopCount.toString(), task.actions)
        }
        val restoredNameText = savedInstanceState?.getString(STATE_NAME_TEXT) ?: task.name
        val restoredLoopText = savedInstanceState?.getString(STATE_LOOP_TEXT) ?: task.loopCount.toString()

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
            extraBottomDp = if (isLandscape) 10 else 16
        )

        val columnWidth = if (isLandscape) {
            (curW * 0.78f).toInt().coerceIn(UiKit.dp(this, 480).coerceAtMost(curW - UiKit.dp(this, 40)), UiKit.dp(this, 700))
        } else {
            LinearLayout.LayoutParams.MATCH_PARENT
        }

        // 1. Apple Navigation Bar (< circular white button ... blue ✓ circle button)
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
        val saveCircle = UiKit.makeIosCircleButton(
            context = this,
            icon = AppleIconType.CHECK,
            sizeDp = 38,
            iconDp = 19,
            fillColor = UiKit.IOS_BLUE,
            iconColor = Color.WHITE,
            strokeColor = Color.TRANSPARENT,
            elevationDp = 6f
        ) {
            if (persistTask()) {
                Toast.makeText(this, "方案已保存", Toast.LENGTH_SHORT).show()
                finish()
            }
        }
        navRow.addView(backCircle)
        navRow.addView(navSpacer)
        navRow.addView(saveCircle)

        // Large Apple Header Title ("编辑方案")
        val largeTitle = TextView(this).apply {
            text = "编辑方案"
            textSize = if (isLandscape) 23f else 28f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(UiKit.IOS_TEXT_PRIMARY)
            letterSpacing = -0.02f
            setPadding(UiKit.dp(this@TaskEditorActivity, 2), UiKit.dp(this@TaskEditorActivity, if (isLandscape) 4 else 10), 0, UiKit.dp(this@TaskEditorActivity, if (isLandscape) 8 else 14))
            layoutParams = LinearLayout.LayoutParams(columnWidth, LinearLayout.LayoutParams.WRAP_CONTENT)
        }

        val contentCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, UiKit.dp(this@TaskEditorActivity, 14))
        }

        // 2. Inset Grouped Metadata Card (方案名称 + 循环次数 with Apple UIStepper)
        val metaCard = UiKit.makeIosCard(this, radiusDp = 20f, padH = 0, padV = 2, elevationDp = 4f)

        val (nameRow, nameEt) = UiKit.makeIosFormRow(
            this, "方案名称", restoredNameText, "输入方案名称", isNumber = false, compact = isLandscape
        )
        etName = nameEt
        metaCard.addView(nameRow)
        metaCard.addView(UiKit.makeIosDivider(this, insetStartDp = 16))

        // Loop row with inline EditText + unit label + Apple UIStepper [ − | + ]
        val loopRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val pv = UiKit.dp(this@TaskEditorActivity, if (isLandscape) 8 else 11)
            setPadding(UiKit.dp(this@TaskEditorActivity, 16), pv, UiKit.dp(this@TaskEditorActivity, 14), pv)
        }
        loopRow.addView(TextView(this).apply {
            text = "方案循环轮数"
            textSize = if (isLandscape) 13.5f else 15f
            setTextColor(UiKit.IOS_TEXT_PRIMARY)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })

        etLoop = EditText(this).apply {
            setText(restoredLoopText)
            hint = "0"
            textSize = if (isLandscape) 14f else 15f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setTextColor(UiKit.IOS_TEXT_PRIMARY)
            setHintTextColor(UiKit.IOS_TEXT_TERTIARY)
            background = null
            inputType = InputType.TYPE_CLASS_NUMBER
            UiKit.applyInlineImeFlags(this, singleLine = true)
            minWidth = UiKit.dp(this@TaskEditorActivity, 44)
            setPadding(UiKit.dp(this@TaskEditorActivity, 6), UiKit.dp(this@TaskEditorActivity, 2), UiKit.dp(this@TaskEditorActivity, 2), UiKit.dp(this@TaskEditorActivity, 2))
        }
        tvLoopUnit = TextView(this).apply {
            textSize = 13f
            setTextColor(UiKit.IOS_TEXT_SECONDARY)
            setPadding(UiKit.dp(this@TaskEditorActivity, 2), 0, UiKit.dp(this@TaskEditorActivity, 10), 0)
        }
        val loopPresetViews = mutableListOf<Pair<Int, TextView>>()
        fun refreshLoopUnitLabel() {
            val s = etLoop.text.toString().trim()
            val v = s.toIntOrNull()
            tvLoopUnit.text = when {
                s == "0" -> "无限"
                s.isEmpty() -> "待填"
                else -> "轮"
            }
            tvLoopUnit.setTextColor(if (s == "0") UiKit.IOS_BLUE else UiKit.IOS_TEXT_SECONDARY)
            for ((presetVal, chipTv) in loopPresetViews) {
                val active = (v != null && v == presetVal)
                chipTv.setTextColor(if (active) Color.WHITE else UiKit.IOS_TEXT_SECONDARY)
                chipTv.background = UiKit.roundedBg(
                    if (active) UiKit.IOS_BLUE else UiKit.IOS_CARD_TINT,
                    UiKit.dpF(this@TaskEditorActivity, 10f)
                )
            }
            if (::tvStepCount.isInitialized) {
                updateStepSummaryLabel()
            }
        }
        etLoop.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                etLoop.error = null
                refreshLoopUnitLabel()
            }
        })

        // Apple UIStepper capsule [ − | + ]
        val stepper = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiKit.roundedBg(UiKit.IOS_CARD_TINT, UiKit.dpF(this@TaskEditorActivity, 16f), UiKit.dp(this@TaskEditorActivity, 1), UiKit.IOS_SEPARATOR)
        }
        fun stepperBtn(symbol: String, delta: Int): TextView = TextView(this).apply {
            text = symbol
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(UiKit.IOS_TEXT_PRIMARY)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(UiKit.dp(this@TaskEditorActivity, 38), UiKit.dp(this@TaskEditorActivity, 32))
            UiKit.attachPressBounce(this, pressedScale = 0.88f)
            setOnClickListener {
                val parsed = InputBounds.parseClampedInt(etLoop.text.toString(), 0, InputBounds.MAX_LOOP_COUNT, 0)
                val next = (parsed.value + delta).coerceIn(0, InputBounds.MAX_LOOP_COUNT)
                etLoop.setText(next.toString())
                etLoop.setSelection(etLoop.text.length)
            }
        }
        val stepDiv = View(this).apply {
            setBackgroundColor(0xFFDDE3EC.toInt())
            layoutParams = LinearLayout.LayoutParams(UiKit.dp(this@TaskEditorActivity, 1), UiKit.dp(this@TaskEditorActivity, 16))
        }
        stepper.addView(stepperBtn("−", -1))
        stepper.addView(stepDiv)
        stepper.addView(stepperBtn("+", 1))

        loopRow.addView(etLoop)
        loopRow.addView(tvLoopUnit)
        loopRow.addView(stepper)
        metaCard.addView(loopRow)

        // Quick 1-tap loop count chips so switching between 无限 (0) and 1 轮 / 3 轮 / 10 轮 is instant & unmistakable
        val loopChipsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(
                UiKit.dp(this@TaskEditorActivity, 16),
                0,
                UiKit.dp(this@TaskEditorActivity, 14),
                UiKit.dp(this@TaskEditorActivity, if (isLandscape) 8 else 10)
            )
        }
        listOf(0 to "无限循环 (0)", 1 to "执行 1 轮", 3 to "3 轮", 10 to "10 轮").forEachIndexed { idx, (valInt, label) ->
            val chip = TextView(this).apply {
                text = label
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(UiKit.dp(this@TaskEditorActivity, 9), UiKit.dp(this@TaskEditorActivity, 5), UiKit.dp(this@TaskEditorActivity, 9), UiKit.dp(this@TaskEditorActivity, 5))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { if (idx > 0) marginStart = UiKit.dp(this@TaskEditorActivity, 6) }
                UiKit.attachPressBounce(this, pressedScale = 0.92f)
                setOnClickListener {
                    etLoop.setText(valInt.toString())
                    etLoop.setSelection(etLoop.text.length)
                }
            }
            loopPresetViews.add(valInt to chip)
            loopChipsRow.addView(chip)
        }
        metaCard.addView(loopChipsRow)
        refreshLoopUnitLabel()

        // Optional resolution / orientation hint banner inside card
        if (task.refWidth > 0 && task.refHeight > 0 && (task.refWidth != curW || task.refHeight != curH)) {
            metaCard.addView(UiKit.makeIosDivider(this, insetStartDp = 16))
            val sameOrientation = (task.refWidth > task.refHeight) == (curW > curH)
            val schemeOrientLabel = if (task.refWidth > task.refHeight) "横屏" else "竖屏"
            val scaleRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(UiKit.dp(this@TaskEditorActivity, 16), UiKit.dp(this@TaskEditorActivity, 10), UiKit.dp(this@TaskEditorActivity, 14), UiKit.dp(this@TaskEditorActivity, 10))
            }
            val scaleHint = TextView(this).apply {
                text = if (sameOrientation) {
                    "基准 ${task.refWidth}×${task.refHeight}（当前 ${curW}×${curH}）"
                } else {
                    "${schemeOrientLabel}方案 ${task.refWidth}×${task.refHeight} · 点「试运行」自动切${schemeOrientLabel}测试"
                }
                textSize = 12f
                setTextColor(if (sameOrientation) UiKit.IOS_ORANGE else UiKit.IOS_BLUE)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val scaleBtn = TextView(this).apply {
                text = if (sameOrientation) "按比例适配" else "转为${if (curW > curH) "横屏" else "竖屏"}"
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(UiKit.IOS_BLUE)
                background = UiKit.roundedBg(UiKit.IOS_BLUE_LIGHT, UiKit.dpF(this@TaskEditorActivity, 12f))
                setPadding(UiKit.dp(this@TaskEditorActivity, 10), UiKit.dp(this@TaskEditorActivity, 5), UiKit.dp(this@TaskEditorActivity, 10), UiKit.dp(this@TaskEditorActivity, 5))
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = UiKit.dp(this@TaskEditorActivity, 8)
                }
                UiKit.attachPressBounce(this, pressedScale = 0.92f)
                setOnClickListener {
                    fun applyScale() {
                        task = task.scaledTo(curW, curH)
                        renderSteps()
                        scaleHint.text = "✓ 已按比例换算至 ${curW}×${curH}（点击 ✓ 保存）"
                        scaleHint.setTextColor(UiKit.IOS_GREEN)
                        Toast.makeText(this@TaskEditorActivity, "已按比例换算所有步骤坐标至 ${curW}×${curH}", Toast.LENGTH_SHORT).show()
                    }
                    if (sameOrientation) {
                        applyScale()
                    } else {
                        val confirmDlg = AlertDialog.Builder(this@TaskEditorActivity)
                            .setTitle("确认跨方向换算坐标？")
                            .setMessage("当前是${schemeOrientLabel}方案（${task.refWidth}×${task.refHeight}），如果只是想测试它，直接点底部「试运行」就会自动旋转画布测试，无需改动原键位。\n\n确定要将坐标改写为 ${curW}×${curH} 吗？")
                            .setPositiveButton("确认换算") { _, _ -> applyScale() }
                            .setNegativeButton("取消", null)
                            .create()
                        AppleMotion.showDepthDialog(this@TaskEditorActivity, confirmDlg)
                    }
                }
            }
            scaleRow.addView(scaleHint)
            scaleRow.addView(scaleBtn)
            metaCard.addView(scaleRow)
        }

        // 3. Section Header: 动作顺序   共 N 步
        val seqHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(UiKit.dp(this@TaskEditorActivity, 4), UiKit.dp(this@TaskEditorActivity, if (isLandscape) 12 else 18), UiKit.dp(this@TaskEditorActivity, 4), UiKit.dp(this@TaskEditorActivity, 8))
        }
        seqHeader.addView(TextView(this).apply {
            text = "动作顺序"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(UiKit.IOS_TEXT_PRIMARY)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        tvStepCount = TextView(this).apply {
            text = "共 ${task.actions.size} 步"
            textSize = 13f
            setTextColor(UiKit.IOS_TEXT_SECONDARY)
        }
        seqHeader.addView(tvStepCount)

        // 4. Unified White Timeline Card containing steps + "+ 添加动作"
        val stepsCard = UiKit.makeIosCard(this, radiusDp = 20f, padH = 0, padV = 4, elevationDp = 4f)
        stepsContainer = TimelineStepsLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutTransition = AppleMotion.createSmoothListLayoutTransition(this@TaskEditorActivity)
        }
        stepsCard.addView(stepsContainer)
        stepsCard.addView(UiKit.makeIosDivider(this, insetStartDp = 16))

        val addStepRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(UiKit.dp(this@TaskEditorActivity, 16), UiKit.dp(this@TaskEditorActivity, 14), UiKit.dp(this@TaskEditorActivity, 16), UiKit.dp(this@TaskEditorActivity, 14))
            val plusIv = AppleIconView(this@TaskEditorActivity, AppleIconType.PLUS, UiKit.IOS_BLUE, 2.2f)
            addView(plusIv, LinearLayout.LayoutParams(UiKit.dp(this@TaskEditorActivity, 18), UiKit.dp(this@TaskEditorActivity, 18)).apply {
                marginEnd = UiKit.dp(this@TaskEditorActivity, 10)
            })
            addView(TextView(this@TaskEditorActivity).apply {
                text = "添加动作"
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(UiKit.IOS_BLUE)
            })
            UiKit.attachPressBounce(this, pressedScale = 0.97f)
            setOnClickListener { showAddStepDialog() }
        }
        stepsCard.addView(addStepRow)

        val footnote = TextView(this).apply {
            text = "拖动右侧手柄调整顺序 · 点击步骤可编辑参数或删除"
            textSize = 12f
            setTextColor(UiKit.IOS_TEXT_SECONDARY)
            setPadding(UiKit.dp(this@TaskEditorActivity, 6), UiKit.dp(this@TaskEditorActivity, 10), 0, 0)
        }

        contentCol.addView(metaCard)
        contentCol.addView(seqHeader)
        contentCol.addView(stepsCard)
        contentCol.addView(footnote)

        mainScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(columnWidth, 0, 1f)
            addView(contentCol)
        }

        // 5. Bottom Full-Width Apple Blue Gradient Pill CTA ("▶ 试运行" -> jumps directly into TestActivity with auto-orientation & overlay)
        val launchOverlayCta = UiKit.makeIosPrimaryCta(this, "试运行", AppleIconType.PLAY) {
            val (sw, sh) = TaskStore.screenSize(this)
            val trialOrient = TestActivity.resolveTrialOrientation(task, sw, sh)
            val (targetW, targetH) = TestActivity.resolveTargetScreenSize(trialOrient, sw, sh)
            val taskForValidation = if (task.refWidth > 0 && task.refHeight > 0 &&
                (task.refWidth != targetW || task.refHeight != targetH) &&
                (task.refWidth > task.refHeight) == (targetW > targetH)
            ) {
                task.scaledTo(targetW, targetH)
            } else {
                task
            }
            val boundsErr = GestureEngine.validateTaskBounds(taskForValidation, targetW, targetH)
            if (boundsErr != null) {
                Toast.makeText(this, boundsErr, Toast.LENGTH_LONG).show()
                return@makeIosPrimaryCta
            }
            if (!persistTask(setAsActive = true)) return@makeIosPrimaryCta
            val svc = ClickerAccessibilityService.instance
            if (svc == null) {
                Toast.makeText(this, "已保存并设为当前方案，但尚未开启无障碍服务", Toast.LENGTH_SHORT).show()
                return@makeIosPrimaryCta
            }
            if (svc.isTaskRunning && svc.currentOverlayTask?.id == task.id) {
                Toast.makeText(this, "已保存修改，当前任务正在运行中（未中断，停止后自动生效）", Toast.LENGTH_LONG).show()
                finish()
                return@makeIosPrimaryCta
            }
            launchingTrialRun = true
            val intent = Intent(this, TestActivity::class.java).apply {
                putExtra(TestActivity.EXTRA_TRIAL_TASK_ID, task.id)
                putExtra(TestActivity.EXTRA_AUTO_LAUNCH_OVERLAY, true)
            }
            startActivity(intent)
            AppleMotion.applyPushTransition(this)
            finish()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(columnWidth, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = UiKit.dp(this@TaskEditorActivity, 8)
            }
        }

        root.addView(navRow)
        root.addView(largeTitle)
        root.addView(mainScroll)
        root.addView(launchOverlayCta)
        setContentView(root)
        root.requestFocus()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val cb = OnBackInvokedCallback { handleBackRequest() }
            backCallback = cb
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                cb
            )
        }

        renderSteps()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::task.isInitialized) outState.putString(STATE_TASK_JSON, task.toJson().toString())
        if (::etName.isInitialized) outState.putString(STATE_NAME_TEXT, etName.text.toString())
        if (::etLoop.isInitialized) outState.putString(STATE_LOOP_TEXT, etLoop.text.toString())
        outState.putString(STATE_INITIAL_SNAPSHOT, initialSnapshot)
        outState.putBoolean(STATE_IS_NEW_TASK, isNewTask)
        outState.putBoolean(STATE_OVERLAY_HIDDEN, overlayHiddenByEditor)
    }

    override fun onResume() {
        super.onResume()
        // Auto-hide any open idle floating sidebar & markers so they never obscure the editor form
        val svc = ClickerAccessibilityService.instance
        if (svc != null && svc.isOverlayShowing && !svc.isTaskRunning && !svc.isTaskPaused) {
            if (svc.setOverlayTemporarilyHidden(true)) {
                overlayHiddenByEditor = true
            }
        }
    }

    override fun onPause() {
        if (overlayHiddenByEditor && !launchingTrialRun && !isChangingConfigurations) {
            ClickerAccessibilityService.instance?.setOverlayTemporarilyHidden(false)
            overlayHiddenByEditor = false
        }
        super.onPause()
    }

    override fun finish() {
        super.finish()
        if (launchingTrialRun) {
            AppleMotion.applyPushTransition(this)
        } else {
            AppleMotion.applyPopTransition(this)
        }
    }

    override fun onDestroy() {
        runCatching { activeDialog?.dismiss() }
        activeDialog = null
        AppleMotion.resetDepthBackdropImmediately(this)
        if (overlayHiddenByEditor && !launchingTrialRun && !isChangingConfigurations) {
            ClickerAccessibilityService.instance?.setOverlayTemporarilyHidden(false)
            overlayHiddenByEditor = false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            (backCallback as? OnBackInvokedCallback)?.let {
                runCatching { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it) }
            }
        }
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        handleBackRequest()
    }

    private fun buildContentSnapshot(name: String, loopRaw: String, actions: List<ClickAction>): String {
        val sb = StringBuilder()
        sb.append(name).append('|').append(loopRaw.trim()).append('|')
        for (a in actions) sb.append(a.toJson().toString()).append(';')
        return sb.toString()
    }

    private fun hasUnsavedChanges(): Boolean {
        val curName = etName.text.toString().trim().ifEmpty { "未命名方案" }
        val curLoopRaw = etLoop.text.toString().trim()
        val currentSnapshot = buildContentSnapshot(curName, curLoopRaw, task.actions)
        if (currentSnapshot != initialSnapshot) return true
        return isNewTask && task.actions.isNotEmpty()
    }

    private fun handleBackRequest() {
        if (!hasUnsavedChanges()) {
            finish()
            return
        }
        activeDialog?.dismiss()
        val dlg = AlertDialog.Builder(this)
            .setTitle("有未保存的改动")
            .setMessage("当前方案草稿尚未保存，直接离开将丢失本次修改。")
            .setPositiveButton("保存并退出") { _, _ ->
                if (persistTask()) {
                    Toast.makeText(this, "方案已保存", Toast.LENGTH_SHORT).show()
                    finish()
                }
            }
            .setNeutralButton("继续编辑", null)
            .setNegativeButton("放弃改动") { _, _ -> finish() }
            .create()
        activeDialog = dlg
        AppleMotion.showDepthDialog(this, dlg) {
            if (activeDialog === dlg) activeDialog = null
        }
    }

    private fun validateLoopCount(): Int? {
        val parsed = InputBounds.parseClampedInt(etLoop.text.toString(), 0, InputBounds.MAX_LOOP_COUNT, 0)
        if (parsed.invalid || parsed.overflowed) {
            etLoop.error = "支持 0~${InputBounds.MAX_LOOP_COUNT}"
            etLoop.requestFocus()
            Toast.makeText(
                this,
                "循环次数超出范围（支持 0~${InputBounds.MAX_LOOP_COUNT}，0 表示无限循环）",
                Toast.LENGTH_LONG
            ).show()
            return null
        }
        etLoop.error = null
        return parsed.value
    }

    private fun persistTask(setAsActive: Boolean = isNewTask): Boolean {
        val loopVal = validateLoopCount() ?: return false
        val (curW, curH) = TaskStore.screenSize(this)
        task.name = etName.text.toString().trim().ifEmpty { "未命名方案" }
        task.loopCount = loopVal
        if (task.refWidth <= 0 || task.refHeight <= 0) {
            task.refWidth = curW
            task.refHeight = curH
        }
        TaskStore.upsertTask(this, task)
        if (setAsActive) {
            TaskStore.setActiveTaskId(this, task.id)
        }
        ClickerAccessibilityService.instance?.refreshOverlayTask(task)
        isNewTask = false
        initialSnapshot = buildContentSnapshot(task.name, task.loopCount.toString(), task.actions)
        return true
    }

    private fun updateStepSummaryLabel() {
        val stepsCount = task.actions.size
        val perLoopRuns = task.actions.sumOf { it.repeatCount.coerceAtLeast(1).toLong() }
        val loopVal = if (::etLoop.isInitialized) {
            InputBounds.parseClampedInt(etLoop.text.toString(), 0, InputBounds.MAX_LOOP_COUNT, task.loopCount).value
        } else task.loopCount
        tvStepCount.text = when {
            stepsCount == 0 -> "共 0 步"
            loopVal == 0 -> "共 $stepsCount 步 · 每轮 $perLoopRuns 次 · 无限循环"
            else -> "共 $stepsCount 步 · 每轮 $perLoopRuns 次 · 共计 ${perLoopRuns * loopVal} 次"
        }
        tvStepCount.setTextColor(if (stepsCount > 0 && loopVal == 0) UiKit.IOS_BLUE else UiKit.IOS_TEXT_SECONDARY)
    }

    private fun formatAppleStepSubtitle(action: ClickAction): String = when (action.type) {
        ActionType.SINGLE_CLICK -> "每轮 ${action.repeatCount} 次 · 间隔 ${action.intervalMs} ms · (${action.x.toInt()}, ${action.y.toInt()})"
        ActionType.DOUBLE_CLICK -> "每轮双击 ${action.repeatCount} 次 · 间隔 ${action.intervalMs} ms · (${action.x.toInt()}, ${action.y.toInt()})"
        ActionType.LONG_PRESS -> "按住 ${action.pressDurationMs} ms · 每轮 ${action.repeatCount} 次 · (${action.x.toInt()}, ${action.y.toInt()})"
        ActionType.AREA_CLICK -> "每轮 ${action.repeatCount} 次 · 间隔 ${action.intervalMs} ms · ${action.areaWidth.toInt()}×${action.areaHeight.toInt()}"
        ActionType.MULTI_TOUCH -> "${action.multiPoints.size} 指并发 · 每轮 ${action.repeatCount} 次 · 间隔 ${action.intervalMs} ms"
        ActionType.SWIPE -> "(${action.x.toInt()},${action.y.toInt()}) → (${action.endX.toInt()},${action.endY.toInt()}) · ${action.pressDurationMs} ms · 每轮 ${action.repeatCount} 次"
        ActionType.GLOBAL_BACK -> "系统返回 · 每轮 ${action.repeatCount} 次 · 延迟 ${action.delayBeforeMs} ms"
        ActionType.GLOBAL_HOME -> "返回桌面 · 每轮 ${action.repeatCount} 次 · 延迟 ${action.delayBeforeMs} ms"
    }

    private fun deleteStepSmoothly(idx: Int) {
        if (idx !in task.actions.indices) return
        task.actions.removeAt(idx)
        updateStepSummaryLabel()
        if (task.actions.isEmpty()) {
            renderSteps()
            return
        }
        if (idx < stepsContainer.childCount) {
            stepsContainer.removeViewAt(idx)
            stepsContainer.setShowTimeline(task.actions.size >= 2)
            // Keep trailing divider clean on the new last row
            val lastChild = stepsContainer.getChildAt(stepsContainer.childCount - 1) as? LinearLayout
            if (lastChild != null && lastChild.childCount > 1) {
                lastChild.removeViewAt(lastChild.childCount - 1)
            }
        } else {
            renderSteps()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun renderSteps() {
        val savedTransition = stepsContainer.layoutTransition
        stepsContainer.layoutTransition = null
        stepsContainer.removeAllViews()
        updateStepSummaryLabel()
        if (task.actions.isEmpty()) {
            stepsContainer.setShowTimeline(false)
            stepsContainer.addView(TextView(this).apply {
                text = "暂无动作步骤，点击下方「＋ 添加动作」"
                textSize = 13.5f
                setTextColor(UiKit.IOS_TEXT_SECONDARY)
                gravity = Gravity.CENTER
                setPadding(UiKit.dp(this@TaskEditorActivity, 16), UiKit.dp(this@TaskEditorActivity, 24), UiKit.dp(this@TaskEditorActivity, 16), UiKit.dp(this@TaskEditorActivity, 24))
            })
            stepsContainer.layoutTransition = savedTransition ?: AppleMotion.createSmoothListLayoutTransition(this)
            return
        }

        stepsContainer.setShowTimeline(task.actions.size >= 2)
        val iconSizePx = UiKit.dp(this, 40)

        task.actions.forEachIndexed { idx, action ->
            val rowWrapper = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                tag = action.id
            }

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(UiKit.dp(this@TaskEditorActivity, 16), UiKit.dp(this@TaskEditorActivity, 13), UiKit.dp(this@TaskEditorActivity, 10), UiKit.dp(this@TaskEditorActivity, 13))
                setOnClickListener {
                    val liveIdx = task.actions.indexOfFirst { it.id == action.id }
                    if (liveIdx >= 0) showStepEditDialog(liveIdx, task.actions[liveIdx])
                }
            }

            val (iconType, iconTint, iconBg) = AppleIconView.forActionType(action.type)
            val iconTile = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(iconSizePx, iconSizePx).apply {
                    marginEnd = UiKit.dp(this@TaskEditorActivity, 14)
                }
                background = UiKit.roundedBg(iconBg, UiKit.dpF(this@TaskEditorActivity, 12f))
                addView(AppleIconView(this@TaskEditorActivity, iconType, iconTint, 1.9f), FrameLayout.LayoutParams(
                    UiKit.dp(this@TaskEditorActivity, 21), UiKit.dp(this@TaskEditorActivity, 21), Gravity.CENTER
                ))
            }

            val infoCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            infoCol.addView(TextView(this).apply {
                text = if (action.type == ActionType.AREA_CLICK) "区域随机点击" else action.type.label
                textSize = 15.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(UiKit.IOS_TEXT_PRIMARY)
            })
            infoCol.addView(TextView(this).apply {
                text = formatAppleStepSubtitle(action)
                textSize = 12f
                setTextColor(UiKit.IOS_TEXT_SECONDARY)
                setPadding(0, UiKit.dp(this@TaskEditorActivity, 3), 0, 0)
            })

            // Draggable ≡ handle (live vertical drag reorder + tap fallback menu)
            val handleWrap = FrameLayout(this).apply {
                val sz = UiKit.dp(this@TaskEditorActivity, 38)
                layoutParams = LinearLayout.LayoutParams(sz, sz)
                addView(AppleIconView(this@TaskEditorActivity, AppleIconType.DRAG_HANDLE, UiKit.IOS_TEXT_TERTIARY, 1.8f), FrameLayout.LayoutParams(
                    UiKit.dp(this@TaskEditorActivity, 18), UiKit.dp(this@TaskEditorActivity, 18), Gravity.CENTER
                ))
            }

            var downRawY = 0f
            var dragging = false
            var dragIdx = idx
            val slop = UiKit.dpF(this, 8f)
            handleWrap.setOnTouchListener { _, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downRawY = ev.rawY
                        dragging = false
                        dragIdx = task.actions.indexOfFirst { it.id == action.id }
                        mainScroll.requestDisallowInterceptTouchEvent(true)
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dy = ev.rawY - downRawY
                        if (!dragging && abs(dy) > slop) {
                            dragging = true
                            stepsContainer.layoutTransition = null
                            rowWrapper.setBackgroundColor(0xFFF0F7FF.toInt())
                            rowWrapper.elevation = UiKit.dpF(this@TaskEditorActivity, 4f)
                        }
                        if (dragging && dragIdx in task.actions.indices) {
                            val rowH = rowWrapper.height.coerceAtLeast(UiKit.dp(this@TaskEditorActivity, 58))
                            if (dy > rowH * 0.65f && dragIdx < task.actions.lastIndex) {
                                val moved = task.actions.removeAt(dragIdx)
                                dragIdx++
                                task.actions.add(dragIdx, moved)
                                downRawY = ev.rawY
                                // Swap view in-place so continuous multi-row drag keeps receiving touch events
                                stepsContainer.removeView(rowWrapper)
                                stepsContainer.addView(rowWrapper, dragIdx.coerceIn(0, stepsContainer.childCount))
                            } else if (dy < -rowH * 0.65f && dragIdx > 0) {
                                val moved = task.actions.removeAt(dragIdx)
                                dragIdx--
                                task.actions.add(dragIdx, moved)
                                downRawY = ev.rawY
                                stepsContainer.removeView(rowWrapper)
                                stepsContainer.addView(rowWrapper, dragIdx.coerceIn(0, stepsContainer.childCount))
                            }
                        }
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        mainScroll.requestDisallowInterceptTouchEvent(false)
                        rowWrapper.setBackgroundColor(Color.TRANSPARENT)
                        rowWrapper.elevation = 0f
                        if (dragging) {
                            renderSteps()
                        } else if (ev.actionMasked == MotionEvent.ACTION_UP) {
                            val liveIdx = task.actions.indexOfFirst { it.id == action.id }
                            if (liveIdx >= 0) showStepQuickMenu(liveIdx)
                        }
                        true
                    }
                    else -> false
                }
            }

            row.addView(iconTile)
            row.addView(infoCol)
            row.addView(handleWrap)
            rowWrapper.addView(row)

            if (idx < task.actions.lastIndex) {
                rowWrapper.addView(UiKit.makeIosDivider(this, insetStartDp = 70, insetEndDp = 16))
            }
            stepsContainer.addView(rowWrapper)
        }
        stepsContainer.layoutTransition = savedTransition ?: AppleMotion.createSmoothListLayoutTransition(this)
    }

    private fun showStepQuickMenu(idx: Int) {
        val options = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()
        options.add("编辑参数"); actions.add { showStepEditDialog(idx, task.actions[idx]) }
        if (idx > 0) {
            options.add("上移一步"); actions.add {
                val item = task.actions.removeAt(idx)
                task.actions.add(idx - 1, item)
                renderSteps()
            }
        }
        if (idx < task.actions.lastIndex) {
            options.add("下移一步"); actions.add {
                val item = task.actions.removeAt(idx)
                task.actions.add(idx + 1, item)
                renderSteps()
            }
        }
        options.add("删除此步骤"); actions.add {
            deleteStepSmoothly(idx)
        }
        val dlg = AlertDialog.Builder(this)
            .setTitle("步骤 #${idx + 1} · ${task.actions[idx].type.label}")
            .setItems(options.toTypedArray()) { _, which -> actions[which]() }
            .setNegativeButton("取消", null)
            .create()
        AppleMotion.showDepthDialog(this, dlg)
    }

    private fun showAddStepDialog() {
        val settings = TaskStore.loadSettings(this)
        val (sw, sh) = TaskStore.screenSize(this)
        val coordW = if (task.refWidth > 0) task.refWidth else sw
        val coordH = if (task.refHeight > 0) task.refHeight else sh
        val cx = coordW * 0.5f
        val cy = coordH * 0.55f
        val labels = ActionType.entries.map { if (it == ActionType.AREA_CLICK) "区域随机点击" else it.label }.toTypedArray()
        activeDialog?.dismiss()
        val dlg = AlertDialog.Builder(this)
            .setTitle("选择要添加的动作类型")
            .setItems(labels) { _, which ->
                val type = ActionType.entries[which]
                val action = ClickAction.createDefault(type, settings, cx, cy, coordW, coordH)
                task.actions.add(action)
                renderSteps()
                val addedView = stepsContainer.getChildAt(stepsContainer.childCount - 1)
                if (addedView != null) {
                    AppleMotion.animateInlineReveal(addedView, fromOffsetDp = 6f)
                }
            }
            .setNegativeButton("取消", null)
            .create()
        activeDialog = dlg
        AppleMotion.showDepthDialog(this, dlg) {
            if (activeDialog === dlg) activeDialog = null
        }
    }

    private fun showStepEditDialog(idx: Int, action: ClickAction) {
        val (sw, sh) = TaskStore.screenSize(this)
        // Always validate coordinates against the scheme's own reference dimensions so landscape schemes
        // can be edited cleanly while holding the phone in portrait (and vice versa).
        val coordW = if (task.refWidth > 0) task.refWidth else sw
        val coordH = if (task.refHeight > 0) task.refHeight else sh
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiKit.dp(this@TaskEditorActivity, 14)
            setPadding(p, UiKit.dp(this@TaskEditorActivity, 8), p, UiKit.dp(this@TaskEditorActivity, 8))
        }
        if (action.type.needsMarker) {
            val orientTag = if (coordW > coordH) "横屏基准" else "竖屏基准"
            box.addView(TextView(this).apply {
                text = "方案有效坐标范围（$orientTag）：X 0~$coordW px，Y 0~$coordH px"
                textSize = 12f
                setTextColor(UiKit.IOS_BLUE)
                setPadding(UiKit.dp(this@TaskEditorActivity, 6), 0, 0, UiKit.dp(this@TaskEditorActivity, 8))
            })
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiKit.roundedBg(UiKit.IOS_CARD_TINT, UiKit.dpF(this@TaskEditorActivity, 14f))
        }
        fun addField(label: String, value: String, first: Boolean = false): EditText {
            if (!first) card.addView(UiKit.makeIosDivider(this, insetStartDp = 14))
            val (r, et) = UiKit.makeIosFormRow(this, label, value, compact = true)
            card.addView(r)
            return et
        }

        var firstRow = true
        var etX: EditText? = null
        var etY: EditText? = null
        if (action.type.needsMarker && action.type != ActionType.MULTI_TOUCH) {
            etX = addField("坐标 X (0~$coordW)", action.x.toInt().toString(), first = firstRow); firstRow = false
            etY = addField("坐标 Y (0~$coordH)", action.y.toInt().toString(), first = false)
        }
        var etEndX: EditText? = null
        var etEndY: EditText? = null
        if (action.type == ActionType.SWIPE) {
            etEndX = addField("终点 X (0~$coordW)", action.endX.toInt().toString(), first = firstRow); firstRow = false
            etEndY = addField("终点 Y (0~$coordH)", action.endY.toInt().toString(), first = false)
        }
        var etW: EditText? = null
        var etH: EditText? = null
        if (action.type == ActionType.AREA_CLICK) {
            etW = addField("区域宽度 (${InputBounds.MIN_AREA_PX}~${InputBounds.MAX_AREA_PX})", action.areaWidth.toInt().toString(), first = firstRow); firstRow = false
            etH = addField("区域高度 (${InputBounds.MIN_AREA_PX}~${InputBounds.MAX_AREA_PX})", action.areaHeight.toInt().toString(), first = false)
        }
        var multiFingerCount = action.multiPoints.size.coerceIn(2, com.pure.clicker.overlay.OverlayController.MAX_MULTI_TOUCH_FINGERS)
        if (action.type == ActionType.MULTI_TOUCH) {
            if (!firstRow) card.addView(UiKit.makeIosDivider(this, insetStartDp = 14))
            firstRow = false
            val fingerRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(UiKit.dp(this@TaskEditorActivity, 14), UiKit.dp(this@TaskEditorActivity, 10), UiKit.dp(this@TaskEditorActivity, 14), UiKit.dp(this@TaskEditorActivity, 10))
            }
            fingerRow.addView(TextView(this).apply {
                text = "并发手指数 (2~${com.pure.clicker.overlay.OverlayController.MAX_MULTI_TOUCH_FINGERS}指)"
                textSize = 14f
                setTextColor(UiKit.IOS_TEXT_PRIMARY)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            val countTv = TextView(this).apply {
                text = "${multiFingerCount} 指"
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(UiKit.IOS_BLUE)
                gravity = Gravity.CENTER
                minWidth = UiKit.dp(this@TaskEditorActivity, 46)
            }
            val minusBtn = UiKit.makePillButton(this, "−", 0xFFE5E7EB.toInt(), UiKit.IOS_TEXT_PRIMARY, 14f, 12, 5) {
                if (multiFingerCount > 2) {
                    multiFingerCount--
                    countTv.text = "${multiFingerCount} 指"
                }
            }
            val plusBtn = UiKit.makePillButton(this, "＋", UiKit.IOS_BLUE, Color.WHITE, 14f, 12, 5) {
                if (multiFingerCount < com.pure.clicker.overlay.OverlayController.MAX_MULTI_TOUCH_FINGERS) {
                    multiFingerCount++
                    countTv.text = "${multiFingerCount} 指"
                }
            }
            fingerRow.addView(minusBtn)
            fingerRow.addView(countTv)
            fingerRow.addView(plusBtn)
            card.addView(fingerRow)
        }
        val etRep = addField("本步次数 (单轮, ≥1)", action.repeatCount.toString(), first = firstRow)
        val etInt = addField("间隔时间 (ms)", action.intervalMs.toString(), first = false)
        val etPress = if (action.type.needsMarker) {
            addField("按下/滑动时长 (ms)", action.pressDurationMs.toString(), first = false)
        } else null
        val etDelay = addField("步骤前延迟 (ms)", action.delayBeforeMs.toString(), first = false)
        box.addView(card)

        val scroll = ScrollView(this).apply { addView(box) }
        activeDialog?.dismiss()
        val dialog = AlertDialog.Builder(this)
            .setTitle("步骤 #${idx + 1} · ${action.type.label}")
            .setView(scroll)
            .setPositiveButton("确定", null)
            .setNeutralButton("删除此步") { _, _ ->
                deleteStepSmoothly(idx)
            }
            .setNegativeButton("取消", null)
            .create()
        activeDialog = dialog
        AppleMotion.showDepthDialog(this, dialog) {
            if (activeDialog === dialog) activeDialog = null
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (action.type.needsMarker && action.type != ActionType.MULTI_TOUCH) {
                val nx = etX?.text?.toString()?.toFloatOrNull()
                val ny = etY?.text?.toString()?.toFloatOrNull()
                if (nx == null || nx < 0f || nx > coordW.toFloat()) {
                    Toast.makeText(this, "坐标 X 超出方案基准范围（有效 0~$coordW）", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                if (ny == null || ny < 0f || ny > coordH.toFloat()) {
                    Toast.makeText(this, "坐标 Y 超出方案基准范围（有效 0~$coordH）", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                if (action.type == ActionType.SWIPE) {
                    val nex = etEndX?.text?.toString()?.toFloatOrNull()
                    val ney = etEndY?.text?.toString()?.toFloatOrNull()
                    if (nex == null || nex < 0f || nex > coordW.toFloat()) {
                        Toast.makeText(this, "终点 X 超出方案基准范围（有效 0~$coordW）", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    if (ney == null || ney < 0f || ney > coordH.toFloat()) {
                        Toast.makeText(this, "终点 Y 超出方案基准范围（有效 0~$coordH）", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    action.endX = nex
                    action.endY = ney
                }
                action.x = nx
                action.y = ny
            }
            val repRaw = etRep.text.toString().trim()
            if (repRaw == "0") {
                Toast.makeText(this, "单步次数至少为 1；如需「无限循环」，请在上方「方案循环轮数」填 0", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            val repParsed = InputBounds.parseClampedInt(repRaw, 1, InputBounds.MAX_REPEAT_COUNT, action.repeatCount)
            if (repParsed.invalid || repParsed.overflowed) {
                Toast.makeText(this, "本步次数超出范围（支持 1~${InputBounds.MAX_REPEAT_COUNT}）", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val intParsed = InputBounds.parseClampedLong(etInt.text.toString(), InputBounds.MIN_INTERVAL_MS, InputBounds.MAX_INTERVAL_MS, action.intervalMs)
            if (intParsed.invalid || intParsed.overflowed) {
                Toast.makeText(this, "间隔时间超出范围（支持 ${InputBounds.MIN_INTERVAL_MS}~${InputBounds.MAX_INTERVAL_MS} ms）", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val (minPress, maxPress) = InputBounds.pressRangeFor(action.type)
            val pressParsed = etPress?.let { InputBounds.parseClampedLong(it.text.toString(), minPress, maxPress, action.pressDurationMs) }
            if (pressParsed != null && (pressParsed.invalid || pressParsed.overflowed)) {
                Toast.makeText(this, "按下/滑动时长超出范围（支持 $minPress~$maxPress ms）", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val delayParsed = InputBounds.parseClampedLong(etDelay.text.toString(), 0L, InputBounds.MAX_DELAY_MS, action.delayBeforeMs)
            if (delayParsed.invalid || delayParsed.overflowed) {
                Toast.makeText(this, "步骤前延迟超出范围（支持 0~${InputBounds.MAX_DELAY_MS} ms）", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (action.type == ActionType.AREA_CLICK) {
                val wParsed = InputBounds.parseClampedInt(etW?.text?.toString().orEmpty(), InputBounds.MIN_AREA_PX, InputBounds.MAX_AREA_PX, action.areaWidth.toInt())
                if (wParsed.invalid || wParsed.overflowed) {
                    Toast.makeText(this, "区域宽度超出范围（支持 ${InputBounds.MIN_AREA_PX}~${InputBounds.MAX_AREA_PX} px）", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val hParsed = InputBounds.parseClampedInt(etH?.text?.toString().orEmpty(), InputBounds.MIN_AREA_PX, InputBounds.MAX_AREA_PX, action.areaHeight.toInt())
                if (hParsed.invalid || hParsed.overflowed) {
                    Toast.makeText(this, "区域高度超出范围（支持 ${InputBounds.MIN_AREA_PX}~${InputBounds.MAX_AREA_PX} px）", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                action.areaWidth = wParsed.value.toFloat()
                action.areaHeight = hParsed.value.toFloat()
            }
            if (action.type == ActionType.MULTI_TOUCH) {
                com.pure.clicker.overlay.OverlayController.adjustMultiTouchFingerCount(action, multiFingerCount, coordW, coordH)
            }
            action.repeatCount = repParsed.value
            action.intervalMs = intParsed.value
            if (pressParsed != null) {
                action.pressDurationMs = pressParsed.value
            }
            action.delayBeforeMs = delayParsed.value
            renderSteps()
            dialog.dismiss()
        }
    }

    /**
     * Custom container drawing a subtle vertical Apple timeline spine connecting step icon tiles.
     */
    private class TimelineStepsLayout(context: Context) : LinearLayout(context) {
        private var showTimeline = false
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFE2E8F0.toInt()
            strokeWidth = UiKit.dpF(context, 1.8f)
            strokeCap = Paint.Cap.ROUND
        }

        fun setShowTimeline(show: Boolean) {
            showTimeline = show
            setWillNotDraw(!show)
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (!showTimeline || childCount < 2) return
            val first = getChildAt(0) ?: return
            val last = getChildAt(childCount - 1) ?: return
            val lineX = UiKit.dpF(context, 36f) // exact horizontal center of 40dp icon at 16dp start padding
            val startY = first.top + UiKit.dpF(context, 33f)
            val endY = last.top + UiKit.dpF(context, 33f)
            if (endY > startY) {
                canvas.drawLine(lineX, startY, lineX, endY, linePaint)
            }
        }
    }

    companion object {
        const val EXTRA_TASK_ID = "task_id"
        private const val STATE_TASK_JSON = "state_task_json"
        private const val STATE_NAME_TEXT = "state_name_text"
        private const val STATE_LOOP_TEXT = "state_loop_text"
        private const val STATE_INITIAL_SNAPSHOT = "state_initial_snapshot"
        private const val STATE_IS_NEW_TASK = "state_is_new_task"
        private const val STATE_OVERLAY_HIDDEN = "state_overlay_hidden"
    }
}
