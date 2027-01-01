package com.aicode.feature.selfdev

import com.aicode.feature.agent.domain.virtualdisplay.VirtualDisplayController
import com.aicode.feature.agent.domain.virtualdisplay.VirtualDisplayScreenshot
import com.aicode.feature.device.a11y.AccessibilityGuard
import com.aicode.feature.schedule.selfdev.SelfDevScheduledTaskRepository
import com.aicode.feature.schedule.selfdev.SelfDevScheduledTaskScheduler
import com.aicode.feature.selfdev.provider.SelfDevLocalProviderGuard
import com.aicode.feature.selfdev.resume.SelfDevAutoResume
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** 应用启动时装配并拉起自研运行时组件，宿主 Application 只保留一次回调接线。 */
@Singleton
class SelfDevAppStartup @Inject constructor(
    private val virtualDisplayController: VirtualDisplayController,
    private val virtualDisplayScreenshot: VirtualDisplayScreenshot,
    private val accessibilityGuard: AccessibilityGuard,
    private val selfDevAutoResume: SelfDevAutoResume,
    private val selfDevScheduledTaskRepository: SelfDevScheduledTaskRepository,
    private val selfDevScheduledTaskScheduler: SelfDevScheduledTaskScheduler,
    private val selfDevLocalProviderGuard: SelfDevLocalProviderGuard
) {
    /** 虚拟屏桥接进程需要主进程 APK 路径与缓存目录；无障碍守护在任意时刻掉线都可能发生，启动即监听。 */
    fun prepareProcess(apkPath: String, cachePath: String) {
        virtualDisplayController.appApkPath = apkPath
        virtualDisplayScreenshot.appCacheDir = cachePath
        accessibilityGuard.start()
    }

    fun startBackgroundServices(scope: CoroutineScope) {
        selfDevAutoResume.start()
        scope.launch {
            selfDevScheduledTaskRepository.load()
            selfDevScheduledTaskScheduler.rescheduleAll()
        }
        selfDevLocalProviderGuard.start()
    }
}
