package com.pure.clicker

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.pure.clicker.data.TaskStore
import com.pure.clicker.model.ActionType
import com.pure.clicker.model.ClickAction
import com.pure.clicker.model.ClickTask
import com.pure.clicker.model.Point2D
import com.pure.clicker.service.ClickerAccessibilityService
import com.pure.clicker.ui.UiKit

class TaskEditorActivity : Activity() {

    private lateinit var task: ClickTask
    private lateinit var etName: EditText
    private lateinit var etLoop: EditText
    private lateinit var stepsContainer: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val taskId = intent.getStringExtra(EXTRA_TASK_ID)
        val settings = TaskStore.loadSettings(this)
        task = if (taskId != null) {
            TaskStore.getTask(this, taskId)?.deepCopy() ?: ClickTask(loopCount = settings.defaultLoopCount)
        } else {
            ClickTask(name = "自定义任务", loopCount = settings.defaultLoopCount)
        }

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
            finish()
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
            persistTask()
            Toast.makeText(this, "任务已保存", Toast.LENGTH_SHORT).show()
            finish()
        }
        header.addView(backBtn)
        header.addView(titleTv)
        header.addView(saveBtn)

        // Task metadata card
        val metaCard = UiKit.makeCard(this, padDp = 12)
        UiKit.makeNumberInputRow(this, "任务名称", task.name, "输入任务名称", isNumber = false).let {
            metaCard.addView(it.first); etName = it.second
        }
        UiKit.makeNumberInputRow(this, "总循环次数 (0=无限)", task.loopCount.toString()).let {
            metaCard.addView(it.first); etLoop = it.second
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
            persistTask()
            val svc = ClickerAccessibilityService.instance
            if (svc == null) {
                Toast.makeText(this, "已保存，但尚未开启无障碍服务", Toast.LENGTH_SHORT).show()
            } else {
                svc.showTaskOverlay(task)
                Toast.makeText(this, "悬浮窗已呼出，可拖拽靶点微调坐标", Toast.LENGTH_SHORT).show()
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

        renderSteps()
    }

    private fun persistTask() {
        task.name = etName.text.toString().trim().ifEmpty { "未命名任务" }
        task.loopCount = etLoop.text.toString().toIntOrNull()?.coerceAtLeast(0) ?: 0
        TaskStore.upsertTask(this, task)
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
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiKit.dp(this@TaskEditorActivity, 16)
            setPadding(p, UiKit.dp(this@TaskEditorActivity, 8), p, UiKit.dp(this@TaskEditorActivity, 8))
        }
        val (rX, etX) = UiKit.makeNumberInputRow(this, "坐标 X (px)", action.x.toInt().toString())
        val (rY, etY) = UiKit.makeNumberInputRow(this, "坐标 Y (px)", action.y.toInt().toString())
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
            UiKit.makeNumberInputRow(this, "终点 X (px)", action.endX.toInt().toString()).let { box.addView(it.first); etEndX = it.second }
            UiKit.makeNumberInputRow(this, "终点 Y (px)", action.endY.toInt().toString()).let { box.addView(it.first); etEndY = it.second }
        }
        var etW: EditText? = null
        var etH: EditText? = null
        if (action.type == ActionType.AREA_CLICK) {
            UiKit.makeNumberInputRow(this, "区域宽度 (px)", action.areaWidth.toInt().toString()).let { box.addView(it.first); etW = it.second }
            UiKit.makeNumberInputRow(this, "区域高度 (px)", action.areaHeight.toInt().toString()).let { box.addView(it.first); etH = it.second }
        }
        box.addView(rRep)
        box.addView(rInt)
        box.addView(rPress)
        box.addView(rDelay)

        val scroll = ScrollView(this).apply { addView(box) }
        AlertDialog.Builder(this)
            .setTitle("步骤 #${idx + 1} · ${action.type.label}")
            .setView(scroll)
            .setPositiveButton("确定") { _, _ ->
                etX.text.toString().toFloatOrNull()?.let { action.x = it }
                etY.text.toString().toFloatOrNull()?.let { action.y = it }
                etEndX?.text?.toString()?.toFloatOrNull()?.let { action.endX = it }
                etEndY?.text?.toString()?.toFloatOrNull()?.let { action.endY = it }
                etW?.text?.toString()?.toFloatOrNull()?.let { action.areaWidth = it.coerceIn(60f, 1000f) }
                etH?.text?.toString()?.toFloatOrNull()?.let { action.areaHeight = it.coerceIn(60f, 1000f) }
                action.repeatCount = etRep.text.toString().toIntOrNull()?.coerceAtLeast(1) ?: action.repeatCount
                action.intervalMs = etInt.text.toString().toLongOrNull()?.coerceAtLeast(10L) ?: action.intervalMs
                action.pressDurationMs = etPress.text.toString().toLongOrNull()?.coerceIn(15L, 60000L) ?: action.pressDurationMs
                action.delayBeforeMs = etDelay.text.toString().toLongOrNull()?.coerceAtLeast(0L) ?: action.delayBeforeMs
                renderSteps()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    companion object {
        const val EXTRA_TASK_ID = "task_id"
    }
}
