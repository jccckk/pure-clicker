package com.pure.clicker

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.widget.EditText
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
import com.pure.clicker.ui.UiKit
import com.pure.clicker.util.InputBounds
import org.json.JSONObject

class TaskEditorActivity : Activity() {

    private lateinit var task: ClickTask
    private lateinit var etName: EditText
    private lateinit var etLoop: EditText
    private lateinit var stepsContainer: LinearLayout
    private var initialSnapshot: String = ""
    private var isNewTask: Boolean = false
    private var backCallback: Any? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val taskId = intent.getStringExtra(EXTRA_TASK_ID)
        val settings = TaskStore.loadSettings(this)
        val (curW, curH) = TaskStore.screenSize(this)
        val savedJson = savedInstanceState?.getString(STATE_TASK_JSON)
        val restoredTask = savedJson?.let { runCatching { ClickTask.fromJson(JSONObject(it)) }.getOrNull() }
        if (restoredTask != null) {
            task = restoredTask
            isNewTask = savedInstanceState.getBoolean(STATE_IS_NEW_TASK, false)
            initialSnapshot = savedInstanceState.getString(STATE_INITIAL_SNAPSHOT)
                ?: buildContentSnapshot(task.name, task.loopCount.toString(), task.actions)
        } else {
            val existing = if (taskId != null) TaskStore.getTask(this, taskId)?.deepCopy() else null
            isNewTask = existing == null
            task = existing ?: ClickTask(name = "自定义任务", loopCount = settings.defaultLoopCount, refWidth = curW, refHeight = curH)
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
            isFocusableInTouchMode = true
            setBackgroundColor(UiKit.BG_PRIMARY)
        }
        UiKit.applySystemBarPadding(root, extraHorizDp = 14, extraTopDp = 10, extraBottomDp = 14)

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, UiKit.dp(this@TaskEditorActivity, 10))
        }
        val backBtn = UiKit.makePillButton(this, "← 返回", UiKit.BG_SURFACE, textSizeSp = 12f, padH = 10, padV = 6) {
            handleBackRequest()
        }
        val titleTv = TextView(this).apply {
            text = "编辑任务流程"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(UiKit.TEXT_PRIMARY)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = UiKit.dp(this@TaskEditorActivity, 10)
            }
        }
        val saveBtn = UiKit.makePillButton(this, "保存", UiKit.ACCENT_GREEN, textSizeSp = 12f, padH = 12, padV = 6) {
            if (persistTask()) {
                Toast.makeText(this, "任务已保存", Toast.LENGTH_SHORT).show()
                finish()
            }
        }
        header.addView(backBtn)
        header.addView(titleTv)
        header.addView(saveBtn)

        // Task metadata card
        val metaCard = UiKit.makeCard(this, padDp = 12)
        UiKit.makeNumberInputRow(this, "任务名称", restoredNameText, "输入任务名称", isNumber = false).let {
            metaCard.addView(it.first); etName = it.second
        }
        UiKit.makeNumberInputRow(this, "总循环次数 (0=无限, ≤999999)", restoredLoopText).let {
            metaCard.addView(it.first); etLoop = it.second
        }

        // Resolution mismatch helper banner (allows 1-tap proportional scaling across screens/orientations)
        if (task.refWidth > 0 && task.refHeight > 0 && (task.refWidth != curW || task.refHeight != curH)) {
            val scaleRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, UiKit.dp(this@TaskEditorActivity, 6), 0, 0)
            }
            val scaleHint = TextView(this).apply {
                text = "基准分辨率 ${task.refWidth}×${task.refHeight}（当前 ${curW}×${curH}）"
                textSize = 11.5f
                setTextColor(0xFFFCD34D.toInt())
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val scaleBtn = UiKit.makePillButton(this, "按比例适配当前屏", UiKit.ACCENT_BLUE, Color.WHITE, 11f, 10, 5) {
                task = task.scaledTo(curW, curH)
                renderSteps()
                scaleHint.text = "✓ 已按比例换算至 ${curW}×${curH}（请点击保存）"
                scaleHint.setTextColor(0xFF6EE7B7.toInt())
                Toast.makeText(this, "已按比例换算所有步骤坐标至 ${curW}×${curH}", Toast.LENGTH_SHORT).show()
            }
            scaleRow.addView(scaleHint)
            scaleRow.addView(scaleBtn)
            metaCard.addView(scaleRow)
        }

        // Action buttons row
        val actionBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, UiKit.dp(this@TaskEditorActivity, 10), 0, UiKit.dp(this@TaskEditorActivity, 8))
        }
        val addStepBtn = UiKit.makePillButton(this, "＋ 添加动作", UiKit.ACCENT_BLUE, textSizeSp = 13f) {
            showAddStepDialog()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val launchOverlayBtn = UiKit.makePillButton(this, "🚀 保存并启动浮窗", UiKit.ACCENT_CYAN, textSizeSp = 13f) {
            val (sw, sh) = TaskStore.screenSize(this)
            val boundsErr = GestureEngine.validateTaskBounds(task, sw, sh)
            if (boundsErr != null) {
                Toast.makeText(this, boundsErr, Toast.LENGTH_LONG).show()
                return@makePillButton
            }
            if (!persistTask()) return@makePillButton
            val svc = ClickerAccessibilityService.instance
            if (svc == null) {
                Toast.makeText(this, "已保存并设为当前方案，但尚未开启无障碍服务", Toast.LENGTH_SHORT).show()
            } else if (svc.isTaskRunning && svc.currentOverlayTask?.id == task.id) {
                Toast.makeText(this, "已保存修改，当前任务正在运行中（未中断，停止后自动生效）", Toast.LENGTH_LONG).show()
                finish()
            } else {
                svc.showTaskOverlay(task)
                Toast.makeText(this, "已切换为「${task.name}」并呼出悬浮窗", Toast.LENGTH_SHORT).show()
                finish()
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = UiKit.dp(this@TaskEditorActivity, 8)
            }
        }
        actionBar.addView(addStepBtn)
        actionBar.addView(launchOverlayBtn)

        stepsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            addView(stepsContainer)
        }

        root.addView(header)
        root.addView(metaCard)
        root.addView(actionBar)
        root.addView(scroll)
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
        if (::task.isInitialized) {
            outState.putString(STATE_TASK_JSON, task.toJson().toString())
        }
        if (::etName.isInitialized) {
            outState.putString(STATE_NAME_TEXT, etName.text.toString())
        }
        if (::etLoop.isInitialized) {
            outState.putString(STATE_LOOP_TEXT, etLoop.text.toString())
        }
        outState.putString(STATE_INITIAL_SNAPSHOT, initialSnapshot)
        outState.putBoolean(STATE_IS_NEW_TASK, isNewTask)
    }

    override fun onDestroy() {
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
        for (a in actions) {
            sb.append(a.toJson().toString()).append(';')
        }
        return sb.toString()
    }

    private fun hasUnsavedChanges(): Boolean {
        val curName = etName.text.toString().trim().ifEmpty { "未命名任务" }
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
        AlertDialog.Builder(this)
            .setTitle("有未保存的改动")
            .setMessage("当前任务草稿尚未保存，直接离开将丢失本次修改。")
            .setPositiveButton("保存并退出") { _, _ ->
                if (persistTask()) {
                    Toast.makeText(this, "任务已保存", Toast.LENGTH_SHORT).show()
                    finish()
                }
            }
            .setNeutralButton("继续编辑", null)
            .setNegativeButton("放弃改动") { _, _ -> finish() }
            .show()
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

    private fun persistTask(): Boolean {
        val loopVal = validateLoopCount() ?: return false
        val (curW, curH) = TaskStore.screenSize(this)
        task.name = etName.text.toString().trim().ifEmpty { "未命名任务" }
        task.loopCount = loopVal
        if (task.refWidth <= 0 || task.refHeight <= 0) {
            task.refWidth = curW
            task.refHeight = curH
        }
        TaskStore.upsertTask(this, task)
        TaskStore.setActiveTaskId(this, task.id)
        ClickerAccessibilityService.instance?.refreshOverlayTask(task)
        isNewTask = false
        initialSnapshot = buildContentSnapshot(task.name, task.loopCount.toString(), task.actions)
        return true
    }

    private fun renderSteps() {
        stepsContainer.removeAllViews()
        if (task.actions.isEmpty()) {
            val emptyTv = TextView(this).apply {
                text = "暂无动作步骤，点击上方「＋ 添加动作」或在悬浮窗中直接拖拽添加"
                textSize = 13f
                setTextColor(UiKit.TEXT_SECONDARY)
                gravity = Gravity.CENTER
                setPadding(0, UiKit.dp(this@TaskEditorActivity, 32), 0, UiKit.dp(this@TaskEditorActivity, 32))
            }
            stepsContainer.addView(emptyTv)
            return
        }

        task.actions.forEachIndexed { idx, action ->
            val card = UiKit.makeCard(this, padDp = 12).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = UiKit.dp(this@TaskEditorActivity, 8) }
            }

            val topRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val chip = UiKit.makeChip(this, "#${idx + 1} ${action.type.label}", action.type.colorHex)
            val summary = TextView(this).apply {
                text = action.summary()
                textSize = 12f
                setTextColor(UiKit.TEXT_PRIMARY)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = UiKit.dp(this@TaskEditorActivity, 8)
                }
            }
            topRow.addView(chip)
            topRow.addView(summary)

            val btnRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, UiKit.dp(this@TaskEditorActivity, 8), 0, 0)
            }
            fun smBtn(label: String, bg: Int, onClick: () -> Unit) =
                UiKit.makePillButton(this, label, bg, Color.WHITE, 11f, 8, 5, onClick).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = UiKit.dp(this@TaskEditorActivity, 6) }
                }

            btnRow.addView(smBtn("编辑参数", UiKit.ACCENT_BLUE) { showStepEditDialog(idx, action) })
            if (idx > 0) {
                btnRow.addView(smBtn("上移", UiKit.BG_SURFACE) {
                    val item = task.actions.removeAt(idx)
                    task.actions.add(idx - 1, item)
                    renderSteps()
                })
            }
            if (idx < task.actions.lastIndex) {
                btnRow.addView(smBtn("下移", UiKit.BG_SURFACE) {
                    val item = task.actions.removeAt(idx)
                    task.actions.add(idx + 1, item)
                    renderSteps()
                })
            }
            btnRow.addView(smBtn("删除", 0xFF991B1B.toInt()) {
                task.actions.removeAt(idx)
                renderSteps()
            })

            card.addView(topRow)
            card.addView(btnRow)
            stepsContainer.addView(card)
        }
    }

    private fun showAddStepDialog() {
        val settings = TaskStore.loadSettings(this)
        val (sw, sh) = TaskStore.screenSize(this)
        val cx = sw * 0.5f
        val cy = sh * 0.55f
        val labels = ActionType.entries.map { it.label }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("选择要添加的动作类型")
            .setItems(labels) { _, which ->
                val type = ActionType.entries[which]
                val action = when (type) {
                    ActionType.SINGLE_CLICK -> ClickAction(type = type, x = cx, y = cy, pressDurationMs = settings.defaultPressDurationMs, intervalMs = settings.defaultClickIntervalMs)
                    ActionType.DOUBLE_CLICK -> ClickAction(type = type, x = cx, y = cy, pressDurationMs = settings.defaultPressDurationMs, intervalMs = settings.defaultClickIntervalMs.coerceAtLeast(120L))
                    ActionType.LONG_PRESS -> ClickAction(type = type, x = cx, y = cy, pressDurationMs = settings.defaultLongPressMs, intervalMs = 200L)
                    ActionType.AREA_CLICK -> ClickAction(type = type, x = cx, y = cy, areaWidth = 240f, areaHeight = 200f, pressDurationMs = settings.defaultPressDurationMs, intervalMs = settings.defaultClickIntervalMs)
                    ActionType.MULTI_TOUCH -> ClickAction(
                        type = type, x = cx, y = cy,
                        multiPoints = mutableListOf(Point2D(cx - 120f, cy), Point2D(cx + 120f, cy)),
                        pressDurationMs = settings.defaultPressDurationMs, intervalMs = settings.defaultClickIntervalMs
                    )
                    ActionType.SWIPE -> ClickAction(type = type, x = cx - 150f, y = cy, endX = cx + 150f, endY = cy - 120f, pressDurationMs = settings.defaultSwipeDurationMs, intervalMs = 200L)
                    ActionType.GLOBAL_BACK, ActionType.GLOBAL_HOME -> ClickAction(type = type, intervalMs = 300L)
                }
                task.actions.add(action)
                renderSteps()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showStepEditDialog(idx: Int, action: ClickAction) {
        val (sw, sh) = TaskStore.screenSize(this)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiKit.dp(this@TaskEditorActivity, 16)
            setPadding(p, UiKit.dp(this@TaskEditorActivity, 8), p, UiKit.dp(this@TaskEditorActivity, 8))
        }
        if (action.type.needsMarker) {
            box.addView(TextView(this).apply {
                text = "当前屏幕有效坐标范围：X 0~$sw px，Y 0~$sh px"
                textSize = 11.5f
                setTextColor(0xFF38BDF8.toInt())
                setPadding(0, 0, 0, UiKit.dp(this@TaskEditorActivity, 6))
            })
        }
        val (rX, etX) = UiKit.makeNumberInputRow(this, "坐标 X (0~$sw)", action.x.toInt().toString())
        val (rY, etY) = UiKit.makeNumberInputRow(this, "坐标 Y (0~$sh)", action.y.toInt().toString())
        val (rRep, etRep) = UiKit.makeNumberInputRow(this, "重复次数", action.repeatCount.toString())
        val (rInt, etInt) = UiKit.makeNumberInputRow(this, "间隔时间 (ms)", action.intervalMs.toString())
        val (rPress, etPress) = UiKit.makeNumberInputRow(this, "按下/滑动时长 (ms)", action.pressDurationMs.toString())
        val (rDelay, etDelay) = UiKit.makeNumberInputRow(this, "步骤前延迟 (ms)", action.delayBeforeMs.toString())

        if (action.type.needsMarker && action.type != ActionType.MULTI_TOUCH) {
            box.addView(rX)
            box.addView(rY)
        }
        var etEndX: EditText? = null
        var etEndY: EditText? = null
        if (action.type == ActionType.SWIPE) {
            UiKit.makeNumberInputRow(this, "终点 X (0~$sw)", action.endX.toInt().toString()).let { box.addView(it.first); etEndX = it.second }
            UiKit.makeNumberInputRow(this, "终点 Y (0~$sh)", action.endY.toInt().toString()).let { box.addView(it.first); etEndY = it.second }
        }
        var etW: EditText? = null
        var etH: EditText? = null
        if (action.type == ActionType.AREA_CLICK) {
            UiKit.makeNumberInputRow(this, "区域宽度 (60~1000)", action.areaWidth.toInt().toString()).let { box.addView(it.first); etW = it.second }
            UiKit.makeNumberInputRow(this, "区域高度 (60~1000)", action.areaHeight.toInt().toString()).let { box.addView(it.first); etH = it.second }
        }
        box.addView(rRep)
        box.addView(rInt)
        box.addView(rPress)
        box.addView(rDelay)

        val scroll = ScrollView(this).apply { addView(box) }
        val dialog = AlertDialog.Builder(this)
            .setTitle("步骤 #${idx + 1} · ${action.type.label}")
            .setView(scroll)
            .setPositiveButton("确定", null)
            .setNegativeButton("取消", null)
            .create()
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (action.type.needsMarker && action.type != ActionType.MULTI_TOUCH) {
                val nx = etX.text.toString().toFloatOrNull()
                val ny = etY.text.toString().toFloatOrNull()
                if (nx == null || nx < 0f || nx > sw.toFloat()) {
                    Toast.makeText(this, "坐标 X 超出当前屏幕范围（有效 0~$sw）", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                if (ny == null || ny < 0f || ny > sh.toFloat()) {
                    Toast.makeText(this, "坐标 Y 超出当前屏幕范围（有效 0~$sh）", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                if (action.type == ActionType.SWIPE) {
                    val nex = etEndX?.text?.toString()?.toFloatOrNull()
                    val ney = etEndY?.text?.toString()?.toFloatOrNull()
                    if (nex == null || nex < 0f || nex > sw.toFloat()) {
                        Toast.makeText(this, "终点 X 超出当前屏幕范围（有效 0~$sw）", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    if (ney == null || ney < 0f || ney > sh.toFloat()) {
                        Toast.makeText(this, "终点 Y 超出当前屏幕范围（有效 0~$sh）", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    action.endX = nex
                    action.endY = ney
                }
                action.x = nx
                action.y = ny
            }
            val repParsed = InputBounds.parseClampedInt(etRep.text.toString(), 1, InputBounds.MAX_REPEAT_COUNT, action.repeatCount)
            if (repParsed.invalid || repParsed.overflowed) {
                Toast.makeText(this, "重复次数超出范围（支持 1~${InputBounds.MAX_REPEAT_COUNT}）", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val intParsed = InputBounds.parseClampedLong(etInt.text.toString(), InputBounds.MIN_INTERVAL_MS, InputBounds.MAX_INTERVAL_MS, action.intervalMs)
            val pressParsed = InputBounds.parseClampedLong(etPress.text.toString(), 15L, 60000L, action.pressDurationMs)
            val delayParsed = InputBounds.parseClampedLong(etDelay.text.toString(), 0L, InputBounds.MAX_DELAY_MS, action.delayBeforeMs)
            etW?.text?.toString()?.toFloatOrNull()?.let { action.areaWidth = it.coerceIn(60f, 1000f) }
            etH?.text?.toString()?.toFloatOrNull()?.let { action.areaHeight = it.coerceIn(60f, 1000f) }
            action.repeatCount = repParsed.value
            action.intervalMs = intParsed.value
            action.pressDurationMs = pressParsed.value
            action.delayBeforeMs = delayParsed.value
            renderSteps()
            dialog.dismiss()
        }
    }

    companion object {
        const val EXTRA_TASK_ID = "task_id"
        private const val STATE_TASK_JSON = "state_task_json"
        private const val STATE_NAME_TEXT = "state_name_text"
        private const val STATE_LOOP_TEXT = "state_loop_text"
        private const val STATE_INITIAL_SNAPSHOT = "state_initial_snapshot"
        private const val STATE_IS_NEW_TASK = "state_is_new_task"
    }
}
