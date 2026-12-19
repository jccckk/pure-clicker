package com.pure.clicker.engine

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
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
        fun onStateChanged(running: Boolean, paused: Boolean, currentLoop: Int, currentStepIndex: Int, totalDispatched: Long)
        fun onTouchDispatched(points: List<Point2D>, endPoint: Point2D?)
        fun onError(message: String)
    }

    private enum class EngineState { IDLE, RUNNING, PAUSED }

    private val handler = Handler(Looper.getMainLooper())
    private val shizukuExecutor = Executors.newSingleThreadExecutor()
    private var state = EngineState.IDLE
    private var generation = 0L

    private var activeTask: ClickTask? = null
    private var settings: GlobalSettings = GlobalSettings()
    private var currentLoop = 0
    private var stepIndex = 0
    private var repeatIndex = 0
    private var resumeFirstRepeat = true
    private var totalDispatched = 0L
    private var startScreenW = 0
    private var startScreenH = 0
    private var runStartElapsedMs = 0L
    private var accumulatedRunMs = 0L
    private var activeWaitPhase = WaitPhase.NONE
    private var activeWaitDeadlineMs = 0L
    private var pausedWait = PausedWait()
    private val powerManager = service.getSystemService(PowerManager::class.java)

    fun updatePauseOnScreenOff(enabled: Boolean) {
        settings.pauseOnScreenOff = enabled
    }

    val isRunning: Boolean
        get() = state == EngineState.RUNNING

    val isPaused: Boolean
        get() = state == EngineState.PAUSED

    val isActive: Boolean
        get() = state != EngineState.IDLE

    val activeLoopCount: Int
        get() = currentLoop

    val activeTotalDispatched: Long
        get() = totalDispatched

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
        state = EngineState.RUNNING
        generation++
        currentLoop = 1
        stepIndex = 0
        repeatIndex = 0
        resumeFirstRepeat = true
        totalDispatched = 0L
        startScreenW = sw
        startScreenH = sh
        accumulatedRunMs = 0L

        val gen = generation
        if (settings.useShizukuElevation && ShizukuManager.hasPermission() && !ShizukuManager.isReady()) {
            ShizukuManager.bindUserService(service)
        }
        listener.onStateChanged(running = true, paused = false, currentLoop = currentLoop, currentStepIndex = stepIndex, totalDispatched = totalDispatched)
        Log.i(TAG, "Started task='${task.name}' actions=${task.actions.size} loops=${task.loopCount} maxRunSec=${settings.maxRunSeconds} shizuku=${settings.useShizukuElevation && ShizukuManager.isReady()}")

        val startDelay = if (settings.countdownBeforeRun) 3000L else 120L
        if (settings.countdownBeforeRun) {
            listener.onError("3 秒后开始运行连点...")
        }
        scheduleWait(gen, WaitPhase.START_DELAY, startDelay)
        return true
    }

    fun pause() {
        if (state != EngineState.RUNNING) return
        val now = SystemClock.elapsedRealtime()
        pausedWait = snapshotWait(activeWaitPhase, activeWaitDeadlineMs, now)
        clearActiveWait()
        state = EngineState.PAUSED
        generation++
        handler.removeCallbacksAndMessages(null)
        ShizukuManager.abortActiveGesture()
        if (runStartElapsedMs > 0L) {
            accumulatedRunMs += (now - runStartElapsedMs).coerceAtLeast(0L)
            runStartElapsedMs = 0L
        }
        Log.i(TAG, "Paused task at loop=$currentLoop step=$stepIndex repeat=$repeatIndex totalDispatched=$totalDispatched wait=${pausedWait.phase} remainingMs=${pausedWait.remainingMs}")
        listener.onStateChanged(running = false, paused = true, currentLoop = currentLoop, currentStepIndex = stepIndex, totalDispatched = totalDispatched)
    }

    fun resume(updatedTask: ClickTask? = null, updatedSettings: GlobalSettings? = null): Boolean {
        if (state != EngineState.PAUSED) return false
        val taskToRun = updatedTask?.deepCopy() ?: activeTask ?: return false
        if (taskToRun.actions.isEmpty()) {
            stop()
            listener.onError("任务没有任何动作，已停止")
            return false
        }
        val (sw, sh) = TaskStore.screenSize(service)
        val boundsErr = validateTaskBounds(taskToRun, sw, sh)
        if (boundsErr != null) {
            listener.onError(boundsErr)
            return false
        }
        activeTask = taskToRun
        if (updatedSettings != null) settings = updatedSettings
        val normalized = normalizeCursorAtBoundary(
            currentLoop = currentLoop,
            stepIndex = stepIndex,
            repeatIndex = repeatIndex,
            resumeFirstRepeat = resumeFirstRepeat,
            actionCount = taskToRun.actions.size,
            loopCount = taskToRun.loopCount
        )
        if (normalized.completedAllLoops) {
            Log.i(TAG, "Task '${taskToRun.name}' already completed all loops before resume, stopping cleanly")
            stop()
            return false
        }
        currentLoop = normalized.currentLoop
        stepIndex = normalized.stepIndex
        repeatIndex = normalized.repeatIndex
        resumeFirstRepeat = normalized.resumeFirstRepeat
        if (settings.maxRunSeconds > 0 && accumulatedRunMs >= settings.maxRunSeconds * 1000L) {
            stop()
            listener.onError("已达到最长运行时长（${settings.maxRunSeconds} 秒），自动停止")
            return false
        }
        startScreenW = sw
        startScreenH = sh
        state = EngineState.RUNNING
        generation++
        val wait = pausedWait
        pausedWait = PausedWait()
        val gen = generation
        if (wait.phase != WaitPhase.START_DELAY) beginRunSegment(gen)
        listener.onStateChanged(running = true, paused = false, currentLoop = currentLoop, currentStepIndex = stepIndex, totalDispatched = totalDispatched)
        Log.i(TAG, "Resumed task='${taskToRun.name}' at loop=$currentLoop step=$stepIndex repeat=$repeatIndex totalDispatched=$totalDispatched wait=${wait.phase} remainingMs=${wait.remainingMs}")
        scheduleWait(gen, wait.phase, wait.resumeDelayMs)
        return true
    }

    fun stop() {
        val wasActive = state != EngineState.IDLE
        state = EngineState.IDLE
        generation++
        handler.removeCallbacksAndMessages(null)
        ShizukuManager.abortActiveGesture()
        clearActiveWait()
        pausedWait = PausedWait()
        activeTask = null
        accumulatedRunMs = 0L
        runStartElapsedMs = 0L
        startScreenW = 0
        startScreenH = 0
        if (wasActive) {
            val finalLoop = currentLoop
            val finalStep = stepIndex
            val finalDispatched = totalDispatched
            currentLoop = 0
            stepIndex = 0
            repeatIndex = 0
            resumeFirstRepeat = true
            Log.i(TAG, "Stopped task after totalDispatched=$finalDispatched")
            listener.onStateChanged(running = false, paused = false, currentLoop = finalLoop, currentStepIndex = finalStep, totalDispatched = finalDispatched)
        } else {
            currentLoop = 0
            stepIndex = 0
            repeatIndex = 0
            resumeFirstRepeat = true
        }
    }

    private fun clearActiveWait() {
        activeWaitPhase = WaitPhase.NONE
        activeWaitDeadlineMs = 0L
    }

    private fun scheduleWait(gen: Long, phase: WaitPhase, delayMs: Long) {
        activeWaitPhase = phase
        activeWaitDeadlineMs = SystemClock.elapsedRealtime() + delayMs
        handler.postDelayed({
            if (!isRunning || gen != generation) return@postDelayed
            // Scheduled tasks may start after the screen-off broadcast.
            if (settings.pauseOnScreenOff && powerManager?.isInteractive == false) {
                pause()
                Log.i(TAG, "Auto-paused task due to screen off (before dispatch)")
                return@postDelayed
            }
            clearActiveWait()
            if (phase == WaitPhase.START_DELAY) beginRunSegment(gen)
            if (phase.dispatchDirectly) {
                val action = activeTask?.actions?.getOrNull(stepIndex) ?: return@postDelayed
                dispatchAction(gen, action)
            } else {
                executeCurrentStep(gen, isFirstRepeatOfStep = resumeFirstRepeat)
            }
        }, delayMs)
    }

    // The initial countdown consumes no run time, even if paused repeatedly.
    private fun beginRunSegment(gen: Long) {
        runStartElapsedMs = SystemClock.elapsedRealtime()
        scheduleMaxRunDeadline(gen)
    }

    private fun scheduleMaxRunDeadline(gen: Long) {
        val maxSec = settings.maxRunSeconds
        if (maxSec <= 0) return
        val remainingMs = remainingRunMs(maxSec, accumulatedRunMs)
        handler.postDelayed({
            if (!isRunning || gen != generation) return@postDelayed
            Log.i(TAG, "Max run duration reached (${maxSec}s), stopping")
            stop()
            listener.onError("已达到最长运行时长（${maxSec} 秒），自动停止")
        }, remainingMs)
    }

    private fun hasExceededMaxRunDuration(): Boolean {
        val maxSec = settings.maxRunSeconds
        if (maxSec <= 0) return false
        val runningSegment = if (runStartElapsedMs > 0L) (SystemClock.elapsedRealtime() - runStartElapsedMs).coerceAtLeast(0L) else 0L
        return (accumulatedRunMs + runningSegment) >= maxSec * 1000L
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
        if (!isRunning || gen != generation) return
        if (hasExceededMaxRunDuration()) {
            val sec = settings.maxRunSeconds
            stop()
            listener.onError("已达到最长运行时长（${sec} 秒），自动停止")
            return
        }
        val task = activeTask ?: return
        if (stepIndex >= task.actions.size) {
            val normalized = normalizeCursorAtBoundary(
                currentLoop = currentLoop,
                stepIndex = stepIndex,
                repeatIndex = repeatIndex,
                resumeFirstRepeat = true,
                actionCount = task.actions.size,
                loopCount = task.loopCount
            )
            if (normalized.completedAllLoops) {
                stop()
                return
            }
            currentLoop = normalized.currentLoop
            stepIndex = normalized.stepIndex
            repeatIndex = normalized.repeatIndex
            resumeFirstRepeat = normalized.resumeFirstRepeat
            listener.onStateChanged(true, false, currentLoop, stepIndex, totalDispatched)
            scheduleWait(gen, WaitPhase.POST_GESTURE_INTERVAL, 20L)
            return
        }

        resumeFirstRepeat = isFirstRepeatOfStep
        val action = task.actions[stepIndex]
        if (isFirstRepeatOfStep && action.delayBeforeMs > 0L) {
            scheduleWait(gen, WaitPhase.STEP_DELAY_BEFORE, action.delayBeforeMs)
        } else {
            dispatchAction(gen, action)
        }
    }

    private fun dispatchAction(gen: Long, action: ClickAction) {
        if (!isRunning || gen != generation) return
        if (hasExceededMaxRunDuration()) {
            val sec = settings.maxRunSeconds
            stop()
            listener.onError("已达到最长运行时长（${sec} 秒），自动停止")
            return
        }
        val (sw, sh) = TaskStore.screenSize(service)
        // Runtime orientation & bounds protection: never silently clamp out-of-bounds clicks onto screen edges after rotation
        if (action.type.needsMarker) {
            if (startScreenW > 0 && startScreenH > 0 && (startScreenW > startScreenH) != (sw > sh)) {
                Log.w(TAG, "Orientation flipped mid-run (${startScreenW}x${startScreenH} -> ${sw}x${sh}), stopping safely")
                stop()
                listener.onError("检测到横竖屏切换，已自动停止连点以防坐标偏移误触")
                return
            }
            val stepErr = validateActionBounds(action, stepIndex + 1, sw, sh, activeTask)
            if (stepErr != null) {
                Log.w(TAG, "Runtime coordinate bounds violation: $stepErr")
                stop()
                listener.onError("屏幕尺寸变化已停止：$stepErr")
                return
            }
        }
        val offsetPx = if (action.randomOffsetPx >= 0) action.randomOffsetPx else settings.randomOffsetPx

        when (action.type) {
            ActionType.GLOBAL_BACK -> {
                if (settings.useShizukuElevation && ShizukuManager.isReady() && runShizukuBg {
                        val ok = ShizukuManager.injectKeyEvent(KeyEvent.KEYCODE_BACK)
                        handler.post {
                            if (!isRunning || gen != generation) return@post
                            if (!ok) service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                            totalDispatched++
                            listener.onStateChanged(true, false, currentLoop, stepIndex, totalDispatched)
                            onGestureFinished(gen, action)
                        }
                    }) {
                    // Dispatched on Shizuku thread
                } else {
                    service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                    totalDispatched++
                    listener.onStateChanged(true, false, currentLoop, stepIndex, totalDispatched)
                    onGestureFinished(gen, action)
                }
            }
            ActionType.GLOBAL_HOME -> {
                if (settings.useShizukuElevation && ShizukuManager.isReady() && runShizukuBg {
                        val ok = ShizukuManager.injectKeyEvent(KeyEvent.KEYCODE_HOME)
                        handler.post {
                            if (!isRunning || gen != generation) return@post
                            if (!ok) service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                            totalDispatched++
                            listener.onStateChanged(true, false, currentLoop, stepIndex, totalDispatched)
                            onGestureFinished(gen, action)
                        }
                    }) {
                    // Dispatched on Shizuku thread
                } else {
                    service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                    totalDispatched++
                    listener.onStateChanged(true, false, currentLoop, stepIndex, totalDispatched)
                    onGestureFinished(gen, action)
                }
            }
            ActionType.DOUBLE_CLICK -> {
                val pt = jitterPoint(action.x, action.y, offsetPx, sw, sh)
                val dur = action.pressDurationMs.coerceIn(15L, 500L)
                dispatchPoints(gen, listOf(pt), null, dur) {
                    if (!isRunning || gen != generation) return@dispatchPoints
                    handler.postDelayed({
                        if (!isRunning || gen != generation) return@postDelayed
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
        if (!isRunning || gen != generation) return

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
                    if (!isRunning || gen != generation) return@post
                    if (ok) {
                        totalDispatched++
                        listener.onStateChanged(true, false, currentLoop, stepIndex, totalDispatched)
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
        if (!isRunning || gen != generation) return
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
                    if (!isRunning || gen != generation) return
                    totalDispatched++
                    listener.onStateChanged(true, false, currentLoop, stepIndex, totalDispatched)
                    onDone()
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    if (!isRunning || gen != generation) return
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
        if (!isRunning || gen != generation) return
        repeatIndex++
        val baseInterval = action.intervalMs.coerceAtLeast(10L)
        val jitterBound = if (action.randomDelayMs >= 0) action.randomDelayMs else settings.randomDelayMs
        val extraDelay = if (settings.enableRandomDelay && jitterBound > 0) {
            Random.nextInt(0, jitterBound + 1).toLong()
        } else 0L
        val nextWait = (baseInterval + extraDelay).coerceAtLeast(10L)

        if (repeatIndex < action.repeatCount.coerceAtLeast(1)) {
            resumeFirstRepeat = false
        } else {
            val task = activeTask ?: return
            val nextCursor = normalizeCursorAtBoundary(
                currentLoop = currentLoop,
                stepIndex = stepIndex + 1,
                repeatIndex = 0,
                resumeFirstRepeat = true,
                actionCount = task.actions.size,
                loopCount = task.loopCount
            )
            if (nextCursor.completedAllLoops) {
                stop()
                return
            }
            currentLoop = nextCursor.currentLoop
            stepIndex = nextCursor.stepIndex
            repeatIndex = nextCursor.repeatIndex
            resumeFirstRepeat = nextCursor.resumeFirstRepeat
            listener.onStateChanged(true, false, currentLoop, stepIndex, totalDispatched)
        }
        scheduleWait(gen, WaitPhase.POST_GESTURE_INTERVAL, nextWait)
    }

    private fun jitterPoint(x: Float, y: Float, offsetPx: Int, sw: Int, sh: Int): Point2D {
        val dx = if (offsetPx > 0) Random.nextInt(-offsetPx, offsetPx + 1) else 0
        val dy = if (offsetPx > 0) Random.nextInt(-offsetPx, offsetPx + 1) else 0
        return Point2D(
            x = (x + dx).coerceIn(1f, sw - 1f),
            y = (y + dy).coerceIn(1f, sh - 1f)
        )
    }

    data class ExecutionCursor(
        val currentLoop: Int,
        val stepIndex: Int,
        val repeatIndex: Int,
        val resumeFirstRepeat: Boolean,
        val completedAllLoops: Boolean = false
    )

    companion object {
        private const val TAG = "PureClickerEngine"

        /**
         * Normalizes (currentLoop, stepIndex, repeatIndex) across loop boundaries so pausing at the end
         * of a loop or after the final loop never resets stepIndex without advancing currentLoop or stopping.
         */
        fun normalizeCursorAtBoundary(
            currentLoop: Int,
            stepIndex: Int,
            repeatIndex: Int,
            resumeFirstRepeat: Boolean,
            actionCount: Int,
            loopCount: Int
        ): ExecutionCursor {
            if (actionCount <= 0) {
                return ExecutionCursor(currentLoop, 0, 0, true, completedAllLoops = true)
            }
            if (stepIndex < actionCount) {
                return ExecutionCursor(currentLoop, stepIndex, repeatIndex, resumeFirstRepeat, completedAllLoops = false)
            }
            if (loopCount > 0 && currentLoop >= loopCount) {
                return ExecutionCursor(currentLoop, stepIndex, 0, true, completedAllLoops = true)
            }
            return ExecutionCursor(
                currentLoop = currentLoop + 1,
                stepIndex = 0,
                repeatIndex = 0,
                resumeFirstRepeat = true,
                completedAllLoops = false
            )
        }

        fun validateActionBounds(action: ClickAction, stepNum: Int, screenW: Int, screenH: Int, task: ClickTask? = null): String? {
            val maxX = screenW.toFloat()
            val maxY = screenH.toFloat()
            val refSuffix = if (task != null && task.refWidth > 0 && task.refHeight > 0 &&
                (task.refWidth != screenW || task.refHeight != screenH)
            ) {
                "（原基准 ${task.refWidth}×${task.refHeight}，可在编辑页一键按比例适配）"
            } else {
                "，请调整后再启动"
            }
            fun inBounds(x: Float, y: Float): Boolean =
                x.isFinite() && y.isFinite() && x in 0f..maxX && y in 0f..maxY

            return when (action.type) {
                ActionType.GLOBAL_BACK, ActionType.GLOBAL_HOME -> null
                ActionType.SINGLE_CLICK, ActionType.DOUBLE_CLICK, ActionType.LONG_PRESS, ActionType.AREA_CLICK -> {
                    if (!inBounds(action.x, action.y)) {
                        "第 $stepNum 步（${action.type.label}）坐标 (${action.x.toInt()}, ${action.y.toInt()}) 超出当前屏幕范围 (${screenW}×${screenH})$refSuffix"
                    } else null
                }
                ActionType.SWIPE -> {
                    if (!inBounds(action.x, action.y)) {
                        "第 $stepNum 步（滑动起点）坐标 (${action.x.toInt()}, ${action.y.toInt()}) 超出当前屏幕范围 (${screenW}×${screenH})$refSuffix"
                    } else if (!inBounds(action.endX, action.endY)) {
                        "第 $stepNum 步（滑动终点）坐标 (${action.endX.toInt()}, ${action.endY.toInt()}) 超出当前屏幕范围 (${screenW}×${screenH})$refSuffix"
                    } else null
                }
                ActionType.MULTI_TOUCH -> {
                    val pts = if (action.multiPoints.isEmpty()) listOf(Point2D(action.x, action.y)) else action.multiPoints
                    pts.forEachIndexed { pIdx, pt ->
                        if (!inBounds(pt.x, pt.y)) {
                            return "第 $stepNum 步（多点第 ${pIdx + 1} 指）坐标 (${pt.x.toInt()}, ${pt.y.toInt()}) 超出当前屏幕范围 (${screenW}×${screenH})$refSuffix"
                        }
                    }
                    null
                }
            }
        }

        /**
         * Validates that every coordinate-based step lies within the current screen dimensions [0..screenW, 0..screenH].
         * Returns a clear Chinese error message identifying the offending step, or null if all steps are valid.
         */
        fun validateTaskBounds(task: ClickTask, screenW: Int, screenH: Int): String? {
            val hasCoordinateStep = task.actions.any { it.type.needsMarker }
            if (hasCoordinateStep && task.refWidth > 0 && task.refHeight > 0 &&
                task.refWidth != task.refHeight && screenW != screenH &&
                (task.refWidth > task.refHeight) != (screenW > screenH)
            ) {
                val curOrient = if (screenW > screenH) "横屏" else "竖屏"
                val refOrient = if (task.refWidth > task.refHeight) "横屏" else "竖屏"
                return "当前为${curOrient}（${screenW}×${screenH}），但方案「${task.name}」为${refOrient}基准（${task.refWidth}×${task.refHeight}），请先旋转屏幕，或在「编辑方案 → 试运行」中自动切屏测试"
            }
            task.actions.forEachIndexed { idx, action ->
                val err = validateActionBounds(action, idx + 1, screenW, screenH, task)
                if (err != null) return err
            }
            return null
        }
    }
}
