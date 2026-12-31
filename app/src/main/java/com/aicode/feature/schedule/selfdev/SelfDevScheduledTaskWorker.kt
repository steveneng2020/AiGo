package com.aicode.feature.schedule.selfdev

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

/** WorkManager Worker：到点后交给 Runner 执行并排下一次。 */
@HiltWorker
class SelfDevScheduledTaskWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted workerParameters: WorkerParameters,
    private val repository: SelfDevScheduledTaskRepository,
    private val runner: SelfDevScheduledTaskRunner
) : CoroutineWorker(context, workerParameters) {

    override suspend fun doWork(): Result {
        val taskId = inputData.getString(KEY_TASK_ID) ?: return Result.success()
        val task = repository.get(taskId) ?: return Result.success()
        if (!task.enabled) return Result.success()
        if (task.triggerKind == SelfDevScheduledTask.TRIGGER_COMPLETION &&
            !(task.retryAttempt > 0 && task.nextRunAt > 0L)
        ) return Result.success()
        val now = System.currentTimeMillis()
        if (task.nextRunAt > now + 60_000L) {
            // WorkManager 提前触发（系统调度抖动）：重新排到真正的下一次时间。
            runner.scheduler.schedule(task)
            return Result.success()
        }
        runner.runTask(task)
        return Result.success()
    }

    companion object {
        const val KEY_TASK_ID = "taskId"
    }
}
