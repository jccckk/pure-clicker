package com.pure.clicker.service

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import com.pure.clicker.data.TaskStore
import com.pure.clicker.engine.GestureEngine
import com.pure.clicker.model.ClickTask
import com.pure.clicker.model.GlobalSettings
import com.pure.clicker.model.Point2D
import com.pure.clicker.overlay.OverlayController
import com.pure.clicker.shizuku.ShizukuManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ClickerAccessibilityService : AccessibilityService() {

    private lateinit var engine: GestureEngine
    private lateinit var overlayController: OverlayController
    private var tornDown = false

    private val keyHandler = Handler(Looper.getMainLooper())
    private var volDownDownAtMs = 0L
    private var volDownStopTriggered = false
    @Volatile
    private var cachedVolDownStop = true
    private val volDownStopRunnable = Runnable {
        if (isTaskRunning || isTaskPaused) {
            triggerVolumeDownEmergencyStop()
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        // Prevent leaked orphan overlays if Android/OEM reconnects the service on an existing instance
        keyHandler.removeCallbacksAndMessages(null)
        volDownStopTriggered = false
        if (::engine.isInitialized) engine.shutdown()
        if (::overlayController.isInitialized) overlayController.shutdown()
        OverlayController.purgeAllTrackedWindows(this)

        tornDown = false
        instance = this
        overlayController = OverlayController(
            service = this,
            onStartRequest = { task -> startTask(task) },
            onPauseRequest = { pauseTask() },
            onResumeRequest = { task -> resumeTask(task) },
            onStopRequest = { stopTask() },
            onTaskChanged = { task -> TaskStore.upsertTask(this, task) },
            onOverlayStateChanged = { notifyStateListeners() },
            onOrientationChangedWhileRunning = {
                if (isTaskRunning || isTaskPaused) {
                    stopTask()
                    Toast.makeText(
                        this,
                        "检测到横竖屏切换，已自动停止连点以防坐标偏移误触",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        )
        engine = GestureEngine(
            service = this,
            listener = object : GestureEngine.Listener {
                override fun onStateChanged(
                    running: Boolean,
                    paused: Boolean,
                    currentLoop: Int,
                    currentStepIndex: Int,
                    totalDispatched: Long
                ) {
                    overlayController.updateRunningState(running, paused, currentLoop, totalDispatched)
                    notifyStateListeners()
                }

                override fun onTouchDispatched(points: List<Point2D>, endPoint: Point2D?) {
                    overlayController.flashTouchIndicator(points, endPoint)
                }

                override fun onError(message: String) {
                    Toast.makeText(this@ClickerAccessibilityService, message, Toast.LENGTH_SHORT).show()
                }
            }
        )
        ShizukuManager.ensureCallbacksRegistered(this)
        val initialSettings = TaskStore.loadSettings(this)
        cachedVolDownStop = initialSettings.volumeDownLongPressStop
        if (initialSettings.useShizukuElevation && ShizukuManager.hasPermission()) {
            ShizukuManager.bindUserService(this)
        }
        Log.i(TAG, "ClickerAccessibilityService connected")
        notifyStateListeners()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Intentionally empty: minimal-privilege clicker does not inspect other apps' events or content.
    }

    override fun onKeyEvent(event: KeyEvent?): Boolean {
        if (event == null || event.keyCode != KeyEvent.KEYCODE_VOLUME_DOWN) return false
        if (!isTaskRunning && !isTaskPaused && !volDownStopTriggered) {
            if (event.action == KeyEvent.ACTION_UP) {
                keyHandler.removeCallbacks(volDownStopRunnable)
                volDownDownAtMs = 0L
            }
            return false
        }
        if (!volDownStopTriggered && !cachedVolDownStop) return false

        val eventDurationMs = (event.eventTime - event.downTime).coerceAtLeast(0L)
        Log.d(TAG, "onKeyEvent VOL_DOWN action=${event.action} repeat=${event.repeatCount} dur=${eventDurationMs}ms isLong=${event.isLongPress}")

        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (volDownStopTriggered) return true
                if (event.repeatCount == 0) {
                    volDownDownAtMs = SystemClock.uptimeMillis()
                    keyHandler.removeCallbacks(volDownStopRunnable)
                    keyHandler.postDelayed(volDownStopRunnable, VOLUME_LONG_PRESS_MS)
                    // Do not consume initial DOWN so short tap still adjusts volume normally
                    return false
                }
                val heldMs = SystemClock.uptimeMillis() - volDownDownAtMs
                if (event.isLongPress || eventDurationMs >= VOLUME_EVENT_LONG_PRESS_MS || heldMs >= VOLUME_LONG_PRESS_MS) {
                    triggerVolumeDownEmergencyStop()
                    return true
                }
                return false
            }
            KeyEvent.ACTION_UP -> {
                keyHandler.removeCallbacks(volDownStopRunnable)
                val heldMs = if (volDownDownAtMs > 0L) SystemClock.uptimeMillis() - volDownDownAtMs else 0L
                if (!volDownStopTriggered && (eventDurationMs >= VOLUME_LONG_PRESS_MS || heldMs >= VOLUME_LONG_PRESS_MS)) {
                    triggerVolumeDownEmergencyStop()
                }
                if (volDownStopTriggered) {
                    volDownStopTriggered = false
                    return true
                }
                return false
            }
        }
        return false
    }

    private fun triggerVolumeDownEmergencyStop() {
        if (volDownStopTriggered) return
        volDownStopTriggered = true
        keyHandler.removeCallbacks(volDownStopRunnable)
        Log.i(TAG, "Emergency stop triggered via long-press Volume Down")
        stopTask()
        Toast.makeText(this, "已长按音量减键紧急停止连点", Toast.LENGTH_SHORT).show()
    }

    override fun onInterrupt() {
        stopTask()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::overlayController.isInitialized) {
            overlayController.onConfigurationChanged(newConfig)
        }
    }

    fun onSettingsUpdated(settings: GlobalSettings) {
        cachedVolDownStop = settings.volumeDownLongPressStop
        if (::overlayController.isInitialized) {
            overlayController.onSettingsUpdated(settings)
        }
    }

    fun previewOverlayMarkerSize(sizeDp: Int) {
        if (::overlayController.isInitialized) {
            overlayController.previewMarkerSize(sizeDp)
        }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        teardown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        teardown()
        super.onDestroy()
    }

    private fun teardown() {
        if (tornDown) return
        tornDown = true
        keyHandler.removeCallbacksAndMessages(null)
        volDownStopTriggered = false
        if (::engine.isInitialized) engine.shutdown()
        if (::overlayController.isInitialized) overlayController.shutdown()
        if (instance === this) instance = null
        notifyStateListeners()
    }

    val isTaskRunning: Boolean
        get() = ::engine.isInitialized && engine.isRunning

    val isTaskPaused: Boolean
        get() = ::engine.isInitialized && engine.isPaused

    val currentLoopNumber: Int
        get() = if (::engine.isInitialized) engine.activeLoopCount else 0

    val currentDispatchedTotal: Long
        get() = if (::engine.isInitialized) engine.activeTotalDispatched else 0L

    val isOverlayShowing: Boolean
        get() = ::overlayController.isInitialized && overlayController.isShowing

    val isRecording: Boolean
        get() = ::overlayController.isInitialized && overlayController.isRecording

    val currentOverlayTask: ClickTask?
        get() = if (::overlayController.isInitialized) overlayController.currentOverlayTask else null

    val isOverlayUnsavedDraft: Boolean
        get() = ::overlayController.isInitialized && overlayController.isShowingUnsavedDraft

    fun expandOverlayIfCollapsed() {
        if (::overlayController.isInitialized) {
            overlayController.expandIfCollapsed()
        }
    }

    fun setOverlayTemporarilyHidden(hidden: Boolean): Boolean =
        ::overlayController.isInitialized && overlayController.setTemporarilyHidden(hidden)

    /**
     * Keeps an open floating overlay synchronized whenever the same task is saved in TaskEditorActivity,
     * preventing a stale overlay from later overwriting the newly saved steps/loops.
     */
    fun refreshOverlayTask(updated: ClickTask) {
        if (!::overlayController.isInitialized) return
        if (!overlayController.isShowingTask(updated.id)) return
        if (isTaskRunning || isTaskPaused) {
            overlayController.markExternalTaskUpdated(updated)
            return
        }
        val prepared = adaptTaskIfSameOrientation(updated)
        overlayController.syncTaskFromExternal(prepared)
        notifyStateListeners()
    }

    fun refreshOverlayAfterBulkUpdate(updatedTasks: List<ClickTask>, settings: GlobalSettings) {
        if (!::overlayController.isInitialized) return
        val current = overlayController.currentOverlayTask ?: return
        val matched = updatedTasks.firstOrNull { it.id == current.id }
        if (matched != null) {
            refreshOverlayTask(matched)
        } else if (overlayController.isShowingUnsavedDraft) {
            val draftCopy = current.deepCopy()
            draftCopy.applyGlobalDefaults(settings)
            if (isTaskRunning || isTaskPaused) {
                overlayController.markExternalTaskUpdated(draftCopy)
            } else {
                overlayController.syncTaskFromExternal(draftCopy)
            }
            notifyStateListeners()
        }
    }

    private fun adaptTaskIfSameOrientation(task: ClickTask): ClickTask {
        val (sw, sh) = TaskStore.screenSize(this)
        if (task.refWidth > 0 && task.refHeight > 0 &&
            (task.refWidth != sw || task.refHeight != sh) &&
            (task.refWidth > task.refHeight) == (sw > sh)
        ) {
            return task.scaledTo(sw, sh)
        }
        return task.deepCopy()
    }

    fun showTaskOverlay(task: ClickTask): Boolean {
        // Do not interrupt a running or paused execution if the same task is already open in the overlay
        if ((isTaskRunning || isTaskPaused) && ::overlayController.isInitialized && overlayController.isShowingTask(task.id)) {
            return true
        }
        if (::engine.isInitialized && engine.isActive) engine.stop()
        val prepared = adaptTaskIfSameOrientation(task)
        TaskStore.setActiveTaskId(this, prepared.id)
        val ok = overlayController.showTask(prepared, isBlankDraft = false)
        notifyStateListeners()
        return ok
    }

    /**
     * Opens a fresh blank scheme directly in the floating overlay without saving to disk until
     * the user actually adds at least one key/action.
     */
    fun showBlankDraftOverlay(): Boolean {
        if (::engine.isInitialized && engine.isActive) engine.stop()
        val (sw, sh) = TaskStore.screenSize(this)
        val settings = TaskStore.loadSettings(this)
        val ts = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        val blank = ClickTask(
            name = "新方案 $ts",
            loopCount = settings.defaultLoopCount,
            refWidth = sw,
            refHeight = sh
        )
        val ok = overlayController.showTask(blank, isBlankDraft = true)
        notifyStateListeners()
        return ok
    }

    fun startTask(task: ClickTask) {
        if (task.actions.isEmpty()) {
            Toast.makeText(this, "任务没有任何动作，请先在悬浮窗点「添加」添加键位", Toast.LENGTH_SHORT).show()
            return
        }
        val (sw, sh) = TaskStore.screenSize(this)
        val effective = if (task.refWidth > 0 && task.refHeight > 0 &&
            (task.refWidth != sw || task.refHeight != sh) &&
            (task.refWidth > task.refHeight) == (sw > sh)
        ) {
            task.scaledTo(sw, sh)
        } else {
            task
        }
        val boundsErr = GestureEngine.validateTaskBounds(effective, sw, sh)
        if (boundsErr != null) {
            Toast.makeText(this, boundsErr, Toast.LENGTH_LONG).show()
            return
        }
        val diskTask = TaskStore.getTask(this, effective.id)
        if (diskTask == null || effective.updatedAtMillis >= diskTask.updatedAtMillis) {
            TaskStore.upsertTask(this, effective)
        }
        TaskStore.setActiveTaskId(this, effective.id)
        val settings = TaskStore.loadSettings(this)
        if (!overlayController.isShowingTask(effective.id)) {
            if (!overlayController.showTask(effective.deepCopy(), startInRunningMode = true)) {
                Toast.makeText(this, "悬浮窗创建失败，请在无障碍设置中重新开启「纯净连点器」", Toast.LENGTH_LONG).show()
                return
            }
        } else {
            // Always restore visibility when starting (e.g. scheduled alarm firing while editor/dialog hid the overlay)
            overlayController.setTemporarilyHidden(false)
        }
        keyHandler.removeCallbacks(volDownStopRunnable)
        volDownStopTriggered = false
        volDownDownAtMs = 0L
        overlayController.setMarkersRunningMode(true, settings.autoCollapseOnRun)
        if (!engine.start(effective, settings)) {
            overlayController.setMarkersRunningMode(false, false)
        }
    }

    fun pauseTask() {
        keyHandler.removeCallbacks(volDownStopRunnable)
        volDownDownAtMs = 0L
        if (::engine.isInitialized && engine.isRunning) {
            engine.pause()
        }
        if (::overlayController.isInitialized) {
            overlayController.setMarkersRunningMode(false, false)
        }
    }

    fun resumeTask(task: ClickTask? = null) {
        if (!::engine.isInitialized || !engine.isPaused) return
        val settings = TaskStore.loadSettings(this)
        val effective = task?.let {
            val (sw, sh) = TaskStore.screenSize(this)
            if (it.refWidth > 0 && it.refHeight > 0 &&
                (it.refWidth != sw || it.refHeight != sh) &&
                (it.refWidth > it.refHeight) == (sw > sh)
            ) it.scaledTo(sw, sh) else it
        }
        keyHandler.removeCallbacks(volDownStopRunnable)
        volDownStopTriggered = false
        volDownDownAtMs = 0L
        overlayController.setMarkersRunningMode(true, settings.autoCollapseOnRun)
        if (!engine.resume(effective, settings)) {
            overlayController.setMarkersRunningMode(false, false)
        }
    }

    fun stopTask() {
        keyHandler.removeCallbacks(volDownStopRunnable)
        volDownDownAtMs = 0L
        if (::engine.isInitialized) engine.stop()
        if (::overlayController.isInitialized) {
            overlayController.setMarkersRunningMode(false, false)
        }
    }

    fun hideOverlay() {
        stopTask()
        if (::overlayController.isInitialized) overlayController.dismissAll()
        notifyStateListeners()
    }

    fun startRecording(deferCapture: Boolean = false, onSaved: (ClickTask) -> Unit) {
        stopTask()
        overlayController.startRecording(deferCapture = deferCapture) { recordedTask ->
            TaskStore.upsertTask(this, recordedTask)
            Toast.makeText(
                this,
                "已保存录制任务「${recordedTask.name}」（共 ${recordedTask.actions.size} 步）",
                Toast.LENGTH_SHORT
            ).show()
            onSaved(recordedTask)
        }
    }

    companion object {
        private const val TAG = "PureClickerService"
        private const val VOLUME_LONG_PRESS_MS = 450L
        private const val VOLUME_EVENT_LONG_PRESS_MS = 380L

        @Volatile
        var instance: ClickerAccessibilityService? = null
            private set

        private val stateListeners = mutableSetOf<() -> Unit>()

        fun addStateListener(listener: () -> Unit) {
            stateListeners.add(listener)
        }

        fun removeStateListener(listener: () -> Unit) {
            stateListeners.remove(listener)
        }

        private fun notifyStateListeners() {
            stateListeners.toList().forEach { it.invoke() }
        }

        /**
         * Returns true when Android system secure settings list ClickerAccessibilityService as enabled,
         * even if the service process is currently unbound / crashed (instance == null).
         */
        fun isEnabledInSystemSettings(context: Context): Boolean = try {
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ).orEmpty()
            val fullComp = "${context.packageName}/${ClickerAccessibilityService::class.java.name}"
            val shortComp = "${context.packageName}/.service.ClickerAccessibilityService"
            enabled.split(":").any { token ->
                val t = token.trim()
                t.equals(fullComp, ignoreCase = true) || t.equals(shortComp, ignoreCase = true)
            }
        } catch (_: Throwable) {
            false
        }
    }
}
