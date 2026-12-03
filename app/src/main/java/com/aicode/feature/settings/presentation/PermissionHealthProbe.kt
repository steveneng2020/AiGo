package com.aicode.feature.settings.presentation

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 权限健康探测。
 *
 * ## 为什么单开一个页面
 *
 * 权限是否就绪，用户很难自己判断：有的看运行时授权、有的看系统开关、
 * 有的没有标准 API（比如「被厂商杀后台」只能靠电池优化白名单近似）。
 * 散在设置页里，用户只能一项项点进去看，且不知道「没开的后果」。
 *
 * 这里集中探测，每项给三样：**状态**、**影响**、**去处**。
 * 与「设置 → 软件权限」的分工：那页是**操作页**（开关、请求授权、跳转），
 * 这页是**只读体检表**——一屏列出全部项与就绪情况，缺哪项、缺了会怎样一眼看完，
 * 不用在操作页里逐行读副标题拼全貌。
 *
 * ## 只列真实用到的权限
 *
 * 不照搬同类实现把所有系统权限都列出来——列了但本应用不用，
 * 用户会以为「不授权会少功能」，那是误导。每一项都对应真实功能。
 *
 * 移植自上游 AiMax 的同名实现，按其「只列真实用到的权限」原则裁掉了两项
 * 本项目没有的能力：无障碍服务（本项目未实现 AccessibilityService 与手机控制）
 * 与修改系统设置（未声明 WRITE_SETTINGS，也无写入 Settings.System 的路径）。
 */
@Singleton
class PermissionHealthProbe @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {

    /** 单项状态。分三档而不是「有/无」，因为有些权限是「部分可用」。 */
    enum class State {
        /** 已就绪。 */
        READY,

        /** 看着正常但实际不可用，或依赖系统策略。 */
        ATTENTION,

        /** 未授予，对应功能不可用。 */
        MISSING,
    }

    /** 点击动作。用枚举而不是 lambda，方便 ViewModel 持有并分派。 */
    enum class Action {
        BATTERY_OPTIMIZATION,
        OVERLAY,
        APK_INSTALL,
        STORAGE,
        NOTIFICATION,
    }

    data class Item(
        val key: String,
        val title: String,
        val description: String,
        val state: State,
        val action: Action,
    )

    fun probeAll(): List<Item> = listOf(
        battery(), overlay(), storage(), notification(), apkInstall(),
    )

    private fun battery(): Item {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val exempt = pm.isIgnoringBatteryOptimizations(context.packageName)
        return Item(
            key = "battery",
            title = "后台运行",
            description = if (exempt) {
                "已加入电池优化白名单，长时间任务不易被系统中断"
            } else {
                "未加入白名单。执行长任务时，息屏后可能被系统中断"
            },
            state = if (exempt) State.READY else State.MISSING,
            action = Action.BATTERY_OPTIMIZATION,
        )
    }

    private fun overlay(): Item {
        val allowed = Settings.canDrawOverlays(context)
        return Item(
            key = "overlay",
            title = "悬浮窗",
            description = if (allowed) {
                "插件可在其他应用之上显示浮层"
            } else {
                "未授予。插件的悬浮层无法显示，只能在 App 内打开"
            },
            state = if (allowed) State.READY else State.MISSING,
            action = Action.OVERLAY,
        )
    }

    /**
     * 存储访问。
     *
     * ## 判据为什么看运行时授权而不是系统版本
     *
     * 本项目 targetSdk 锁在 28（见 app/build.gradle.kts 的说明），
     * 走的是旧式全盘读写（READ/WRITE_EXTERNAL_STORAGE），
     * **不适用** Android 13+ 的分媒体权限模型：在 13+ 上这两项仍是普通运行时权限，
     * 授予状态如实反映可用性，不需要按 SDK 版本分支。
     */
    private fun storage(): Item {
        val granted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.WRITE_EXTERNAL_STORAGE,
        ) == PackageManager.PERMISSION_GRANTED
        return Item(
            key = "storage",
            title = "存储访问",
            description = if (granted) {
                "可读写共享目录，导入导出与备份可用"
            } else {
                "未授予。导入插件、导出安装包可能失败"
            },
            state = if (granted) State.READY else State.MISSING,
            action = Action.STORAGE,
        )
    }

    private fun notification(): Item {
        val granted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        return Item(
            key = "notification",
            title = "通知",
            description = if (granted) {
                "可发送进度与完成提醒；离开界面后也能收到结果"
            } else {
                "未授予。任务完成时收不到通知，需要自己回来看"
            },
            state = if (granted) State.READY else State.MISSING,
            action = Action.NOTIFICATION,
        )
    }

    private fun apkInstall(): Item {
        val allowed = context.packageManager.canRequestPackageInstalls()
        return Item(
            key = "apk_install",
            title = "安装应用",
            description = if (allowed) {
                "AI 可以直接安装它自己构建的 APK"
            } else {
                "未授予。安装时会停在系统确认框，需要你手动点一下"
            },
            state = if (allowed) State.READY else State.MISSING,
            action = Action.APK_INSTALL,
        )
    }

    /** 汇总就绪数，用于页面顶部一句话总结。 */
    fun summary(items: List<Item>): Pair<Int, Int> =
        items.count { it.state == State.READY } to items.size
}
