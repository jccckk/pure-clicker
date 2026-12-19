package com.pure.clicker.overlay

import android.accessibilityservice.AccessibilityService
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.Window
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.pure.clicker.data.TaskStore
import com.pure.clicker.model.ActionType
import com.pure.clicker.model.ClickAction
import com.pure.clicker.model.ClickTask
import com.pure.clicker.model.GlobalSettings
import com.pure.clicker.model.Point2D
import com.pure.clicker.shizuku.ShizukuManager
import com.pure.clicker.ui.AppleMotion
import com.pure.clicker.ui.MarkerSizeControlView
import com.pure.clicker.ui.UiKit
import com.pure.clicker.util.InputBounds
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

class OverlayController(
    private val service: AccessibilityService,
    private val onStartRequest: (ClickTask) -> Unit,
    private val onPauseRequest: () -> Unit = {},
    private val onResumeRequest: (ClickTask) -> Unit = {},
    private val onStopRequest: () -> Unit,
    private val onTaskChanged: (ClickTask) -> Unit,
    private val onOverlayStateChanged: () -> Unit = {},
    private val onOrientationChangedWhileRunning: () -> Unit = {}
) {
    private var cachedWindowContext: Context? = null
    private var cachedWm: WindowManager? = null
    private var activeOverlayType: Int = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY

    val isShowing: Boolean
        get() = controlBarView != null

    val isRecording: Boolean
        get() = recorderBar != null || shizukuRecordingActive

    val currentOverlayTask: ClickTask?
        get() = currentTask

    val isShowingUnsavedDraft: Boolean
        get() = controlBarView != null && isUnsavedDraft

    fun isShowingTask(taskId: String): Boolean =
        controlBarView != null && currentTask?.id == taskId

    fun expandIfCollapsed() {
        if (controlBarView != null && panelCollapsed) {
            collapsedByRun = false
            setPanelCollapsed(false)
        }
    }

    /**
     * Temporarily hides or restores the floating sidebar & target markers (e.g. while the user is editing
     * steps inside TaskEditorActivity so the overlay never obscures form controls).
     */
    fun setTemporarilyHidden(hidden: Boolean): Boolean {
        if (controlBarView == null || isShutDown) return false
        if (hidden) {
            if (running || paused) return false
            if (temporarilyHidden) return true
            temporarilyHidden = true
            dismissActiveDialog()
            controlBarView?.visibility = View.GONE
            applyMarkerVisibility()
            return true
        } else {
            if (!temporarilyHidden) return false
            temporarilyHidden = false
            cancelBarEntranceAnimation(snapToVisible = true)
            controlBarView?.visibility = View.VISIBLE
            applyMarkerVisibility()
            return true
        }
    }

    private fun uiContext(): Context {
        cachedWindowContext?.let { return it }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val dm = service.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
                val display = dm.getDisplay(Display.DEFAULT_DISPLAY)
                val ctx = if (display != null) {
                    service.createWindowContext(display, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, null)
                } else {
                    service.createWindowContext(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, null)
                }
                cachedWindowContext = ctx
                cachedWm = ctx.getSystemService(WindowManager::class.java)
                activeOverlayType = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                Log.i(TAG, "Created Accessibility WindowContext for Android 11+ overlay")
                return ctx
            } catch (e: Exception) {
                Log.w(TAG, "createWindowContext(TYPE_ACCESSIBILITY_OVERLAY) failed: ${e.message}")
            }
        }
        return service
    }

    private fun wm(): WindowManager {
        cachedWm?.let { return it }
        val ctx = uiContext()
        val mgr = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        cachedWm = mgr
        return mgr
    }

    private fun resetWindowContext() {
        cachedWindowContext = null
        cachedWm = null
    }

    private var currentTask: ClickTask? = null
    private var sessionQuickIntervalMs: Long? = null
    private var isUnsavedDraft: Boolean = false
    private var startedAsBlankDraft: Boolean = false
    private var pendingExternalTask: ClickTask? = null
    private var running = false
    private var paused = false
    private var markersVisible = true
    private var temporarilyHidden = false
    private var panelCollapsed = false
    private var collapsedByRun = false

    private var controlBarView: View? = null
    private var controlBarRail: CollapsiblePillLayout? = null
    private var controlBarParams: WindowManager.LayoutParams? = null
    private var collapseAnimator: ValueAnimator? = null
    private var collapseProgress: Float = 1f
    private var collapseAnimating: Boolean = false
    private var pendingExpandPreDraw: ViewTreeObserver.OnPreDrawListener? = null
    private var pendingEntrancePreDraw: ViewTreeObserver.OnPreDrawListener? = null
    private var playStopBtn: SidebarIconButton? = null
    private var stopResetBtn: SidebarIconButton? = null
    private var hideBtn: SidebarIconButton? = null
    private var foldBtn: SidebarIconButton? = null
    private var middleToolsContainer: LinearLayout? = null
    private var middleItemButtons: List<SidebarIconButton> = emptyList()
    private var editLockedButtons: List<SidebarIconButton> = emptyList()
    private var foldDividerView: View? = null
    private var railCompactMode: Boolean = false
    private var railHorizontalMode: Boolean = false
    private var lastAutoCollapseOnLandscape: Boolean = true
    private var activeDialog: Dialog? = null
    private var markersSuppressedForDialog: Boolean = false

    private data class AttachedMarker(
        val view: View,
        val params: WindowManager.LayoutParams,
        val getCenter: (() -> Pair<Float, Float>)? = null
    )
    private val markers = mutableListOf<AttachedMarker>()

    private var swipeLinesView: SwipeLinesOverlayView? = null
    private var touchIndicatorView: TouchIndicatorOverlayView? = null

    private var recorderCanvas: View? = null
    private var recorderBar: View? = null
    private var recorderBarParams: WindowManager.LayoutParams? = null
    private var recorderBarOrientationUpdater: ((Boolean) -> Unit)? = null
    private var recorderWm: WindowManager? = null
    private var recorderStateAnimator: ValueAnimator? = null
    private var recorderDotPulseAnimator: ValueAnimator? = null
    private var recorderBarClosing: Boolean = false
    private var savedTaskBeforeRecord: ClickTask? = null
    private var savedBlankDraftBeforeRecord: Boolean = false
    @Volatile
    private var shizukuRecordingActive = false
    @Volatile
    private var recordingGeneration = 0L
    @Volatile
    private var isShutDown = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val pendingAttachUpdates = java.util.WeakHashMap<View, Pair<WindowManager.LayoutParams, View.OnAttachStateChangeListener>>()
    private val recorderExecutor = Executors.newSingleThreadExecutor()
    private var recorderPollRunnable: Runnable? = null

    private fun runRecorderBg(block: () -> Unit) {
        if (!recorderExecutor.isShutdown) {
            try {
                recorderExecutor.execute(block)
                return
            } catch (_: Throwable) {
                // Fall through if executor just shut down concurrently
            }
        }
        Thread({ runCatching(block) }, "pure-clicker-rec-cleanup").apply {
            isDaemon = true
            start()
        }
    }

    private var lastObservedLandscape: Boolean? = null
    private var lastObservedWidth: Int = 0
    private var lastObservedHeight: Int = 0
    private var appliedMarkerSizeDp: Int = MarkerSizeControlView.DEFAULT_SIZE_DP
    private var displayListenerRegistered = false
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            if (displayId == Display.DEFAULT_DISPLAY) {
                mainHandler.post { handleOrientationCheck(force = false) }
            }
        }
    }

    private fun isLandscapeScreen(): Boolean {
        val (sw, sh) = TaskStore.screenSize(service)
        if (sw != sh) return sw > sh
        val rot = currentDisplayRotation()
        return rot == Surface.ROTATION_90 || rot == Surface.ROTATION_270
    }

    private fun registerDisplayListener() {
        if (displayListenerRegistered) return
        runCatching {
            val dm = service.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            dm.registerDisplayListener(displayListener, mainHandler)
            displayListenerRegistered = true
        }
    }

    private fun unregisterDisplayListener() {
        if (!displayListenerRegistered) return
        runCatching {
            val dm = service.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            dm.unregisterDisplayListener(displayListener)
        }
        displayListenerRegistered = false
    }

    fun onConfigurationChanged(newConfig: Configuration) {
        val isLand = when (newConfig.orientation) {
            Configuration.ORIENTATION_LANDSCAPE -> true
            Configuration.ORIENTATION_PORTRAIT -> false
            else -> isLandscapeScreen()
        }
        mainHandler.post { handleOrientationCheck(force = false, explicitLandscape = isLand) }
    }

    fun onSettingsUpdated(settings: GlobalSettings) {
        val turnedOnLandscapeCollapse = settings.autoCollapseOnLandscape && !lastAutoCollapseOnLandscape
        lastAutoCollapseOnLandscape = settings.autoCollapseOnLandscape
        if (controlBarView == null) return
        val targetDp = settings.markerSizeDp.coerceIn(MarkerSizeControlView.MIN_SIZE_DP, MarkerSizeControlView.MAX_SIZE_DP)
        if (targetDp != appliedMarkerSizeDp && !running) {
            resizePointMarkersInPlace(targetDp)
        }
        // Only auto-collapse immediately if the user just switched autoCollapseOnLandscape from OFF -> ON.
        // Never collapse an expanded bar when the user is saving unrelated settings (e.g. click speed).
        if (turnedOnLandscapeCollapse && isLandscapeScreen() && !panelCollapsed) {
            setPanelCollapsed(true)
        }
        onOverlayStateChanged()
    }

    fun previewMarkerSize(sizeDp: Int) {
        if (controlBarView == null || running || paused) return
        val clamped = sizeDp.coerceIn(MarkerSizeControlView.MIN_SIZE_DP, MarkerSizeControlView.MAX_SIZE_DP)
        if (clamped != appliedMarkerSizeDp) {
            resizePointMarkersInPlace(clamped)
        }
    }

    private fun resizePointMarkersInPlace(sizeDp: Int) {
        appliedMarkerSizeDp = sizeDp
        val sizePx = UiKit.dp(service, sizeDp)
        for (m in markers) {
            val tv = m.view as? TargetPointView ?: continue
            val (cx, cy) = m.getCenter?.invoke() ?: ((m.params.x + m.params.width / 2f) to (m.params.y + m.params.height / 2f))
            tv.updateSize(sizePx)
            m.params.width = sizePx
            m.params.height = sizePx
            m.params.x = (cx - sizePx / 2f).roundToInt()
            m.params.y = (cy - sizePx / 2f).roundToInt()
            safeUpdate(tv, m.params)
        }
    }

    private fun handleOrientationCheck(force: Boolean, explicitLandscape: Boolean? = null) {
        val (sw, sh) = TaskStore.screenSize(service)
        val landscape = explicitLandscape ?: isLandscapeScreen()
        val prev = lastObservedLandscape
        val dimFlipped = lastObservedWidth > 0 && lastObservedHeight > 0 &&
            (lastObservedWidth > lastObservedHeight) != (sw > sh)
        val changed = (prev != null && prev != landscape) || dimFlipped

        // Also keep the floating recorder bar cleanly sized and centered if rotation happens while recording
        val recBar = recorderBar
        val recLp = recorderBarParams
        val recMgr = recorderWm
        if (recBar != null && recLp != null && recMgr != null && (changed || force)) {
            recorderBarOrientationUpdater?.invoke(landscape)
            val newRecW = computeRecorderBarWidthPx(sw, landscape, service.resources.displayMetrics.density)
            recLp.width = newRecW
            recLp.x = ((sw - newRecW) / 2).coerceAtLeast(0)
            recLp.y = UiKit.dp(service, if (landscape) 14 else 42).coerceIn(0, (sh - UiKit.dp(service, 100)).coerceAtLeast(0))
            runCatching { if (recBar.isAttachedToWindow) recMgr.updateViewLayout(recBar, recLp) }
        }

        val bar = controlBarView
        val lp = controlBarParams
        if (bar == null || lp == null) {
            lastObservedLandscape = landscape
            lastObservedWidth = sw
            lastObservedHeight = sh
            return
        }
        lastObservedLandscape = landscape
        lastObservedWidth = sw
        lastObservedHeight = sh
        if (!changed && !force) return

        // Orientation-change run protection: stop immediately so rotated coordinates cannot mis-click
        if (changed && (running || paused)) {
            Log.w(TAG, "Orientation flipped while active (${sw}x${sh}), stopping safely")
            onOrientationChangedWhileRunning()
        }

        val settings = TaskStore.loadSettings(service)
        val shouldCollapse = landscape && settings.autoCollapseOnLandscape
        val shouldExpand = !landscape && !running && settings.autoCollapseOnLandscape

        // Dynamically adapt floating bar orientation (horizontal in landscape, vertical in portrait) & dimensions
        val compactVert = !landscape && isCompactSidebarMode(sh)
        applyControlBarLayout(horizontal = landscape, compactVertical = compactVert)
        val targetCollapsed = when {
            shouldCollapse -> true
            shouldExpand -> false
            else -> panelCollapsed
        }
        clampControlBarPosition(bar, lp, collapsed = targetCollapsed, explicitLandscape = landscape)

        // Keep idle markers inside the new screen bounds so FLAG_LAYOUT_NO_LIMITS never traps them off-screen
        if (changed && !running && !paused) {
            for (m in markers) {
                val mw = if (m.params.width > 0) m.params.width else m.view.width.coerceAtLeast(UiKit.dp(service, 44))
                val mh = if (m.params.height > 0) m.params.height else m.view.height.coerceAtLeast(UiKit.dp(service, 44))
                val maxX = (sw - mw).coerceAtLeast(0)
                val maxY = (sh - mh).coerceAtLeast(0)
                val clampedX = m.params.x.coerceIn(0, maxX)
                val clampedY = m.params.y.coerceIn(0, maxY)
                if (clampedX != m.params.x || clampedY != m.params.y) {
                    m.params.x = clampedX
                    m.params.y = clampedY
                    safeUpdate(m.view, m.params)
                }
            }
        }

        if (shouldCollapse && !panelCollapsed) {
            Log.i(TAG, "Landscape detected (${sw}x${sh}), auto-collapsing horizontal floating bar")
            setPanelCollapsed(true)
        } else if (shouldExpand && panelCollapsed) {
            Log.i(TAG, "Portrait restored (${sw}x${sh}), auto-expanding vertical floating bar")
            setPanelCollapsed(false)
        } else {
            // Refresh fold chevron direction (< / > vs ^ / v) even if collapse state didn't toggle
            foldBtn?.updateVisual(
                icon = foldToggleIcon(panelCollapsed, horizontal = landscape),
                text = if (panelCollapsed) "展开" else "折叠"
            )
        }
    }

    private fun foldToggleIcon(collapsed: Boolean, horizontal: Boolean = railHorizontalMode): SidebarIconType =
        if (horizontal) {
            if (collapsed) SidebarIconType.UNFOLD_RIGHT else SidebarIconType.FOLD_LEFT
        } else {
            if (collapsed) SidebarIconType.UNFOLD_DOWN else SidebarIconType.FOLD_UP
        }

    private fun isCompactSidebarMode(screenHeightPx: Int): Boolean {
        val density = service.resources.displayMetrics.density.coerceAtLeast(1f)
        return isCompactHeightDp(screenHeightPx / density)
    }

    private fun applyControlBarLayout(horizontal: Boolean, compactVertical: Boolean, force: Boolean = false) {
        val rail = controlBarRail ?: return
        if (!force && railHorizontalMode == horizontal && railCompactMode == compactVertical) return
        cancelCollapseAnimation(resetVisuals = true)
        railHorizontalMode = horizontal
        railCompactMode = compactVertical
        val spec = sidebarSpec(horizontal = horizontal, compactVertical = compactVertical)

        rail.orientation = if (horizontal) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        rail.gravity = if (horizontal) Gravity.CENTER_VERTICAL else Gravity.CENTER_HORIZONTAL
        middleToolsContainer?.let { box ->
            box.orientation = if (horizontal) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            box.gravity = if (horizontal) Gravity.CENTER_VERTICAL else Gravity.CENTER_HORIZONTAL
        }

        rail.background = null
        rail.setPillCornerRadiusPx(UiKit.dpF(service, spec.outerCornerDp))
        val padPx = UiKit.dp(service, spec.railPadDp)
        rail.setPadding(padPx, padPx, padPx, padPx)

        val topBtnWPx = UiKit.dp(service, spec.topBtnWDp)
        val topBtnHPx = UiKit.dp(service, spec.topBtnHDp)
        val btnWPx = UiKit.dp(service, spec.btnWDp)
        val btnHPx = UiKit.dp(service, spec.btnHDp)
        val foldBtnWPx = UiKit.dp(service, spec.foldBtnWDp)
        val foldBtnHPx = UiKit.dp(service, spec.foldBtnHDp)

        fun itemLp(w: Int, h: Int, leadDp: Int): LinearLayout.LayoutParams =
            LinearLayout.LayoutParams(w, h).apply {
                if (leadDp > 0) {
                    if (horizontal) marginStart = UiKit.dp(service, leadDp)
                    else topMargin = UiKit.dp(service, leadDp)
                }
            }

        playStopBtn?.let { btn ->
            btn.layoutParams = itemLp(topBtnWPx, topBtnHPx, 0)
            btn.invalidate()
        }
        stopResetBtn?.let { btn ->
            btn.layoutParams = itemLp(btnWPx, btnHPx, spec.stopResetMarginDp)
            btn.invalidate()
        }
        middleItemButtons.forEachIndexed { idx, btn ->
            val lead = if (idx == 0) spec.firstMiddleMarginDp else spec.itemMarginDp
            btn.layoutParams = itemLp(btnWPx, btnHPx, lead)
            btn.invalidate()
        }
        foldDividerView?.layoutParams = if (horizontal) {
            LinearLayout.LayoutParams(
                UiKit.dp(service, 1).coerceAtLeast(1),
                (btnHPx - UiKit.dp(service, 16)).coerceAtLeast(UiKit.dp(service, 18))
            ).apply {
                marginStart = UiKit.dp(service, spec.dividerLeadDp)
                marginEnd = UiKit.dp(service, spec.dividerTrailDp)
            }
        } else {
            LinearLayout.LayoutParams(
                (btnWPx - UiKit.dp(service, if (compactVertical) 10 else 14)).coerceAtLeast(UiKit.dp(service, 16)),
                UiKit.dp(service, 1).coerceAtLeast(1)
            ).apply {
                topMargin = UiKit.dp(service, spec.dividerLeadDp)
                bottomMargin = UiKit.dp(service, spec.dividerTrailDp)
            }
        }
        foldBtn?.let { btn ->
            btn.layoutParams = itemLp(foldBtnWPx, foldBtnHPx, spec.foldMarginDp)
            btn.updateVisual(
                icon = foldToggleIcon(panelCollapsed, horizontal = horizontal),
                text = if (panelCollapsed) "展开" else "折叠"
            )
            btn.invalidate()
        }
        rail.requestLayout()
    }

    private fun clampControlBarPosition(
        bar: View,
        lp: WindowManager.LayoutParams,
        collapsed: Boolean = panelCollapsed,
        explicitLandscape: Boolean? = null
    ) {
        val (sw, sh) = TaskStore.screenSize(service)
        val horizontal = explicitLandscape ?: isLandscapeScreen()
        val compactVert = !horizontal && isCompactSidebarMode(sh)
        applyControlBarLayout(horizontal = horizontal, compactVertical = compactVert)
        val spec = sidebarSpec(horizontal = horizontal, compactVertical = compactVert)
        val barWPx = UiKit.dp(service, spec.estimatedWidthDp(collapsed = collapsed, paused = paused))
        val barHPx = UiKit.dp(service, spec.estimatedHeightDp(collapsed = collapsed, paused = paused))
        val marginX = UiKit.dp(service, 6)
        val marginY = UiKit.dp(service, 8)
        val maxX = (sw - barWPx - marginX).coerceAtLeast(marginX)
        val maxY = (sh - barHPx - marginY).coerceAtLeast(marginY)
        lp.x = lp.x.coerceIn(marginX, maxX)
        lp.y = lp.y.coerceIn(marginY, maxY)
        safeUpdate(bar, lp)
    }

    private fun dismissActiveDialog() {
        val d = activeDialog
        activeDialog = null
        if (d != null) {
            runCatching { if (d.isShowing) d.dismiss() }
        }
    }

    private fun overlayType(): Int = activeOverlayType

    private fun dialogOverlayType(): Int = overlayType()

    private fun baseScreenParams(
        width: Int,
        height: Int,
        touchable: Boolean,
        fullscreen: Boolean = true
    ): WindowManager.LayoutParams {
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        if (!touchable) flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        return WindowManager.LayoutParams(
            width,
            height,
            overlayType(),
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (fullscreen && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    fun showTask(task: ClickTask, isBlankDraft: Boolean = false, startInRunningMode: Boolean = false): Boolean {
        if (isShutDown) return false
        recordingGeneration++
        dismissActiveDialog()
        dismissRecorder()
        val sameInstance = currentTask === task
        val sameTaskId = currentTask?.id == task.id
        if (!sameTaskId) {
            sessionQuickIntervalMs = null
        }
        if (startInRunningMode) {
            running = true
            paused = false
        }
        currentTask = task
        isUnsavedDraft = isBlankDraft && task.actions.isEmpty()
        startedAsBlankDraft = isBlankDraft
        pendingExternalTask = null
        temporarilyHidden = false
        markersSuppressedForDialog = false
        val newlyAttached = controlBarView == null
        if (newlyAttached) {
            // Sweep any stray/orphaned overlay windows before attaching a fresh control bar
            purgeAllTrackedWindows(service)
            if (!attachControlBar()) {
                if (startInRunningMode) running = false
                currentTask = null
                isUnsavedDraft = false
                startedAsBlankDraft = false
                onOverlayStateChanged()
                return false
            }
        } else {
            controlBarView?.visibility = View.VISIBLE
        }
        // Lazy fullscreen Surfaces: avoid allocating 2 MATCH_PARENT windows when idle / no swipe actions
        if (running && TaskStore.loadSettings(service).showTouchIndicator) {
            ensureTouchIndicator()
        }
        if (hasSwipeAction()) {
            ensureSwipeLinesOverlay()
        }
        if (!sameInstance || !sameTaskId || markers.isEmpty()) {
            rebuildMarkers()
        } else {
            refreshSwipeLines()
            applyMarkerVisibility()
        }
        updateControlBarUi()
        if (newlyAttached) {
            controlBarRail?.let { playControlBarEntrance(it) }
        }
        onOverlayStateChanged()
        return true
    }

    fun syncTaskFromExternal(updated: ClickTask) {
        if (controlBarView == null || currentTask?.id != updated.id) return
        currentTask = updated.deepCopy()
        sessionQuickIntervalMs = null
        pendingExternalTask = null
        if (!running && !paused) {
            rebuildMarkers()
        }
        updateControlBarUi()
    }

    fun markExternalTaskUpdated(updated: ClickTask) {
        if (currentTask?.id != updated.id) return
        pendingExternalTask = updated.deepCopy()
    }

    private fun commitOverlayEdit(task: ClickTask) {
        if (shouldDiscardBlankDraft(startedAsBlankDraft, task.actions.size)) {
            // Newly created blank scheme without any keys must NOT be auto-saved
            if (!isUnsavedDraft) {
                TaskStore.deleteTask(service, task.id)
                isUnsavedDraft = true
            }
            onOverlayStateChanged()
            return
        }
        val wasUnsaved = isUnsavedDraft
        isUnsavedDraft = false
        onTaskChanged(task)
        if (wasUnsaved) {
            TaskStore.setActiveTaskId(service, task.id)
        }
        onOverlayStateChanged()
    }

    fun updateRunningState(isRunning: Boolean, isPaused: Boolean, currentLoop: Int, totalDispatched: Long) {
        val prevPaused = paused
        running = isRunning
        paused = isPaused
        if (!isRunning) {
            setMarkersRunningMode(false, false)
            if (!isPaused && controlBarView != null) {
                pendingExternalTask?.let { pending ->
                    if (currentTask?.id == pending.id) {
                        currentTask = pending.deepCopy()
                        rebuildMarkers()
                    }
                    pendingExternalTask = null
                }
            }
        }
        if (controlBarView == null) return
        when {
            isRunning -> playStopBtn?.updateVisual(
                icon = SidebarIconType.STOP,
                text = formatRunCounterLabel(totalDispatched),
                bgColor = UiKit.ACCENT_RED,
                iColor = Color.WHITE,
                tColor = Color.WHITE
            )
            isPaused -> playStopBtn?.updateVisual(
                icon = SidebarIconType.PLAY,
                text = "继续",
                bgColor = UiKit.ACCENT_AMBER,
                iColor = Color.WHITE,
                tColor = Color.WHITE
            )
            else -> playStopBtn?.updateVisual(
                icon = SidebarIconType.PLAY,
                text = "启动",
                bgColor = UiKit.ACCENT_GREEN,
                iColor = Color.WHITE,
                tColor = Color.WHITE
            )
        }
        if (prevPaused != paused) {
            cancelCollapseAnimation(resetVisuals = true)
            collapseProgress = if (panelCollapsed) 0f else 1f
            middleToolsContainer?.visibility = if (panelCollapsed) View.GONE else View.VISIBLE
        }
        stopResetBtn?.visibility = if (isPaused) View.VISIBLE else View.GONE
        if (prevPaused != paused) {
            val v = controlBarView
            val lp = controlBarParams
            if (v != null && lp != null) {
                clampControlBarPosition(v, lp, collapsed = panelCollapsed)
            }
        }
        updateControlBarUi()
    }

    fun setMarkersRunningMode(isRunning: Boolean, autoCollapse: Boolean) {
        running = isRunning
        if (controlBarView == null) return
        for (m in markers) {
            val cfg = computeMarkerWindowConfig(isRunning = isRunning, isPaused = paused, overlayType = m.params.type)
            m.params.flags = cfg.flags
            m.params.alpha = cfg.alpha
            m.view.alpha = cfg.alpha
            safeUpdate(m.view, m.params)
        }
        // Hide swipe guide overlay while running so zero extra fullscreen layers sit above target apps
        val showMarkers = markersVisible && !temporarilyHidden
        val needSwipe = !isRunning && showMarkers && hasSwipeAction()
        if (needSwipe && swipeLinesView == null) {
            ensureSwipeLinesOverlay()
        }
        swipeLinesView?.visibility = if (needSwipe) View.VISIBLE else View.GONE
        val needTouchIndicator = isRunning && TaskStore.loadSettings(service).showTouchIndicator
        if (needTouchIndicator && touchIndicatorView == null) {
            ensureTouchIndicator()
        }
        touchIndicatorView?.visibility = if (needTouchIndicator) View.VISIBLE else View.GONE
        if (isRunning && autoCollapse) {
            if (!panelCollapsed) {
                collapsedByRun = true
                setPanelCollapsed(true)
            }
        } else if (!isRunning && !paused) {
            val shouldRestoreExpand = collapsedByRun && panelCollapsed
            collapsedByRun = false
            if (shouldRestoreExpand) {
                setPanelCollapsed(false)
            }
        }
        updateControlBarUi()
    }

    fun flashTouchIndicator(points: List<Point2D>, endPoint: Point2D?) {
        if (touchIndicatorView == null && running && TaskStore.loadSettings(service).showTouchIndicator) {
            ensureTouchIndicator()
            touchIndicatorView?.visibility = View.VISIBLE
        }
        touchIndicatorView?.addFlash(points, endPoint)
    }

    fun dismissAll() {
        recordingGeneration++
        mainHandler.removeCallbacksAndMessages(null)
        unregisterDisplayListener()
        lastObservedLandscape = null
        lastObservedWidth = 0
        lastObservedHeight = 0
        dismissActiveDialog()
        dismissRecorder()
        removeMarkers()
        cancelBarEntranceAnimation(snapToVisible = false)
        cancelCollapseAnimation(resetVisuals = false)
        controlBarView?.let { safeRemove(it) }
        controlBarView = null
        controlBarRail = null
        controlBarParams = null
        playStopBtn = null
        stopResetBtn = null
        hideBtn = null
        foldBtn = null
        middleToolsContainer = null
        middleItemButtons = emptyList()
        editLockedButtons = emptyList()
        foldDividerView = null
        railCompactMode = false
        railHorizontalMode = false
        panelCollapsed = false
        collapsedByRun = false
        markersVisible = true
        swipeLinesView?.let { safeRemove(it) }
        swipeLinesView = null
        touchIndicatorView?.let { safeRemove(it) }
        touchIndicatorView = null
        currentTask = null
        sessionQuickIntervalMs = null
        isUnsavedDraft = false
        startedAsBlankDraft = false
        pendingExternalTask = null
        temporarilyHidden = false
        markersSuppressedForDialog = false
        running = false
        paused = false
        // Authoritative process-wide sweep: guarantees zero zombie markers or stale windows survive
        purgeAllTrackedWindows(service)
        resetWindowContext()
        onOverlayStateChanged()
    }

    fun shutdown() {
        if (isShutDown) return
        isShutDown = true
        mainHandler.removeCallbacksAndMessages(null)
        dismissAll()
        if (!recorderExecutor.isShutdown) {
            recorderExecutor.shutdown()
        }
    }

    private fun ensureTouchIndicator() {
        val existing = touchIndicatorView
        if (existing != null) {
            if (existing.isAttachedToWindow) return
            safeRemove(existing)
            touchIndicatorView = null
        }
        val v = TouchIndicatorOverlayView(service).apply { visibility = View.GONE }
        val lp = baseScreenParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            touchable = false
        ).apply { alpha = 0.78f }
        safeAdd(v, lp)
        touchIndicatorView = v
    }

    private fun ensureSwipeLinesOverlay() {
        val existing = swipeLinesView
        if (existing != null) {
            if (existing.isAttachedToWindow) return
            safeRemove(existing)
            swipeLinesView = null
        }
        val v = SwipeLinesOverlayView(service).apply { visibility = View.GONE }
        val lp = baseScreenParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            touchable = false
        ).apply { alpha = 0.78f }
        safeAdd(v, lp)
        swipeLinesView = v
    }

    private fun hasSwipeAction(): Boolean =
        currentTask?.actions?.any { it.type == ActionType.SWIPE } == true

    @SuppressLint("ClickableViewAccessibility")
    private fun attachControlBar(): Boolean {
        val ctx = uiContext()
        val (sw, sh) = TaskStore.screenSize(service)
        val horizontal = isLandscapeScreen()
        val compactVert = !horizontal && isCompactSidebarMode(sh)
        railHorizontalMode = horizontal
        railCompactMode = compactVert
        val spec = sidebarSpec(horizontal = horizontal, compactVertical = compactVert)

        val rail = CollapsiblePillLayout(ctx).apply {
            orientation = if (horizontal) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = if (horizontal) Gravity.CENTER_VERTICAL else Gravity.CENTER_HORIZONTAL
        }
        controlBarRail = rail

        val btnH = UiKit.dp(service, spec.btnHDp)
        val topBtnH = UiKit.dp(service, spec.topBtnHDp)

        val estRailW = UiKit.dp(service, spec.estimatedWidthDp(collapsed = false, paused = false))
        val estRailH = UiKit.dp(service, spec.estimatedHeightDp(collapsed = false, paused = false))
        val lp = baseScreenParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            touchable = true,
            fullscreen = false
        ).apply {
            x = if (horizontal) {
                UiKit.dp(service, 14).coerceAtMost((sw - estRailW - UiKit.dp(service, 6)).coerceAtLeast(UiKit.dp(service, 6)))
            } else {
                UiKit.dp(service, 8)
            }
            y = if (horizontal) {
                (sh * 0.34f).roundToInt().coerceIn(UiKit.dp(service, 10), (sh - estRailH - UiKit.dp(service, 10)).coerceAtLeast(UiKit.dp(service, 10)))
            } else {
                ((sh - estRailH) / 2).coerceIn(UiKit.dp(service, 8), (sh - estRailH - UiKit.dp(service, 8)).coerceAtLeast(UiKit.dp(service, 8)))
            }
        }

        fun makeItem(
            icon: SidebarIconType,
            label: String,
            bg: Int = Color.TRANSPARENT,
            heightPx: Int = btnH,
            topMarginDp: Int = spec.itemMarginDp,
            onLongClick: (() -> Unit)? = null,
            triggerOnCancelWhenRunning: Boolean = false,
            onClick: () -> Unit
        ): SidebarIconButton = SidebarIconButton(
            context = service,
            iconType = icon,
            label = label,
            tileBgColor = bg
        ).apply {
            layoutParams = LinearLayout.LayoutParams(UiKit.dp(service, spec.btnWDp), heightPx)
            makeDraggable(
                this,
                rail,
                lp,
                onClick = onClick,
                onLongClick = onLongClick,
                triggerOnCancelWhenRunning = triggerOnCancelWhenRunning
            )
        }

        // 1. 启动 / 暂停 / 继续 (Top highlighted green/red/amber pill)
        val playBtn = makeItem(
            icon = SidebarIconType.PLAY,
            label = "启动",
            bg = UiKit.ACCENT_GREEN,
            heightPx = topBtnH,
            topMarginDp = 0,
            triggerOnCancelWhenRunning = true
        ) {
            val task = currentTask ?: return@makeItem
            dismissActiveDialog()
            when {
                running -> onPauseRequest()
                paused -> {
                    if (task.actions.isEmpty()) {
                        onStopRequest()
                        Toast.makeText(service, "当前任务暂无动作步骤，已停止", Toast.LENGTH_SHORT).show()
                    } else {
                        onResumeRequest(task)
                    }
                }
                else -> {
                    if (task.actions.isEmpty()) {
                        Toast.makeText(service, "请先点「添加」创建动作点", Toast.LENGTH_SHORT).show()
                    } else {
                        onStartRequest(task)
                    }
                }
            }
        }
        playStopBtn = playBtn

        // 1b. 停止重置 (Visible only while paused, accessible even when sidebar is folded)
        val resetStopBtn = makeItem(
            icon = SidebarIconType.STOP_SQUARE,
            label = "停止",
            bg = 0xFF991B1B.toInt(),
            heightPx = btnH,
            topMarginDp = spec.stopResetMarginDp
        ) {
            onStopRequest()
        }.apply {
            visibility = View.GONE
        }
        stopResetBtn = resetStopBtn

        // Middle collapsible container (6 functions matching reference sidebar)
        val middleBox = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        middleToolsContainer = middleBox

        // 2. 添加
        val addBtn = makeItem(SidebarIconType.ADD_POINT, "添加", topMarginDp = spec.firstMiddleMarginDp) {
            if (running || paused) {
                Toast.makeText(service, if (paused) "任务已暂停，请先点「停止」再编辑动作" else "请先暂停或停止任务再编辑动作", Toast.LENGTH_SHORT).show()
            } else {
                showAddActionPicker()
            }
        }

        // 3. 删除 (短按删除最后一步；长按可一键清空全部动作点)
        val delBtn = makeItem(
            SidebarIconType.DEL_POINT,
            "删除",
            onLongClick = {
                val task = currentTask ?: return@makeItem
                if (running || paused) {
                    Toast.makeText(service, if (paused) "任务已暂停，请先点「停止」再编辑动作" else "请先停止任务", Toast.LENGTH_SHORT).show()
                    return@makeItem
                }
                if (task.actions.isEmpty()) {
                    removeMarkers()
                    Toast.makeText(service, "当前没有可清空的动作点", Toast.LENGTH_SHORT).show()
                    return@makeItem
                }
                val confirmTv = TextView(uiContext()).apply {
                    text = "确定清空当前方案「${task.name}」的全部 ${task.actions.size} 个动作点吗？"
                    textSize = 13.5f
                    setTextColor(UiKit.TEXT_PRIMARY)
                    setPadding(0, UiKit.dp(service, 4), 0, UiKit.dp(service, 4))
                }
                showCompactOverlayDialog(
                    title = "清空全部动作点",
                    bodyContent = confirmTv,
                    positiveLabel = "清空全部",
                    onPositive = {
                        if (controlBarView == null || isShutDown) return@showCompactOverlayDialog true
                        task.actions.clear()
                        commitOverlayEdit(task)
                        rebuildMarkers()
                        updateControlBarUi()
                        Toast.makeText(service, "已清空全部动作点", Toast.LENGTH_SHORT).show()
                        true
                    }
                )
            }
        ) {
            val task = currentTask ?: return@makeItem
            if (running || paused) {
                Toast.makeText(service, if (paused) "任务已暂停，请先点「停止」再编辑动作" else "请先停止任务", Toast.LENGTH_SHORT).show()
                return@makeItem
            }
            if (task.actions.isNotEmpty()) {
                task.actions.removeAt(task.actions.lastIndex)
                commitOverlayEdit(task)
                rebuildMarkers()
                updateControlBarUi()
            } else {
                removeMarkers()
                Toast.makeText(service, "当前没有可删除的动作", Toast.LENGTH_SHORT).show()
            }
        }

        // 4. 设置 (Quick settings + scheme switcher right inside the overlay)
        val settingsBtn = makeItem(SidebarIconType.SETTINGS, "设置") {
            if (running || paused) {
                Toast.makeText(service, if (paused) "任务已暂停，请先点「停止」再修改设置" else "请先停止任务再修改设置", Toast.LENGTH_SHORT).show()
            } else {
                showQuickSettingsDialog()
            }
        }

        // 5. 录制 (Direct gesture recorder over current app, then auto-loads recorded task into sidebar)
        val recordBtn = makeItem(SidebarIconType.RECORD, "录制") {
            if (running || paused) {
                Toast.makeText(service, if (paused) "任务已暂停，请先点「停止」再开始录制" else "请先停止任务再开始录制", Toast.LENGTH_SHORT).show()
                return@makeItem
            }
            startRecording { recordedTask ->
                TaskStore.upsertTask(service, recordedTask)
                TaskStore.setActiveTaskId(service, recordedTask.id)
                Toast.makeText(
                    service,
                    "已保存录制「${recordedTask.name}」（${recordedTask.actions.size}步）",
                    Toast.LENGTH_SHORT
                ).show()
                markersVisible = true
                showTask(recordedTask.deepCopy())
            }
        }

        // 6. 隐藏 / 显示
        val toggleHideBtn = makeItem(SidebarIconType.HIDE_TARGETS, "隐藏") {
            markersVisible = !markersVisible
            applyMarkerVisibility()
            updateControlBarUi()
        }
        hideBtn = toggleHideBtn

        // 7. 退出 (Cleanly stops execution and closes the floating bar; discards unsaved blank drafts with 0 keys)
        val exitBtn = makeItem(SidebarIconType.SAVE_EXIT, "退出") {
            onStopRequest()
            val discardedBlank = currentTask?.let { shouldDiscardBlankDraft(startedAsBlankDraft, it.actions.size) } == true
            if (discardedBlank) {
                currentTask?.let { cur ->
                    if (!isUnsavedDraft) TaskStore.deleteTask(service, cur.id)
                }
                Toast.makeText(service, "未添加键位，已退出且未保存空白方案", Toast.LENGTH_SHORT).show()
            }
            dismissAll()
        }

        val foldDivider = View(service).apply {
            setBackgroundColor(0x26FFFFFF)
        }
        foldDividerView = foldDivider

        middleItemButtons = listOf(addBtn, delBtn, settingsBtn, recordBtn, toggleHideBtn, exitBtn)
        editLockedButtons = listOf(addBtn, delBtn, settingsBtn, recordBtn)
        middleBox.addView(addBtn)
        middleBox.addView(delBtn)
        middleBox.addView(settingsBtn)
        middleBox.addView(recordBtn)
        middleBox.addView(toggleHideBtn)
        middleBox.addView(exitBtn)
        middleBox.addView(foldDivider)

        // 8. 折叠 / 展开 (Bottom/right subtle chevron toggle)
        val toggleFoldBtn = SidebarIconButton(
            context = service,
            iconType = foldToggleIcon(collapsed = false, horizontal = horizontal),
            label = "折叠",
            tileBgColor = Color.TRANSPARENT,
            iconColor = 0xFFEBF2FA.toInt(),
            labelColor = 0xFFE2E8F0.toInt()
        ).apply {
            makeDraggable(this, rail, lp, onClick = {
                collapsedByRun = false
                setPanelCollapsed(!panelCollapsed)
            })
        }
        foldBtn = toggleFoldBtn

        rail.addView(playBtn)
        rail.addView(resetStopBtn)
        rail.addView(middleBox)
        rail.addView(toggleFoldBtn)
        makeDraggable(rail, rail, lp, onClick = null)

        // Apply exact orientation (horizontal in landscape, vertical in portrait) & concentric sizing
        applyControlBarLayout(horizontal = horizontal, compactVertical = compactVert, force = true)

        val (swNow, shNow) = TaskStore.screenSize(service)
        lastAutoCollapseOnLandscape = TaskStore.loadSettings(service).autoCollapseOnLandscape
        val startCollapsed = horizontal && lastAutoCollapseOnLandscape
        if (startCollapsed) {
            panelCollapsed = true
            collapseProgress = 0f
            middleBox.visibility = View.GONE
            toggleFoldBtn.updateVisual(icon = foldToggleIcon(collapsed = true, horizontal = horizontal), text = "展开")
        } else {
            collapseProgress = 1f
        }

        if (!AppleMotion.isReducedMotion(service)) {
            rail.scaleX = 0.90f
            rail.scaleY = 0.90f
            rail.alpha = 0f
        } else {
            rail.scaleX = 1f
            rail.scaleY = 1f
            rail.alpha = 1f
        }
        if (!safeAdd(rail, lp)) {
            Log.e(TAG, "Failed to attach floating control bar")
            controlBarRail = null
            playStopBtn = null
            stopResetBtn = null
            hideBtn = null
            foldBtn = null
            middleToolsContainer = null
            middleItemButtons = emptyList()
            editLockedButtons = emptyList()
            foldDividerView = null
            return false
        }
        controlBarView = rail
        controlBarParams = lp
        lastObservedLandscape = horizontal
        lastObservedWidth = swNow
        lastObservedHeight = shNow
        registerDisplayListener()
        return true
    }

    private fun cancelBarEntranceAnimation(snapToVisible: Boolean) {
        pendingEntrancePreDraw?.let { listener ->
            controlBarRail?.viewTreeObserver?.let { vto ->
                if (vto.isAlive) vto.removeOnPreDrawListener(listener)
            }
        }
        pendingEntrancePreDraw = null
        controlBarRail?.let { rail ->
            rail.animate().cancel()
            if (snapToVisible) {
                rail.scaleX = 1f
                rail.scaleY = 1f
                rail.alpha = 1f
            }
        }
    }

    private fun playControlBarEntrance(rail: CollapsiblePillLayout) {
        cancelBarEntranceAnimation(snapToVisible = false)
        if (AppleMotion.isReducedMotion(service)) {
            rail.scaleX = 1f
            rail.scaleY = 1f
            rail.alpha = 1f
            return
        }
        rail.scaleX = 0.90f
        rail.scaleY = 0.90f
        rail.alpha = 0f
        // Start entrance animation on first pre-draw AFTER all WindowManager.addView IPCs finish,
        // so frame 0 renders cleanly at 60/120fps without dropping frames behind marker creation.
        val listener = object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                val vto = rail.viewTreeObserver
                if (vto.isAlive) vto.removeOnPreDrawListener(this)
                if (pendingEntrancePreDraw === this) pendingEntrancePreDraw = null
                if (controlBarRail !== rail) return true
                rail.pivotX = rail.width * 0.5f
                rail.pivotY = rail.height * 0.5f
                rail.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .alpha(1f)
                    .setDuration(AppleMotion.DURATION_MICRO_MS)
                    .setInterpolator(AppleMotion.appleCurve())
                    .start()
                return true
            }
        }
        pendingEntrancePreDraw = listener
        rail.viewTreeObserver.addOnPreDrawListener(listener)
    }

    private fun cancelCollapseAnimation(resetVisuals: Boolean) {
        pendingExpandPreDraw?.let { listener ->
            controlBarRail?.viewTreeObserver?.let { vto ->
                if (vto.isAlive) vto.removeOnPreDrawListener(listener)
            }
        }
        pendingExpandPreDraw = null
        collapseAnimator?.let { anim ->
            anim.removeAllListeners()
            anim.cancel()
        }
        collapseAnimator = null
        collapseAnimating = false
        if (resetVisuals) {
            resetCollapseTransforms()
        }
    }

    private fun resetCollapseTransforms() {
        controlBarRail?.setAnimatedExtentPx(-1f)
        middleToolsContainer?.let { box ->
            box.alpha = 1f
            box.translationX = 0f
            box.translationY = 0f
        }
        foldBtn?.let { fb ->
            fb.translationX = 0f
            fb.translationY = 0f
        }
    }

    private fun applyCollapseFrame(progress: Float, fullExtent: Float, delta: Float, horizontal: Boolean) {
        val p = progress.coerceIn(0f, 1f)
        collapseProgress = p
        val rail = controlBarRail ?: return
        val box = middleToolsContainer ?: return
        val collapsedExtent = (fullExtent - delta).coerceAtLeast(1f)
        rail.setAnimatedExtentPx(collapsedExtent + delta * p)
        val foldOffset = -delta * (1f - p)
        val contentSlide = -UiKit.dpF(service, 4f) * (1f - p)
        if (horizontal) {
            foldBtn?.translationX = foldOffset
            foldBtn?.translationY = 0f
            box.translationX = contentSlide
            box.translationY = 0f
        } else {
            foldBtn?.translationY = foldOffset
            foldBtn?.translationX = 0f
            box.translationY = contentSlide
            box.translationX = 0f
        }
        box.alpha = ((p - 0.14f) / 0.86f).coerceIn(0f, 1f)
    }

    private fun startGpuCollapseAnimator(
        fromProgress: Float,
        toProgress: Float,
        fullExtent: Float,
        delta: Float,
        horizontal: Boolean,
        baseDurationMs: Long
    ) {
        val distance = abs(toProgress - fromProgress)
        val durationMs = (baseDurationMs * distance).roundToInt().toLong().coerceIn(75L, baseDurationMs)
        collapseAnimating = true
        val anim = ValueAnimator.ofFloat(fromProgress, toProgress).apply {
            duration = durationMs
            interpolator = AppleMotion.appleCurve()
            addUpdateListener { va ->
                if (controlBarView == null || isShutDown) return@addUpdateListener
                applyCollapseFrame(va.animatedValue as Float, fullExtent, delta, horizontal)
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }
                override fun onAnimationEnd(animation: Animator) {
                    if (collapseAnimator === animation) {
                        collapseAnimator = null
                    }
                    collapseAnimating = false
                    if (cancelled || controlBarView == null || isShutDown) return
                    collapseProgress = toProgress
                    resetCollapseTransforms()
                    if (toProgress <= 0f && panelCollapsed) {
                        middleToolsContainer?.visibility = View.GONE
                        val v = controlBarView
                        val lp = controlBarParams
                        if (v != null && lp != null) safeUpdate(v, lp)
                    }
                }
            })
        }
        collapseAnimator = anim
        anim.start()
    }

    private fun setPanelCollapsed(collapsed: Boolean) {
        val targetChanged = panelCollapsed != collapsed
        panelCollapsed = collapsed
        foldBtn?.updateVisual(
            icon = foldToggleIcon(collapsed),
            text = if (collapsed) "展开" else "折叠"
        )
        val rail = controlBarRail ?: return
        val box = middleToolsContainer ?: return
        if (!targetChanged && !collapseAnimating && pendingExpandPreDraw == null) {
            return
        }
        cancelBarEntranceAnimation(snapToVisible = true)

        // Reduced motion: instant zero-jank switch with single WindowManager update
        if (AppleMotion.isReducedMotion(service)) {
            cancelCollapseAnimation(resetVisuals = true)
            collapseProgress = if (collapsed) 0f else 1f
            box.visibility = if (collapsed) View.GONE else View.VISIBLE
            val v = controlBarView
            val lp = controlBarParams
            if (v != null && lp != null) {
                if (collapsed) safeUpdate(v, lp) else clampControlBarPosition(v, lp, collapsed = false)
            }
            return
        }

        val horizontal = railHorizontalMode
        if (collapsed) {
            cancelCollapseAnimation(resetVisuals = false)
            if (box.visibility != View.VISIBLE) {
                collapseProgress = 0f
                resetCollapseTransforms()
                return
            }
            val fullExtent = (if (horizontal) rail.width else rail.height).toFloat()
            val delta = (if (horizontal) box.width else box.height).toFloat()
            if (fullExtent <= 1f || delta <= 1f) {
                collapseProgress = 0f
                resetCollapseTransforms()
                box.visibility = View.GONE
                val v = controlBarView
                val lp = controlBarParams
                if (v != null && lp != null) safeUpdate(v, lp)
                return
            }
            val startP = collapseProgress.coerceIn(0f, 1f)
            startGpuCollapseAnimator(
                fromProgress = startP,
                toProgress = 0f,
                fullExtent = fullExtent,
                delta = delta,
                horizontal = horizontal,
                baseDurationMs = 175L
            )
        } else {
            // Expanding: if interrupting an active collapse, box is already VISIBLE — reverse smoothly in-place!
            if (box.visibility == View.VISIBLE && rail.width > 0 && rail.height > 0) {
                cancelCollapseAnimation(resetVisuals = false)
                val fullExtent = (if (horizontal) rail.width else rail.height).toFloat()
                val delta = (if (horizontal) box.width else box.height).toFloat()
                if (delta <= 1f) {
                    collapseProgress = 1f
                    resetCollapseTransforms()
                } else {
                    startGpuCollapseAnimator(
                        fromProgress = collapseProgress.coerceIn(0f, 1f),
                        toProgress = 1f,
                        fullExtent = fullExtent,
                        delta = delta,
                        horizontal = horizontal,
                        baseDurationMs = 195L
                    )
                }
                return
            }

            // Expanding from settled collapsed state: resize WindowManager ONCE, then GPU-animate on first PreDraw
            cancelCollapseAnimation(resetVisuals = true)
            collapseProgress = 0f
            box.alpha = 0f
            box.visibility = View.VISIBLE
            val v = controlBarView
            val lp = controlBarParams
            if (v != null && lp != null) {
                clampControlBarPosition(v, lp, collapsed = false)
            }
            val listener = object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    if (rail.viewTreeObserver.isAlive) {
                        rail.viewTreeObserver.removeOnPreDrawListener(this)
                    }
                    if (pendingExpandPreDraw === this) {
                        pendingExpandPreDraw = null
                    }
                    if (panelCollapsed || controlBarView == null || isShutDown) {
                        return true
                    }
                    val fullExtent = (if (horizontal) rail.width else rail.height).toFloat()
                    val delta = (if (horizontal) box.width else box.height).toFloat()
                    if (fullExtent <= 1f || delta <= 1f) {
                        collapseProgress = 1f
                        resetCollapseTransforms()
                        return true
                    }
                    applyCollapseFrame(0f, fullExtent, delta, horizontal)
                    startGpuCollapseAnimator(
                        fromProgress = 0f,
                        toProgress = 1f,
                        fullExtent = fullExtent,
                        delta = delta,
                        horizontal = horizontal,
                        baseDurationMs = 195L
                    )
                    return true
                }
            }
            pendingExpandPreDraw = listener
            rail.viewTreeObserver.addOnPreDrawListener(listener)
        }
    }

    private fun updateControlBarUi() {
        if (!running && !paused) {
            playStopBtn?.updateVisual(
                icon = SidebarIconType.PLAY,
                text = "启动",
                bgColor = UiKit.ACCENT_GREEN,
                iColor = Color.WHITE,
                tColor = Color.WHITE
            )
        } else if (paused) {
            playStopBtn?.updateVisual(
                icon = SidebarIconType.PLAY,
                text = "继续",
                bgColor = UiKit.ACCENT_AMBER,
                iColor = Color.WHITE,
                tColor = Color.WHITE
            )
        }
        stopResetBtn?.visibility = if (paused) View.VISIBLE else View.GONE
        val lockedAlpha = if (running || paused) 0.42f else 1f
        for (btn in editLockedButtons) {
            if (btn.alpha != lockedAlpha) btn.alpha = lockedAlpha
        }
        hideBtn?.updateVisual(
            icon = if (markersVisible) SidebarIconType.HIDE_TARGETS else SidebarIconType.SHOW_TARGETS,
            text = if (markersVisible) "隐藏" else "显示"
        )
        foldBtn?.updateVisual(
            icon = foldToggleIcon(panelCollapsed),
            text = if (panelCollapsed) "展开" else "折叠"
        )
    }

    private fun showCompactOverlayDialog(
        title: String,
        bodyContent: View,
        positiveLabel: String? = null,
        onPositive: (() -> Boolean)? = null,
        neutralLabel: String? = null,
        neutralBgColor: Int = 0xFF7F1D1D.toInt(),
        onNeutral: (() -> Unit)? = null,
        neutralAutoDismiss: Boolean = true,
        negativeLabel: String = "取消",
        landscapeWidthFraction: Float = 0.58f,
        landscapeMaxWidthDp: Int = 540
    ): Dialog? {
        val ctx = ContextThemeWrapper(uiContext(), android.R.style.Theme_DeviceDefault_Dialog)
        val (sw, sh) = TaskStore.screenSize(service)
        val isLandscape = sw > sh

        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            isFocusableInTouchMode = true
            background = UiKit.roundedBg(
                0xF5111B2E.toInt(),
                UiKit.dpF(ctx, 22f),
                UiKit.dp(ctx, 1),
                0x30FFFFFF
            )
            val padH = UiKit.dp(ctx, if (isLandscape) 16 else 18)
            val padV = UiKit.dp(ctx, if (isLandscape) 12 else 16)
            setPadding(padH, padV, padH, padV)
        }

        var dialogRef: Dialog? = null

        val headerRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, UiKit.dp(ctx, if (isLandscape) 6 else 10))
        }
        val titleTv = TextView(ctx).apply {
            text = title
            textSize = if (isLandscape) 14.5f else 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(UiKit.TEXT_PRIMARY)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val closeX = TextView(ctx).apply {
            text = "✕"
            textSize = 14f
            setTextColor(UiKit.TEXT_SECONDARY)
            gravity = Gravity.CENTER
            setPadding(UiKit.dp(ctx, 8), UiKit.dp(ctx, 2), UiKit.dp(ctx, 4), UiKit.dp(ctx, 2))
            UiKit.attachPressBounce(this, pressedScale = 0.88f)
            setOnClickListener { dialogRef?.dismiss() }
        }
        headerRow.addView(titleTv)
        headerRow.addView(closeX)
        card.addView(headerRow)

        val maxScrollH = if (isLandscape) {
            (sh * 0.56f).toInt().coerceAtLeast(UiKit.dp(ctx, 150))
        } else {
            (sh * 0.56f).toInt().coerceAtLeast(UiKit.dp(ctx, 240))
        }
        val scroll = UiKit.MaxHeightScrollView(ctx, maxScrollH).apply {
            isVerticalScrollBarEnabled = true
            addView(bodyContent)
        }
        card.addView(scroll)

        val footer = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setPadding(0, UiKit.dp(ctx, if (isLandscape) 8 else 12), 0, 0)
        }
        if (neutralLabel != null && onNeutral != null) {
            val neutralBtn = UiKit.makePillButton(ctx, neutralLabel, neutralBgColor, Color.WHITE, 12f, 12, 6) {
                onNeutral()
                if (neutralAutoDismiss) dialogRef?.dismiss()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = UiKit.dp(ctx, 8) }
            }
            footer.addView(neutralBtn)
        }
        val spacer = View(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }
        footer.addView(spacer)
        val cancelBtn = UiKit.makePillButton(ctx, negativeLabel, UiKit.BG_SURFACE, UiKit.TEXT_PRIMARY, 12f, 14, 6) {
            dialogRef?.dismiss()
        }
        footer.addView(cancelBtn)
        if (positiveLabel != null && onPositive != null) {
            val okBtn = UiKit.makePillButton(ctx, positiveLabel, UiKit.ACCENT_BLUE, Color.WHITE, 12f, 16, 6) {
                if (onPositive()) {
                    dialogRef?.dismiss()
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = UiKit.dp(ctx, 8) }
            }
            footer.addView(okBtn)
        }
        card.addView(footer)

        dismissActiveDialog()
        val dialog = Dialog(ctx).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(card)
            setCanceledOnTouchOutside(true)
        }
        dialogRef = dialog
        activeDialog = dialog
        dialog.setOnDismissListener {
            if (activeDialog === dialog) activeDialog = null
        }

        val targetW = if (isLandscape) {
            (sw * landscapeWidthFraction).toInt().coerceIn(
                UiKit.dp(ctx, 320).coerceAtMost((sw * 0.90f).toInt()),
                UiKit.dp(ctx, landscapeMaxWidthDp).coerceAtMost((sw * 0.86f).toInt())
            )
        } else {
            (sw * 0.88f).toInt().coerceAtMost(UiKit.dp(ctx, 400))
        }

        dialog.window?.apply {
            setType(dialogOverlayType())
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN or
                    WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            )
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.30f)
        }
        val shown = runCatching { dialog.show() }.onFailure { e ->
            Log.w(TAG, "showCompactOverlayDialog failed: ${e.javaClass.simpleName}: ${e.message}")
            if (activeDialog === dialog) activeDialog = null
        }.isSuccess
        if (!shown) return null
        dialog.window?.apply {
            clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
            setLayout(targetW, WindowManager.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.CENTER)
        }
        AppleMotion.animateOverlaySheetEnter(card)
        card.requestFocus()
        return dialog
    }

    private fun showQuickSettingsDialog() {
        var activeTask = currentTask ?: return
        val ctx = ContextThemeWrapper(uiContext(), android.R.style.Theme_DeviceDefault_Dialog_Alert)
        val (sw, sh) = TaskStore.screenSize(service)
        val isLandscape = sw > sh

        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
        }

        // 0. Merged current scheme bar + inline expandable scheme switcher (never dismisses Quick Settings)
        val schemeRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiKit.roundedBg(0xFF1E293B.toInt(), UiKit.dpF(ctx, 12f), strokeColor = 0x33FFFFFF, strokeWidthPx = 1)
            setPadding(
                UiKit.dp(ctx, 12),
                UiKit.dp(ctx, if (isLandscape) 7 else 9),
                UiKit.dp(ctx, 10),
                UiKit.dp(ctx, if (isLandscape) 7 else 9)
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = UiKit.dp(ctx, if (isLandscape) 8 else 10) }
        }
        val schemeInfoCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val schemeNameTv = TextView(ctx).apply {
            textSize = if (isLandscape) 13f else 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val schemeSubTv = TextView(ctx).apply {
            textSize = 11f
            setTextColor(0xFF94A3B8.toInt())
        }
        schemeInfoCol.addView(schemeNameTv)
        schemeInfoCol.addView(schemeSubTv)
        val switchPlanPill = UiKit.makePillButton(
            ctx,
            "切换方案 ▾",
            UiKit.ACCENT_BLUE,
            Color.WHITE,
            11.5f,
            10,
            6
        ) {}
        schemeRow.addView(schemeInfoCol)
        schemeRow.addView(switchPlanPill)
        container.addView(schemeRow)

        val schemeListPanel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = UiKit.dp(ctx, 4) }
        }
        container.addView(schemeListPanel)

        val settingsFormGroup = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
        }

        val initialSettings = TaskStore.loadSettings(service)
        lateinit var interval: QuickInterval
        var suppressingFormWatchers = false

        // 1. 循环轮数 (0=无限) — exclusively modifies current scheme's loopCount
        val (rLoop, etLoop) = UiKit.makeNumberInputRow(
            ctx,
            if (isLandscape) "循环轮数 (0=无限)" else "方案循环轮数 (0=无限)",
            activeTask.loopCount.toString(),
            compact = isLandscape
        )
        // 2. 点击间隔 (ms) — exclusively modifies current scheme's steps (never overwrites main Settings defaults)
        val (rInt, etInt) = UiKit.makeNumberInputRow(
            ctx,
            "点击间隔 (ms)",
            "",
            compact = isLandscape
        )

        // Allow enough room for the range instead of truncating the mixed hint.
        (etInt.layoutParams as LinearLayout.LayoutParams).weight = 2f
        val overrideAll = Switch(ctx).apply {
            textSize = 13f
            setTextColor(UiKit.TEXT_PRIMARY)
            minimumHeight = UiKit.dp(ctx, 36)
        }
        val warning = TextView(ctx).apply {
            textSize = 12f
            setTextColor(0xFFFBBF24.toInt())
            typeface = Typeface.DEFAULT_BOLD
        }
        fun refreshWarning() {
            val show = interval.mixed && overrideAll.isChecked
            warning.visibility = if (show) View.VISIBLE else View.GONE
            if (!show) return
            val value = etInt.text.toString().trim().toLongOrNull()
            warning.text = if (value != null && value in InputBounds.MIN_INTERVAL_MS..InputBounds.MAX_INTERVAL_MS) {
                "保存后将把全部 ${activeTask.actions.size} 步（原 ${interval.range} ms）统一为 $value ms"
            } else {
                "请输入 ${InputBounds.MIN_INTERVAL_MS}–${InputBounds.MAX_INTERVAL_MS} ms 的统一间隔"
            }
        }
        overrideAll.setOnCheckedChangeListener { _, checked ->
            if (!suppressingFormWatchers) {
                if (!checked) etInt.text.clear()
                refreshWarning()
            }
        }

        val quickSpeedRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, UiKit.dp(ctx, 4), 0, UiKit.dp(ctx, if (isLandscape) 6 else 8))
        }
        val speedChips = mutableListOf<Pair<android.widget.Button, Long>>()
        fun updateSpeedChipHighlights() {
            val curMs = etInt.text.toString().trim().toLongOrNull()
            for ((btn, ms) in speedChips) {
                val active = curMs == ms
                btn.background = UiKit.roundedBg(if (active) UiKit.ACCENT_BLUE else UiKit.BG_SURFACE, UiKit.dpF(ctx, 10f))
                btn.setTextColor(if (active) Color.WHITE else 0xFFCBD5E1.toInt())
            }
        }
        listOf("20ms" to 20L, "50ms" to 50L, "100ms" to 100L, "200ms" to 200L, "500ms" to 500L)
            .forEachIndexed { idx, (label, ms) ->
                val chip = UiKit.makePillButton(ctx, label, UiKit.BG_SURFACE, 0xFFCBD5E1.toInt(), 11f, 4, 4) {
                    etInt.setText(ms.toString())
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (idx > 0) marginStart = UiKit.dp(ctx, 4)
                    }
                }
                speedChips.add(chip to ms)
                quickSpeedRow.addView(chip)
            }
        etInt.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (suppressingFormWatchers) return
                if (interval.mixed && !s.isNullOrBlank()) overrideAll.isChecked = true
                refreshWarning()
                updateSpeedChipHighlights()
            }
        })

        // 3. 滑动修改坐标点大小 (pure visual appearance, live preview)
        var selectedMarkerSizeDp = initialSettings.markerSizeDp
        val markerSizeSlider = MarkerSizeControlView(
            context = ctx,
            initialSizeDp = initialSettings.markerSizeDp,
            darkMode = true,
            compact = true
        ) { newDp ->
            selectedMarkerSizeDp = newDp
            previewMarkerSize(newDp)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = UiKit.dp(ctx, if (isLandscape) 6 else 10) }
        }

        settingsFormGroup.addView(rLoop)
        settingsFormGroup.addView(rInt)
        settingsFormGroup.addView(quickSpeedRow)
        settingsFormGroup.addView(overrideAll)
        settingsFormGroup.addView(warning)
        settingsFormGroup.addView(markerSizeSlider)
        settingsFormGroup.addView(TextView(ctx).apply {
            text = "仅作用于当前方案（与「编辑方案」同步），不影响其他方案与主设置"
            textSize = 11f
            setTextColor(UiKit.TEXT_SECONDARY)
            setPadding(0, UiKit.dp(ctx, 8), 0, 0)
        })
        container.addView(settingsFormGroup)

        var planPickerExpanded = false

        fun updateSwitchPlanPillLabel() {
            val savedPlanCount = TaskStore.loadTasks(service).size
            if (planPickerExpanded) {
                switchPlanPill.text = "收起 ▴"
                switchPlanPill.background = UiKit.roundedBg(0xFF334155.toInt(), UiKit.dpF(ctx, 99f))
            } else {
                switchPlanPill.text = if (savedPlanCount > 0) "切换方案 ($savedPlanCount) ▾" else "切换方案 ▾"
                switchPlanPill.background = UiKit.roundedBg(UiKit.ACCENT_BLUE, UiKit.dpF(ctx, 99f))
            }
        }

        fun bindActiveTaskToForm() {
            val latestSettings = TaskStore.loadSettings(service)
            val distinctIntervals = activeTask.actions.map { it.intervalMs }.distinct()
            interval = QuickInterval(distinctIntervals, sessionQuickIntervalMs ?: latestSettings.defaultClickIntervalMs)

            schemeNameTv.text = activeTask.name
            schemeSubTv.text = if (isUnsavedDraft && activeTask.actions.isEmpty()) {
                "空白方案 · 0 个键位"
            } else {
                "当前方案 · ${activeTask.actions.size} 个键位"
            }

            suppressingFormWatchers = true
            etLoop.setText(activeTask.loopCount.toString())
            overrideAll.visibility = if (interval.mixed) View.VISIBLE else View.GONE
            overrideAll.text = "统一覆盖全部 ${activeTask.actions.size} 步间隔"
            overrideAll.isChecked = false
            etInt.hint = if (interval.mixed) "各步不同（${interval.range}ms）" else ""
            etInt.setText(interval.initialMs?.toString().orEmpty())
            refreshWarning()
            suppressingFormWatchers = false
            updateSpeedChipHighlights()
            updateSwitchPlanPillLabel()
        }

        fun hasPendingFormChanges(): Boolean {
            val loopChanged = etLoop.text.toString().trim() != activeTask.loopCount.toString()
            val intChanged = interval.shouldApply(etInt.text.toString(), overrideAll.isChecked)
            val sizeChanged = selectedMarkerSizeDp != TaskStore.loadSettings(service).markerSizeDp
            return loopChanged || intChanged || sizeChanged
        }

        fun applyQuickSettingsEdits(showSuccessToast: Boolean): Boolean {
            if (controlBarView == null || isShutDown) return true
            val loopParsed = InputBounds.parseClampedInt(etLoop.text.toString(), 0, InputBounds.MAX_LOOP_COUNT, activeTask.loopCount)
            if (loopParsed.invalid || loopParsed.overflowed) {
                Toast.makeText(
                    service,
                    "循环次数超出范围（支持 0~${InputBounds.MAX_LOOP_COUNT}，0 表示无限循环）",
                    Toast.LENGTH_SHORT
                ).show()
                return false
            }
            val rawInterval = etInt.text.toString()
            val shouldApplyInterval = interval.shouldApply(rawInterval, overrideAll.isChecked)
            if (shouldApplyInterval) {
                val value = rawInterval.trim().toLongOrNull()
                if (value == null || value !in InputBounds.MIN_INTERVAL_MS..InputBounds.MAX_INTERVAL_MS) {
                    Toast.makeText(service, "点击间隔超出范围（支持 ${InputBounds.MIN_INTERVAL_MS}~${InputBounds.MAX_INTERVAL_MS} ms）", Toast.LENGTH_SHORT).show()
                    return false
                }
                sessionQuickIntervalMs = value
                activeTask.actions.forEach { it.intervalMs = value }
            }
            if (shouldApplyInterval || loopParsed.value != activeTask.loopCount) {
                activeTask.loopCount = loopParsed.value
                commitOverlayEdit(activeTask)
                bindActiveTaskToForm()
            }

            // Only persist global visual markerSizeDp when the slider actually changed
            val latestSettings = TaskStore.loadSettings(service)
            val clampedSize = selectedMarkerSizeDp.coerceIn(MarkerSizeControlView.MIN_SIZE_DP, MarkerSizeControlView.MAX_SIZE_DP)
            if (clampedSize != latestSettings.markerSizeDp) {
                val newSettings = latestSettings.copy(markerSizeDp = clampedSize)
                TaskStore.saveSettings(service, newSettings)
                onSettingsUpdated(newSettings)
            }

            if (showSuccessToast) {
                val syncNote = if (shouldApplyInterval && activeTask.actions.isNotEmpty()) {
                    "（${activeTask.actions.size} 步间隔已更新为 ${interval.initialMs}ms）"
                } else ""
                Toast.makeText(service, "已更新当前方案$syncNote", Toast.LENGTH_SHORT).show()
            }
            return true
        }

        lateinit var setPlanPickerExpanded: (Boolean) -> Unit

        fun activateSchemeInPlace(selected: ClickTask) {
            if (controlBarView == null || isShutDown) return
            if (selected.id == activeTask.id) {
                setPlanPickerExpanded(false)
                return
            }
            val prepared = if (selected.refWidth > 0 && selected.refHeight > 0 &&
                (selected.refWidth != sw || selected.refHeight != sh) &&
                (selected.refWidth > selected.refHeight) == (sw > sh)
            ) {
                selected.scaledTo(sw, sh)
            } else {
                selected.deepCopy()
            }
            val orientMismatch = selected.refWidth > 0 && selected.refHeight > 0 &&
                selected.refWidth != selected.refHeight &&
                (selected.refWidth > selected.refHeight) != (sw > sh)
            TaskStore.setActiveTaskId(service, prepared.id)
            currentTask = prepared
            activeTask = prepared
            sessionQuickIntervalMs = null
            isUnsavedDraft = false
            startedAsBlankDraft = false
            pendingExternalTask = null
            markersVisible = true
            markersSuppressedForDialog = true
            rebuildMarkers()
            updateControlBarUi()
            onOverlayStateChanged()
            bindActiveTaskToForm()
            setPlanPickerExpanded(false)
            if (orientMismatch) {
                val orientLabel = if (selected.refWidth > selected.refHeight) "横屏" else "竖屏"
                Toast.makeText(service, "注意：该方案为${orientLabel}键位", Toast.LENGTH_SHORT).show()
            }
        }

        fun rebuildInlinePlanList() {
            schemeListPanel.removeAllViews()
            val tasks = TaskStore.loadTasks(service)
            val curId = activeTask.id
            if (tasks.isEmpty()) {
                schemeListPanel.addView(TextView(ctx).apply {
                    text = "暂无已保存方案，点击下方「＋ 空白方案」开始布点"
                    textSize = 12.5f
                    setTextColor(0xFF94A3B8.toInt())
                    gravity = Gravity.CENTER
                    setPadding(0, UiKit.dp(ctx, 14), 0, UiKit.dp(ctx, 14))
                })
            } else {
                tasks.forEachIndexed { idx, t ->
                    val isCurrent = t.id == curId
                    val itemCard = LinearLayout(ctx).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        background = UiKit.roundedBg(
                            if (isCurrent) 0xFF172947.toInt() else 0xFF1A263C.toInt(),
                            UiKit.dpF(ctx, 12f),
                            UiKit.dp(ctx, 1),
                            if (isCurrent) 0xFF38BDF8.toInt() else 0x22FFFFFF
                        )
                        val ph = UiKit.dp(ctx, 11)
                        val pv = UiKit.dp(ctx, if (isLandscape) 7 else 9)
                        setPadding(ph, pv, ph, pv)
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply {
                            if (idx > 0) topMargin = UiKit.dp(ctx, 6)
                        }
                        UiKit.attachPressBounce(this, pressedScale = 0.97f)
                        setOnClickListener { activateSchemeInPlace(t) }
                    }

                    val infoCol = LinearLayout(ctx).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    val titleRow = LinearLayout(ctx).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    titleRow.addView(TextView(ctx).apply {
                        text = t.name
                        textSize = if (isLandscape) 12.5f else 13.5f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(Color.WHITE)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    })
                    if (isCurrent) {
                        titleRow.addView(TextView(ctx).apply {
                            text = "当前"
                            textSize = 10f
                            typeface = Typeface.DEFAULT_BOLD
                            setTextColor(0xFF38BDF8.toInt())
                            background = UiKit.roundedBg(0x2838BDF8, UiKit.dpF(ctx, 99f))
                            setPadding(UiKit.dp(ctx, 6), UiKit.dp(ctx, 1), UiKit.dp(ctx, 6), UiKit.dp(ctx, 1))
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply { marginStart = UiKit.dp(ctx, 6) }
                        })
                    }
                    val perLoopClicks = t.actions.sumOf { it.repeatCount.coerceAtLeast(1).toLong() }
                    val loopLabel = when {
                        t.loopCount == 0 -> "无限循环"
                        perLoopClicks > 0L -> "循环 ${t.loopCount} 轮（共 ${perLoopClicks * t.loopCount} 次）"
                        else -> "循环 ${t.loopCount} 轮"
                    }
                    val orientHint = when {
                        t.refWidth <= 0 || t.refHeight <= 0 -> ""
                        t.refWidth > t.refHeight -> " · 横屏"
                        else -> " · 竖屏"
                    }
                    infoCol.addView(titleRow)
                    infoCol.addView(TextView(ctx).apply {
                        text = "${t.actions.size} 个键位 · $loopLabel$orientHint"
                        textSize = 11f
                        setTextColor(0xFF94A3B8.toInt())
                        setPadding(0, UiKit.dp(ctx, 2), 0, 0)
                    })

                    val actionPill = TextView(ctx).apply {
                        text = if (isCurrent) "已选中" else "切换"
                        textSize = 11f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(if (isCurrent) 0xFF38BDF8.toInt() else Color.WHITE)
                        background = UiKit.roundedBg(
                            if (isCurrent) 0x2238BDF8 else UiKit.ACCENT_BLUE,
                            UiKit.dpF(ctx, 9f)
                        )
                        setPadding(UiKit.dp(ctx, 10), UiKit.dp(ctx, 4), UiKit.dp(ctx, 10), UiKit.dp(ctx, 4))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { marginStart = UiKit.dp(ctx, 8) }
                    }

                    itemCard.addView(infoCol)
                    itemCard.addView(actionPill)
                    schemeListPanel.addView(itemCard)
                }
            }

            val blankBtn = UiKit.makePillButton(ctx, "＋ 空白方案", 0xFF0F766E.toInt(), Color.WHITE, 12f, 12, 8) {
                if (controlBarView == null || isShutDown) return@makePillButton
                val latestSettings = TaskStore.loadSettings(service)
                val ts = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
                val blank = ClickTask(
                    name = "新方案 $ts",
                    loopCount = latestSettings.defaultLoopCount,
                    refWidth = sw,
                    refHeight = sh
                )
                currentTask = blank
                activeTask = blank
                sessionQuickIntervalMs = null
                isUnsavedDraft = true
                startedAsBlankDraft = true
                pendingExternalTask = null
                markersVisible = true
                markersSuppressedForDialog = true
                rebuildMarkers()
                updateControlBarUi()
                onOverlayStateChanged()
                bindActiveTaskToForm()
                setPlanPickerExpanded(false)
                Toast.makeText(service, "已进入空白方案，关闭后点「添加」布点", Toast.LENGTH_SHORT).show()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = UiKit.dp(ctx, 8) }
            }
            schemeListPanel.addView(blankBtn)
        }

        setPlanPickerExpanded = { expanded ->
            planPickerExpanded = expanded
            if (expanded) {
                rebuildInlinePlanList()
                schemeListPanel.visibility = View.VISIBLE
                settingsFormGroup.visibility = View.GONE
                AppleMotion.animateInlineReveal(schemeListPanel, fromOffsetDp = 6f)
            } else {
                schemeListPanel.visibility = View.GONE
                settingsFormGroup.visibility = View.VISIBLE
                AppleMotion.animateInlineReveal(settingsFormGroup, fromOffsetDp = 6f)
            }
            (container.parent as? android.widget.ScrollView)?.scrollTo(0, 0)
            updateSwitchPlanPillLabel()
        }

        bindActiveTaskToForm()

        var quickDlg: Dialog? = null
        quickDlg = showCompactOverlayDialog(
            title = "快捷设置",
            bodyContent = container,
            positiveLabel = "保存",
            onPositive = { applyQuickSettingsEdits(showSuccessToast = true) },
            neutralLabel = "编辑方案",
            neutralBgColor = 0xFF1E3A5F.toInt(),
            neutralAutoDismiss = false,
            onNeutral = {
                if (controlBarView == null || isShutDown) {
                    quickDlg?.dismiss()
                    return@showCompactOverlayDialog
                }
                if (isUnsavedDraft && activeTask.actions.isEmpty()) {
                    Toast.makeText(service, "当前为空白方案，请先添加键位后再进入详细编辑", Toast.LENGTH_SHORT).show()
                    quickDlg?.dismiss()
                    return@showCompactOverlayDialog
                }
                if (!applyQuickSettingsEdits(showSuccessToast = false)) {
                    return@showCompactOverlayDialog
                }
                quickDlg?.dismiss()
                val intent = android.content.Intent(service, com.pure.clicker.TaskEditorActivity::class.java).apply {
                    addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    putExtra(com.pure.clicker.TaskEditorActivity.EXTRA_TASK_ID, activeTask.id)
                }
                runCatching { service.startActivity(intent) }.onFailure {
                    Toast.makeText(service, "无法打开编辑方案页面", Toast.LENGTH_SHORT).show()
                }
            },
            landscapeWidthFraction = 0.56f,
            landscapeMaxWidthDp = 460
        )

        val togglePlanPicker: (View) -> Unit = {
            if (controlBarView == null || isShutDown) {
                quickDlg?.dismiss()
            } else if (!planPickerExpanded) {
                if (!hasPendingFormChanges() || applyQuickSettingsEdits(showSuccessToast = false)) {
                    setPlanPickerExpanded(true)
                }
            } else {
                setPlanPickerExpanded(false)
            }
        }
        schemeRow.setOnClickListener(togglePlanPicker)
        switchPlanPill.setOnClickListener(togglePlanPicker)

        quickDlg?.setOnDismissListener {
            if (activeDialog === quickDlg) activeDialog = null
            if (markersSuppressedForDialog) {
                markersSuppressedForDialog = false
                if (controlBarView != null && !isShutDown) {
                    applyMarkerVisibility()
                }
            }
            if (controlBarView != null && !isShutDown) {
                val savedSize = TaskStore.loadSettings(service).markerSizeDp
                if (appliedMarkerSizeDp != savedSize && !running) {
                    resizePointMarkersInPlace(savedSize)
                }
            }
        }
    }

    private fun removeMarkers() {
        for (m in markers) safeRemove(m.view)
        markers.clear()
        swipeLinesView?.updateSegments(emptyList())
    }

    private fun applyMarkerVisibility() {
        val showMarkers = markersVisible && !temporarilyHidden && !markersSuppressedForDialog
        val vis = if (showMarkers) View.VISIBLE else View.GONE
        for (m in markers) m.view.visibility = vis
        swipeLinesView?.visibility = if (!running && showMarkers && hasSwipeAction()) View.VISIBLE else View.GONE
    }

    private fun rebuildMarkers(overrideSizeDp: Int? = null) {
        removeMarkers()
        // Hard invariant: never attach floating target markers unless the floating sidebar is actively open
        if (controlBarView == null || isShutDown) return
        val task = currentTask ?: return
        val settings = TaskStore.loadSettings(service)
        val sizeDp = (overrideSizeDp ?: settings.markerSizeDp).coerceIn(
            MarkerSizeControlView.MIN_SIZE_DP,
            MarkerSizeControlView.MAX_SIZE_DP
        )
        appliedMarkerSizeDp = sizeDp
        val sizePx = UiKit.dp(service, sizeDp)

        task.actions.forEachIndexed { idx, action ->
            val stepNum = idx + 1
            when (action.type) {
                ActionType.SINGLE_CLICK, ActionType.DOUBLE_CLICK, ActionType.LONG_PRESS -> {
                    val label = if (action.type == ActionType.SINGLE_CLICK) "$stepNum"
                    else "$stepNum${action.type.shortTag}"
                    addPointMarker(idx, label, action.type.colorHex, sizePx,
                        getPos = {
                            val a = currentTask?.actions?.getOrNull(idx) ?: action
                            a.x to a.y
                        },
                        setPos = { nx, ny ->
                            val a = currentTask?.actions?.getOrNull(idx) ?: return@addPointMarker
                            a.x = nx
                            a.y = ny
                        }
                    )
                }
                ActionType.AREA_CLICK -> {
                    val wPx = action.areaWidth.roundToInt().coerceIn(InputBounds.MIN_AREA_PX, InputBounds.MAX_AREA_PX)
                    val hPx = action.areaHeight.roundToInt().coerceIn(InputBounds.MIN_AREA_PX, InputBounds.MAX_AREA_PX)
                    val cfg = computeMarkerWindowConfig(isRunning = running, isPaused = paused, overlayType = overlayType())
                    val view = AreaTargetView(service, "${stepNum}区域", action.type.colorHex).apply {
                        alpha = cfg.alpha
                        if (markersSuppressedForDialog || !markersVisible || temporarilyHidden) {
                            visibility = View.GONE
                        }
                    }
                    val lp = baseScreenParams(wPx, hPx, touchable = cfg.touchable).apply {
                        flags = cfg.flags
                        alpha = cfg.alpha
                        x = (action.x - wPx / 2f).roundToInt()
                        y = (action.y - hPx / 2f).roundToInt()
                    }
                    makeMarkerDraggable(view, lp, wPx, hPx,
                        onMoved = { cx, cy ->
                            val a = currentTask?.actions?.getOrNull(idx) ?: return@makeMarkerDraggable
                            a.x = cx
                            a.y = cy
                        },
                        onMoveFinished = {
                            currentTask?.let { commitOverlayEdit(it) }
                        },
                        onTap = {
                            val a = currentTask?.actions?.getOrNull(idx) ?: return@makeMarkerDraggable
                            showActionEditDialog(idx, a)
                        }
                    )
                    if (safeAdd(view, lp)) {
                        markers.add(AttachedMarker(view, lp))
                    }
                }
                ActionType.MULTI_TOUCH -> {
                    if (action.multiPoints.isEmpty()) {
                        action.multiPoints.add(Point2D(action.x - 90f, action.y))
                        action.multiPoints.add(Point2D(action.x + 90f, action.y))
                    }
                    action.multiPoints.forEachIndexed { pIdx, pt ->
                        addPointMarker(idx, "$stepNum-${pIdx + 1}", action.type.colorHex, sizePx,
                            getPos = {
                                val p = currentTask?.actions?.getOrNull(idx)?.multiPoints?.getOrNull(pIdx) ?: pt
                                p.x to p.y
                            },
                            setPos = { nx, ny ->
                                val p = currentTask?.actions?.getOrNull(idx)?.multiPoints?.getOrNull(pIdx) ?: return@addPointMarker
                                p.x = nx
                                p.y = ny
                            }
                        )
                    }
                }
                ActionType.SWIPE -> {
                    addPointMarker(idx, "${stepNum}起", action.type.colorHex, sizePx,
                        getPos = {
                            val a = currentTask?.actions?.getOrNull(idx) ?: action
                            a.x to a.y
                        },
                        setPos = { nx, ny ->
                            val a = currentTask?.actions?.getOrNull(idx) ?: return@addPointMarker
                            a.x = nx
                            a.y = ny
                            refreshSwipeLines()
                        }
                    )
                    addPointMarker(idx, "${stepNum}终", 0xFF0EA5E9.toInt(), sizePx,
                        getPos = {
                            val a = currentTask?.actions?.getOrNull(idx) ?: action
                            a.endX to a.endY
                        },
                        setPos = { nx, ny ->
                            val a = currentTask?.actions?.getOrNull(idx) ?: return@addPointMarker
                            a.endX = nx
                            a.endY = ny
                            refreshSwipeLines()
                        }
                    )
                }
                ActionType.GLOBAL_BACK, ActionType.GLOBAL_HOME -> {
                    // Render a lightweight draggable badge so users can see, reorder/edit delay & interval, or delete global steps in-overlay.
                    // Note: ActionType.needsMarker stays false so rotation bounds validation never blocks system Back/Home actions.
                    val (swNow, shNow) = TaskStore.screenSize(service)
                    val marginX = (sizePx * 0.75f).coerceAtLeast(48f)
                    val marginY = (sizePx * 0.75f).coerceAtLeast(48f)
                    addPointMarker(idx, "${stepNum}${action.type.shortTag}", action.type.colorHex, sizePx,
                        getPos = {
                            val a = currentTask?.actions?.getOrNull(idx) ?: action
                            val bx = a.x.coerceIn(marginX, (swNow - marginX).coerceAtLeast(marginX))
                            val by = a.y.coerceIn(marginY, (shNow - marginY).coerceAtLeast(marginY))
                            bx to by
                        },
                        setPos = { nx, ny ->
                            val a = currentTask?.actions?.getOrNull(idx) ?: return@addPointMarker
                            a.x = nx
                            a.y = ny
                        }
                    )
                }
            }
        }
        refreshSwipeLines()
        applyMarkerVisibility()
        if (running) {
            val needTouch = TaskStore.loadSettings(service).showTouchIndicator
            if (needTouch && touchIndicatorView == null) ensureTouchIndicator()
            touchIndicatorView?.visibility = if (needTouch) View.VISIBLE else View.GONE
        }
    }

    private fun addPointMarker(
        actionIdx: Int,
        label: String,
        color: Int,
        sizePx: Int,
        getPos: () -> Pair<Float, Float>,
        setPos: (Float, Float) -> Unit
    ) {
        val (cx0, cy0) = getPos()
        val cfg = computeMarkerWindowConfig(isRunning = running, isPaused = paused, overlayType = overlayType())
        val view = TargetPointView(service, label, color, sizePx).apply {
            alpha = cfg.alpha
            if (markersSuppressedForDialog || !markersVisible || temporarilyHidden) {
                visibility = View.GONE
            }
        }
        val lp = baseScreenParams(sizePx, sizePx, touchable = cfg.touchable).apply {
            flags = cfg.flags
            alpha = cfg.alpha
            x = (cx0 - sizePx / 2f).roundToInt()
            y = (cy0 - sizePx / 2f).roundToInt()
        }
        makeMarkerDraggable(view, lp, sizePx, sizePx,
            onMoved = { cx, cy ->
                setPos(cx, cy)
            },
            onMoveFinished = {
                currentTask?.let { commitOverlayEdit(it) }
            },
            onTap = {
                val a = currentTask?.actions?.getOrNull(actionIdx) ?: return@makeMarkerDraggable
                showActionEditDialog(actionIdx, a)
            }
        )
        if (safeAdd(view, lp)) {
            markers.add(AttachedMarker(view, lp, getCenter = getPos))
        }
    }

    private fun refreshSwipeLines() {
        val task = currentTask ?: return
        val segs = task.actions
            .filter { it.type == ActionType.SWIPE }
            .map { SwipeLinesOverlayView.SwipeSegment(it.x, it.y, it.endX, it.endY, it.type.colorHex) }
        if (segs.isNotEmpty() && swipeLinesView == null) {
            ensureSwipeLinesOverlay()
        }
        swipeLinesView?.updateSegments(segs)
        swipeLinesView?.visibility = if (!running && markersVisible && !temporarilyHidden && segs.isNotEmpty()) View.VISIBLE else View.GONE
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun makeMarkerDraggable(
        view: View,
        lp: WindowManager.LayoutParams,
        wPx: Int,
        hPx: Int,
        onMoved: (Float, Float) -> Unit,
        onMoveFinished: () -> Unit,
        onTap: () -> Unit
    ) {
        var activePointerId = MotionEvent.INVALID_POINTER_ID
        var downRawX = 0f
        var downRawY = 0f
        var initX = 0
        var initY = 0
        var moved = false
        val slop = UiKit.dpF(service, 8f)

        view.setOnTouchListener { _, ev ->
            // Defense-in-depth: never open edit dialog or drag markers while engine is running/paused
            if (running || paused) return@setOnTouchListener false
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    activePointerId = ev.getPointerId(0)
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    initX = lp.x
                    initY = lp.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (activePointerId == MotionEvent.INVALID_POINTER_ID || ev.findPointerIndex(activePointerId) != 0) {
                        return@setOnTouchListener true
                    }
                    val dx = ev.rawX - downRawX
                    val dy = ev.rawY - downRawY
                    if (hypot(dx.toDouble(), dy.toDouble()) > slop) moved = true
                    if (moved) {
                        val (swNow, shNow) = TaskStore.screenSize(service)
                        val curW = if (lp.width > 0) lp.width else wPx
                        val curH = if (lp.height > 0) lp.height else hPx
                        val rawCx = initX + dx + curW / 2f
                        val rawCy = initY + dy + curH / 2f
                        val clamped = clampMarkerCenter(rawCx, rawCy, swNow, shNow)
                        lp.x = (clamped.x - curW / 2f).roundToInt()
                        lp.y = (clamped.y - curH / 2f).roundToInt()
                        safeUpdate(view, lp)
                        onMoved(clamped.x, clamped.y)
                    }
                    true
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    if (ev.getPointerId(ev.actionIndex) == activePointerId) {
                        activePointerId = MotionEvent.INVALID_POINTER_ID
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val wasActive = activePointerId != MotionEvent.INVALID_POINTER_ID
                    activePointerId = MotionEvent.INVALID_POINTER_ID
                    if (wasActive) {
                        if (moved) {
                            onMoveFinished()
                        } else if (ev.actionMasked == MotionEvent.ACTION_UP) {
                            onTap()
                        }
                    }
                    true
                }
                else -> false
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun makeDraggable(
        handle: View,
        target: View,
        lp: WindowManager.LayoutParams,
        onClick: (() -> Unit)?,
        onLongClick: (() -> Unit)? = null,
        triggerOnCancelWhenRunning: Boolean = false
    ) {
        var activePointerId = MotionEvent.INVALID_POINTER_ID
        var downRawX = 0f
        var downRawY = 0f
        var initX = 0
        var initY = 0
        var moved = false
        var longPressed = false
        val slop = UiKit.dpF(service, 8f)
        val longPressRunnable = Runnable {
            if (!moved && onLongClick != null) {
                longPressed = true
                (handle as? SidebarIconButton)?.setPressedVisual(false)
                handle.animate().cancel()
                val dur = AppleMotion.effectiveDuration(service, AppleMotion.DURATION_MICRO_MS)
                if (dur <= 0L) {
                    handle.scaleX = 1f
                    handle.scaleY = 1f
                    handle.alpha = 1f
                } else {
                    handle.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .alpha(1f)
                        .setDuration(dur)
                        .setInterpolator(AppleMotion.springInterpolator())
                        .start()
                }
                onLongClick.invoke()
            }
        }

        handle.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    activePointerId = ev.getPointerId(0)
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    initX = lp.x
                    initY = lp.y
                    moved = false
                    longPressed = false
                    if (onLongClick != null) {
                        mainHandler.removeCallbacks(longPressRunnable)
                        mainHandler.postDelayed(longPressRunnable, 520L)
                    }
                    if (onClick != null || onLongClick != null) {
                        (v as? SidebarIconButton)?.setPressedVisual(true)
                        v.animate().cancel()
                        if (AppleMotion.isReducedMotion(service)) {
                            v.alpha = 0.88f
                        } else {
                            v.animate()
                                .scaleX(0.96f)
                                .scaleY(0.96f)
                                .alpha(0.90f)
                                .setDuration(AppleMotion.DURATION_PRESS_DOWN_MS)
                                .setInterpolator(AppleMotion.appleCurve())
                                .start()
                        }
                    }
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (activePointerId == MotionEvent.INVALID_POINTER_ID || ev.findPointerIndex(activePointerId) != 0) {
                        return@setOnTouchListener true
                    }
                    val dx = ev.rawX - downRawX
                    val dy = ev.rawY - downRawY
                    if (abs(dx) > slop || abs(dy) > slop) {
                        if (!moved) {
                            moved = true
                            mainHandler.removeCallbacks(longPressRunnable)
                            if (onClick != null || onLongClick != null) {
                                (v as? SidebarIconButton)?.setPressedVisual(false)
                                v.animate().cancel()
                                val dur = AppleMotion.effectiveDuration(service, AppleMotion.DURATION_MICRO_MS)
                                if (dur <= 0L) {
                                    v.scaleX = 1f
                                    v.scaleY = 1f
                                    v.alpha = 1f
                                } else {
                                    v.animate()
                                        .scaleX(1f)
                                        .scaleY(1f)
                                        .alpha(1f)
                                        .setDuration(dur)
                                        .setInterpolator(AppleMotion.springInterpolator())
                                        .start()
                                }
                            }
                        }
                    }
                    if (moved) {
                        val (sw, sh) = TaskStore.screenSize(service)
                        val tw = target.width.coerceAtLeast(UiKit.dp(service, 44))
                        val th = target.height.coerceAtLeast(UiKit.dp(service, 44))
                        lp.x = (initX + dx).roundToInt().coerceIn(0, (sw - tw).coerceAtLeast(0))
                        lp.y = (initY + dy).roundToInt().coerceIn(0, (sh - th).coerceAtLeast(0))
                        safeUpdate(target, lp)
                    }
                    true
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    if (ev.getPointerId(ev.actionIndex) == activePointerId) {
                        activePointerId = MotionEvent.INVALID_POINTER_ID
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    activePointerId = MotionEvent.INVALID_POINTER_ID
                    mainHandler.removeCallbacks(longPressRunnable)
                    if (onClick != null || onLongClick != null) {
                        (v as? SidebarIconButton)?.setPressedVisual(false)
                        v.animate().cancel()
                        val dur = AppleMotion.effectiveDuration(service, AppleMotion.DURATION_MICRO_MS)
                        if (dur <= 0L) {
                            v.scaleX = 1f
                            v.scaleY = 1f
                            v.alpha = 1f
                        } else {
                            v.animate()
                                .scaleX(1f)
                                .scaleY(1f)
                                .alpha(1f)
                                .setDuration(dur)
                                .setInterpolator(AppleMotion.springInterpolator())
                                .start()
                        }
                    }
                    val tapCompleted = ev.actionMasked == MotionEvent.ACTION_UP ||
                        (triggerOnCancelWhenRunning && running && ev.actionMasked == MotionEvent.ACTION_CANCEL)
                    if (tapCompleted && !moved && !longPressed) {
                        onClick?.invoke()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun showAddActionPicker() {
        val task = currentTask ?: return
        val settings = TaskStore.loadSettings(service)
        val (sw, sh) = TaskStore.screenSize(service)
        val isLandscape = sw > sh
        val density = service.resources.displayMetrics.density
        val barLp = controlBarParams
        val barView = controlBarView
        val barLeft = barLp?.x ?: 0
        val barTop = barLp?.y ?: 0
        val spec = sidebarSpec(horizontal = isLandscape, compactVertical = !isLandscape && isCompactHeightDp(sh / density))
        val barW = if (barView != null && barView.width > 0) barView.width else UiKit.dp(service, spec.estimatedWidthDp(panelCollapsed, paused))
        val barH = if (barView != null && barView.height > 0) barView.height else UiKit.dp(service, spec.estimatedHeightDp(panelCollapsed, paused))
        val spawn = computeSpawnPoint(
            stepIndex = task.actions.size,
            sw = sw,
            sh = sh,
            barLeft = barLeft,
            barTop = barTop,
            barRight = if (barLp != null) barLeft + barW else 0,
            barBottom = if (barLp != null) barTop + barH else 0,
            density = density
        )
        val cx = spawn.x
        val cy = spawn.y

        val ctx = ContextThemeWrapper(uiContext(), android.R.style.Theme_DeviceDefault_Dialog_Alert)
        val container = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        var pickerDialog: Dialog? = null

        fun addType(type: ActionType) {
            if (controlBarView == null || isShutDown) {
                pickerDialog?.dismiss()
                return
            }
            if (task.actions.isEmpty()) {
                // Anchor reference resolution to the orientation where the user first places markers
                task.refWidth = sw
                task.refHeight = sh
            }
            val effectiveSettings = sessionQuickIntervalMs?.let { settings.copy(defaultClickIntervalMs = it) } ?: settings
            val action = ClickAction.createDefault(type, effectiveSettings, cx, cy, sw, sh)
            val wasHidden = !markersVisible
            markersVisible = true
            task.actions.add(action)
            commitOverlayEdit(task)
            rebuildMarkers()
            updateControlBarUi()
            if (wasHidden) {
                Toast.makeText(service, "已自动显示标点", Toast.LENGTH_SHORT).show()
            }
            pickerDialog?.dismiss()
        }

        val entries = ActionType.entries
        val colsCount = if (isLandscape) 2 else 1
        var i = 0
        while (i < entries.size) {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                if (i > 0) setPadding(0, UiKit.dp(ctx, 6), 0, 0)
            }
            for (c in 0 until colsCount) {
                val idx = i + c
                if (idx < entries.size) {
                    val type = entries[idx]
                    val btn = UiKit.makePillButton(ctx, type.label, UiKit.BG_SURFACE, UiKit.TEXT_PRIMARY, 12.5f, 10, 8) {
                        addType(type)
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (c > 0) marginStart = UiKit.dp(ctx, 8)
                        }
                    }
                    row.addView(btn)
                }
            }
            container.addView(row)
            i += colsCount
        }

        pickerDialog = showCompactOverlayDialog(
            title = "添加动作类型",
            bodyContent = container,
            landscapeWidthFraction = 0.46f,
            landscapeMaxWidthDp = 420
        )
    }

    private fun showActionEditDialog(index: Int, action: ClickAction) {
        val task = currentTask ?: return
        val ctx = ContextThemeWrapper(uiContext(), android.R.style.Theme_DeviceDefault_Dialog_Alert)
        val (sw, sh) = TaskStore.screenSize(service)
        val isLandscape = sw > sh
        val container = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

        val (rowRepeat, etRepeat) = UiKit.makeNumberInputRow(ctx, "本步次数 (单轮)", action.repeatCount.toString(), compact = isLandscape)
        val (rowInterval, etInterval) = UiKit.makeNumberInputRow(ctx, "间隔时间 (ms)", action.intervalMs.toString(), compact = isLandscape)
        val (rowPress, etPress) = UiKit.makeNumberInputRow(ctx, "按下/滑动 (ms)", action.pressDurationMs.toString(), compact = isLandscape)
        val (rowDelay, etDelay) = UiKit.makeNumberInputRow(ctx, "步前延迟 (ms)", action.delayBeforeMs.toString(), compact = isLandscape)

        var etAreaW: android.widget.EditText? = null
        var etAreaH: android.widget.EditText? = null
        var multiFingerCount = action.multiPoints.size.coerceIn(2, MAX_MULTI_TOUCH_FINGERS)
        val rows = mutableListOf<View>(rowRepeat, rowInterval)
        if (action.type.needsMarker) {
            rows.add(rowPress)
        }
        rows.add(rowDelay)
        if (action.type == ActionType.AREA_CLICK) {
            val (rw, ew) = UiKit.makeNumberInputRow(ctx, "区域宽度 (px)", action.areaWidth.toInt().toString(), compact = isLandscape)
            val (rh, eh) = UiKit.makeNumberInputRow(ctx, "区域高度 (px)", action.areaHeight.toInt().toString(), compact = isLandscape)
            etAreaW = ew
            etAreaH = eh
            rows.add(rw)
            rows.add(rh)
        }
        if (action.type == ActionType.MULTI_TOUCH) {
            val fingerRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                val pv = UiKit.dp(ctx, if (isLandscape) 4 else 6)
                setPadding(0, pv, 0, pv)
            }
            fingerRow.addView(TextView(ctx).apply {
                text = "并发手指数"
                textSize = if (isLandscape) 12f else 13f
                setTextColor(UiKit.TEXT_PRIMARY)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            val countTv = TextView(ctx).apply {
                text = "${multiFingerCount} 指"
                textSize = if (isLandscape) 12.5f else 13.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(0xFF38BDF8.toInt())
                gravity = Gravity.CENTER
                minWidth = UiKit.dp(ctx, 44)
            }
            val minusBtn = UiKit.makePillButton(ctx, "−", UiKit.BG_SURFACE, UiKit.TEXT_PRIMARY, 13f, 11, 4) {
                if (multiFingerCount > 2) {
                    multiFingerCount--
                    countTv.text = "${multiFingerCount} 指"
                }
            }
            val plusBtn = UiKit.makePillButton(ctx, "＋", UiKit.ACCENT_BLUE, Color.WHITE, 13f, 11, 4) {
                if (multiFingerCount < MAX_MULTI_TOUCH_FINGERS) {
                    multiFingerCount++
                    countTv.text = "${multiFingerCount} 指"
                }
            }
            fingerRow.addView(minusBtn)
            fingerRow.addView(countTv)
            fingerRow.addView(plusBtn)
            rows.add(fingerRow)
        }

        if (isLandscape) {
            val cols = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            val left = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val right = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = UiKit.dp(ctx, 14)
                }
            }
            rows.forEachIndexed { rIdx, rView ->
                if (rIdx % 2 == 0) left.addView(rView) else right.addView(rView)
            }
            cols.addView(left)
            cols.addView(right)
            container.addView(cols)
        } else {
            rows.forEach { container.addView(it) }
        }

        showCompactOverlayDialog(
            title = "编辑步骤 ${index + 1} · ${action.type.label}",
            bodyContent = container,
            positiveLabel = "保存",
            onPositive = {
                if (controlBarView == null || isShutDown) return@showCompactOverlayDialog true
                val repRaw = etRepeat.text.toString().trim()
                val repParsed = InputBounds.parseClampedInt(repRaw, 1, InputBounds.MAX_REPEAT_COUNT, action.repeatCount)
                if (repRaw == "0") {
                    Toast.makeText(service, "单步次数至少为 1；如需无限循环，请在「设置」里将方案循环次数设为 0", Toast.LENGTH_LONG).show()
                    return@showCompactOverlayDialog false
                }
                if (repParsed.invalid || repParsed.overflowed) {
                    Toast.makeText(service, "本步次数超出范围（支持 1~${InputBounds.MAX_REPEAT_COUNT}）", Toast.LENGTH_SHORT).show()
                    return@showCompactOverlayDialog false
                }
                val intParsed = InputBounds.parseClampedLong(etInterval.text.toString(), InputBounds.MIN_INTERVAL_MS, InputBounds.MAX_INTERVAL_MS, action.intervalMs)
                if (intParsed.invalid || intParsed.overflowed) {
                    Toast.makeText(service, "间隔时间超出范围（支持 ${InputBounds.MIN_INTERVAL_MS}~${InputBounds.MAX_INTERVAL_MS} ms）", Toast.LENGTH_SHORT).show()
                    return@showCompactOverlayDialog false
                }
                val (minPress, maxPress) = InputBounds.pressRangeFor(action.type)
                val pressParsed = InputBounds.parseClampedLong(etPress.text.toString(), minPress, maxPress, action.pressDurationMs)
                if (action.type.needsMarker && (pressParsed.invalid || pressParsed.overflowed)) {
                    Toast.makeText(service, "按下/滑动时长超出范围（支持 $minPress~$maxPress ms）", Toast.LENGTH_SHORT).show()
                    return@showCompactOverlayDialog false
                }
                val delayParsed = InputBounds.parseClampedLong(etDelay.text.toString(), 0L, InputBounds.MAX_DELAY_MS, action.delayBeforeMs)
                if (delayParsed.invalid || delayParsed.overflowed) {
                    Toast.makeText(service, "步前延迟超出范围（支持 0~${InputBounds.MAX_DELAY_MS} ms）", Toast.LENGTH_SHORT).show()
                    return@showCompactOverlayDialog false
                }
                if (action.type == ActionType.AREA_CLICK) {
                    val wParsed = InputBounds.parseClampedInt(etAreaW?.text?.toString().orEmpty(), InputBounds.MIN_AREA_PX, InputBounds.MAX_AREA_PX, action.areaWidth.toInt())
                    if (wParsed.invalid || wParsed.overflowed) {
                        Toast.makeText(service, "区域宽度超出范围（支持 ${InputBounds.MIN_AREA_PX}~${InputBounds.MAX_AREA_PX} px）", Toast.LENGTH_SHORT).show()
                        return@showCompactOverlayDialog false
                    }
                    val hParsed = InputBounds.parseClampedInt(etAreaH?.text?.toString().orEmpty(), InputBounds.MIN_AREA_PX, InputBounds.MAX_AREA_PX, action.areaHeight.toInt())
                    if (hParsed.invalid || hParsed.overflowed) {
                        Toast.makeText(service, "区域高度超出范围（支持 ${InputBounds.MIN_AREA_PX}~${InputBounds.MAX_AREA_PX} px）", Toast.LENGTH_SHORT).show()
                        return@showCompactOverlayDialog false
                    }
                    action.areaWidth = wParsed.value.toFloat()
                    action.areaHeight = hParsed.value.toFloat()
                }
                action.repeatCount = repParsed.value
                action.intervalMs = intParsed.value
                if (action.type.needsMarker) {
                    action.pressDurationMs = pressParsed.value
                }
                action.delayBeforeMs = delayParsed.value
                if (action.type == ActionType.MULTI_TOUCH) {
                    adjustMultiTouchFingerCount(action, multiFingerCount, sw, sh)
                }
                commitOverlayEdit(task)
                rebuildMarkers()
                true
            },
            neutralLabel = "删除此步",
            onNeutral = {
                if (controlBarView == null || isShutDown) return@showCompactOverlayDialog
                if (index in task.actions.indices) {
                    task.actions.removeAt(index)
                    commitOverlayEdit(task)
                    rebuildMarkers()
                    updateControlBarUi()
                }
            },
            landscapeWidthFraction = 0.60f,
            landscapeMaxWidthDp = 520
        )
    }

    // ==================== Direct Gesture Recorder ====================

    private fun currentDisplayRotation(): Int = try {
        val dm = service.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        dm.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
    } catch (_: Throwable) {
        Surface.ROTATION_0
    }

    private fun mapNormalizedTouchToScreen(nx: Float, ny: Float, sw: Int, sh: Int, rotation: Int): Point2D {
        val (rx, ry) = when (rotation) {
            Surface.ROTATION_90 -> ny to (1f - nx)
            Surface.ROTATION_180 -> (1f - nx) to (1f - ny)
            Surface.ROTATION_270 -> (1f - ny) to nx
            else -> nx to ny
        }
        return Point2D(
            x = (rx * sw).coerceIn(1f, (sw - 1).toFloat()),
            y = (ry * sh).coerceIn(1f, (sh - 1).toFloat())
        )
    }

    private fun isPointInsideRecorderBar(sx: Float, sy: Float): Boolean {
        val bar = recorderBar ?: return false
        if (!bar.isAttachedToWindow || bar.width <= 0 || bar.height <= 0) return false
        val loc = IntArray(2)
        bar.getLocationOnScreen(loc)
        val pad = UiKit.dpF(service, 10f)
        val left = loc[0] - pad
        val top = loc[1] - pad
        val right = loc[0] + bar.width + pad
        val bottom = loc[1] + bar.height + pad
        return sx in left..right && sy in top..bottom
    }

    private fun pickRecorderOverlayTarget(): Pair<WindowManager, Int> {
        // Prefer TYPE_APPLICATION_OVERLAY for recording windows to avoid ColorOS fullscreen accessibility guard
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && Settings.canDrawOverlays(service)) {
            val appWm = service.applicationContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            return appWm to WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        }
        return wm() to overlayType()
    }

    private fun makeRecorderParams(
        type: Int,
        width: Int,
        height: Int,
        touchable: Boolean,
        fullscreen: Boolean
    ): WindowManager.LayoutParams {
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        if (!touchable) flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        return WindowManager.LayoutParams(
            width,
            height,
            type,
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (fullscreen && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    private fun hideSidebarAndMarkersTemporarily() {
        dismissActiveDialog()
        removeMarkers()
        controlBarView?.let { safeRemove(it) }
        controlBarView = null
        controlBarRail = null
        controlBarParams = null
        playStopBtn = null
        stopResetBtn = null
        hideBtn = null
        foldBtn = null
        middleToolsContainer = null
        middleItemButtons = emptyList()
        editLockedButtons = emptyList()
        foldDividerView = null
        railCompactMode = false
        railHorizontalMode = false
        panelCollapsed = false
        collapsedByRun = false
        markersVisible = true
        swipeLinesView?.let { safeRemove(it) }
        swipeLinesView = null
        touchIndicatorView?.let { safeRemove(it) }
        touchIndicatorView = null
    }

    fun startRecording(deferCapture: Boolean = false, onComplete: (ClickTask) -> Unit) {
        if (isShutDown) return
        val recGen = ++recordingGeneration
        dismissRecorder()
        savedTaskBeforeRecord = currentTask?.deepCopy()
        savedBlankDraftBeforeRecord = startedAsBlankDraft && isUnsavedDraft
        hideSidebarAndMarkersTemporarily()

        val tryShizukuPassThrough = ShizukuManager.isReady()
        if (tryShizukuPassThrough && !isShutDown && !recorderExecutor.isShutdown) {
            runRecorderBg {
                val started = ShizukuManager.startTouchRecording()
                mainHandler.post {
                    if (isShutDown || recGen != recordingGeneration) {
                        if (started) runRecorderBg { ShizukuManager.stopTouchRecording() }
                        return@post
                    }
                    if (started) {
                        attachRecorderUi(shizukuPassThrough = true, deferCapture = deferCapture, onComplete = onComplete)
                    } else {
                        Log.w(TAG, "Shizuku getevent recording unavailable, falling back to overlay canvas")
                        attachRecorderUi(shizukuPassThrough = false, deferCapture = deferCapture, onComplete = onComplete)
                    }
                }
            }
        } else {
            attachRecorderUi(shizukuPassThrough = false, deferCapture = deferCapture, onComplete = onComplete)
        }
    }

    private fun attachRecorderUi(shizukuPassThrough: Boolean, deferCapture: Boolean, onComplete: (ClickTask) -> Unit) {
        val (targetWm, targetType) = pickRecorderOverlayTarget()
        recorderWm = targetWm
        val ctx = if (targetType == WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY) {
            service.applicationContext
        } else {
            uiContext()
        }
        val recordedActions = mutableListOf<ClickAction>()
        val recordedEndTimes = mutableListOf<Long>()
        var captureViewRef: GestureCaptureCanvasView? = null
        var capturePaused = deferCapture
        var pauseStartedWallMs = if (deferCapture) android.os.SystemClock.uptimeMillis() else 0L
        var pauseStartedElapsedMs = if (deferCapture) android.os.SystemClock.elapsedRealtime() else 0L
        val modeTag = if (shizukuPassThrough) "穿透录制" else "触控录制"

        val barCornerPx = UiKit.dpF(ctx, 20f)
        val barStrokePx = UiKit.dp(ctx, 2)
        val pillCornerPx = UiKit.dpF(ctx, 99f)
        var currentBorderColor = if (capturePaused) UiKit.ACCENT_AMBER else UiKit.ACCENT_RED
        var currentPauseBtnColor = if (capturePaused) UiKit.ACCENT_BLUE else UiKit.ACCENT_AMBER
        val barBgDrawable = UiKit.roundedBg(0xF20F172A.toInt(), barCornerPx, barStrokePx, currentBorderColor)
        val statusDotDrawable = UiKit.circleBg(currentBorderColor)
        val pauseBtnBgDrawable = UiKit.roundedBg(currentPauseBtnColor, pillCornerPx)

        val statusDot = View(ctx).apply {
            val sz = UiKit.dp(ctx, 11)
            layoutParams = LinearLayout.LayoutParams(sz, sz).apply {
                marginEnd = UiKit.dp(ctx, 9)
            }
            background = statusDotDrawable
        }
        val statusTv = TextView(ctx).apply {
            textSize = 14.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val statusRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(statusDot)
            addView(statusTv)
        }

        val btnRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val bar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            elevation = UiKit.dpF(ctx, 8f)
            background = barBgDrawable
        }

        lateinit var pauseResumeBtn: TextView
        lateinit var undoBtn: TextView
        lateinit var saveBtn: TextView
        lateinit var cancelBtn: TextView

        fun updateLiveDotPulse(activeRecording: Boolean) {
            if (!activeRecording || AppleMotion.isReducedMotion(service)) {
                recorderDotPulseAnimator?.cancel()
                recorderDotPulseAnimator = null
                statusDot.alpha = 1f
                statusDot.scaleX = 1f
                statusDot.scaleY = 1f
                return
            }
            if (recorderDotPulseAnimator?.isRunning == true) return
            recorderDotPulseAnimator?.cancel()
            recorderDotPulseAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 820L
                repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.REVERSE
                interpolator = AppleMotion.appleCurve()
                addUpdateListener { va ->
                    val f = va.animatedValue as Float
                    statusDot.alpha = 1f - 0.62f * f
                    val sc = 1f - 0.14f * f
                    statusDot.scaleX = sc
                    statusDot.scaleY = sc
                }
                start()
            }
        }

        fun pulseStepFeedback() {
            if (AppleMotion.isReducedMotion(service)) return
            statusTv.animate().cancel()
            statusTv.alpha = 0.72f
            statusTv.animate()
                .alpha(1f)
                .setDuration(150L)
                .setInterpolator(AppleMotion.appleCurve())
                .start()
            if (recorderDotPulseAnimator?.isRunning != true) {
                statusDot.animate().cancel()
                statusDot.scaleX = 1.24f
                statusDot.scaleY = 1.24f
                statusDot.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(AppleMotion.DURATION_MICRO_MS)
                    .setInterpolator(AppleMotion.springInterpolator())
                    .start()
            }
        }

        fun animateCaptureCanvasVisibility(visible: Boolean, animate: Boolean) {
            val cv = captureViewRef ?: return
            cv.animate().withEndAction(null).cancel()
            val dur = if (animate) AppleMotion.effectiveDuration(service, 160L) else 0L
            if (visible) {
                cv.visibility = View.VISIBLE
                if (dur <= 0L) {
                    cv.alpha = 1f
                } else {
                    cv.alpha = 0f
                    cv.animate()
                        .alpha(1f)
                        .setDuration(dur)
                        .setInterpolator(AppleMotion.appleCurve())
                        .start()
                }
            } else {
                if (dur <= 0L || cv.visibility != View.VISIBLE) {
                    cv.alpha = 1f
                    cv.visibility = View.GONE
                } else {
                    cv.animate()
                        .alpha(0f)
                        .setDuration(dur)
                        .setInterpolator(AppleMotion.appleCurve())
                        .withEndAction {
                            cv.visibility = View.GONE
                            cv.alpha = 1f
                        }
                        .start()
                }
            }
        }

        fun refreshRecorderBarVisuals(
            lastActionLabel: String? = null,
            animateState: Boolean = true,
            pulseFeedback: Boolean = false
        ) {
            val count = recordedActions.size
            val targetBorderColor = if (capturePaused) UiKit.ACCENT_AMBER else UiKit.ACCENT_RED
            val targetPauseBtnColor = if (capturePaused) UiKit.ACCENT_BLUE else UiKit.ACCENT_AMBER
            val stateDur = if (animateState) AppleMotion.effectiveDuration(service, AppleMotion.DURATION_MICRO_MS) else 0L

            if (stateDur <= 0L || (currentBorderColor == targetBorderColor && currentPauseBtnColor == targetPauseBtnColor)) {
                recorderStateAnimator?.cancel()
                recorderStateAnimator = null
                currentBorderColor = targetBorderColor
                currentPauseBtnColor = targetPauseBtnColor
                barBgDrawable.setStroke(barStrokePx, targetBorderColor)
                statusDotDrawable.setColor(targetBorderColor)
                pauseBtnBgDrawable.setColor(targetPauseBtnColor)
            } else {
                val fromBorder = currentBorderColor
                val fromBtn = currentPauseBtnColor
                recorderStateAnimator?.cancel()
                recorderStateAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = stateDur
                    interpolator = AppleMotion.appleCurve()
                    addUpdateListener { va ->
                        val f = va.animatedValue as Float
                        currentBorderColor = UiKit.blendColor(fromBorder, targetBorderColor, f)
                        currentPauseBtnColor = UiKit.blendColor(fromBtn, targetPauseBtnColor, f)
                        barBgDrawable.setStroke(barStrokePx, currentBorderColor)
                        statusDotDrawable.setColor(currentBorderColor)
                        pauseBtnBgDrawable.setColor(currentPauseBtnColor)
                    }
                    start()
                }
            }

            statusTv.text = when {
                capturePaused && count == 0 -> "待命穿透 · 切到目标页面后点「开始」"
                capturePaused -> "已暂停（$count 步）· 可自由操作页面"
                count == 0 && shizukuPassThrough -> "$modeTag（0 步）· 直接操作屏幕"
                count == 0 -> "$modeTag（0 步）· 在屏幕上点击或滑动"
                lastActionLabel != null -> "$modeTag（$count 步 · $lastActionLabel）"
                else -> "$modeTag（$count 步）"
            }
            pauseResumeBtn.text = when {
                capturePaused && count == 0 -> "开始"
                capturePaused -> "继续"
                else -> "暂停"
            }

            undoBtn.isEnabled = count > 0
            val targetUndoAlpha = if (count > 0) 1f else 0.42f
            undoBtn.animate().cancel()
            if (stateDur <= 0L) {
                undoBtn.alpha = targetUndoAlpha
            } else {
                undoBtn.animate()
                    .alpha(targetUndoAlpha)
                    .setDuration(stateDur)
                    .setInterpolator(AppleMotion.appleCurve())
                    .start()
            }

            animateCaptureCanvasVisibility(visible = !capturePaused, animate = animateState)
            updateLiveDotPulse(activeRecording = !capturePaused)
            if (pulseFeedback) {
                pulseStepFeedback()
            }
        }

        fun recordGesture(
            sx: Float,
            sy: Float,
            ex: Float,
            ey: Float,
            dur: Long,
            delay: Long,
            downTs: Long = 0L,
            endTs: Long = 0L
        ) {
            if (capturePaused) return
            val effectiveDelay = when {
                recordedActions.isEmpty() -> 0L
                downTs > 0L && recordedEndTimes.isNotEmpty() && recordedEndTimes.last() > 0L ->
                    (downTs - recordedEndTimes.last()).coerceIn(0L, 10000L)
                else -> delay.coerceIn(0L, 10000L)
            }
            val dist = hypot((ex - sx).toDouble(), (ey - sy).toDouble())
            val action = when {
                dist >= 25.0 -> ClickAction(
                    type = ActionType.SWIPE,
                    x = sx, y = sy, endX = ex, endY = ey,
                    pressDurationMs = dur.coerceIn(80L, 5000L),
                    delayBeforeMs = effectiveDelay,
                    intervalMs = 80L
                )
                dur >= 350L -> ClickAction(
                    type = ActionType.LONG_PRESS,
                    x = sx, y = sy,
                    pressDurationMs = dur.coerceIn(350L, 60000L),
                    delayBeforeMs = effectiveDelay,
                    intervalMs = 80L
                )
                else -> ClickAction(
                    type = ActionType.SINGLE_CLICK,
                    x = sx, y = sy,
                    pressDurationMs = dur.coerceIn(20L, 300L),
                    delayBeforeMs = effectiveDelay,
                    intervalMs = 60L
                )
            }
            recordedActions.add(action)
            recordedEndTimes.add(endTs)
            refreshRecorderBarVisuals(lastActionLabel = action.type.label, animateState = true, pulseFeedback = true)
            if (shizukuPassThrough) {
                ensureTouchIndicator()
                touchIndicatorView?.visibility = View.VISIBLE
                touchIndicatorView?.addFlash(
                    listOf(Point2D(sx, sy)),
                    if (action.type == ActionType.SWIPE) Point2D(ex, ey) else null
                )
            }
        }

        val btnMinH = UiKit.dp(ctx, 42)
        pauseResumeBtn = UiKit.makePillButton(ctx, if (capturePaused) "开始" else "暂停", UiKit.ACCENT_AMBER, Color.WHITE, textSizeSp = 14f, padH = 15, padV = 10) {
            val nowWall = android.os.SystemClock.uptimeMillis()
            val nowElapsed = android.os.SystemClock.elapsedRealtime()
            capturePaused = !capturePaused
            if (capturePaused) {
                pauseStartedWallMs = nowWall
                pauseStartedElapsedMs = nowElapsed
            } else {
                // Exclude time spent paused from the next recorded step's delayBeforeMs
                if (pauseStartedWallMs > 0L) {
                    val wallDelta = (nowWall - pauseStartedWallMs).coerceAtLeast(0L)
                    captureViewRef?.advanceLastEndTime(wallDelta)
                }
                if (pauseStartedElapsedMs > 0L && recordedEndTimes.isNotEmpty() && recordedEndTimes.last() > 0L) {
                    val elapsedDelta = (nowElapsed - pauseStartedElapsedMs).coerceAtLeast(0L)
                    recordedEndTimes[recordedEndTimes.lastIndex] += elapsedDelta
                }
                pauseStartedWallMs = 0L
                pauseStartedElapsedMs = 0L
            }
            refreshRecorderBarVisuals()
        }.apply {
            minHeight = btnMinH
            minimumHeight = btnMinH
            background = pauseBtnBgDrawable
        }

        undoBtn = UiKit.makePillButton(ctx, "撤销", UiKit.BG_SURFACE, Color.WHITE, textSizeSp = 14f, padH = 15, padV = 10) {
            if (recordedActions.isNotEmpty()) {
                val nowElapsed = android.os.SystemClock.elapsedRealtime()
                val nowUptime = android.os.SystemClock.uptimeMillis()
                recordedActions.removeAt(recordedActions.lastIndex)
                if (recordedEndTimes.isNotEmpty()) {
                    recordedEndTimes.removeAt(recordedEndTimes.lastIndex)
                }
                if (recordedEndTimes.isNotEmpty() && recordedEndTimes.last() > 0L) {
                    recordedEndTimes[recordedEndTimes.lastIndex] = nowElapsed
                }
                // If undone while paused, re-anchor pause start so resuming won't shift timestamps into the future
                if (capturePaused) {
                    pauseStartedWallMs = nowUptime
                    pauseStartedElapsedMs = nowElapsed
                }
                captureViewRef?.undoLast()
                refreshRecorderBarVisuals(animateState = true, pulseFeedback = true)
            }
        }.apply {
            minHeight = btnMinH
            minimumHeight = btnMinH
            background = UiKit.roundedBg(UiKit.BG_SURFACE, UiKit.dpF(ctx, 99f))
        }

        saveBtn = UiKit.makePillButton(ctx, "完成保存", UiKit.ACCENT_GREEN, Color.WHITE, textSizeSp = 14f, padH = 16, padV = 10) {
            if (recorderBarClosing) return@makePillButton
            if (recordedActions.isEmpty()) {
                Toast.makeText(
                    service,
                    if (capturePaused) "请先点「开始」并录制至少 1 个动作（退出请点「取消」）" else "还没有录到动作，请先操作屏幕（退出请点「取消」）",
                    Toast.LENGTH_SHORT
                ).show()
                return@makePillButton
            }
            val (recW, recH) = TaskStore.screenSize(service)
            val ts = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
            val task = ClickTask(
                name = "录制任务 $ts",
                loopCount = 1,
                actions = recordedActions.toMutableList(),
                isRecorded = true,
                refWidth = recW,
                refHeight = recH
            )
            dismissRecorderAnimated {
                onComplete(task)
            }
        }.apply {
            minHeight = btnMinH
            minimumHeight = btnMinH
            background = UiKit.roundedBg(UiKit.ACCENT_GREEN, UiKit.dpF(ctx, 99f))
        }

        cancelBtn = UiKit.makePillButton(ctx, "取消", UiKit.BG_SURFACE, Color.WHITE, textSizeSp = 14f, padH = 15, padV = 10) {
            if (recorderBarClosing) return@makePillButton
            val prev = savedTaskBeforeRecord
            val prevBlank = savedBlankDraftBeforeRecord
            dismissRecorderAnimated {
                if (prev != null) showTask(prev, isBlankDraft = prevBlank)
            }
        }.apply {
            minHeight = btnMinH
            minimumHeight = btnMinH
            background = UiKit.roundedBg(UiKit.BG_SURFACE, UiKit.dpF(ctx, 99f))
        }

        btnRow.addView(pauseResumeBtn)
        btnRow.addView(undoBtn)
        btnRow.addView(saveBtn)
        btnRow.addView(cancelBtn)
        bar.addView(statusRow)
        bar.addView(btnRow)

        fun applyRecorderBarLayout(landscape: Boolean) {
            bar.orientation = if (landscape) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            bar.gravity = if (landscape) Gravity.CENTER_VERTICAL else Gravity.START
            val ph = UiKit.dp(ctx, if (landscape) 16 else 14)
            val pv = UiKit.dp(ctx, 12)
            bar.setPadding(ph, pv, ph, pv)
            statusTv.textSize = if (landscape) 14.5f else 14f
            if (landscape) {
                statusRow.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = UiKit.dp(ctx, 10)
                }
                btnRow.layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                val gap = UiKit.dp(ctx, 8)
                val padH = UiKit.dp(ctx, 15)
                val padHSave = UiKit.dp(ctx, 16)
                val padV = UiKit.dp(ctx, 10)
                listOf(pauseResumeBtn, undoBtn, saveBtn, cancelBtn).forEachIndexed { idx, btn ->
                    btn.textSize = 14f
                    btn.setPadding(if (btn === saveBtn) padHSave else padH, padV, if (btn === saveBtn) padHSave else padH, padV)
                    btn.layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { if (idx > 0) marginStart = gap }
                }
            } else {
                statusRow.layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                btnRow.layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = UiKit.dp(ctx, 10) }
                val gap = UiKit.dp(ctx, 7)
                val padH = UiKit.dp(ctx, 6)
                val padV = UiKit.dp(ctx, 10)
                val weights = floatArrayOf(1f, 1f, 1.45f, 1f)
                listOf(pauseResumeBtn, undoBtn, saveBtn, cancelBtn).forEachIndexed { idx, btn ->
                    btn.textSize = 13.5f
                    btn.setPadding(padH, padV, padH, padV)
                    btn.layoutParams = LinearLayout.LayoutParams(
                        0,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        weights[idx]
                    ).apply { if (idx > 0) marginStart = gap }
                }
            }
            bar.requestLayout()
        }

        val (sw, sh) = TaskStore.screenSize(service)
        val isLandscape = sw > sh
        applyRecorderBarLayout(isLandscape)
        recorderBarOrientationUpdater = { land -> applyRecorderBarLayout(land) }
        val barWidth = computeRecorderBarWidthPx(sw, isLandscape, service.resources.displayMetrics.density)
        val barLp = makeRecorderParams(
            type = targetType,
            width = barWidth,
            height = WindowManager.LayoutParams.WRAP_CONTENT,
            touchable = true,
            fullscreen = false
        ).apply {
            x = (sw - barWidth) / 2
            y = UiKit.dp(ctx, if (isLandscape) 14 else 42)
        }

        if (!shizukuPassThrough) {
            val captureView = GestureCaptureCanvasView(ctx) { sx, sy, ex, ey, dur, delay ->
                recordGesture(sx, sy, ex, ey, dur, delay)
            }.apply {
                visibility = if (capturePaused) View.GONE else View.VISIBLE
            }
            captureViewRef = captureView
            val captureLp = makeRecorderParams(
                type = targetType,
                width = WindowManager.LayoutParams.MATCH_PARENT,
                height = WindowManager.LayoutParams.MATCH_PARENT,
                touchable = true,
                fullscreen = true
            )
            try {
                targetWm.addView(captureView, captureLp)
                recordAttachedWindow(captureView, targetWm)
                recorderCanvas = captureView
            } catch (e: Exception) {
                Log.w(TAG, "Recorder capture addView failed on type=$targetType: ${e.message}")
                val fallbackLp = baseScreenParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    touchable = true
                )
                if (safeAdd(captureView, fallbackLp)) {
                    recorderWm = lookupWindowManager(captureView) ?: wm()
                    recorderCanvas = captureView
                }
            }
        }

        val barTargetWm = recorderWm ?: targetWm
        var attachedBarLp = barLp
        var attachedBarWm = barTargetWm
        try {
            barTargetWm.addView(bar, barLp)
            recordAttachedWindow(bar, barTargetWm)
            recorderBar = bar
            recorderBarParams = barLp
        } catch (e: Exception) {
            Log.w(TAG, "Recorder bar addView failed on type=$targetType: ${e.message}")
            val fallbackLp = baseScreenParams(barWidth, WindowManager.LayoutParams.WRAP_CONTENT, touchable = true, fullscreen = false).apply {
                x = barLp.x
                y = barLp.y
            }
            if (safeAdd(bar, fallbackLp)) {
                attachedBarWm = lookupWindowManager(bar) ?: wm()
                attachedBarLp = fallbackLp
                recorderWm = attachedBarWm
                recorderBar = bar
                recorderBarParams = fallbackLp
            }
        }
        if (recorderBar == null) {
            Log.e(TAG, "Failed to attach recorder control bar; rolling back recording")
            val prev = savedTaskBeforeRecord
            val prevBlank = savedBlankDraftBeforeRecord
            if (shizukuPassThrough) {
                runRecorderBg { ShizukuManager.stopTouchRecording() }
            }
            dismissRecorder()
            if (prev != null) showTask(prev, isBlankDraft = prevBlank)
            Toast.makeText(service, "录制悬浮条创建失败，请检查悬浮窗与无障碍权限", Toast.LENGTH_LONG).show()
            return
        }
        // Allow dragging from the status area or empty bar background cleanly
        makeRecorderBarDraggable(statusRow, bar, attachedBarLp, attachedBarWm)
        makeRecorderBarDraggable(bar, bar, attachedBarLp, attachedBarWm)

        refreshRecorderBarVisuals(animateState = false)
        // Apple Dynamic Island top-anchored bloom entrance (stays 100% inside WindowManager bounds, zero clip/relayout)
        if (!AppleMotion.isReducedMotion(service)) {
            bar.pivotX = barWidth * 0.5f
            bar.pivotY = 0f
            bar.alpha = 0f
            bar.scaleX = 0.90f
            bar.scaleY = 0.88f
            bar.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(260L)
                .setInterpolator(AppleMotion.appleCurve())
                .start()
        }
        lastObservedLandscape = isLandscape
        lastObservedWidth = sw
        lastObservedHeight = sh
        registerDisplayListener()
        onOverlayStateChanged()

        if (shizukuPassThrough) {
            val recGen = recordingGeneration
            shizukuRecordingActive = true
            val pollInFlight = java.util.concurrent.atomic.AtomicBoolean(false)
            val poll = object : Runnable {
                override fun run() {
                    if (!shizukuRecordingActive || isShutDown || recGen != recordingGeneration) return
                    if (!pollInFlight.compareAndSet(false, true)) return
                    val self = this
                    val wasPausedBeforeDrain = capturePaused
                    runRecorderBg {
                        val batch = ShizukuManager.drainRecordedGestures()
                        mainHandler.post {
                            pollInFlight.set(false)
                            if (!shizukuRecordingActive || isShutDown || recGen != recordingGeneration) return@post
                            if (batch.isNotEmpty() && !capturePaused && !wasPausedBeforeDrain) {
                                val (curW, curH) = TaskStore.screenSize(service)
                                val rot = currentDisplayRotation()
                                for (line in batch.lineSequence()) {
                                    val cols = line.split(",")
                                    if (cols.size < 6) continue
                                    val snx = cols[0].toFloatOrNull() ?: continue
                                    val sny = cols[1].toFloatOrNull() ?: continue
                                    val enx = cols[2].toFloatOrNull() ?: continue
                                    val eny = cols[3].toFloatOrNull() ?: continue
                                    val dur = cols[4].toLongOrNull() ?: 40L
                                    val delay = cols[5].toLongOrNull() ?: 0L
                                    val downTs = cols.getOrNull(6)?.toLongOrNull() ?: 0L
                                    val endTs = cols.getOrNull(7)?.toLongOrNull() ?: 0L
                                    val sp = mapNormalizedTouchToScreen(snx, sny, curW, curH, rot)
                                    val ep = mapNormalizedTouchToScreen(enx, eny, curW, curH, rot)
                                    if (isPointInsideRecorderBar(sp.x, sp.y)) continue
                                    recordGesture(sp.x, sp.y, ep.x, ep.y, dur, delay, downTs, endTs)
                                }
                            }
                            if (shizukuRecordingActive && !isShutDown && recGen == recordingGeneration) {
                                mainHandler.postDelayed(self, 120L)
                            }
                        }
                    }
                }
            }
            recorderPollRunnable = poll
            mainHandler.postDelayed(poll, 120L)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun makeRecorderBarDraggable(
        handle: View,
        target: View,
        lp: WindowManager.LayoutParams,
        windowMgr: WindowManager
    ) {
        var activePointerId = MotionEvent.INVALID_POINTER_ID
        var downX = 0f
        var downY = 0f
        var initX = 0
        var initY = 0
        var dragging = false
        val dragSlop = UiKit.dpF(service, 5f)
        fun setDragVisual(activeDrag: Boolean) {
            if (AppleMotion.isReducedMotion(service)) return
            target.animate().cancel()
            if (target.width > 0 && target.height > 0) {
                target.pivotX = target.width * 0.5f
                target.pivotY = target.height * 0.5f
            }
            if (activeDrag) {
                target.animate()
                    .scaleX(0.985f)
                    .scaleY(0.985f)
                    .alpha(0.94f)
                    .setDuration(AppleMotion.DURATION_PRESS_DOWN_MS)
                    .setInterpolator(AppleMotion.appleCurve())
                    .start()
            } else {
                target.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .alpha(1f)
                    .setDuration(AppleMotion.DURATION_MICRO_MS)
                    .setInterpolator(AppleMotion.springInterpolator())
                    .start()
            }
        }
        handle.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    activePointerId = ev.getPointerId(0)
                    downX = ev.rawX
                    downY = ev.rawY
                    initX = lp.x
                    initY = lp.y
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (activePointerId == MotionEvent.INVALID_POINTER_ID || ev.findPointerIndex(activePointerId) != 0) {
                        return@setOnTouchListener true
                    }
                    val dx = ev.rawX - downX
                    val dy = ev.rawY - downY
                    if (!dragging && (abs(dx) > dragSlop || abs(dy) > dragSlop)) {
                        dragging = true
                        setDragVisual(true)
                    }
                    val (sw, sh) = TaskStore.screenSize(service)
                    val tw = target.width.coerceAtLeast(UiKit.dp(service, 240))
                    val th = target.height.coerceAtLeast(UiKit.dp(service, 44))
                    lp.x = (initX + dx).roundToInt().coerceIn(0, (sw - tw).coerceAtLeast(0))
                    lp.y = (initY + dy).roundToInt().coerceIn(0, (sh - th).coerceAtLeast(0))
                    runCatching { if (target.isAttachedToWindow) windowMgr.updateViewLayout(target, lp) }
                    true
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    if (ev.getPointerId(ev.actionIndex) == activePointerId) {
                        activePointerId = MotionEvent.INVALID_POINTER_ID
                        if (dragging) {
                            dragging = false
                            setDragVisual(false)
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    activePointerId = MotionEvent.INVALID_POINTER_ID
                    if (dragging) {
                        dragging = false
                        setDragVisual(false)
                    }
                    true
                }
                else -> true
            }
        }
    }

    private fun dismissRecorderAnimated(onFinished: () -> Unit = {}) {
        val barView = recorderBar
        val exitDur = AppleMotion.effectiveDuration(service, 160L)
        if (barView == null || exitDur <= 0L || !barView.isAttachedToWindow) {
            dismissRecorder()
            onFinished()
            return
        }
        recorderBarClosing = true
        // Immediately stop capture & hide touch-intercepting canvas so touches pass through right away
        val wasRecording = shizukuRecordingActive
        shizukuRecordingActive = false
        recorderPollRunnable?.let { mainHandler.removeCallbacks(it) }
        recorderPollRunnable = null
        if (wasRecording) {
            runRecorderBg { ShizukuManager.stopTouchRecording() }
        }
        recorderCanvas?.let { cv ->
            cv.animate().cancel()
            cv.visibility = View.GONE
        }
        recorderDotPulseAnimator?.cancel()
        recorderDotPulseAnimator = null
        barView.animate().withEndAction(null).cancel()
        if (barView.width > 0) {
            barView.pivotX = barView.width * 0.5f
            barView.pivotY = 0f
        }
        barView.animate()
            .alpha(0f)
            .scaleX(0.92f)
            .scaleY(0.90f)
            .setDuration(exitDur)
            .setInterpolator(AppleMotion.appleCurve())
            .withEndAction {
                dismissRecorder()
                onFinished()
            }
            .start()
    }

    private fun dismissRecorder() {
        recorderBarClosing = false
        recorderStateAnimator?.cancel()
        recorderStateAnimator = null
        recorderDotPulseAnimator?.cancel()
        recorderDotPulseAnimator = null
        val hadRecorder = recorderBar != null || recorderCanvas != null || shizukuRecordingActive
        val wasRecording = shizukuRecordingActive
        shizukuRecordingActive = false
        recorderPollRunnable?.let { mainHandler.removeCallbacks(it) }
        recorderPollRunnable = null
        if (wasRecording) {
            runRecorderBg { ShizukuManager.stopTouchRecording() }
        }

        val barView = recorderBar
        val canvasView = recorderCanvas
        barView?.animate()?.withEndAction(null)?.cancel()
        canvasView?.animate()?.withEndAction(null)?.cancel()
        recorderBar = null
        recorderBarParams = null
        recorderBarOrientationUpdater = null
        recorderCanvas = null
        recorderWm = null
        barView?.let { safeRemove(it) }
        canvasView?.let { safeRemove(it) }
        if (controlBarView == null) {
            touchIndicatorView?.let { safeRemove(it) }
            touchIndicatorView = null
            unregisterDisplayListener()
        } else {
            touchIndicatorView?.visibility = View.GONE
        }
        if (hadRecorder) {
            onOverlayStateChanged()
        }
    }

    private fun safeAdd(v: View, lp: WindowManager.LayoutParams): Boolean {
        if (lookupWindowManager(v) != null) {
            safeRemove(v)
        }
        // 1. Primary attempt with Accessibility WindowContext / TYPE_ACCESSIBILITY_OVERLAY
        try {
            val primaryWm = wm()
            primaryWm.addView(v, lp)
            recordAttachedWindow(v, primaryWm)
            return true
        } catch (e: Exception) {
            Log.w(TAG, "addView(type=${lp.type}) failed: ${e.javaClass.simpleName}: ${e.message}")
        }

        // 2. Retry with fresh service WindowManager (in case token propagated late)
        try {
            resetWindowContext()
            val directWm = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            lp.type = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            directWm.addView(v, lp)
            cachedWm = directWm
            activeOverlayType = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            recordAttachedWindow(v, directWm)
            return true
        } catch (e: Exception) {
            Log.w(TAG, "Retry direct AccessibilityService addView failed: ${e.javaClass.simpleName}: ${e.message}")
        }

        // 3. Fallback to TYPE_APPLICATION_OVERLAY if overlay permission is granted
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && Settings.canDrawOverlays(service)) {
            try {
                val appWm = service.applicationContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                lp.type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                if (lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE != 0) {
                    lp.alpha = lp.alpha.coerceAtMost(0.45f)
                }
                appWm.addView(v, lp)
                cachedWm = appWm
                activeOverlayType = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                recordAttachedWindow(v, appWm)
                Log.i(TAG, "Fallback to TYPE_APPLICATION_OVERLAY succeeded")
                return true
            } catch (e: Exception) {
                Log.e(TAG, "Fallback TYPE_APPLICATION_OVERLAY also failed: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
        return false
    }

    private fun safeUpdate(v: View, lp: WindowManager.LayoutParams) {
        if (lp.type == WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY &&
            (lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0
        ) {
            lp.alpha = lp.alpha.coerceAtMost(0.45f)
        }
        val owner = lookupWindowManager(v)
        if (v.isAttachedToWindow) {
            clearPendingAttachUpdate(v)
            try {
                (owner ?: wm()).updateViewLayout(v, lp)
            } catch (e: Exception) {
                Log.w(TAG, "updateViewLayout failed: ${e.message}")
            }
            return
        }
        // View was just added via safeAdd() on the current frame and hasn't finished its first attach pass.
        // Never silently drop window flag/layout updates (such as FLAG_NOT_TOUCHABLE): flush them on attach.
        if (owner != null) {
            clearPendingAttachUpdate(v)
            val listener = object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(attached: View) {
                    attached.removeOnAttachStateChangeListener(this)
                    val entry = pendingAttachUpdates.remove(attached)
                    val latestLp = entry?.first ?: lp
                    val latestOwner = lookupWindowManager(attached) ?: return
                    try {
                        latestOwner.updateViewLayout(attached, latestLp)
                    } catch (e: Exception) {
                        Log.w(TAG, "Deferred updateViewLayout on attach failed: ${e.message}")
                    }
                }

                override fun onViewDetachedFromWindow(detached: View) {
                    detached.removeOnAttachStateChangeListener(this)
                    pendingAttachUpdates.remove(detached)
                }
            }
            pendingAttachUpdates[v] = lp to listener
            v.addOnAttachStateChangeListener(listener)
        }
    }

    private fun clearPendingAttachUpdate(v: View) {
        val prev = pendingAttachUpdates.remove(v) ?: return
        v.removeOnAttachStateChangeListener(prev.second)
    }

    private fun safeRemove(v: View) {
        clearPendingAttachUpdate(v)
        val ownerWm = unrecordAttachedWindow(v)
        detachViewFromWindowManagers(v, ownerWm, cachedWm, service)
    }

    data class MarkerWindowConfig(
        val touchable: Boolean,
        val alpha: Float,
        val flags: Int
    )

    data class SidebarLayoutSpec(
        val horizontal: Boolean,
        val railPadDp: Int,
        val outerCornerDp: Float,
        val innerCornerDp: Float,
        val topBtnWDp: Int,
        val topBtnHDp: Int,
        val btnWDp: Int,
        val btnHDp: Int,
        val foldBtnWDp: Int,
        val foldBtnHDp: Int,
        val stopResetMarginDp: Int,
        val firstMiddleMarginDp: Int,
        val itemMarginDp: Int,
        val dividerLeadDp: Int,
        val dividerTrailDp: Int,
        val foldMarginDp: Int
    ) {
        fun estimatedWidthDp(collapsed: Boolean, paused: Boolean): Int {
            if (!horizontal) {
                return maxOf(topBtnWDp, btnWDp, foldBtnWDp) + railPadDp * 2
            }
            var w = railPadDp * 2 + topBtnWDp + foldMarginDp + foldBtnWDp
            if (paused) {
                w += stopResetMarginDp + btnWDp
            }
            if (!collapsed) {
                // 6 horizontal tool buttons (添加/删除/设置/录制/隐藏/退出) + 1dp vertical hairline divider
                w += firstMiddleMarginDp + btnWDp * 6 + itemMarginDp * 5 + dividerLeadDp + 1 + dividerTrailDp
            }
            return w
        }

        fun estimatedHeightDp(collapsed: Boolean, paused: Boolean): Int {
            if (horizontal) {
                return maxOf(topBtnHDp, btnHDp, foldBtnHDp) + railPadDp * 2
            }
            var h = railPadDp * 2 + topBtnHDp + foldMarginDp + foldBtnHDp
            if (paused) {
                h += stopResetMarginDp + btnHDp
            }
            if (!collapsed) {
                // 6 vertical tool buttons + 1dp horizontal hairline divider with lead/trail margins
                h += firstMiddleMarginDp + btnHDp * 6 + itemMarginDp * 5 + dividerLeadDp + 1 + dividerTrailDp
            }
            return h
        }
    }

    companion object {
        private const val TAG = "PureClickerOverlay"
        private val windowLock = Any()
        private val globalAttachedWindows = LinkedHashMap<View, WindowManager>()

        fun isCompactHeightDp(screenHeightDp: Float): Boolean = screenHeightDp < 520f

        /**
         * Blank drafts with 0 keys are never auto-saved; once >=1 key is added they auto-save.
         */
        const val MAX_MULTI_TOUCH_FINGERS = 6

        fun computeRecorderBarWidthPx(screenWidthPx: Int, isLandscape: Boolean, density: Float): Int {
            val d = density.coerceAtLeast(1f)
            val marginPx = (20f * d).roundToInt()
            val maxAvail = (screenWidthPx - marginPx).coerceAtLeast(260)
            return if (isLandscape) {
                (screenWidthPx * 0.78f).roundToInt().coerceIn(
                    (520f * d).roundToInt().coerceAtMost(maxAvail),
                    (740f * d).roundToInt().coerceAtMost(maxAvail)
                )
            } else {
                maxAvail
            }
        }

        fun shouldDiscardBlankDraft(startedAsBlankDraft: Boolean, actionCount: Int): Boolean =
            startedAsBlankDraft && actionCount <= 0

        fun formatRunCounterLabel(count: Long): String = when {
            count < 0L -> "0次"
            count < 1000L -> "${count}次"
            count < 10_000L -> count.toString()
            count < 100_000L -> String.format(Locale.US, "%.1f万", count / 10_000.0)
            else -> "${count / 10_000L}万"
        }

        /**
         * Single source of truth for floating marker window flags and transparency across
         * idle, paused, and running states (both at creation time and on live updates).
         */
        fun computeMarkerWindowConfig(
            isRunning: Boolean,
            isPaused: Boolean,
            overlayType: Int
        ): MarkerWindowConfig {
            val locked = isRunning || isPaused
            val touchable = !locked
            var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
            if (!touchable) {
                flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            }
            var alpha = when {
                isRunning -> 0.35f
                isPaused -> 0.55f
                else -> 1.0f
            }
            if (overlayType == WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY && !touchable) {
                alpha = alpha.coerceAtMost(0.45f)
            }
            return MarkerWindowConfig(touchable = touchable, alpha = alpha, flags = flags)
        }

        fun clampMarkerCenter(cx: Float, cy: Float, sw: Int, sh: Int): Point2D {
            val padX = 8f.coerceAtMost(sw * 0.1f)
            val padY = 8f.coerceAtMost(sh * 0.1f)
            val maxX = (sw - padX).coerceAtLeast(padX)
            val maxY = (sh - padY).coerceAtLeast(padY)
            return Point2D(cx.coerceIn(padX, maxX), cy.coerceIn(padY, maxY))
        }

        /**
         * Computes a clean initial screen coordinate for a newly added floating marker so step #1 appears
         * in the open center and never collides with the expanded horizontal/vertical floating toolbar.
         */
        fun computeSpawnPoint(
            stepIndex: Int,
            sw: Int,
            sh: Int,
            barLeft: Int,
            barTop: Int,
            barRight: Int,
            barBottom: Int,
            density: Float
        ): Point2D {
            val isLandscape = sw > sh
            val d = density.coerceAtLeast(1f)
            val staggerTable = arrayOf(
                0f to 0f,
                38f to 24f,
                -38f to 24f,
                38f to -24f,
                -38f to -24f,
                76f to 0f,
                -76f to 0f
            )
            val (dxDp, dyDp) = staggerTable[stepIndex.coerceAtLeast(0) % staggerTable.size]
            val minX = 120f.coerceAtMost(sw * 0.25f)
            val maxX = (sw - minX).coerceAtLeast(minX)
            val minY = (if (isLandscape) 150f else 140f).coerceAtMost(sh * 0.25f)
            val maxY = (sh - 140f).coerceAtLeast(minY)

            var cx = (sw * 0.50f + dxDp * d).coerceIn(minX, maxX)
            var cy = ((if (isLandscape) sh * 0.56f else sh * 0.52f) + dyDp * d).coerceIn(minY, maxY)

            if (barRight > barLeft && barBottom > barTop) {
                val padX = 88f * d
                val padY = 64f * d
                val overlapsBar = cx >= (barLeft - padX) && cx <= (barRight + padX) &&
                    cy >= (barTop - padY) && cy <= (barBottom + padY)
                if (overlapsBar) {
                    val belowY = barBottom + 72f * d
                    val aboveY = barTop - 72f * d
                    when {
                        belowY <= maxY -> cy = belowY
                        aboveY >= minY -> cy = aboveY
                        barRight + 88f * d <= maxX -> cx = barRight + 88f * d
                        barLeft - 88f * d >= minX -> cx = barLeft - 88f * d
                    }
                }
            }
            return Point2D(cx.coerceIn(minX, maxX), cy.coerceIn(minY, maxY))
        }

        /**
         * Adjusts a MULTI_TOUCH action's finger count (2..MAX_MULTI_TOUCH_FINGERS), placing any newly
         * added fingers symmetrically around the existing centroid and safely within screen bounds.
         */
        fun adjustMultiTouchFingerCount(action: ClickAction, targetCount: Int, sw: Int, sh: Int) {
            val clamped = targetCount.coerceIn(2, MAX_MULTI_TOUCH_FINGERS)
            val minX = 80f.coerceAtMost(sw * 0.2f)
            val maxX = (sw - minX).coerceAtLeast(minX)
            val minY = 100f.coerceAtMost(sh * 0.2f)
            val maxY = (sh - minY).coerceAtLeast(minY)
            if (action.multiPoints.isEmpty()) {
                action.multiPoints.add(Point2D((action.x - 110f).coerceIn(minX, maxX), action.y.coerceIn(minY, maxY)))
                action.multiPoints.add(Point2D((action.x + 110f).coerceIn(minX, maxX), action.y.coerceIn(minY, maxY)))
            }
            while (action.multiPoints.size > clamped) {
                action.multiPoints.removeAt(action.multiPoints.lastIndex)
            }
            val extraOffsets = arrayOf(
                0f to -110f,
                0f to 110f,
                -110f to -110f,
                110f to 110f
            )
            while (action.multiPoints.size < clamped) {
                val avgX = action.multiPoints.map { it.x }.average().toFloat()
                val avgY = action.multiPoints.map { it.y }.average().toFloat()
                val offsetIdx = (action.multiPoints.size - 2).coerceAtLeast(0) % extraOffsets.size
                val (ox, oy) = extraOffsets[offsetIdx]
                action.multiPoints.add(
                    Point2D(
                        x = (avgX + ox).coerceIn(minX, maxX),
                        y = (avgY + oy).coerceIn(minY, maxY)
                    )
                )
            }
        }

        fun sidebarSpec(horizontal: Boolean, compactVertical: Boolean = false): SidebarLayoutSpec = when {
            horizontal -> {
                // Sleek Horizontal Landscape Liquid Glass dock: 56dp tall, 99dp collapsed ([启动][> 展开]), 378dp expanded (6 tools)
                SidebarLayoutSpec(
                    horizontal = true,
                    railPadDp = 5,
                    outerCornerDp = 17f,
                    innerCornerDp = 12f,
                    topBtnWDp = 48,
                    topBtnHDp = 46,
                    btnWDp = 44,
                    btnHDp = 46,
                    foldBtnWDp = 40,
                    foldBtnHDp = 46,
                    stopResetMarginDp = 2,
                    firstMiddleMarginDp = 4,
                    itemMarginDp = 1,
                    dividerLeadDp = 3,
                    dividerTrailDp = 2,
                    foldMarginDp = 1
                )
            }
            compactVertical -> {
                // Compact vertical fallback for short vertical/split windows (~281dp tall for 6 tools)
                SidebarLayoutSpec(
                    horizontal = false,
                    railPadDp = 4,
                    outerCornerDp = 15f,
                    innerCornerDp = 11f,
                    topBtnWDp = 46,
                    topBtnHDp = 40,
                    btnWDp = 46,
                    btnHDp = 32,
                    foldBtnWDp = 46,
                    foldBtnHDp = 28,
                    stopResetMarginDp = 2,
                    firstMiddleMarginDp = 3,
                    itemMarginDp = 1,
                    dividerLeadDp = 2,
                    dividerTrailDp = 1,
                    foldMarginDp = 1
                )
            }
            else -> {
                // Full Apple Liquid Glass portrait vertical rail (~372dp tall for 6 tools)
                SidebarLayoutSpec(
                    horizontal = false,
                    railPadDp = 5,
                    outerCornerDp = 18f,
                    innerCornerDp = 13f,
                    topBtnWDp = 52,
                    topBtnHDp = 50,
                    btnWDp = 52,
                    btnHDp = 42,
                    foldBtnWDp = 52,
                    foldBtnHDp = 36,
                    stopResetMarginDp = 3,
                    firstMiddleMarginDp = 6,
                    itemMarginDp = 2,
                    dividerLeadDp = 4,
                    dividerTrailDp = 2,
                    foldMarginDp = 1
                )
            }
        }

        private fun recordAttachedWindow(view: View, manager: WindowManager) {
            synchronized(windowLock) {
                globalAttachedWindows[view] = manager
            }
        }

        private fun lookupWindowManager(view: View): WindowManager? =
            synchronized(windowLock) { globalAttachedWindows[view] }

        private fun unrecordAttachedWindow(view: View): WindowManager? =
            synchronized(windowLock) { globalAttachedWindows.remove(view) }

        fun purgeAllTrackedWindows(context: Context? = null) {
            val snapshot = synchronized(windowLock) {
                val list = globalAttachedWindows.entries.map { it.key to it.value }
                globalAttachedWindows.clear()
                list
            }
            if (snapshot.isEmpty()) return
            Log.i(TAG, "Purging ${snapshot.size} tracked overlay window(s)")
            for ((view, ownerWm) in snapshot) {
                detachViewFromWindowManagers(view, ownerWm, null, context)
            }
        }

        private fun cancelAllViewAnimations(v: View) {
            runCatching { v.animate().cancel() }
            if (v is ViewGroup) {
                runCatching { v.layoutTransition = null }
                for (i in 0 until v.childCount) {
                    cancelAllViewAnimations(v.getChildAt(i))
                }
            }
        }

        private fun detachViewFromWindowManagers(
            v: View,
            ownerWm: WindowManager?,
            fallbackWm: WindowManager?,
            context: Context?
        ) {
            cancelAllViewAnimations(v)
            runCatching { v.visibility = View.GONE }

            // Collect distinct WindowManager candidates, prioritizing the exact owner WM that called addView()
            val candidates = LinkedHashSet<WindowManager>()
            if (ownerWm != null) candidates.add(ownerWm)
            if (fallbackWm != null) candidates.add(fallbackWm)
            if (context != null) {
                runCatching { (context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager)?.let { candidates.add(it) } }
                runCatching { (context.applicationContext.getSystemService(Context.WINDOW_SERVICE) as? WindowManager)?.let { candidates.add(it) } }
            }

            // NEVER gate removal on v.isAttachedToWindow: freshly added views (before first vsync traversal)
            // have isAttachedToWindow == false yet are already registered in WindowManagerGlobal!
            for (mgr in candidates) {
                val removedImm = try {
                    mgr.removeViewImmediate(v)
                    true
                } catch (_: IllegalArgumentException) {
                    // Not registered under this WM / already removed
                    false
                } catch (e: Exception) {
                    Log.w(TAG, "removeViewImmediate failed: ${e.javaClass.simpleName}: ${e.message}")
                    false
                }
                if (removedImm) return

                val removedAsync = try {
                    mgr.removeView(v)
                    true
                } catch (_: IllegalArgumentException) {
                    false
                } catch (e: Exception) {
                    Log.w(TAG, "removeView fallback failed: ${e.javaClass.simpleName}: ${e.message}")
                    false
                }
                if (removedAsync) return
            }
        }
    }
}
