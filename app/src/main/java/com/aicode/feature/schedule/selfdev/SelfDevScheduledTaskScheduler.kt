package com.aicode.feature.schedule.selfdev

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 用 WorkManager 一次性任务串起下一次触发；执行后由 Worker/Runner 再排下一次。
 * 不用 AlarmManager，避免 Android 12+ 精确闹钟权限与国产 ROM 弹窗限制。
 */
@Singleton
class SelfDevScheduledTaskScheduler @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val repository: SelfDevScheduledTaskRepository
) {
    fun schedule(task: SelfDevScheduledTask) {
        if (!task.enabled || task.nextRunAt <= 0L) {
            cancel(task.id)
            return
        }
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
    }

    fun cancel(taskId: String) {
        WorkManager.getInstance(context).cancelUniqueWork(uniqueName(taskId))
    }

    suspend fun rescheduleAll() {
        repository.load().forEach { task ->
            if (task.enabled && task.nextRunAt > 0L) schedule(task) else cancel(task.id)
        }
    }

    companion object {
        fun uniqueName(taskId: String) = "aigo-scheduled-task-$taskId"
    }
}
