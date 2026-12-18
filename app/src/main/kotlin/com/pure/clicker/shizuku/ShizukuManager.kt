package com.pure.clicker.shizuku

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import com.pure.clicker.data.TaskStore
import com.pure.clicker.service.ClickerAccessibilityService
import rikka.shizuku.Shizuku
import java.util.concurrent.Executors

enum class ShizukuState {
    NOT_INSTALLED,
    NOT_RUNNING,
    UNAUTHORIZED,
    AUTHORIZED_BINDING,
    READY
}

object ShizukuManager {
    private const val TAG = "PureClickerShizuku"
    private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    private const val USER_SERVICE_VERSION = 4
    const val REQ_CODE_PERMISSION = 10086

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var remoteService: IShizukuClickService? = null

    @Volatile
    private var elevatedUid: Int = -1

    @Volatile
    private var binding = false

    @Volatile
    private var autoGrantOnNextConnect = false

    @Volatile
    private var lastAutoGrantMs = 0L

    private val listeners = mutableSetOf<() -> Unit>()
    private val pendingGrantCallbacks = mutableListOf<(Boolean) -> Unit>()
    private val grantExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var registeredShizukuCallbacks = false

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        Log.i(TAG, "Shizuku binder received")
        val ctx = appContext
        if (ctx != null && TaskStore.loadSettings(ctx).useShizukuElevation && hasPermission() && !isReady()) {
            bindUserService(ctx)
        }
        notifyListeners()
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        Log.w(TAG, "Shizuku binder dead")
        remoteService = null
        elevatedUid = -1
        binding = false
        flushPendingGrantCallbacks(false)
        notifyListeners()
    }

    private val userServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            binding = false
            if (service != null && service.pingBinder()) {
                val svc = IShizukuClickService.Stub.asInterface(service)
                remoteService = svc
                elevatedUid = runCatching { svc.uid }.getOrDefault(-1)
                Log.i(TAG, "ShizukuClickUserService connected, elevatedUid=$elevatedUid")

                val ctx = appContext
                val hasPendingCbs = synchronized(pendingGrantCallbacks) { pendingGrantCallbacks.isNotEmpty() }
                val shouldAutoGrant = autoGrantOnNextConnect || hasPendingCbs ||
                    (ctx != null && TaskStore.loadSettings(ctx).useShizukuElevation && ClickerAccessibilityService.instance == null)
                autoGrantOnNextConnect = false
                if (ctx != null && shouldAutoGrant) {
                    autoEnsureAccessibilityIfNeeded(ctx, force = hasPendingCbs)
                }
            } else {
                remoteService = null
                elevatedUid = -1
                flushPendingGrantCallbacks(false)
            }
            notifyListeners()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            binding = false
            remoteService = null
            elevatedUid = -1
            Log.w(TAG, "ShizukuClickUserService disconnected")
            notifyListeners()
        }
    }

    fun ensureCallbacksRegistered(context: Context? = null) {
        if (context != null) {
            appContext = context.applicationContext
        }
        if (registeredShizukuCallbacks) return
        registeredShizukuCallbacks = true
        try {
            Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
            Shizuku.addBinderDeadListener(binderDeadListener)
        } catch (t: Throwable) {
            Log.w(TAG, "Register Shizuku listeners failed: ${t.message}")
        }
    }

    fun addStateListener(listener: () -> Unit) {
        ensureCallbacksRegistered()
        listeners.add(listener)
    }

    fun removeStateListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    private fun notifyListeners() {
        listeners.toList().forEach { runCatching { it.invoke() } }
    }

    fun isShizukuInstalled(context: Context): Boolean = try {
        context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
        true
    } catch (_: Exception) {
        false
    }

    fun isBinderRunning(): Boolean = try {
        Shizuku.pingBinder()
    } catch (_: Throwable) {
        false
    }

    /**
     * Returns true ONLY when Shizuku is installed AND its privileged server binder is actively running.
     */
    fun isAvailable(context: Context): Boolean {
        ensureCallbacksRegistered(context)
        return isShizukuInstalled(context) && isBinderRunning()
    }

    fun hasPermission(): Boolean = try {
        isBinderRunning() && !Shizuku.isPreV11() &&
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        false
    }

    fun hasWriteSecureSettings(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    fun canAutoEnableAccessibility(context: Context): Boolean =
        hasWriteSecureSettings(context) || (isAvailable(context) && hasPermission())

    fun isReady(): Boolean {
        val svc = remoteService
        return svc != null && svc.asBinder().pingBinder()
    }

    fun getElevatedUid(): Int = elevatedUid

    fun getState(context: Context): ShizukuState {
        ensureCallbacksRegistered(context)
        if (!isShizukuInstalled(context)) return ShizukuState.NOT_INSTALLED
        if (!isBinderRunning()) return ShizukuState.NOT_RUNNING
        if (!hasPermission()) return ShizukuState.UNAUTHORIZED
        if (isReady()) return ShizukuState.READY
        return ShizukuState.AUTHORIZED_BINDING
    }

    fun statusLabel(context: Context): String = when (getState(context)) {
        ShizukuState.NOT_INSTALLED -> "未安装"
        ShizukuState.NOT_RUNNING -> "未运行"
        ShizukuState.UNAUTHORIZED -> "已运行 · 待授权"
        ShizukuState.AUTHORIZED_BINDING -> if (binding) "已授权 · 连接中" else "已授权 · 可用"
        ShizukuState.READY -> {
            val role = when (elevatedUid) {
                0 -> "Root"
                2000 -> "Shell"
                else -> "UID $elevatedUid"
            }
            "已提权 ($role)"
        }
    }

    fun requestPermission() {
        try {
            if (isBinderRunning() && !Shizuku.isPreV11()) {
                Shizuku.requestPermission(REQ_CODE_PERMISSION)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "requestPermission failed: ${t.message}")
        }
    }

    fun bindUserService(context: Context, autoGrantA11y: Boolean = false) {
        appContext = context.applicationContext
        if (autoGrantA11y) autoGrantOnNextConnect = true
        if (!hasPermission()) return
        if (isReady()) {
            if (autoGrantA11y) {
                autoGrantOnNextConnect = false
                autoEnsureAccessibilityIfNeeded(context)
            }
            return
        }
        if (binding) return
        binding = true
        try {
            val args = Shizuku.UserServiceArgs(
                ComponentName(context.packageName, ShizukuClickUserService::class.java.name)
            )
                .daemon(false)
                .processNameSuffix("shizuku_click")
                .debuggable(false)
                .version(USER_SERVICE_VERSION)
            Shizuku.bindUserService(args, userServiceConnection)
            notifyListeners()
        } catch (t: Throwable) {
            binding = false
            Log.e(TAG, "bindUserService failed: ${t.message}")
            flushPendingGrantCallbacks(false)
            notifyListeners()
        }
    }

    fun unbindUserService(context: Context) {
        autoGrantOnNextConnect = false
        flushPendingGrantCallbacks(false)
        val args = Shizuku.UserServiceArgs(
            ComponentName(context.packageName, ShizukuClickUserService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("shizuku_click")
            .debuggable(false)
            .version(USER_SERVICE_VERSION)
        runCatching { Shizuku.unbindUserService(args, userServiceConnection, true) }
        remoteService = null
        elevatedUid = -1
        binding = false
        notifyListeners()
    }

    fun injectTap(x: Float, y: Float, durationMs: Long): Boolean {
        val svc = remoteService ?: return false
        return try {
            svc.injectTap(x, y, durationMs)
        } catch (t: Throwable) {
            Log.w(TAG, "Shizuku injectTap failed: ${t.message}")
            false
        }
    }

    fun abortActiveGesture() {
        val svc = remoteService ?: return
        runCatching { svc.abortActiveGesture() }
    }

    fun injectSwipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Boolean {
        val svc = remoteService ?: return false
        return try {
            svc.injectSwipe(x1, y1, x2, y2, durationMs)
        } catch (t: Throwable) {
            Log.w(TAG, "Shizuku injectSwipe failed: ${t.message}")
            false
        }
    }

    fun injectMultiTouch(xs: FloatArray, ys: FloatArray, durationMs: Long): Boolean {
        val svc = remoteService ?: return false
        return try {
            svc.injectMultiTouch(xs, ys, durationMs)
        } catch (t: Throwable) {
            Log.w(TAG, "Shizuku injectMultiTouch failed: ${t.message}")
            false
        }
    }

    fun injectKeyEvent(keyCode: Int): Boolean {
        val svc = remoteService ?: return false
        return try {
            svc.injectKeyEvent(keyCode)
        } catch (t: Throwable) {
            Log.w(TAG, "Shizuku injectKeyEvent failed: ${t.message}")
            false
        }
    }

    fun startTouchRecording(): Boolean {
        val svc = remoteService ?: return false
        return try {
            svc.startTouchRecording()
        } catch (t: Throwable) {
            Log.w(TAG, "Shizuku startTouchRecording failed: ${t.message}")
            false
        }
    }

    fun drainRecordedGestures(): String {
        val svc = remoteService ?: return ""
        return try {
            svc.drainRecordedGestures().orEmpty()
        } catch (t: Throwable) {
            Log.w(TAG, "Shizuku drainRecordedGestures failed: ${t.message}")
            ""
        }
    }

    fun stopTouchRecording() {
        val svc = remoteService ?: return
        runCatching { svc.stopTouchRecording() }
    }

    private fun flushPendingGrantCallbacks(ok: Boolean) {
        val snapshot = synchronized(pendingGrantCallbacks) {
            if (pendingGrantCallbacks.isEmpty()) return
            pendingGrantCallbacks.toList().also { pendingGrantCallbacks.clear() }
        }
        mainHandler.post {
            for (cb in snapshot) {
                runCatching { cb(ok) }
            }
        }
    }

    /**
     * Automatically enables ClickerAccessibilityService on a background thread whenever
     * Shizuku or WRITE_SECURE_SETTINGS is available and the service is not currently connected.
     */
    fun autoEnsureAccessibilityIfNeeded(
        context: Context,
        force: Boolean = false,
        onResult: ((Boolean) -> Unit)? = null
    ) {
        val appCtx = context.applicationContext
        appContext = appCtx
        if (onResult != null) {
            synchronized(pendingGrantCallbacks) { pendingGrantCallbacks.add(onResult) }
        }
        if (!force && ClickerAccessibilityService.instance != null && hasWriteSecureSettings(appCtx)) {
            flushPendingGrantCallbacks(true)
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastAutoGrantMs < 2500L) {
            flushPendingGrantCallbacks(ClickerAccessibilityService.instance != null)
            return
        }

        if (isReady()) {
            lastAutoGrantMs = now
            grantExecutor.execute {
                val ok = grantPermissionsAndEnableA11y(appCtx)
                Log.i(TAG, "Auto-enable accessibility via Shizuku UserService result=$ok")
                flushPendingGrantCallbacks(ok)
            }
            return
        }

        if (hasWriteSecureSettings(appCtx)) {
            lastAutoGrantMs = now
            grantExecutor.execute {
                val ok = enableAccessibilityViaSecureSettings(appCtx, forceRebind = ClickerAccessibilityService.instance == null)
                Log.i(TAG, "Auto-enable accessibility via WRITE_SECURE_SETTINGS result=$ok")
                flushPendingGrantCallbacks(ok)
            }
            // Also bind Shizuku in background if permitted so privileged click injection is ready
            if (hasPermission()) {
                bindUserService(appCtx, autoGrantA11y = false)
            }
            return
        }

        if (hasPermission()) {
            // Pending onResult callback stays queued and will be flushed when onServiceConnected runs (or fails)
            bindUserService(appCtx, autoGrantA11y = true)
            return
        }

        flushPendingGrantCallbacks(false)
    }

    fun grantPermissionsAndEnableA11y(context: Context): Boolean {
        val appCtx = context.applicationContext
        val comp = "${appCtx.packageName}/com.pure.clicker.service.ClickerAccessibilityService"
        var remoteOk = false
        val svc = remoteService
        if (svc != null && svc.asBinder().pingBinder()) {
            remoteOk = try {
                svc.grantPermissionsAndEnableA11y(appCtx.packageName, comp)
            } catch (t: Throwable) {
                Log.w(TAG, "Remote grantPermissionsAndEnableA11y failed: ${t.message}")
                false
            }
        }
        // Always double-check / apply directly via WRITE_SECURE_SETTINGS if granted
        if (hasWriteSecureSettings(appCtx)) {
            val secureOk = enableAccessibilityViaSecureSettings(
                appCtx,
                forceRebind = !remoteOk && ClickerAccessibilityService.instance == null
            )
            if (secureOk) return true
        }
        return remoteOk
    }

    private fun enableAccessibilityViaSecureSettings(context: Context, forceRebind: Boolean): Boolean {
        return try {
            val cr = context.contentResolver
            val fullComp = "${context.packageName}/com.pure.clicker.service.ClickerAccessibilityService"
            val shortComp = "${context.packageName}/.service.ClickerAccessibilityService"
            val existing = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty().trim()
            val tokens = existing.split(":").map { it.trim() }.filter { it.isNotEmpty() && it != "null" }
            val alreadyPresent = tokens.any { it == fullComp || it == shortComp }
            val others = tokens.filter { it != fullComp && it != shortComp }.joinToString(":")

            if (alreadyPresent && !forceRebind) {
                Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
                return true
            }
            if (alreadyPresent && forceRebind) {
                Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, others)
                SystemClock.sleep(700L)
            }
            val updated = if (others.isEmpty()) fullComp else "$fullComp:$others"
            val r1 = Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, updated)
            val r2 = Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            Log.i(TAG, "enableAccessibilityViaSecureSettings put=$r1/$r2")
            r1 && r2
        } catch (t: Throwable) {
            Log.w(TAG, "enableAccessibilityViaSecureSettings failed: ${t.message}")
            false
        }
    }
}
