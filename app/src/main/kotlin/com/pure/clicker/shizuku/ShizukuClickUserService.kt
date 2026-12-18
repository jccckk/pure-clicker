package com.pure.clicker.shizuku

import android.annotation.SuppressLint
import android.content.Context
import android.os.IBinder
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyEvent
import android.view.MotionEvent
import java.io.BufferedReader
import java.io.InputStreamReader
import java.lang.reflect.Method
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.system.exitProcess

/**
 * Privileged UserService hosted inside Shizuku's shell (UID 2000) or root (UID 0) process.
 */
class ShizukuClickUserService : IShizukuClickService.Stub {

    constructor() : super()

    @Suppress("UNUSED_PARAMETER")
    constructor(context: Context) : super()

    @Volatile
    private var inputManagerObj: Any? = null

    @Volatile
    private var injectMethod: Method? = null

    @Volatile
    private var lastInitAttemptMs = 0L

    @Volatile
    private var abortSeq = 0L

    @Volatile
    private var recordingActive = false

    @Volatile
    private var geteventProcess: java.lang.Process? = null

    private val recordedQueue = ConcurrentLinkedQueue<String>()

    override fun destroy() {
        stopTouchRecording()
        exitProcess(0)
    }

    override fun getUid(): Int = Process.myUid()

    override fun abortActiveGesture() {
        abortSeq++
    }

    private fun sleepInterruptibly(durationMs: Long, startSeq: Long): Boolean {
        if (durationMs <= 0L) return abortSeq == startSeq
        val deadline = SystemClock.elapsedRealtime() + durationMs
        while (abortSeq == startSeq) {
            val remaining = deadline - SystemClock.elapsedRealtime()
            if (remaining <= 0L) return true
            SystemClock.sleep(remaining.coerceAtMost(20L))
        }
        return false
    }

    @SuppressLint("PrivateApi", "DiscouragedPrivateApi")
    private fun ensureInputManager(): Boolean {
        if (inputManagerObj != null && injectMethod != null) return true
        val now = SystemClock.elapsedRealtime()
        if (lastInitAttemptMs > 0L && now - lastInitAttemptMs < 3000L) return false
        lastInitAttemptMs = now
        return try {
            // Try IInputManager via ServiceManager.getService("input")
            val smClass = Class.forName("android.os.ServiceManager")
            val getService = smClass.getDeclaredMethod("getService", String::class.java)
            val binder = getService.invoke(null, "input") as? IBinder
            if (binder != null) {
                val stubClass = Class.forName("android.hardware.input.IInputManager\$Stub")
                val asInterface = stubClass.getDeclaredMethod("asInterface", IBinder::class.java)
                val im = asInterface.invoke(null, binder)
                val method = im?.javaClass?.methods?.firstOrNull {
                    it.name == "injectInputEvent" &&
                        it.parameterTypes.size == 2 &&
                        InputEvent::class.java.isAssignableFrom(it.parameterTypes[0]) &&
                        it.parameterTypes[1] == Int::class.javaPrimitiveType
                }
                if (im != null && method != null) {
                    inputManagerObj = im
                    injectMethod = method
                    Log.i(TAG, "Bound IInputManager.injectInputEvent in uid=${Process.myUid()}")
                    return true
                }
            }
            // Fallback: android.hardware.input.InputManager.getInstance()
            val imClass = Class.forName("android.hardware.input.InputManager")
            val getInstance = imClass.getDeclaredMethod("getInstance")
            val im = getInstance.invoke(null)
            val method = im?.javaClass?.getMethod(
                "injectInputEvent",
                InputEvent::class.java,
                Int::class.javaPrimitiveType
            )
            if (im != null && method != null) {
                inputManagerObj = im
                injectMethod = method
                Log.i(TAG, "Bound InputManager.getInstance().injectInputEvent in uid=${Process.myUid()}")
                return true
            }
            false
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to bind IInputManager: ${t.javaClass.simpleName}: ${t.message}")
            false
        }
    }

    private fun injectEvent(event: InputEvent): Boolean {
        if (!ensureInputManager()) return false
        return try {
            val res = injectMethod?.invoke(inputManagerObj, event, INJECT_MODE_ASYNC)
            (res as? Boolean) ?: true
        } catch (t: Throwable) {
            Log.w(TAG, "injectInputEvent error: ${t.message}")
            false
        }
    }

    override fun injectTap(x: Float, y: Float, durationMs: Long): Boolean {
        val dur = durationMs.coerceIn(10L, 60000L)
        val seq = abortSeq
        if (ensureInputManager()) {
            val downTime = SystemClock.uptimeMillis()
            val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0).apply {
                source = InputDevice.SOURCE_TOUCHSCREEN
            }
            val ok1 = injectEvent(down)
            down.recycle()
            if (ok1) {
                if (dur > 0L) sleepInterruptibly(dur, seq)
                val upTime = SystemClock.uptimeMillis()
                val up = MotionEvent.obtain(downTime, upTime, MotionEvent.ACTION_UP, x, y, 0).apply {
                    source = InputDevice.SOURCE_TOUCHSCREEN
                }
                val ok2 = injectEvent(up)
                up.recycle()
                if (ok2) return true
            }
        }
        if (abortSeq != seq) return false
        // Shell fallback
        val ix = x.toInt()
        val iy = y.toInt()
        return if (dur <= 80L) {
            runShell("input", "tap", ix.toString(), iy.toString()) == 0
        } else {
            runShell("input", "swipe", ix.toString(), iy.toString(), ix.toString(), iy.toString(), dur.toString()) == 0
        }
    }

    override fun injectSwipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Boolean {
        val dur = durationMs.coerceIn(50L, 10000L)
        val seq = abortSeq
        if (ensureInputManager()) {
            val downTime = SystemClock.uptimeMillis()
            val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x1, y1, 0).apply {
                source = InputDevice.SOURCE_TOUCHSCREEN
            }
            val okDown = injectEvent(down)
            down.recycle()
            if (okDown) {
                val steps = (dur / 12L).toInt().coerceIn(5, 80)
                val stepSleep = (dur / steps).coerceAtLeast(5L)
                var lastX = x1
                var lastY = y1
                for (i in 1..steps) {
                    if (!sleepInterruptibly(stepSleep, seq)) break
                    val f = i.toFloat() / steps.toFloat()
                    lastX = x1 + (x2 - x1) * f
                    lastY = y1 + (y2 - y1) * f
                    val mv = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, lastX, lastY, 0).apply {
                        source = InputDevice.SOURCE_TOUCHSCREEN
                    }
                    injectEvent(mv)
                    mv.recycle()
                }
                val up = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, lastX, lastY, 0).apply {
                    source = InputDevice.SOURCE_TOUCHSCREEN
                }
                val okUp = injectEvent(up)
                up.recycle()
                if (okUp) return true
            }
        }
        if (abortSeq != seq) return false
        return runShell(
            "input", "swipe",
            x1.toInt().toString(), y1.toInt().toString(),
            x2.toInt().toString(), y2.toInt().toString(),
            dur.toString()
        ) == 0
    }

    override fun injectMultiTouch(xs: FloatArray?, ys: FloatArray?, durationMs: Long): Boolean {
        if (xs == null || ys == null || xs.isEmpty() || xs.size != ys.size) return false
        if (xs.size == 1) return injectTap(xs[0], ys[0], durationMs)
        if (!ensureInputManager()) return false

        val count = xs.size.coerceAtMost(10)
        val dur = durationMs.coerceIn(15L, 60000L)
        val seq = abortSeq
        val downTime = SystemClock.uptimeMillis()
        val props = Array(count) { i ->
            MotionEvent.PointerProperties().apply {
                id = i
                toolType = MotionEvent.TOOL_TYPE_FINGER
            }
        }
        val coords = Array(count) { i ->
            MotionEvent.PointerCoords().apply {
                x = xs[i]
                y = ys[i]
                pressure = 1.0f
                size = 1.0f
            }
        }

        fun releasePointers(activeCount: Int) {
            for (i in (activeCount - 1) downTo 0) {
                val action = if (i == 0) {
                    MotionEvent.ACTION_UP
                } else {
                    MotionEvent.ACTION_POINTER_UP or (i shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
                }
                val ev = MotionEvent.obtain(
                    downTime, SystemClock.uptimeMillis(), action,
                    i + 1, props.copyOf(i + 1), coords.copyOf(i + 1),
                    0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0
                )
                injectEvent(ev)
                ev.recycle()
            }
        }

        // Press pointers 0..count-1; roll back any already-pressed fingers on failure to prevent ghost touches
        var pressed = 0
        for (i in 0 until count) {
            val action = if (i == 0) {
                MotionEvent.ACTION_DOWN
            } else {
                MotionEvent.ACTION_POINTER_DOWN or (i shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
            }
            val ev = MotionEvent.obtain(
                downTime, SystemClock.uptimeMillis(), action,
                i + 1, props.copyOf(i + 1), coords.copyOf(i + 1),
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0
            )
            val ok = injectEvent(ev)
            ev.recycle()
            if (!ok) {
                if (pressed > 0) releasePointers(pressed)
                return false
            }
            pressed = i + 1
        }

        sleepInterruptibly(dur, seq)
        releasePointers(pressed)
        return true
    }

    override fun injectKeyEvent(keyCode: Int): Boolean {
        if (ensureInputManager()) {
            val now = SystemClock.uptimeMillis()
            val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0, 0, -1, 0, 0, InputDevice.SOURCE_KEYBOARD)
            val up = KeyEvent(now, now + 15L, KeyEvent.ACTION_UP, keyCode, 0, 0, -1, 0, 0, InputDevice.SOURCE_KEYBOARD)
            if (injectEvent(down) && injectEvent(up)) return true
        }
        return runShell("input", "keyevent", keyCode.toString()) == 0
    }

    override fun grantPermissionsAndEnableA11y(packageName: String?, serviceComponent: String?): Boolean {
        if (packageName.isNullOrBlank() || serviceComponent.isNullOrBlank()) return false
        return try {
            val shortComp = serviceComponent.replace("$packageName/$packageName.", "$packageName/.")

            // 1. Grant WRITE_SECURE_SETTINGS so the app itself can self-heal accessibility even if Shizuku restarts
            val rPm = runShell("/system/bin/pm", "grant", packageName, "android.permission.WRITE_SECURE_SETTINGS")
            if (rPm != 0) {
                runShell("/system/bin/cmd", "package", "grant", packageName, "android.permission.WRITE_SECURE_SETTINGS")
            }

            // 2. Grant overlay & restricted settings (Android 13-17 sideloaded APK accessibility unlock)
            runShell("/system/bin/cmd", "appops", "set", "--user", "current", packageName, "SYSTEM_ALERT_WINDOW", "allow")
            runShell("/system/bin/cmd", "appops", "set", "--user", "current", packageName, "ACCESS_RESTRICTED_SETTINGS", "allow")
            runShell("/system/bin/appops", "set", packageName, "SYSTEM_ALERT_WINDOW", "allow")
            runShell("/system/bin/appops", "set", packageName, "ACCESS_RESTRICTED_SETTINGS", "allow")

            // 3. Preserve all other enabled accessibility services and enable ours cleanly
            val existingRaw = runShellOutput("/system/bin/settings", "get", "secure", "enabled_accessibility_services").trim()
            val existingTokens = if (existingRaw.isEmpty() || existingRaw == "null") {
                emptyList()
            } else {
                existingRaw.split(":").map { it.trim() }.filter { it.isNotEmpty() && it != "null" }
            }
            val alreadyPresent = existingTokens.any { it == serviceComponent || it == shortComp }
            val others = existingTokens.filter { it != serviceComponent && it != shortComp }.joinToString(":")

            // Clean toggle if already listed (recovers services stuck in Crashed/unbound state)
            if (alreadyPresent) {
                runShell("/system/bin/settings", "put", "secure", "enabled_accessibility_services", others)
                SystemClock.sleep(800L)
            }
            val updated = if (others.isEmpty()) serviceComponent else "$serviceComponent:$others"
            val r1 = runShell("/system/bin/settings", "put", "secure", "enabled_accessibility_services", updated)
            val r2 = runShell("/system/bin/settings", "put", "secure", "accessibility_enabled", "1")
            val verify = runShellOutput("/system/bin/settings", "get", "secure", "enabled_accessibility_services").trim()
            val verified = verify.contains(serviceComponent) || verify.contains(shortComp)
            Log.i(TAG, "grantPermissionsAndEnableA11y pm=$rPm r1=$r1 r2=$r2 verified=$verified")
            verified || (r1 == 0 && r2 == 0)
        } catch (t: Throwable) {
            Log.e(TAG, "grantPermissionsAndEnableA11y failed: ${t.message}")
            false
        }
    }

    private data class TouchDeviceInfo(
        val path: String,
        val minX: Long,
        val maxX: Long,
        val minY: Long,
        val maxY: Long,
        val hasMt: Boolean,
        val isDirect: Boolean
    )

    private fun discoverTouchDevice(): TouchDeviceInfo? {
        val raw = runShellOutput("/system/bin/getevent", "-pl")
        if (raw.isBlank()) return null

        val devRegex = Regex("""^add device \d+:\s*(\S+)""")
        val axisRegex = Regex("""(ABS_MT_POSITION_X|ABS_MT_POSITION_Y|ABS_X|ABS_Y)\s*:\s*value\s+-?\d+,\s*min\s+(-?\d+),\s*max\s+(-?\d+)""")

        var curPath: String? = null
        var mtMinX = 0L; var mtMaxX = 0L; var hasMtX = false
        var mtMinY = 0L; var mtMaxY = 0L; var hasMtY = false
        var absMinX = 0L; var absMaxX = 0L; var hasAbsX = false
        var absMinY = 0L; var absMaxY = 0L; var hasAbsY = false
        var isDirect = false

        val candidates = mutableListOf<TouchDeviceInfo>()
        fun flush() {
            val p = curPath ?: return
            if (hasMtX && hasMtY && mtMaxX > mtMinX && mtMaxY > mtMinY) {
                candidates.add(TouchDeviceInfo(p, mtMinX, mtMaxX, mtMinY, mtMaxY, hasMt = true, isDirect = isDirect))
            } else if (hasAbsX && hasAbsY && absMaxX > absMinX && absMaxY > absMinY) {
                candidates.add(TouchDeviceInfo(p, absMinX, absMaxX, absMinY, absMaxY, hasMt = false, isDirect = isDirect))
            }
        }

        for (line in raw.lineSequence()) {
            val devMatch = devRegex.find(line)
            if (devMatch != null) {
                flush()
                curPath = devMatch.groupValues[1]
                mtMinX = 0L; mtMaxX = 0L; hasMtX = false
                mtMinY = 0L; mtMaxY = 0L; hasMtY = false
                absMinX = 0L; absMaxX = 0L; hasAbsX = false
                absMinY = 0L; absMaxY = 0L; hasAbsY = false
                isDirect = false
                continue
            }
            if (line.contains("INPUT_PROP_DIRECT")) {
                isDirect = true
                continue
            }
            val axisMatch = axisRegex.find(line)
            if (axisMatch != null) {
                val minV = axisMatch.groupValues[2].toLongOrNull() ?: 0L
                val maxV = axisMatch.groupValues[3].toLongOrNull() ?: 0L
                when (axisMatch.groupValues[1]) {
                    "ABS_MT_POSITION_X" -> { mtMinX = minV; mtMaxX = maxV; hasMtX = true }
                    "ABS_MT_POSITION_Y" -> { mtMinY = minV; mtMaxY = maxV; hasMtY = true }
                    "ABS_X" -> { absMinX = minV; absMaxX = maxV; hasAbsX = true }
                    "ABS_Y" -> { absMinY = minV; absMaxY = maxV; hasAbsY = true }
                }
            }
        }
        flush()

        return candidates.maxByOrNull { c ->
            (if (c.hasMt) 4 else 0) + (if (c.isDirect) 2 else 0)
        }
    }

    override fun startTouchRecording(): Boolean {
        stopTouchRecording()
        val dev = discoverTouchDevice()
        if (dev == null) {
            Log.w(TAG, "startTouchRecording: no touchscreen device found")
            return false
        }
        return try {
            val proc = ProcessBuilder("/system/bin/getevent", "-l", dev.path)
                .redirectErrorStream(true)
                .start()
            geteventProcess = proc
            recordingActive = true
            recordedQueue.clear()
            Log.i(TAG, "startTouchRecording started on ${dev.path} X=[${dev.minX}..${dev.maxX}] Y=[${dev.minY}..${dev.maxY}]")

            val spanX = (dev.maxX - dev.minX).coerceAtLeast(1L).toFloat()
            val spanY = (dev.maxY - dev.minY).coerceAtLeast(1L).toFloat()

            Thread({
                var currentSlot = 0
                var fingerDown = false
                var pendingFinish = false
                var slot0X = -1f
                var slot0Y = -1f
                var startX = 0f
                var startY = 0f
                var lastX = 0f
                var lastY = 0f
                var hasStartX = false
                var hasStartY = false
                var downTime = 0L
                var upTime = 0L
                var lastUpTime = 0L

                try {
                    BufferedReader(InputStreamReader(proc.inputStream)).use { reader ->
                        while (recordingActive) {
                            val rawLine = reader.readLine() ?: break
                            val line = rawLine.trim()
                            if (line.isEmpty()) continue
                            val parts = line.split(WHITESPACE_REGEX)
                            if (parts.size < 3) continue
                            val type = parts[0]
                            val code = parts[1]
                            val value = parts[2]

                            when (type) {
                                "EV_ABS" -> {
                                    when (code) {
                                        "ABS_MT_SLOT" -> {
                                            currentSlot = value.toLongOrNull(16)?.toInt() ?: 0
                                        }
                                        "ABS_MT_TRACKING_ID" -> {
                                            if (currentSlot == 0) {
                                                val id = value.toLongOrNull(16) ?: -1L
                                                val isRelease = value.equals("ffffffff", ignoreCase = true) || id == 0xffffffffL || id < 0L
                                                if (isRelease) {
                                                    if (fingerDown) {
                                                        pendingFinish = true
                                                        upTime = SystemClock.elapsedRealtime()
                                                    }
                                                } else if (!fingerDown) {
                                                    fingerDown = true
                                                    pendingFinish = false
                                                    hasStartX = false
                                                    hasStartY = false
                                                    downTime = SystemClock.elapsedRealtime()
                                                }
                                            }
                                        }
                                        "ABS_MT_POSITION_X", "ABS_X" -> {
                                            if (currentSlot == 0 || code == "ABS_X") {
                                                val v = value.toLongOrNull(16) ?: continue
                                                val nx = ((v - dev.minX).toFloat() / spanX).coerceIn(0f, 1f)
                                                slot0X = nx
                                                if (fingerDown) {
                                                    if (!hasStartX) {
                                                        startX = nx
                                                        hasStartX = true
                                                    }
                                                    lastX = nx
                                                }
                                            }
                                        }
                                        "ABS_MT_POSITION_Y", "ABS_Y" -> {
                                            if (currentSlot == 0 || code == "ABS_Y") {
                                                val v = value.toLongOrNull(16) ?: continue
                                                val ny = ((v - dev.minY).toFloat() / spanY).coerceIn(0f, 1f)
                                                slot0Y = ny
                                                if (fingerDown) {
                                                    if (!hasStartY) {
                                                        startY = ny
                                                        hasStartY = true
                                                    }
                                                    lastY = ny
                                                }
                                            }
                                        }
                                    }
                                }
                                "EV_KEY" -> {
                                    if (code == "BTN_TOUCH") {
                                        if ((value == "DOWN" || value == "00000001") && !fingerDown) {
                                            fingerDown = true
                                            pendingFinish = false
                                            hasStartX = false
                                            hasStartY = false
                                            downTime = SystemClock.elapsedRealtime()
                                        } else if ((value == "UP" || value == "00000000") && fingerDown) {
                                            pendingFinish = true
                                            upTime = SystemClock.elapsedRealtime()
                                        }
                                    }
                                }
                                "EV_SYN" -> {
                                    if (code == "SYN_REPORT" && fingerDown) {
                                        if (!hasStartX && slot0X >= 0f) {
                                            startX = slot0X
                                            lastX = slot0X
                                            hasStartX = true
                                        }
                                        if (!hasStartY && slot0Y >= 0f) {
                                            startY = slot0Y
                                            lastY = slot0Y
                                            hasStartY = true
                                        }
                                        if (pendingFinish) {
                                            val endNow = if (upTime > 0L) upTime else SystemClock.elapsedRealtime()
                                            if (hasStartX && hasStartY) {
                                                val dur = (endNow - downTime).coerceAtLeast(25L)
                                                val delay = if (lastUpTime == 0L) 0L else (downTime - lastUpTime).coerceIn(0L, 15000L)
                                                lastUpTime = endNow
                                                recordedQueue.offer(
                                                    String.format(
                                                        Locale.US,
                                                        "%.5f,%.5f,%.5f,%.5f,%d,%d,%d,%d",
                                                        startX, startY, lastX, lastY, dur, delay, downTime, endNow
                                                    )
                                                )
                                            }
                                            fingerDown = false
                                            pendingFinish = false
                                            hasStartX = false
                                            hasStartY = false
                                        }
                                    }
                                }
                            }
                        }
                    }
                } catch (t: Throwable) {
                    if (recordingActive) {
                        Log.w(TAG, "getevent reader ended: ${t.message}")
                    }
                }
            }, "shizuku-getevent").apply {
                isDaemon = true
                start()
            }
            true
        } catch (t: Throwable) {
            Log.e(TAG, "startTouchRecording failed: ${t.message}")
            stopTouchRecording()
            false
        }
    }

    override fun drainRecordedGestures(): String {
        val sb = StringBuilder()
        while (true) {
            val item = recordedQueue.poll() ?: break
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append(item)
        }
        return sb.toString()
    }

    override fun stopTouchRecording() {
        recordingActive = false
        val p = geteventProcess
        geteventProcess = null
        if (p != null) {
            runCatching {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                    p.destroyForcibly()
                } else {
                    p.destroy()
                }
            }
        }
        recordedQueue.clear()
    }

    private fun runShell(vararg cmd: String): Int = try {
        val proc = ProcessBuilder(*cmd).redirectErrorStream(true).start()
        val out = proc.inputStream.bufferedReader().use { it.readText() }.trim()
        val code = proc.waitFor()
        if (code != 0 && out.isNotEmpty()) {
            Log.w(TAG, "cmd=${cmd.joinToString(" ")} exit=$code out=$out")
        }
        code
    } catch (t: Throwable) {
        Log.w(TAG, "cmd=${cmd.joinToString(" ")} exception=${t.message}")
        -1
    }

    private fun runShellOutput(vararg cmd: String): String = try {
        val proc = ProcessBuilder(*cmd).redirectErrorStream(true).start()
        val out = BufferedReader(InputStreamReader(proc.inputStream)).use { it.readText() }
        proc.waitFor()
        out
    } catch (t: Throwable) {
        Log.w(TAG, "cmdOut=${cmd.joinToString(" ")} exception=${t.message}")
        ""
    }

    companion object {
        private const val TAG = "ShizukuClickUserSvc"
        private const val INJECT_MODE_ASYNC = 0
        private val WHITESPACE_REGEX = Regex("\\s+")
    }
}
