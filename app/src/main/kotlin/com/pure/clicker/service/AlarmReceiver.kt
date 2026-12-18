package com.pure.clicker.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import com.pure.clicker.data.TaskStore

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_SCHEDULED_TASK) return
        val taskId = intent.getStringExtra(EXTRA_TASK_ID) ?: return
        val task = TaskStore.getTask(context, taskId) ?: return
        task.scheduledAtMillis = 0L
        TaskStore.upsertTask(context, task)

        val svc = ClickerAccessibilityService.instance
        if (svc == null) {
            Log.w(TAG, "Scheduled task '$taskId' fired but accessibility service is not active")
            Toast.makeText(context, "定时任务「${task.name}」触发失败：请先开启无障碍服务", Toast.LENGTH_LONG).show()
            return
        }
        Log.i(TAG, "Scheduled task '${task.name}' starting now")
        Toast.makeText(context, "定时启动任务：${task.name}", Toast.LENGTH_SHORT).show()
        svc.startTask(task)
    }

    companion object {
        private const val TAG = "PureClickerAlarm"
        const val ACTION_SCHEDULED_TASK = "com.pure.clicker.ACTION_SCHEDULED_TASK"
        const val EXTRA_TASK_ID = "task_id"

        fun canScheduleExactAlarms(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            return am.canScheduleExactAlarms()
        }

        fun buildExactAlarmSettingsIntent(context: Context): Intent =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}"))
            } else {
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
            }

        fun scheduleTask(context: Context, taskId: String, triggerAtMillis: Long): Boolean {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pi = buildPendingIntent(context, taskId)
            val canExact = canScheduleExactAlarms(context)
            if (canExact) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
            }
            return canExact
        }

        fun cancelTask(context: Context, taskId: String) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            am.cancel(buildPendingIntent(context, taskId))
        }

        private fun buildPendingIntent(context: Context, taskId: String): PendingIntent {
            val intent = Intent(context, AlarmReceiver::class.java).apply {
                action = ACTION_SCHEDULED_TASK
                putExtra(EXTRA_TASK_ID, taskId)
            }
            return PendingIntent.getBroadcast(
                context,
                taskId.hashCode(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }
}
