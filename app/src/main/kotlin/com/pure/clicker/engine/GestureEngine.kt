package com.pure.clicker.engine

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import com.pure.clicker.data.TaskStore
import com.pure.clicker.model.ActionType
import com.pure.clicker.model.ClickAction
import com.pure.clicker.model.ClickTask
import com.pure.clicker.model.GlobalSettings
import com.pure.clicker.model.Point2D
import com.pure.clicker.shizuku.ShizukuManager
import java.util.concurrent.Executors
import kotlin.random.Random

class GestureEngine(
    private val service: AccessibilityService,
    private val listener: Listener
) {
    interface Listener {
        fun onStateChanged(running: Boolean, currentLoop: Int, currentStepIndex: Int, totalDispatched: Long)
        fun onTouchDispatched(points: List<Point2D>, endPoint: Point2D?)
        fun onError(message: String)
    }

    private val handler = Handler(Looper.getMainLooper())
    private val shizukuExecutor = Executors.newSingleThreadExecutor()
    private var running = false
    private var generation = 0L

    private var activeTask: ClickTask? = null
    private var settings: GlobalSettings = GlobalSettings()
    private var currentLoop = 0
    private var stepIndex = 0
    private var repeatIndex = 0
    private var totalDispatched = 0L

    val isRunning: Boolean
        get() = running

    fun start(task: ClickTask, globalSettings: GlobalSettings): Boolean {
        if (task.actions.isEmpty()) {
            listener.onError("任务没有任何动作，请先添加动作点")
            return false
        }
        val (sw, sh) = TaskStore.screenSize(service)
        val boundsErr = validateTaskBounds(task, sw, sh)
        if (boundsErr != null) {
            listener.onError(boundsErr)
            return false
        }
        stop()
        activeTask = task.deepCopy()
        settings = globalSettings
        running = true
        generation++
        currentLoop = 1
        stepIndex = 0
        repeatIndex = 0
        totalDispatched = 0L

        val gen = generation
        if (settings.useShizukuElevation && ShizukuManager.hasPermission() && !ShizukuManager.isReady()) {
            ShizukuManager.bindUserService(service)
        }
        listener.onStateChanged(true, currentLoop, stepIndex, totalDispatched)
        Log.i(TAG, "Started task='${task.name}' actions=${task.actions.size} loops=${task.loopCount} shizuku=${settings.useShizukuElevation && ShizukuManager.isReady()}")

        val startDelay = if (settings.countdownBeforeRun) 3000L else 80L
        handler.postDelayed({ executeCurrentStep(gen, isFirstRepeatOfStep = true) }, startDelay)
        return true
    }

    fun stop() {
        val wasRunning = running
        running = false
        generation++
        handler.removeCallbacksAndMessages(null)
        if (wasRunning) {
            Log.i(TAG, "Stopped task after totalDispatched=$totalDispatched")
            listener.onStateChanged(false, currentLoop, stepIndex, totalDispatched)
        }
    }

    fun shutdown() {
        stop()
        if (!shizukuExecutor.isShutdown) {
            shizukuExecutor.shutdownNow()
        }
    }

    private fun runShizukuBg(block: () -> Unit): Boolean {
        if (shizukuExecutor.isShutdown) return false
        return try {
            shizukuExecutor.execute(block)
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun executeCurrentStep(gen: Long, isFirstRepeatOfStep: Boolean) {
        if (!running || gen != generation) return
        val task = activeTask ?: return
        if (stepIndex >= task.actions.size) {
            if (task.loopCount > 0 && currentLoop >= task.loopCount) {
                stop()
                return
            }
            currentLoop++
            stepIndex = 0
            repeatIndex = 0
            listener.onStateChanged(true, currentLoop, stepIndex, totalDispatched)
            handler.postDelayed({ executeCurrentStep(gen, isFirstRepeatOfStep = true) }, 20L)
            return
        }

        val action = task.actions[stepIndex]
        if (isFirstRepeatOfStep && action.delayBeforeMs > 0L) {
            handler.postDelayed({ dispatchAction(gen, action) }, action.delayBeforeMs)
        } else {
            dispatchAction(gen, action)
        }
    }

    private fun dispatchAction(gen: Long, action: ClickAction) {
        if (!running || gen != generation) return
        val (sw, sh) = TaskStore.screenSize(service)
        val offsetPx = if (action.randomOffsetPx >= 0) action.randomOffsetPx else settings.randomOffsetPx

        when (action.type) {
            ActionType.GLOBAL_BACK -> {
                if (settings.useShizukuElevation && ShizukuManager.isReady() && runShizukuBg {
                        val ok = ShizukuManager.injectKeyEvent(KeyEvent.KEYCODE_BACK)
                        handler.post {
                            if (!running || gen != generation) return@post
                            if (!ok) service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                            totalDispatched++
                            listener.onStateChanged(true, currentLoop, stepIndex, totalDispatched)
                            onGestureFinished(gen, action)
                        }
                    }) {
                    // Dispatched on Shizuku thread
                } else {
                    service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                    totalDispatched++
                    listener.onStateChanged(true, currentLoop, stepIndex, totalDispatched)
                    onGestureFinished(gen, action)
                }
            }
            ActionType.GLOBAL_HOME -> {
                if (settings.useShizukuElevation && ShizukuManager.isReady() && runShizukuBg {
                        val ok = ShizukuManager.injectKeyEvent(KeyEvent.KEYCODE_HOME)
                        handler.post {
                            if (!running || gen != generation) return@post
                            if (!ok) service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                            totalDispatched++
                            listener.onStateChanged(true, currentLoop, stepIndex, totalDispatched)
                            onGestureFinished(gen, action)
                        }
                    }) {
                    // Dispatched on Shizuku thread
                } else {
                    service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                    totalDispatched++
                    listener.onStateChanged(true, currentLoop, stepIndex, totalDispatched)
                    onGestureFinished(gen, action)
                }
            }
            ActionType.DOUBLE_CLICK -> {
                val pt = jitterPoint(action.x, action.y, offsetPx, sw, sh)
                val dur = action.pressDurationMs.coerceIn(15L, 500L)
                dispatchPoints(gen, listOf(pt), null, dur) {
                    if (!running || gen != generation) return@dispatchPoints
                    handler.postDelayed({
                        if (!running || gen != generation) return@postDelayed
                        val pt2 = jitterPoint(pt.x, pt.y, (offsetPx / 2).coerceAtLeast(0), sw, sh)
                        dispatchPoints(gen, listOf(pt2), null, dur) {
                            onGestureFinished(gen, action)
                        }
                    }, 55L)
                }
            }
            ActionType.SINGLE_CLICK -> {
                val pt = jitterPoint(action.x, action.y, offsetPx, sw, sh)
                val dur = action.pressDurationMs.coerceIn(15L, 60000L)
                dispatchPoints(gen, listOf(pt), null, dur) {
                    onGestureFinished(gen, action)
                }
            }
            ActionType.LONG_PRESS -> {
                val pt = jitterPoint(action.x, action.y, offsetPx, sw, sh)
                val dur = action.pressDurationMs.coerceIn(200L, 60000L)
                dispatchPoints(gen, listOf(pt), null, dur) {
                    onGestureFinished(gen, action)
                }
            }
            ActionType.AREA_CLICK -> {
                val hw = (action.areaWidth / 2f).coerceAtLeast(10f)
                val hh = (action.areaHeight / 2f).coerceAtLeast(10f)
                val rx = (action.x + Random.nextFloat() * 2f * hw - hw).coerceIn(1f, sw - 1f)
                val ry = (action.y + Random.nextFloat() * 2f * hh - hh).coerceIn(1f, sh - 1f)
                val dur = action.pressDurationMs.coerceIn(15L, 60000L)
                dispatchPoints(gen, listOf(Point2D(rx, ry)), null, dur) {
                    onGestureFinished(gen, action)
                }
            }
            ActionType.MULTI_TOUCH -> {
                val maxStrokes = GestureDescription.getMaxStrokeCount().coerceAtLeast(2)
                val src = if (action.multiPoints.isEmpty()) {
                    listOf(Point2D(action.x, action.y))
                } else {
                    action.multiPoints.take(maxStrokes)
                }
                val pts = src.map { jitterPoint(it.x, it.y, offsetPx, sw, sh) }
                val dur = action.pressDurationMs.coerceIn(15L, 60000L)
                dispatchPoints(gen, pts, null, dur) {
                    onGestureFinished(gen, action)
                }
            }
            ActionType.SWIPE -> {
                val start = jitterPoint(action.x, action.y, offsetPx, sw, sh)
                val end = jitterPoint(action.endX, action.endY, offsetPx, sw, sh)
                val dur = action.pressDurationMs.coerceIn(50L, 10000L)
                dispatchPoints(gen, listOf(start), end, dur) {
                    onGestureFinished(gen, action)
                }
            }
        }
    }

    private fun dispatchPoints(
        gen: Long,
        starts: List<Point2D>,
        swipeEnd: Point2D?,
        durationMs: Long,
        onDone: () -> Unit
    ) {
        if (!running || gen != generation) return

        if (settings.showTouchIndicator) {
            listener.onTouchDispatched(starts, swipeEnd)
        }

        // Prefer Shizuku privileged IInputManager injection when enabled & ready; seamlessly fall back to A11y on failure
        if (settings.useShizukuElevation && ShizukuManager.isReady() && runShizukuBg {
                val ok = when {
                    swipeEnd != null && starts.isNotEmpty() -> {
                        val s = starts.first()
                        ShizukuManager.injectSwipe(s.x, s.y, swipeEnd.x, swipeEnd.y, durationMs)
                    }
                    starts.size > 1 -> {
                        val xs = FloatArray(starts.size) { starts[it].x }
                        val ys = FloatArray(starts.size) { starts[it].y }
                        ShizukuManager.injectMultiTouch(xs, ys, durationMs)
                    }
                    starts.isNotEmpty() -> {
                        val p = starts.first()
                        ShizukuManager.injectTap(p.x, p.y, durationMs)
                    }
                    else -> false
                }
                handler.post {
                    if (!running || gen != generation) return@post
                    if (ok) {
                        totalDispatched++
                        listener.onStateChanged(true, currentLoop, stepIndex, totalDispatched)
                        onDone()
                    } else {
                        dispatchViaAccessibility(gen, starts, swipeEnd, durationMs, onDone)
                    }
                }
            }) {
            return
        }

        dispatchViaAccessibility(gen, starts, swipeEnd, durationMs, onDone)
    }

    private fun dispatchViaAccessibility(
        gen: Long,
        starts: List<Point2D>,
        swipeEnd: Point2D?,
        durationMs: Long,
        onDone: () -> Unit
    ) {
        if (!running || gen != generation) return
        val builder = GestureDescription.Builder()
        if (swipeEnd != null && starts.isNotEmpty()) {
            val s = starts.first()
            val path = Path().apply {
                moveTo(s.x, s.y)
                lineTo(swipeEnd.x, swipeEnd.y)
            }
            builder.addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs))
        } else {
            for (pt in starts) {
                val path = Path().apply { moveTo(pt.x, pt.y) }
                builder.addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs))
            }
        }

        val ok = service.dispatchGesture(
            builder.build(),
            object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    if (!running || gen != generation) return
                    totalDispatched++
                    listener.onStateChanged(true, currentLoop, stepIndex, totalDispatched)
                    onDone()
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    if (!running || gen != generation) return
                    Log.w(TAG, "Gesture cancelled at step=$stepIndex")
                    onDone()
                }
            },
            null
        )

        if (!ok) {
            Log.e(TAG, "dispatchGesture returned false")
            listener.onError("手势派发失败，请确认无障碍服务正常运行")
            stop()
        }
    }

    private fun onGestureFinished(gen: Long, action: ClickAction) {
        if (!running || gen != generation) return
        repeatIndex++
        val baseInterval = action.intervalMs.coerceAtLeast(10L)
        val jitterBound = if (action.randomDelayMs >= 0) action.randomDelayMs else settings.randomDelayMs
        val extraDelay = if (settings.enableRandomDelay && jitterBound > 0) {
            Random.nextInt(0, jitterBound + 1).toLong()
        } else 0L
        val nextWait = (baseInterval + extraDelay).coerceAtLeast(10L)

        if (repeatIndex < action.repeatCount.coerceAtLeast(1)) {
            handler.postDelayed({ executeCurrentStep(gen, isFirstRepeatOfStep = false) }, nextWait)
        } else {
            repeatIndex = 0
            stepIndex++
            listener.onStateChanged(true, currentLoop, stepIndex, totalDispatched)
            handler.postDelayed({ executeCurrentStep(gen, isFirstRepeatOfStep = true) }, nextWait)
        }
    }

    private fun jitterPoint(x: Float, y: Float, offsetPx: Int, sw: Int, sh: Int): Point2D {
        val dx = if (offsetPx > 0) Random.nextInt(-offsetPx, offsetPx + 1) else 0
        val dy = if (offsetPx > 0) Random.nextInt(-offsetPx, offsetPx + 1) else 0
        return Point2D(
            x = (x + dx).coerceIn(1f, sw - 1f),
            y = (y + dy).coerceIn(1f, sh - 1f)
        )
    }

    companion object {
        private const val TAG = "PureClickerEngine"

        /**
         * Validates that every coordinate-based step lies within the current screen dimensions [0..screenW, 0..screenH].
         * Returns a clear Chinese error message identifying the offending step, or null if all steps are valid.
         */
        fun validateTaskBounds(task: ClickTask, screenW: Int, screenH: Int): String? {
            val maxX = screenW.toFloat()
            val maxY = screenH.toFloat()
            val refSuffix = if (task.refWidth > 0 && task.refHeight > 0 &&
                (task.refWidth != screenW || task.refHeight != screenH)
            ) {
                "（原基准 ${task.refWidth}×${task.refHeight}，可在编辑页一键按比例适配）"
            } else {
                "，请调整后再启动"
            }
            fun inBounds(x: Float, y: Float): Boolean =
                x.isFinite() && y.isFinite() && x in 0f..maxX && y in 0f..maxY

            task.actions.forEachIndexed { idx, action ->
                val step = idx + 1
                when (action.type) {
                    ActionType.GLOBAL_BACK, ActionType.GLOBAL_HOME -> Unit
                    ActionType.SINGLE_CLICK, ActionType.DOUBLE_CLICK, ActionType.LONG_PRESS, ActionType.AREA_CLICK -> {
                        if (!inBounds(action.x, action.y)) {
                            return "第 $step 步（${action.type.label}）坐标 (${action.x.toInt()}, ${action.y.toInt()}) 超出当前屏幕范围 (${screenW}×${screenH})$refSuffix"
                        }
                    }
                    ActionType.SWIPE -> {
                        if (!inBounds(action.x, action.y)) {
                            return "第 $step 步（滑动起点）坐标 (${action.x.toInt()}, ${action.y.toInt()}) 超出当前屏幕范围 (${screenW}×${screenH})$refSuffix"
                        }
                        if (!inBounds(action.endX, action.endY)) {
                            return "第 $step 步（滑动终点）坐标 (${action.endX.toInt()}, ${action.endY.toInt()}) 超出当前屏幕范围 (${screenW}×${screenH})$refSuffix"
                        }
                    }
                    ActionType.MULTI_TOUCH -> {
                        val pts = if (action.multiPoints.isEmpty()) listOf(Point2D(action.x, action.y)) else action.multiPoints
                        pts.forEachIndexed { pIdx, pt ->
                            if (!inBounds(pt.x, pt.y)) {
                                return "第 $step 步（多点第 ${pIdx + 1} 指）坐标 (${pt.x.toInt()}, ${pt.y.toInt()}) 超出当前屏幕范围 (${screenW}×${screenH})$refSuffix"
                            }
                        }
                    }
                }
            }
            return null
        }
    }
}
