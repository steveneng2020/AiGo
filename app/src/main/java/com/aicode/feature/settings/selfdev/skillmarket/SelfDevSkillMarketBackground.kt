package com.aicode.feature.settings.selfdev.skillmarket

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.aicode.core.util.FileLogger
import com.aicode.feature.settings.data.repository.AppIconManager
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

internal object SelfDevSkillMarketBackgroundPolicy {
    const val WORK_NAME = "selfdev_skill_market_background_refresh"
    const val INTERVAL_HOURS = 12L
    const val FLEX_MINUTES = 30L
    const val STATE_PREFS = "skill_market_background_state"
    const val KEY_NOTIFIED_SIGNATURE = "notified_signature"

    fun unseenSignature(
        entries: List<SelfDevSkillMarketEntry>,
        unseenIds: Set<String>
    ): String = entries
        .filter { it.id in unseenIds }
        .sortedBy { it.id }
        .joinToString("|") { "${it.id}:${it.sha256}" }

    fun shouldNotify(signature: String, lastNotified: String): Boolean =
        signature.isNotBlank() && signature != lastNotified
}

/** 技能市场后台更新通知；无权限或用户关闭通知时静默返回 false。 */
@Singleton
class SelfDevSkillMarketNotification @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    fun notifyUpdates(count: Int): Boolean {
        if (count <= 0) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        val compat = NotificationManagerCompat.from(context)
        if (!compat.areNotificationsEnabled()) return false
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        return runCatching {
            ensureChannel(manager)
            val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)
                ?.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val pending = launchIntent?.let {
                PendingIntent.getActivity(
                    context,
                    0,
                    it,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            }
            val body = "发现 $count 个已安装技能包可更新，点击查看"
            val builder = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(AppIconManager.smallIconRes(context))
                .setContentTitle("技能包有更新")
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            pending?.let { builder.setContentIntent(it) }
            manager.notify(NOTIFICATION_ID, builder.build())
            true
        }.getOrDefault(false)
    }

    private fun ensureChannel(manager: NotificationManager) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "技能包更新",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "后台检查到已安装技能包有新版本时通知"
            setShowBadge(true)
        }
        manager.createNotificationChannel(channel)
    }

    private companion object {
        const val CHANNEL_ID = "skill_market_updates"
        const val NOTIFICATION_ID = 0x5A17
    }
}

/** 定期检查技能目录，并在出现未查看的已安装包更新时推送通知。 */
@HiltWorker
class SelfDevSkillMarketBackgroundWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted workerParameters: WorkerParameters,
    private val updater: SelfDevSkillMarketUpdater,
    private val repository: SelfDevSkillMarketRepository,
    private val notification: SelfDevSkillMarketNotification
) : CoroutineWorker(context, workerParameters) {

    override suspend fun doWork(): Result {
        runCatching { updater.refreshIfDue(force = false) }
            .onFailure { FileLogger.w(TAG, "后台刷新技能目录失败: ${it.message}") }
        val entries = runCatching { repository.loadCachedOrBundled() }.getOrDefault(emptyList())
        val records = runCatching { repository.installedRecords() }.getOrDefault(emptyMap())
        val seen = runCatching { repository.seenUpdates() }.getOrDefault(emptyMap())
        val unseenIds = SelfDevSkillMarketUpdatePolicy.unseenUpdateIds(entries, records, seen)
        val signature = SelfDevSkillMarketBackgroundPolicy.unseenSignature(entries, unseenIds)
        val prefs = applicationContext.getSharedPreferences(
            SelfDevSkillMarketBackgroundPolicy.STATE_PREFS,
            Context.MODE_PRIVATE
        )
        val lastNotified = prefs.getString(
            SelfDevSkillMarketBackgroundPolicy.KEY_NOTIFIED_SIGNATURE,
            ""
        ).orEmpty()
        if (signature.isBlank()) {
            if (lastNotified.isNotEmpty()) {
                prefs.edit().remove(SelfDevSkillMarketBackgroundPolicy.KEY_NOTIFIED_SIGNATURE).apply()
            }
            return Result.success()
        }
        if (!SelfDevSkillMarketBackgroundPolicy.shouldNotify(signature, lastNotified)) {
            return Result.success()
        }
        if (notification.notifyUpdates(unseenIds.size)) {
            prefs.edit()
                .putString(SelfDevSkillMarketBackgroundPolicy.KEY_NOTIFIED_SIGNATURE, signature)
                .apply()
        }
        return Result.success()
    }

    private companion object {
        const val TAG = "SelfDevSkillMarketBackgroundWorker"
    }
}

@Singleton
class SelfDevSkillMarketBackgroundScheduler @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    fun ensureScheduled() {
        runCatching {
            val request = PeriodicWorkRequestBuilder<SelfDevSkillMarketBackgroundWorker>(
                SelfDevSkillMarketBackgroundPolicy.INTERVAL_HOURS,
                TimeUnit.HOURS,
                SelfDevSkillMarketBackgroundPolicy.FLEX_MINUTES,
                TimeUnit.MINUTES
            )
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                SelfDevSkillMarketBackgroundPolicy.WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }.onFailure { FileLogger.w(TAG, "登记技能市场后台任务失败: ${it.message}") }
    }

    private companion object {
        const val TAG = "SelfDevSkillMarketBackgroundScheduler"
    }
}
