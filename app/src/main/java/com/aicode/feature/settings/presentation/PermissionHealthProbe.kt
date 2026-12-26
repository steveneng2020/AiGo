package com.aicode.feature.settings.presentation

import com.aicode.feature.device.a11y.AiGoAccessibilityService
import com.aicode.feature.device.a11y.AccessibilityKeepAlive
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.aicode.feature.agent.domain.root.RootManager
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
 * 移植自上游 AiMax 的同名实现，按其「只列真实用到的权限」原则裁掉了
 * 修改系统设置（未声明 WRITE_SETTINGS，也无写入 Settings.System 的路径）。
 *
 * 无障碍服务这项原先也被裁掉（当时本项目没有 AccessibilityService），
 * 现在加回来了：它是后台虚拟屏操作其他应用的前提，没有它虚拟屏只是个空屏。
 */
@Singleton
class PermissionHealthProbe @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val rootManager: RootManager,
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

        /** 跳到本应用自己的 Root 权限设置页（不是系统设置——系统里没有这个开关）。 */
        ROOT,

        /** 跳到系统无障碍服务列表。 */
        ACCESSIBILITY,

        /** 跳到厂商自启动管理页。 */
        AUTOSTART,

        /** 跳到 Shizuku 应用启动/授权。 */
        SHIZUKU,
    }

    data class Item(
        val key: String,
        val title: String,
        val description: String,
        val state: State,
        val action: Action,
    )

    /**
     * 探测全部项。
     *
     * suspend 是因为 Root 项要真的执行一次 `su -c id` 才算准：只看文件是否存在
     * 无法区分「有 su 但被拒」和「已授权」。
     */
    suspend fun probeAll(): List<Item> = listOf(
        root(), accessibility(), battery(), overlay(), storage(), notification(), apkInstall(),
        autostart(), shizuku(),
    )

    /**
     * Root 授权。
     *
     * 三档对应 [RootManager.Availability] 的三种结果，**不能用「有/无」两档**：
     * 设备根本没 root 时不该显示成「未授予」——那不是用户拒绝，是他做不到，
     * 显示成红色警告会让人反复去系统设置里找开关。
     */
    private suspend fun root(): Item {
        val availability = runCatching { rootManager.probe() }.getOrNull()
        return when (availability) {
            is RootManager.Availability.Granted -> Item(
                key = "root",
                title = "Root 授权",
                description = "已获得 uid 0，AI 可读写系统目录、操作其他应用数据" +
                    (availability.androidVersion?.let { "（Android $it）" } ?: ""),
                state = State.READY,
                action = Action.ROOT,
            )

            is RootManager.Availability.Denied -> Item(
                key = "root",
                title = "Root 授权",
                description = "su 存在但未授权。${availability.reason}",
                state = State.MISSING,
                action = Action.ROOT,
            )

            is RootManager.Availability.NotRooted -> Item(
                key = "root",
                title = "Root 授权",
                description = "设备未 root，Root 相关功能不可用。${availability.reason}",
                // 用 ATTENTION 而不是 MISSING：这不是用户漏授的权限，
                // 是设备条件不满足。红色「未授予」会误导用户去反复找开关。
                state = State.ATTENTION,
                action = Action.ROOT,
            )

            null -> Item(
                key = "root",
                title = "Root 授权",
                description = "探测失败，可点开重新检测",
                state = State.ATTENTION,
                action = Action.ROOT,
            )
        }
    }

    /**
     * 无障碍服务。
     *
     * 后台虚拟屏能创建出来，但里面没有操作能力——点击、滑动、读节点树都靠无障碍。
     * 没有它虚拟屏只是个空屏，所以这项要列出来。
     */
    private fun accessibility(): Item {
        val inList = isAccessibilityServiceEnabled()
        val switchOn = isAccessibilityGlobalSwitchOn()
        val connected = AiGoAccessibilityService.current() != null
        val disabledCount = AccessibilityKeepAlive.disabledCount(context)

        // 三态而非两态：「被系统关掉过」和「从没开过」对用户的含义完全不同。
        // 前者说明他开过、被 ROM 干掉了，需要去查省电策略；
        // 后者只是还不知道有这个功能。
        val (state, description) = when {
            inList && switchOn && connected ->
                State.READY to "已连接，AI 可以打开应用、点击与输入"

            inList && switchOn ->
                // 在列表里但还没连上：系统可能正在重绑，通常几秒内自己就好。
                State.READY to "已开启，等待系统完成绑定"

            disabledCount > 0 ->
                State.ATTENTION to "服务已被系统关闭 $disabledCount 次。" +
                    "在「软件权限 → 无障碍服务」里可开启自动保持"

            else ->
                State.MISSING to "未开启。AI 无法操作其他应用"
        }

        return Item(
            key = "accessibility",
            title = "无障碍服务",
            description = description,
            state = state,
            action = Action.ACCESSIBILITY,
        )
    }

    /** 无障碍总开关是否打开（`accessibility_enabled = 1`）。 */
    private fun isAccessibilityGlobalSwitchOn(): Boolean = runCatching {
        Settings.Secure.getInt(
            context.contentResolver,
            Settings.Secure.ACCESSIBILITY_ENABLED,
            0,
        ) == 1
    }.getOrDefault(false)

    /**
     * 读系统设置判断无障碍服务是否启用。
     *
     * 用 `Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES` 而不是
     * `AccessibilityManager.getEnabledAccessibilityServiceList`：
     * 后者在部分 ROM 上对本应用看不到的服务返回不全。
     * 值形如 `pkg/cls:pkg2/cls2`，按包名前缀判断即可。
     */
    private fun isAccessibilityServiceEnabled(): Boolean = runCatching {
        val raw = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ).orEmpty()
        raw.split(':').any { it.startsWith(context.packageName + "/") }
    }.getOrDefault(false)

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

    /**
     * 自启动：厂商策略各异、无公开 API 可判，永远 ATTENTION 并引导去系统页确认，
     * 不假装能自动检测（误报 READY 会让用户以为已允许而被杀后台）。
     */
    private fun autostart(): Item = Item(
        key = "autostart",
        title = "自启动管理",
        description = "厂商策略无法自动检测，点击前往系统自启动管理确认已允许",
        state = State.ATTENTION,
        action = Action.AUTOSTART,
    )

    /** Shizuku：binder 存活且已授权才 READY；服务未运行或未授权均 MISSING。 */
    private fun shizuku(): Item {
        val alive = runCatching { rikka.shizuku.Shizuku.pingBinder() }.getOrDefault(false)
        val granted = alive && runCatching {
            rikka.shizuku.Shizuku.checkSelfPermission() == android.content.pm.PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        return Item(
            key = "shizuku",
            title = "Shizuku",
            description = when {
                granted -> "服务运行中且已授权，AI 可执行 adb 级命令"
                alive -> "服务运行中但未授权，点击前往 Shizuku 授权"
                else -> "服务未运行，点击打开 Shizuku 启动服务"
            },
            state = if (granted) State.READY else State.MISSING,
            action = Action.SHIZUKU,
        )
    }
}
