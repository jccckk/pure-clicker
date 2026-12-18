package com.pure.clicker.service

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import com.pure.clicker.data.TaskStore
import com.pure.clicker.engine.GestureEngine
import com.pure.clicker.model.ClickTask
import com.pure.clicker.model.GlobalSettings
import com.pure.clicker.model.Point2D
import com.pure.clicker.overlay.OverlayController
import com.pure.clicker.shizuku.ShizukuManager

class ClickerAccessibilityService : AccessibilityService() {

    private lateinit var engine: GestureEngine
    private lateinit var overlayController: OverlayController
    private var tornDown = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        tornDown = false
        instance = this
        overlayController = OverlayController(
            service = this,
            onStartRequest = { task -> startTask(task) },
            onStopRequest = { stopTask() },
            onTaskChanged = { task -> TaskStore.upsertTask(this, task) },
            onOverlayStateChanged = { notifyStateListeners() }
        )
        engine = GestureEngine(
            service = this,
            listener = object : GestureEngine.Listener {
                override fun onStateChanged(
                    running: Boolean,
                    currentLoop: Int,
                    currentStepIndex: Int,
                    totalDispatched: Long
                ) {
                    overlayController.updateRunningState(running, currentLoop, totalDispatched)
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
        if (TaskStore.loadSettings(this).useShizukuElevation && ShizukuManager.hasPermission()) {
            ShizukuManager.bindUserService(this)
        }
        Log.i(TAG, "ClickerAccessibilityService connected")
        notifyStateListeners()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Intentionally empty: minimal-privilege clicker does not inspect other apps' events or content.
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
        if (::overlayController.isInitialized) {
            overlayController.onSettingsUpdated(settings)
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
        if (::engine.isInitialized) engine.shutdown()
        if (::overlayController.isInitialized) overlayController.shutdown()
        if (instance === this) instance = null
        notifyStateListeners()
    }

    val isTaskRunning: Boolean
        get() = ::engine.isInitialized && engine.isRunning

    val isOverlayShowing: Boolean
        get() = ::overlayController.isInitialized && overlayController.isShowing

    val currentOverlayTask: ClickTask?
        get() = if (::overlayController.isInitialized) overlayController.currentOverlayTask else null

    fun showTaskOverlay(task: ClickTask): Boolean {
        if (::engine.isInitialized && engine.isRunning) engine.stop()
        TaskStore.setActiveTaskId(this, task.id)
        val ok = overlayController.showTask(task.deepCopy())
        notifyStateListeners()
        return ok
    }

    fun startTask(task: ClickTask) {
        val (sw, sh) = TaskStore.screenSize(this)
        val boundsErr = GestureEngine.validateTaskBounds(task, sw, sh)
        if (boundsErr != null) {
            Toast.makeText(this, boundsErr, Toast.LENGTH_LONG).show()
            return
        }
        TaskStore.upsertTask(this, task)
        TaskStore.setActiveTaskId(this, task.id)
        val settings = TaskStore.loadSettings(this)
        if (!overlayController.isShowingTask(task.id)) {
            if (!overlayController.showTask(task.deepCopy())) {
                Toast.makeText(this, "悬浮窗创建失败，请在无障碍设置中重新开启「纯净连点器」", Toast.LENGTH_LONG).show()
                return
            }
        }
        overlayController.setMarkersRunningMode(true, settings.autoCollapseOnRun)
        if (!engine.start(task, settings)) {
            overlayController.setMarkersRunningMode(false, false)
        }
    }

    fun stopTask() {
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

    fun startRecording(onSaved: (ClickTask) -> Unit) {
        stopTask()
        overlayController.startRecording { recordedTask ->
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
