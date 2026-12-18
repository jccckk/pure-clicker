package com.pure.clicker

import android.app.Activity
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.pure.clicker.data.TaskStore
import com.pure.clicker.service.ClickerAccessibilityService
import com.pure.clicker.ui.ClickTestCanvasView
import com.pure.clicker.ui.TouchStats
import com.pure.clicker.ui.UiKit
import java.util.Locale

class TestActivity : Activity() {

    private lateinit var tvCount: TextView
    private lateinit var tvTps: TextView
    private lateinit var tvCoord: TextView
    private lateinit var tvTiming: TextView
    private lateinit var tvGesture: TextView
    private lateinit var canvasView: ClickTestCanvasView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(UiKit.BG_PRIMARY)
        }
        UiKit.applySystemBarPadding(root, extraHorizDp = 12, extraTopDp = 8, extraBottomDp = 12)

        // Header bar
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, UiKit.dp(this@TestActivity, 8))
        }
        val backBtn = UiKit.makePillButton(this, "← 返回", UiKit.BG_SURFACE, textSizeSp = 12f, padH = 10, padV = 6) {
            finish()
        }
        val titleTv = TextView(this).apply {
            text = "点击测试演示"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(UiKit.TEXT_PRIMARY)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = UiKit.dp(this@TestActivity, 10)
            }
        }
        val clearBtn = UiKit.makePillButton(this, "清空", UiKit.BG_SURFACE, textSizeSp = 12f, padH = 10, padV = 6) {
            canvasView.resetStats()
        }
        val overlayBtn = UiKit.makePillButton(this, "呼出浮窗", UiKit.ACCENT_BLUE, textSizeSp = 12f, padH = 10, padV = 6) {
            val svc = ClickerAccessibilityService.instance
            if (svc == null) {
                Toast.makeText(this, "请先在首页开启无障碍服务", Toast.LENGTH_SHORT).show()
                return@makePillButton
            }
            if (svc.isTaskRunning) {
                val runningName = svc.currentOverlayTask?.name ?: "当前方案"
                Toast.makeText(this, "「$runningName」正在运行中，未中断执行", Toast.LENGTH_SHORT).show()
                return@makePillButton
            }
            val active = TaskStore.getActiveTask(this)
            if (active != null) {
                if (svc.isTaskPaused && svc.currentOverlayTask?.id == active.id) {
                    Toast.makeText(this, "「${active.name}」已暂停，可点击浮窗「继续」或「停止」", Toast.LENGTH_SHORT).show()
                } else {
                    svc.showTaskOverlay(active)
                    Toast.makeText(this, "已加载当前方案「${active.name}」，点击悬浮窗 ▶ 开始测试", Toast.LENGTH_SHORT).show()
                }
            } else {
                Toast.makeText(this, "暂无任务，请先返回首页创建任务", Toast.LENGTH_SHORT).show()
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = UiKit.dp(this@TestActivity, 6) }
        }
        header.addView(backBtn)
        header.addView(titleTv)
        header.addView(clearBtn)
        header.addView(overlayBtn)

        // Stats HUD card
        val hud = UiKit.makeCard(this, padDp = 12)
        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        tvCount = makeMetricText("点击次数: 0", UiKit.ACCENT_BLUE, 15f)
        tvTps = makeMetricText("频率: 0.0 次/秒", UiKit.ACCENT_GREEN, 15f)
        row1.addView(tvCount, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row1.addView(tvTps, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        tvCoord = makeMetricText("坐标: (0, 0)", UiKit.TEXT_PRIMARY, 13f).apply {
            setPadding(0, UiKit.dp(this@TestActivity, 6), 0, 0)
        }
        tvTiming = makeMetricText("按下时长: 0 ms · 间隔: 0 ms", UiKit.TEXT_SECONDARY, 12f).apply {
            setPadding(0, UiKit.dp(this@TestActivity, 4), 0, 0)
        }
        tvGesture = makeMetricText("最近手势: 等待点击", 0xFFFACC15.toInt(), 12f).apply {
            setPadding(0, UiKit.dp(this@TestActivity, 4), 0, 0)
        }
        hud.addView(row1)
        hud.addView(tvCoord)
        hud.addView(tvTiming)
        hud.addView(tvGesture)

        // Canvas card
        val canvasWrapper = LinearLayout(this).apply {
            background = UiKit.roundedBg(0xFF0B1220.toInt(), UiKit.dpF(this@TestActivity, 14f), UiKit.dp(this@TestActivity, 1), UiKit.BORDER)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            ).apply { topMargin = UiKit.dp(this@TestActivity, 10) }
        }
        canvasView = ClickTestCanvasView(this) { stats -> updateHud(stats) }
        canvasWrapper.addView(
            canvasView,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
        )

        root.addView(header)
        root.addView(hud)
        root.addView(canvasWrapper)
        setContentView(root)
    }

    private fun makeMetricText(initial: String, color: Int, sizeSp: Float): TextView = TextView(this).apply {
        text = initial
        textSize = sizeSp
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(color)
    }

    private fun updateHud(stats: TouchStats) {
        tvCount.text = "点击次数: ${stats.totalEvents}"
        tvTps.text = String.format(Locale.US, "频率: %.1f 次/秒", stats.tps)
        tvCoord.text = "坐标: (${stats.lastX.toInt()}, ${stats.lastY.toInt()})"
        tvTiming.text = "按下时长: ${stats.pressDurationMs} ms · 间隔: ${stats.intervalMs} ms"
        tvGesture.text = "最近手势: ${stats.lastGestureLabel}"
    }
}
