package com.aicode.feature.device.a11y

import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import com.aicode.core.util.FileLogger
import com.aicode.feature.agent.domain.root.RootManager
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 无障碍服务保活（分级）。
 *
 * 移植自 AiMax 的 `AccessibilityGuard`（原 431 行），裁掉 L3（LSPosed）分支。
 *
 * ## 掉线原因分四类，只有后两类需要修复
 *
 * | 原因 | 表现 | 谁能修 |
 * | --- | --- | --- |
 * | A 进程被杀（LMK/省电） | 设置列表里还在，但服务没连上 | 系统重绑，无需处理 |
 * | B 被移出启用列表（厂商/覆盖安装） | `ENABLED_ACCESSIBILITY_SERVICES` 里没了 | 需写 Settings.Secure |
 * | C 总开关被关 | `accessibility_enabled = 0` | 同上 |
 * | D 用户手动关闭 | 同上 | **不该绕过**，只提示 |
 *
 * B/C 是常见情形，写 `Settings.Secure` 需要系统级身份——普通应用拿不到，
 * 所以本模块分两级，按设备能力降级：
 *
 * - **L1 感知（所有设备）**：注册 ContentObserver 监听设置变化，不需要任何权限，
 *   把「靠用户发现」变成「掉线即知」
 * - **L2 修复（有 root 且用户开启自动保持）**：用 [RootManager] 执行 `settings put`
 *   写回自身条目。只补自己那一项，保留其他无障碍服务；带退避、次数上限与冷却
 *
 * ## 五条设计原则（来自 AiMax 的实战结论）
 *
 * 1. **事件驱动，不轮询** —— ContentObserver 比定时查省电，且能秒级响应
 * 2. **只维护自己的条目** —— 用户可能同时开着别的无障碍服务，覆盖会破坏它们
 * 3. **区分「在列表里」与「真实连接」** —— 两种故障，修的路径不同
 * 4. **退避 + 冷却 + 上限** —— 厂商反复删设置时不打消耗战
 * 5. **失败要明说** —— 不静默、不假装成功
 *
 * ## 必须承认的边界
 *
 * 没有 root 的设备**无法自动修复 B/C**。这是 Android 的设计，不是实现取舍。
 * 此时退回 L1：立即感知并提示。
 */
@Singleton
class AccessibilityGuard @Inject constructor(
    @ApplicationContext private val context: Context,
    private val rootManager: RootManager,
) {

    companion object {
        private const val TAG = "AccessibilityGuard"

        /** 退避阶梯（毫秒）。厂商反删时逐步拉长，避免打消耗战。 */
        val BACKOFF_MS = longArrayOf(300, 1_000, 5_000, 15_000, 30_000)

        /** 连续失败达到该次数后进入冷却。 */
        const val MAX_CONSECUTIVE_FAILURES = 3

        /** 冷却时长。 */
        const val COOLDOWN_MS = 60_000L

        /** 距上次修复不足该间隔时跳过，避免 observer 连发时频繁写设置。 */
        const val MIN_REPAIR_INTERVAL_MS = 2_000L

        /** 用户是否开启自动保持（设置页那个开关）。 */
        private const val PREFS = "accessibility_guard"
        private const val KEY_KEEP_ENABLED = "keep_enabled"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var listObserver: ContentObserver? = null
    private var switchObserver: ContentObserver? = null
    private var started = false

    /** 连续失败计数，成功一次即清零。 */
    private var consecutiveFailures = 0

    /** 冷却截止时刻（elapsedRealtime）。 */
    private var cooldownUntil = 0L

    /** 上次尝试修复的时刻，用于节流。 */
    private var lastRepairAt = 0L

    /** 修复过程串行化，避免 observer 连发时并发写设置。 */
    private var repairJob: Job? = null

    // ---------------- 状态查询 ----------------

    /** 服务是否真的连上了（不是「在设置列表里」）。 */
    fun isServiceConnected(): Boolean = AiGoAccessibilityService.current() != null

    /** 服务是否在系统的启用列表里。 */
    fun isInEnabledList(): Boolean =
        AccessibilityKeepAlive.isServiceEnabledInSystem(context)

    /** 总开关是否打开。 */
    fun isGlobalSwitchOn(): Boolean = runCatching {
        Settings.Secure.getInt(
            context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0,
        ) == 1
    }.getOrDefault(false)

    /** 保护等级，用于界面展示。 */
    enum class Level {
        /** 只感知，不修复。 */
        OBSERVE_ONLY,

        /** 有 root，可自动写回。 */
        ROOT_REPAIR,
    }

    suspend fun currentLevel(): Level {
        val granted = rootManager.probe() is RootManager.Availability.Granted
        return if (granted) Level.ROOT_REPAIR else Level.OBSERVE_ONLY
    }

    /** 用户是否开启了自动保持。 */
    fun isKeepEnabled(): Boolean = runCatching {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_KEEP_ENABLED, false)
    }.getOrDefault(false)

    fun setKeepEnabled(enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_KEEP_ENABLED, enabled).apply()
    }

    // ---------------- L1：感知 ----------------

    /**
     * 开始监听设置变化。
     *
     * 幂等：重复调用不会重复注册。应用启动时调用一次即可，无需随页面进出启停。
     */
    fun start() {
        if (started) return
        started = true

        val handler = Handler(Looper.getMainLooper())

        // 监听「启用列表」变化：服务被移出列表时立刻知道。
        listObserver = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                handleSettingsChanged("list")
            }
        }.also {
            context.contentResolver.registerContentObserver(
                Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
                false,
                it,
            )
        }

        // 监听「总开关」变化：被关掉时同样立刻知道。
        switchObserver = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                handleSettingsChanged("switch")
            }
        }.also {
            context.contentResolver.registerContentObserver(
                Settings.Secure.getUriFor(Settings.Secure.ACCESSIBILITY_ENABLED),
                false,
                it,
            )
        }

        FileLogger.i(TAG, "已开始监听无障碍设置变化（L1 感知已启用）")
    }

    fun stop() {
        listObserver?.let { context.contentResolver.unregisterContentObserver(it) }
        switchObserver?.let { context.contentResolver.unregisterContentObserver(it) }
        listObserver = null
        switchObserver = null
        started = false
        repairJob?.cancel()
        FileLogger.i(TAG, "已停止监听无障碍设置变化")
    }

    private fun handleSettingsChanged(reason: String) {
        val connected = isServiceConnected()
        val inList = isInEnabledList()
        val switchOn = isGlobalSwitchOn()

        // 先记一行再判断：否则「服务恰好还连着」时会完全静默，
        // 事后无法区分「observer 没触发」与「触发了但服务正常」。
        FileLogger.i(
            TAG,
            "无障碍设置发生变化（触发=$reason, 连接=$connected, 在列表=$inList, 开关=$switchOn）",
        )

        // 只看 connected 会漏掉「条目被删但服务还没断开」的窗口：系统随后解绑时
        // 不会再有一次设置变化事件，修复就永远不触发（2026-12-06 真机验收复现）。
        // 条目还在、开关还开、服务也连着，才真的是别的无障碍服务被改。
        if (connected && inList && switchOn) {
            // 自身状态完全正常，这次变化与我们无关。
            // 不重置失败计数——只有「修复成功」才算赢。
            return
        }
        FileLogger.w(TAG, "判定为掉线，记录并尝试恢复（触发=$reason）")
        AccessibilityKeepAlive.recordDisabled(context)

        // A 类：在列表里但没连上——重绑即可，不需要改设置。
        if (inList && switchOn) {
            FileLogger.i(TAG, "服务在列表中但未连接，判定为进程被杀，交由系统重绑")
            return
        }

        // B/C 类：需要写设置。有 root 且用户开了自动保持才尝试。
        scheduleRepair(reason)
    }

    // ---------------- L2：root 修复 ----------------

    private fun scheduleRepair(reason: String) {
        if (repairJob?.isActive == true) return

        // 用户没开自动保持就不动手。写系统设置有副作用（fork su、设置抖动），
        // 即使有 root 也应尊重用户的显式选择——默认关。
        if (!isKeepEnabled()) {
            FileLogger.i(TAG, "自动保持未开启，仅记录并提示（触发=$reason）")
            return
        }

        val now = SystemClock.elapsedRealtime()
        if (now < cooldownUntil) {
            FileLogger.i(TAG, "修复冷却中，剩余 ${(cooldownUntil - now) / 1000}s，跳过")
            return
        }
        if (now - lastRepairAt < MIN_REPAIR_INTERVAL_MS) {
            FileLogger.i(TAG, "距上次修复不足 ${MIN_REPAIR_INTERVAL_MS}ms，节流跳过")
            return
        }

        repairJob = scope.launch {
            val granted = rootManager.probe() is RootManager.Availability.Granted
            if (!granted) {
                FileLogger.w(TAG, "无 root，无法自动修复；已记录并会提示用户手动开启")
                return@launch
            }
            attemptRepair(reason)
        }
    }

    private suspend fun attemptRepair(reason: String) {
        lastRepairAt = SystemClock.elapsedRealtime()

        // 退避阶梯：第几次失败就用第几档间隔。
        val backoff = BACKOFF_MS[consecutiveFailures.coerceIn(0, BACKOFF_MS.lastIndex)]
        if (backoff > 0) delay(backoff)

        val target = buildTargetList()
        FileLogger.i(TAG, "尝试写回无障碍设置（触发=$reason，第 ${consecutiveFailures + 1} 次）")

        val listResult = runCatching {
            rootManager.execute(
                listOf(
                    "settings", "put", "secure",
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, target,
                ),
                5_000L,
            )
        }.getOrNull()

        val switchResult = runCatching {
            rootManager.execute(
                listOf(
                    "settings", "put", "secure",
                    Settings.Secure.ACCESSIBILITY_ENABLED, "1",
                ),
                5_000L,
            )
        }.getOrNull()

        val ok = listResult?.exitCode == 0 && switchResult?.exitCode == 0
        // 写设置是异步生效的，等一小会儿再确认。
        delay(500)
        val repaired = ok && isInEnabledList() && isGlobalSwitchOn()

        if (repaired) {
            consecutiveFailures = 0
            FileLogger.i(TAG, "无障碍设置已修复（触发=$reason）")
        } else {
            consecutiveFailures++
            FileLogger.w(
                TAG,
                "修复未生效（连续第 $consecutiveFailures 次）：" +
                    "list=${listResult?.exitCode} switch=${switchResult?.exitCode} " +
                    "在列表=${isInEnabledList()} 开关=${isGlobalSwitchOn()}",
            )
            if (consecutiveFailures >= MAX_CONSECUTIVE_FAILURES) {
                cooldownUntil = SystemClock.elapsedRealtime() + COOLDOWN_MS
                FileLogger.w(
                    TAG,
                    "连续 $consecutiveFailures 次失败，进入 ${COOLDOWN_MS / 1000}s 冷却。" +
                        "厂商可能在持续回删设置，不再硬碰。",
                )
            } else {
                // 未到上限，按下一档退避再试。
                scheduleRepair("retry")
            }
        }
    }

    /**
     * 构造写回的完整列表：**保留其他服务的条目，只确保自己在里面**。
     *
     * 直接覆盖成只有自己，会把用户开着的其他无障碍服务关掉——
     * 这是不可接受的副作用。
     */
    private fun buildTargetList(): String {
        val self = AccessibilityKeepAlive.selfComponent(context)
        val current = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ).orEmpty()

        if (current.isBlank()) return self

        val others = current.split(':').filter { entry ->
            entry.isNotBlank() && !entry.equals(self, ignoreCase = true)
        }
        return (others + self).joinToString(":")
    }

    // ---------------- 诊断信息（给界面用） ----------------

    data class Status(
        /** 服务是否真的连上。 */
        val connected: Boolean,
        /** 是否在系统启用列表里。 */
        val inEnabledList: Boolean,
        /** 总开关是否打开。 */
        val switchOn: Boolean,
        /** 累计被系统关闭次数。 */
        val disabledCount: Int,
        /** 当前保护等级。 */
        val level: Level,
    )

    suspend fun status(): Status = Status(
        connected = isServiceConnected(),
        inEnabledList = isInEnabledList(),
        switchOn = isGlobalSwitchOn(),
        disabledCount = AccessibilityKeepAlive.disabledCount(context),
        level = currentLevel(),
    )

    /** 跳系统无障碍设置页，供用户手动恢复。 */
    fun openSystemSettings() {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }.onFailure {
            FileLogger.w(TAG, "打开无障碍设置页失败：${it.message}")
        }
    }
}
