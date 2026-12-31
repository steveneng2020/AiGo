package com.aicode.feature.schedule.selfdev

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 下一次触发同时交给 WorkManager（兜底）与 AlarmManager（RTC_WAKEUP 靠近绝对时间，
 * 减少 Doze/国产 ROM 对 WorkManager 的延迟）。执行后由 Worker/Runner 再排下一次。
 */
@Singleton
class SelfDevScheduledTaskScheduler @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val repository: SelfDevScheduledTaskRepository
) {
    private val dispatchLock = Any()

    fun schedule(task: SelfDevScheduledTask) = reconcile(task.id)

    fun reconcile(taskId: String) = synchronized(dispatchLock) {
        val current = repository.tasks.value.firstOrNull { it.id == taskId }
        val completionRetry = current?.triggerKind == SelfDevScheduledTask.TRIGGER_COMPLETION &&
            current.retryAttempt > 0 && current.nextRunAt > 0L
        if (current == null || !current.enabled || current.nextRunAt <= 0L ||
            (current.triggerKind == SelfDevScheduledTask.TRIGGER_COMPLETION && !completionRetry)
        ) {
            cancelLocked(taskId)
        } else {
            scheduleLocked(current)
        }
    }

    private fun scheduleLocked(task: SelfDevScheduledTask) {
        val delay = (task.nextRunAt - System.currentTimeMillis()).coerceAtLeast(0L)
        val request = OneTimeWorkRequestBuilder<SelfDevScheduledTaskWorker>()
            .setInputData(workDataOf(SelfDevScheduledTaskWorker.KEY_TASK_ID to task.id))
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            uniqueName(task.id),
            ExistingWorkPolicy.REPLACE,
            request
        )
        scheduleAlarm(task.id, task.nextRunAt)
    }

    private fun scheduleAlarm(taskId: String, triggerAt: Long) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            alarmRequestCode(taskId),
            alarmIntent(taskId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
            // Android 12+ 未获精确闹钟授权时不弹窗索权，退回非精确唤醒。
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
        } else {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
        }
    }

    fun cancel(taskId: String) = synchronized(dispatchLock) {
        cancelLocked(taskId)
    }

    private fun cancelLocked(taskId: String) {
        WorkManager.getInstance(context).cancelUniqueWork(uniqueName(taskId))
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            alarmRequestCode(taskId),
            alarmIntent(taskId),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        ) ?: return
        alarmManager.cancel(pendingIntent)
        pendingIntent.cancel()
    }

    private fun alarmIntent(taskId: String): Intent =
        Intent(context, SelfDevScheduledTaskAlarmReceiver::class.java).apply {
            action = SelfDevScheduledTaskAlarmReceiver.ACTION_ALARM
            putExtra(SelfDevScheduledTaskWorker.KEY_TASK_ID, taskId)
        }

    suspend fun rescheduleAll() {
        repository.load().forEach { task -> reconcile(task.id) }
    }

    companion object {
        fun uniqueName(taskId: String) = "aigo-scheduled-task-$taskId"

        fun alarmRequestCode(taskId: String): Int = taskId.hashCode()
    }
}
