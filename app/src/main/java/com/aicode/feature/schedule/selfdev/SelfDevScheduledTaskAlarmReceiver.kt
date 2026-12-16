package com.aicode.feature.schedule.selfdev

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import dagger.hilt.android.AndroidEntryPoint

/**
 * AlarmManager 到点后的入口：用 REPLACE 把同一 uniqueName 的延迟 Work 换成无延迟立即执行，
 * 复用 Worker 里的 enabled 校验、提前触发重排与 Runner 执行逻辑。
 */
@AndroidEntryPoint
class SelfDevScheduledTaskAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_ALARM) return
        val taskId = intent.getStringExtra(SelfDevScheduledTaskWorker.KEY_TASK_ID) ?: return
        val request = OneTimeWorkRequestBuilder<SelfDevScheduledTaskWorker>()
            .setInputData(workDataOf(SelfDevScheduledTaskWorker.KEY_TASK_ID to taskId))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            SelfDevScheduledTaskScheduler.uniqueName(taskId),
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    companion object {
        const val ACTION_ALARM = "com.aigo.action.SCHEDULED_TASK_ALARM"
    }
}
