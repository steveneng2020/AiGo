package com.aicode.feature.schedule.selfdev

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

/** 开机或应用更新后，把已启用的定时任务重新排到 AlarmManager 与 WorkManager。 */
@AndroidEntryPoint
class SelfDevScheduledTaskBootReceiver : BroadcastReceiver() {

    @Inject
    lateinit var scheduler: SelfDevScheduledTaskScheduler

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) return
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching { scheduler.rescheduleAll() }
            pendingResult.finish()
        }
    }
}
