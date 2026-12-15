package com.aicode.feature.schedule.selfdev

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import com.aicode.R
import com.aicode.feature.settings.data.repository.AppIconManager
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** 定时任务执行结果通知；渠道不存在时懒创建。 */
@Singleton
class SelfDevScheduledTaskNotifier @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    fun notifyResult(task: SelfDevScheduledTask, status: String, result: String) {
        runCatching {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            ensureChannel(manager)
            val ok = status == "success"
            val title = if (ok) "定时任务完成：${task.title}" else "定时任务未成功：${task.title}"
            val body = result.ifBlank { if (ok) "已执行" else "状态：$status" }.take(300)
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(AppIconManager.smallIconRes(context))
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()
            manager.notify(task.id.hashCode(), notification)
        }
    }

    private fun ensureChannel(manager: NotificationManager) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.notification_channel_scheduled_task),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = context.getString(R.string.notification_channel_scheduled_task_desc)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        private const val CHANNEL_ID = "scheduled_task_results"
    }
}
