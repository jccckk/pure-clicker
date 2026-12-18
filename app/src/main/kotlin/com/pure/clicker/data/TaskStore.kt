package com.pure.clicker.data

import android.content.Context
import android.os.Build
import android.util.DisplayMetrics
import android.view.WindowManager
import com.pure.clicker.model.ActionType
import com.pure.clicker.model.ClickAction
import com.pure.clicker.model.ClickTask
import com.pure.clicker.model.GlobalSettings
import com.pure.clicker.model.Point2D
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

object TaskStore {
    private const val PREF_NAME = "pure_clicker_store"
    private const val KEY_TASKS = "tasks_json"
    private const val KEY_TASKS_CORRUPT_BACKUP = "tasks_json_corrupt_backup"
    private const val KEY_SETTINGS = "settings_json"
    private const val KEY_INITIALIZED = "seeded_v1"
    private const val KEY_ACTIVE_TASK_ID = "active_task_id"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun screenSize(context: Context): Pair<Int, Int> {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.maximumWindowMetrics.bounds
            val w = bounds.width()
            val h = bounds.height()
            if (w > 0 && h > 0) {
                return w.coerceAtLeast(320) to h.coerceAtLeast(320)
            }
        }
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(dm)
        return (dm.widthPixels.coerceAtLeast(320)) to (dm.heightPixels.coerceAtLeast(320))
    }

    fun loadTasks(context: Context): MutableList<ClickTask> {
        val p = prefs(context)
        if (!p.getBoolean(KEY_INITIALIZED, false)) {
            val seeded = createStarterTasks(context)
            saveTasks(context, seeded)
            p.edit().putBoolean(KEY_INITIALIZED, true).apply()
            return seeded
        }
        val raw = p.getString(KEY_TASKS, null) ?: return mutableListOf()
        return try {
            val arr = JSONArray(raw)
            val list = mutableListOf<ClickTask>()
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { list.add(ClickTask.fromJson(it)) }
            }
            list
        } catch (e: Exception) {
            android.util.Log.e("PureClickerStore", "Failed to parse stored tasks JSON; preserving raw backup", e)
            if (p.getString(KEY_TASKS_CORRUPT_BACKUP, null) == null) {
                p.edit().putString(KEY_TASKS_CORRUPT_BACKUP, raw).apply()
            }
            mutableListOf()
        }
    }

    /**
     * Clears stale past scheduled timestamps (e.g. after reboot when alarms do not survive).
     */
    fun clearExpiredSchedules(context: Context) {
        val list = loadTasks(context)
        val now = System.currentTimeMillis()
        var changed = false
        for (t in list) {
            if (t.scheduledAtMillis in 1L..now) {
                t.scheduledAtMillis = 0L
                changed = true
            }
        }
        if (changed) saveTasks(context, list)
    }

    fun saveTasks(context: Context, tasks: List<ClickTask>) {
        val arr = JSONArray()
        tasks.forEach { arr.put(it.toJson()) }
        prefs(context).edit().putString(KEY_TASKS, arr.toString()).apply()
    }

    fun getTask(context: Context, taskId: String): ClickTask? =
        loadTasks(context).firstOrNull { it.id == taskId }

    fun upsertTask(context: Context, task: ClickTask) {
        if (task.refWidth <= 0 || task.refHeight <= 0) {
            val (w, h) = screenSize(context)
            task.refWidth = w
            task.refHeight = h
        }
        val list = loadTasks(context)
        val idx = list.indexOfFirst { it.id == task.id }
        val prevUpdatedAt = if (idx >= 0) list[idx].updatedAtMillis else 0L
        task.updatedAtMillis = maxOf(System.currentTimeMillis(), prevUpdatedAt + 1L)
        if (idx >= 0) list[idx] = task else list.add(0, task)
        saveTasks(context, list)
    }

    fun deleteTask(context: Context, taskId: String) {
        val list = loadTasks(context)
        list.removeAll { it.id == taskId }
        saveTasks(context, list)
    }

    fun nextDuplicateName(sourceName: String, existingNames: Set<String>): String {
        val baseName = sourceName.replace(Regex("""\s*\(副本(\s*\d+)?\)$"""), "").trim().ifEmpty { sourceName }
        var copyName = "$baseName (副本)"
        var seq = 2
        while (copyName in existingNames) {
            copyName = "$baseName (副本 $seq)"
            seq++
        }
        return copyName
    }

    fun duplicateTask(context: Context, taskId: String): ClickTask? {
        val list = loadTasks(context)
        val src = list.firstOrNull { it.id == taskId } ?: return null
        val copyName = nextDuplicateName(src.name, list.map { it.name }.toSet())
        val copy = src.deepCopy(newId = true, newName = copyName)
        list.add(0, copy)
        saveTasks(context, list)
        return copy
    }

    fun exportTaskJson(task: ClickTask): String = task.toJson().toString(2)

    data class ImportResult(val task: ClickTask, val autoScaled: Boolean, val sourceResolution: String?)

    fun importTaskJson(context: Context, jsonText: String): ClickTask =
        importTaskJsonDetailed(context, jsonText).task

    fun parseImportedTaskJson(jsonText: String): ClickTask {
        val trimmed = jsonText.trim()
        if (trimmed.isEmpty()) throw IllegalArgumentException("请输入任务 JSON 内容")
        val obj = JSONObject(trimmed)
        if (!obj.has("actions") || obj.optJSONArray("actions") == null) {
            throw IllegalArgumentException("JSON 缺少有效的 actions 动作列表")
        }
        return ClickTask.fromJson(obj)
    }

    fun importTaskJsonDetailed(context: Context, jsonText: String): ImportResult {
        val parsed = parseImportedTaskJson(jsonText)
        val (sw, sh) = screenSize(context)
        var imported = parsed.deepCopy(newId = true, newName = parsed.name.ifBlank { "导入任务" })
        var autoScaled = false
        var srcRes: String? = null
        if (imported.refWidth > 0 && imported.refHeight > 0 &&
            (imported.refWidth != sw || imported.refHeight != sh)
        ) {
            val sameOrientation = (imported.refWidth > imported.refHeight) == (sw > sh)
            if (sameOrientation) {
                srcRes = "${imported.refWidth}×${imported.refHeight}"
                imported = imported.scaledTo(sw, sh)
                autoScaled = true
            }
        }
        upsertTask(context, imported)
        return ImportResult(imported, autoScaled, srcRes)
    }

    fun loadSettings(context: Context): GlobalSettings {
        val raw = prefs(context).getString(KEY_SETTINGS, null) ?: return GlobalSettings()
        return try {
            GlobalSettings.fromJson(JSONObject(raw))
        } catch (_: Exception) {
            GlobalSettings()
        }
    }

    fun saveSettings(context: Context, settings: GlobalSettings) {
        prefs(context).edit().putString(KEY_SETTINGS, settings.toJson().toString()).apply()
    }

    /**
     * Applies [settings] default loop count, interval, and durations to every stored task
     * and persists the updated list. Returns the updated tasks for live overlay synchronization.
     */
    fun applySettingsToAllTasks(context: Context, settings: GlobalSettings): List<ClickTask> {
        val list = loadTasks(context)
        if (list.isEmpty()) return emptyList()
        val now = System.currentTimeMillis()
        for (task in list) {
            task.applyGlobalDefaults(settings)
            task.updatedAtMillis = maxOf(now, task.updatedAtMillis + 1L)
        }
        saveTasks(context, list)
        return list
    }

    fun getActiveTaskId(context: Context): String? =
        prefs(context).getString(KEY_ACTIVE_TASK_ID, null)

    fun setActiveTaskId(context: Context, taskId: String) {
        prefs(context).edit().putString(KEY_ACTIVE_TASK_ID, taskId).apply()
    }

    fun getActiveTask(context: Context): ClickTask? {
        val tasks = loadTasks(context)
        if (tasks.isEmpty()) return null
        val savedId = getActiveTaskId(context)
        return tasks.firstOrNull { it.id == savedId } ?: tasks.first()
    }

    private fun createStarterTasks(context: Context): MutableList<ClickTask> {
        val (w, h) = screenSize(context)
        val cx = w * 0.52f
        val cy = h * 0.62f
        val areaW = (w * 0.22f).coerceIn(160f, 340f)
        val areaH = (h * 0.18f).coerceIn(120f, 220f)

        val demoHighFreq = ClickTask(
            id = UUID.randomUUID().toString(),
            name = "演示：高频连点 + 区域随机",
            loopCount = 5,
            refWidth = w,
            refHeight = h,
            actions = mutableListOf(
                ClickAction(
                    type = ActionType.SINGLE_CLICK,
                    x = cx - w * 0.16f,
                    y = cy,
                    pressDurationMs = 25L,
                    intervalMs = 60L,
                    repeatCount = 5
                ),
                ClickAction(
                    type = ActionType.AREA_CLICK,
                    x = cx + w * 0.16f,
                    y = cy,
                    areaWidth = areaW,
                    areaHeight = areaH,
                    pressDurationMs = 25L,
                    intervalMs = 70L,
                    repeatCount = 3
                )
            )
        )

        val demoMultiSwipe = ClickTask(
            id = UUID.randomUUID().toString(),
            name = "演示：同时多点 + 滑动轨迹",
            loopCount = 3,
            refWidth = w,
            refHeight = h,
            actions = mutableListOf(
                ClickAction(
                    type = ActionType.MULTI_TOUCH,
                    x = cx,
                    y = cy,
                    multiPoints = mutableListOf(
                        Point2D(cx - w * 0.16f, cy - h * 0.08f),
                        Point2D(cx + w * 0.16f, cy + h * 0.06f)
                    ),
                    pressDurationMs = 45L,
                    intervalMs = 150L,
                    repeatCount = 2
                ),
                ClickAction(
                    type = ActionType.SWIPE,
                    x = cx - w * 0.20f,
                    y = cy + h * 0.12f,
                    endX = cx + w * 0.20f,
                    endY = cy - h * 0.08f,
                    pressDurationMs = 260L,
                    intervalMs = 180L,
                    repeatCount = 1
                )
            )
        )

        return mutableListOf(demoHighFreq, demoMultiSwipe)
    }
}
