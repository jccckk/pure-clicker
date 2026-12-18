package com.pure.clicker.model

import com.pure.clicker.util.InputBounds
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class ActionType(val label: String, val shortTag: String, val colorHex: Int) {
    SINGLE_CLICK("单击", "单", 0xFF3B82F6.toInt()),
    DOUBLE_CLICK("双击", "双", 0xFF06B6D4.toInt()),
    LONG_PRESS("长按", "长", 0xFFA855F7.toInt()),
    AREA_CLICK("区域点击", "区", 0xFFF97316.toInt()),
    MULTI_TOUCH("同时多点", "多", 0xFF22C55E.toInt()),
    SWIPE("滑动", "滑", 0xFF14B8A6.toInt()),
    GLOBAL_BACK("返回", "返", 0xFF64748B.toInt()),
    GLOBAL_HOME("主页", "主", 0xFF475569.toInt());

    val needsMarker: Boolean
        get() = this != GLOBAL_BACK && this != GLOBAL_HOME

    companion object {
        fun fromName(name: String): ActionType =
            entries.firstOrNull { it.name == name } ?: SINGLE_CLICK
    }
}

data class Point2D(
    var x: Float,
    var y: Float
) {
    fun copyPoint(): Point2D = Point2D(x, y)

    fun toJson(): JSONObject = JSONObject().apply {
        put("x", x.toDouble())
        put("y", y.toDouble())
    }

    companion object {
        fun fromJson(obj: JSONObject): Point2D = Point2D(
            x = obj.optDouble("x", 300.0).toFloat(),
            y = obj.optDouble("y", 600.0).toFloat()
        )
    }
}

data class ClickAction(
    val id: String = UUID.randomUUID().toString(),
    var type: ActionType = ActionType.SINGLE_CLICK,
    var x: Float = 540f,
    var y: Float = 960f,
    var endX: Float = 540f,
    var endY: Float = 560f,
    var areaWidth: Float = 220f,
    var areaHeight: Float = 220f,
    var multiPoints: MutableList<Point2D> = mutableListOf(),
    var pressDurationMs: Long = 50L,
    var intervalMs: Long = 100L,
    var repeatCount: Int = 1,
    var delayBeforeMs: Long = 0L,
    var randomOffsetPx: Int = -1,
    var randomDelayMs: Int = -1
) {
    fun deepCopy(newId: Boolean = false): ClickAction = copy(
        id = if (newId) UUID.randomUUID().toString() else id,
        multiPoints = multiPoints.map { it.copyPoint() }.toMutableList()
    )

    fun summary(): String = when (type) {
        ActionType.SINGLE_CLICK -> "(${x.toInt()},${y.toInt()}) · ${repeatCount}次 · 间隔${intervalMs}ms"
        ActionType.DOUBLE_CLICK -> "(${x.toInt()},${y.toInt()}) · 双击${repeatCount}次 · 间隔${intervalMs}ms"
        ActionType.LONG_PRESS -> "(${x.toInt()},${y.toInt()}) · 按住${pressDurationMs}ms · ${repeatCount}次"
        ActionType.AREA_CLICK -> "中心(${x.toInt()},${y.toInt()}) ${areaWidth.toInt()}×${areaHeight.toInt()} · ${repeatCount}次"
        ActionType.MULTI_TOUCH -> "${multiPoints.size}指并发 · ${repeatCount}次 · 间隔${intervalMs}ms"
        ActionType.SWIPE -> "(${x.toInt()},${y.toInt()})→(${endX.toInt()},${endY.toInt()}) · ${pressDurationMs}ms"
        ActionType.GLOBAL_BACK -> "系统返回 · 延迟${delayBeforeMs}ms"
        ActionType.GLOBAL_HOME -> "返回桌面 · 延迟${delayBeforeMs}ms"
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("type", type.name)
        put("x", x.toDouble())
        put("y", y.toDouble())
        put("endX", endX.toDouble())
        put("endY", endY.toDouble())
        put("areaWidth", areaWidth.toDouble())
        put("areaHeight", areaHeight.toDouble())
        put("multiPoints", JSONArray().apply { multiPoints.forEach { put(it.toJson()) } })
        put("pressDurationMs", pressDurationMs)
        put("intervalMs", intervalMs)
        put("repeatCount", repeatCount)
        put("delayBeforeMs", delayBeforeMs)
        put("randomOffsetPx", randomOffsetPx)
        put("randomDelayMs", randomDelayMs)
    }

    companion object {
        /**
         * Single factory used by both floating overlay and TaskEditorActivity so newly created
         * steps always share identical defaults, coordinates, and timing rules.
         */
        fun createDefault(
            type: ActionType,
            settings: GlobalSettings,
            cx: Float,
            cy: Float,
            screenW: Int,
            screenH: Int
        ): ClickAction {
            val sw = screenW.coerceAtLeast(320).toFloat()
            val sh = screenH.coerceAtLeast(320).toFloat()
            return when (type) {
                ActionType.SINGLE_CLICK -> ClickAction(
                    type = type, x = cx, y = cy,
                    pressDurationMs = settings.defaultPressDurationMs,
                    intervalMs = settings.defaultClickIntervalMs
                )
                ActionType.DOUBLE_CLICK -> ClickAction(
                    type = type, x = cx, y = cy,
                    pressDurationMs = settings.defaultPressDurationMs,
                    intervalMs = settings.defaultClickIntervalMs.coerceAtLeast(120L)
                )
                ActionType.LONG_PRESS -> ClickAction(
                    type = type, x = cx, y = cy,
                    pressDurationMs = settings.defaultLongPressMs,
                    intervalMs = settings.defaultClickIntervalMs
                )
                ActionType.AREA_CLICK -> ClickAction(
                    type = type, x = cx, y = cy,
                    areaWidth = 220f, areaHeight = 220f,
                    pressDurationMs = settings.defaultPressDurationMs,
                    intervalMs = settings.defaultClickIntervalMs
                )
                ActionType.MULTI_TOUCH -> ClickAction(
                    type = type, x = cx, y = cy,
                    multiPoints = mutableListOf(
                        Point2D((cx - 110f).coerceAtLeast(80f), cy),
                        Point2D((cx + 110f).coerceAtMost((sw - 80f).coerceAtLeast(80f)), cy)
                    ),
                    pressDurationMs = settings.defaultPressDurationMs,
                    intervalMs = settings.defaultClickIntervalMs
                )
                ActionType.SWIPE -> ClickAction(
                    type = type,
                    x = cx,
                    y = (cy + 110f).coerceAtMost((sh - 90f).coerceAtLeast(120f)),
                    endX = cx,
                    endY = (cy - 110f).coerceAtLeast(120f),
                    pressDurationMs = settings.defaultSwipeDurationMs,
                    intervalMs = settings.defaultClickIntervalMs
                )
                ActionType.GLOBAL_BACK, ActionType.GLOBAL_HOME -> ClickAction(
                    type = type, x = cx, y = cy,
                    intervalMs = settings.defaultClickIntervalMs.coerceAtLeast(200L)
                )
            }
        }

        fun fromJson(obj: JSONObject): ClickAction {
            val pts = mutableListOf<Point2D>()
            val arr = obj.optJSONArray("multiPoints")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { pts.add(Point2D.fromJson(it)) }
                }
            }
            return ClickAction(
                id = obj.optString("id", UUID.randomUUID().toString()),
                type = ActionType.fromName(obj.optString("type", ActionType.SINGLE_CLICK.name)),
                x = obj.optDouble("x", 540.0).toFloat(),
                y = obj.optDouble("y", 960.0).toFloat(),
                endX = obj.optDouble("endX", 540.0).toFloat(),
                endY = obj.optDouble("endY", 560.0).toFloat(),
                areaWidth = obj.optDouble("areaWidth", 220.0).toFloat(),
                areaHeight = obj.optDouble("areaHeight", 220.0).toFloat(),
                multiPoints = pts,
                pressDurationMs = obj.optLong("pressDurationMs", 50L),
                intervalMs = obj.optLong("intervalMs", 100L),
                repeatCount = obj.optLong("repeatCount", 1L).coerceIn(1L, InputBounds.MAX_REPEAT_COUNT.toLong()).toInt(),
                delayBeforeMs = obj.optLong("delayBeforeMs", 0L).coerceIn(0L, InputBounds.MAX_DELAY_MS),
                randomOffsetPx = obj.optInt("randomOffsetPx", -1),
                randomDelayMs = obj.optInt("randomDelayMs", -1)
            )
        }
    }
}

data class ClickTask(
    val id: String = UUID.randomUUID().toString(),
    var name: String = "新连点任务",
    var loopCount: Int = 0, // 0 = 无限循环
    var actions: MutableList<ClickAction> = mutableListOf(),
    var isRecorded: Boolean = false,
    var scheduledAtMillis: Long = 0L,
    var updatedAtMillis: Long = System.currentTimeMillis(),
    var refWidth: Int = 0,
    var refHeight: Int = 0
) {
    fun deepCopy(newId: Boolean = false, newName: String? = null): ClickTask = copy(
        id = if (newId) UUID.randomUUID().toString() else id,
        name = newName ?: name,
        actions = actions.map { it.deepCopy(newId = newId) }.toMutableList(),
        scheduledAtMillis = if (newId) 0L else scheduledAtMillis,
        updatedAtMillis = if (newId) System.currentTimeMillis() else updatedAtMillis
    )

    /**
     * Proportionally scales all coordinate-based actions from (refWidth, refHeight) to (targetW, targetH).
     * Returns a deep copy stamped with the new reference dimensions.
     */
    fun scaledTo(targetW: Int, targetH: Int): ClickTask {
        val copy = deepCopy()
        if (refWidth <= 0 || refHeight <= 0 || targetW <= 0 || targetH <= 0) {
            copy.refWidth = targetW
            copy.refHeight = targetH
            return copy
        }
        if (refWidth == targetW && refHeight == targetH) return copy
        val sx = targetW.toFloat() / refWidth.toFloat()
        val sy = targetH.toFloat() / refHeight.toFloat()
        val maxX = targetW.toFloat()
        val maxY = targetH.toFloat()
        for (a in copy.actions) {
            if (!a.type.needsMarker) continue
            a.x = (a.x * sx).coerceIn(0f, maxX)
            a.y = (a.y * sy).coerceIn(0f, maxY)
            if (a.type == ActionType.SWIPE) {
                a.endX = (a.endX * sx).coerceIn(0f, maxX)
                a.endY = (a.endY * sy).coerceIn(0f, maxY)
            }
            if (a.type == ActionType.AREA_CLICK) {
                a.areaWidth = (a.areaWidth * sx).coerceIn(60f, 1000f)
                a.areaHeight = (a.areaHeight * sy).coerceIn(60f, 1000f)
            }
            if (a.type == ActionType.MULTI_TOUCH) {
                for (pt in a.multiPoints) {
                    pt.x = (pt.x * sx).coerceIn(0f, maxX)
                    pt.y = (pt.y * sy).coerceIn(0f, maxY)
                }
            }
        }
        copy.refWidth = targetW
        copy.refHeight = targetH
        return copy
    }

    /**
     * Overwrites this task's loop count and every action's interval / duration
     * with the defaults from [settings], preserving coordinates, areas, multi-touch points,
     * repeat counts, pre-step delays, name, and reference resolution.
     */
    fun applyGlobalDefaults(settings: GlobalSettings) {
        loopCount = settings.defaultLoopCount
        for (action in actions) {
            action.intervalMs = settings.defaultClickIntervalMs
            when (action.type) {
                ActionType.SINGLE_CLICK,
                ActionType.DOUBLE_CLICK,
                ActionType.AREA_CLICK,
                ActionType.MULTI_TOUCH -> {
                    action.pressDurationMs = settings.defaultPressDurationMs
                }
                ActionType.LONG_PRESS -> {
                    action.pressDurationMs = settings.defaultLongPressMs
                }
                ActionType.SWIPE -> {
                    action.pressDurationMs = settings.defaultSwipeDurationMs
                }
                ActionType.GLOBAL_BACK,
                ActionType.GLOBAL_HOME -> Unit
            }
        }
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("loopCount", loopCount)
        put("isRecorded", isRecorded)
        put("scheduledAtMillis", scheduledAtMillis)
        put("updatedAtMillis", updatedAtMillis)
        put("refWidth", refWidth)
        put("refHeight", refHeight)
        put("actions", JSONArray().apply { actions.forEach { put(it.toJson()) } })
    }

    companion object {
        fun fromJson(obj: JSONObject): ClickTask {
            val acts = mutableListOf<ClickAction>()
            val arr = obj.optJSONArray("actions")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { acts.add(ClickAction.fromJson(it)) }
                }
            }
            return ClickTask(
                id = obj.optString("id", UUID.randomUUID().toString()),
                name = obj.optString("name", "未命名任务"),
                loopCount = obj.optLong("loopCount", 0L).coerceIn(0L, InputBounds.MAX_LOOP_COUNT.toLong()).toInt(),
                actions = acts,
                isRecorded = obj.optBoolean("isRecorded", false),
                scheduledAtMillis = obj.optLong("scheduledAtMillis", 0L),
                updatedAtMillis = obj.optLong("updatedAtMillis", System.currentTimeMillis()),
                refWidth = obj.optInt("refWidth", 0).coerceAtLeast(0),
                refHeight = obj.optInt("refHeight", 0).coerceAtLeast(0)
            )
        }
    }
}

data class GlobalSettings(
    var defaultClickIntervalMs: Long = 100L,
    var defaultPressDurationMs: Long = 50L,
    var defaultLongPressMs: Long = 800L,
    var defaultSwipeDurationMs: Long = 300L,
    var defaultLoopCount: Int = 0,
    var randomOffsetPx: Int = 5,
    var randomDelayMs: Int = 5,
    var enableRandomDelay: Boolean = true,
    var showTouchIndicator: Boolean = true,
    var autoCollapseOnRun: Boolean = true,
    var autoCollapseOnLandscape: Boolean = true,
    var volumeDownLongPressStop: Boolean = true,
    var markerSizeDp: Int = 44,
    var countdownBeforeRun: Boolean = false,
    var useShizukuElevation: Boolean = false,
    var maxRunSeconds: Int = 0, // 0 = 不限时长
    var overrideAllTasks: Boolean = false // true = 新旧方案一起生效，false = 仅作用于新建方案
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("defaultClickIntervalMs", defaultClickIntervalMs)
        put("defaultPressDurationMs", defaultPressDurationMs)
        put("defaultLongPressMs", defaultLongPressMs)
        put("defaultSwipeDurationMs", defaultSwipeDurationMs)
        put("defaultLoopCount", defaultLoopCount)
        put("randomOffsetPx", randomOffsetPx)
        put("randomDelayMs", randomDelayMs)
        put("enableRandomDelay", enableRandomDelay)
        put("showTouchIndicator", showTouchIndicator)
        put("autoCollapseOnRun", autoCollapseOnRun)
        put("autoCollapseOnLandscape", autoCollapseOnLandscape)
        put("volumeDownLongPressStop", volumeDownLongPressStop)
        put("markerSizeDp", markerSizeDp)
        put("countdownBeforeRun", countdownBeforeRun)
        put("useShizukuElevation", useShizukuElevation)
        put("maxRunSeconds", maxRunSeconds)
        put("overrideAllTasks", overrideAllTasks)
    }

    companion object {
        fun fromJson(obj: JSONObject): GlobalSettings = GlobalSettings(
            defaultClickIntervalMs = obj.optLong("defaultClickIntervalMs", 100L).coerceIn(InputBounds.MIN_INTERVAL_MS, InputBounds.MAX_INTERVAL_MS),
            defaultPressDurationMs = obj.optLong("defaultPressDurationMs", 50L).coerceIn(10L, 60000L),
            defaultLongPressMs = obj.optLong("defaultLongPressMs", 800L).coerceIn(200L, 60000L),
            defaultSwipeDurationMs = obj.optLong("defaultSwipeDurationMs", 300L).coerceIn(50L, 10000L),
            defaultLoopCount = obj.optLong("defaultLoopCount", 0L).coerceIn(0L, InputBounds.MAX_LOOP_COUNT.toLong()).toInt(),
            randomOffsetPx = obj.optInt("randomOffsetPx", 5).coerceIn(0, 100),
            randomDelayMs = obj.optInt("randomDelayMs", 5).coerceIn(0, 1000),
            enableRandomDelay = obj.optBoolean("enableRandomDelay", true),
            showTouchIndicator = obj.optBoolean("showTouchIndicator", true),
            autoCollapseOnRun = obj.optBoolean("autoCollapseOnRun", true),
            autoCollapseOnLandscape = obj.optBoolean("autoCollapseOnLandscape", true),
            volumeDownLongPressStop = obj.optBoolean("volumeDownLongPressStop", true),
            markerSizeDp = obj.optInt("markerSizeDp", 44).coerceIn(24, 64),
            countdownBeforeRun = obj.optBoolean("countdownBeforeRun", false),
            useShizukuElevation = obj.optBoolean("useShizukuElevation", false),
            maxRunSeconds = obj.optLong("maxRunSeconds", 0L).coerceIn(0L, InputBounds.MAX_RUN_SECONDS.toLong()).toInt(),
            overrideAllTasks = obj.optBoolean("overrideAllTasks", false)
        )
    }
}
