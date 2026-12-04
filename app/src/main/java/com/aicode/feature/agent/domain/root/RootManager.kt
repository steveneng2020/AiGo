package com.aicode.feature.agent.domain.root

import com.aicode.core.util.FileLogger
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Root 提权：探测与命令执行。
 *
 * 与 [com.aicode.feature.agent.domain.shizuku.ShizukuManager] 的区别：
 * Shizuku 走 ADB shell（uid 2000，除非 Shizuku 本身以 root 启动），受 adb 权限边界约束；
 * 这里直接调宿主 `su -c`，拿到的是真正的 root（uid 0）。
 * 两条链路互不替代——设备没 root 时 Shizuku 仍可用，反之亦然。
 *
 * 所有执行都要求用户先在设置里显式开启（默认关闭），未开启时直接报错，
 * 不会静默降级成普通 shell。
 */
@Singleton
class RootManager @Inject constructor(
    private val settings: RootSettingsRepository
) {
    private companion object {
        const val TAG = "RootManager"

        /** 探测 su 是否可用的超时：某些设备的 su 会挂起等授权弹窗，不能无限等。 */
        const val PROBE_TIMEOUT_MS = 5_000L

        /**
         * 探测结果缓存时长。
         *
         * 60 秒是个折中：够权限健康页反复进出时不重复执行 su，
         * 又不至于让用户在 Magisk 里放行后等太久才看到变化。
         */
        const val CACHE_TTL_MS = 60_000L
    }

    @Volatile
    private var cachedAvailability: Availability? = null

    @Volatile
    private var cachedAtMs: Long = 0L

    /**
     * 探测结果三态。
     *
     * 必须有第三态：设备根本没有 su 时不该显示成「未授予」——
     * 那不是用户拒绝授权，是他做不到。两者混在一起，用户会反复去系统设置里找开关。
     */
    sealed interface Availability {
        /** 有 su 且已获授权，可以直接执行 root 命令。 */
        data class Granted(val suPath: String, val androidVersion: String?) : Availability

        /** 有 su 但授权被拒，或 su 存在却拿不到 uid 0。 */
        data class Denied(val reason: String) : Availability

        /** 设备上没有 su，可能未 root。 */
        data class NotRooted(val reason: String) : Availability
    }

    /**
     * 探测 root 可用性（带缓存）。
     *
     * 每次都跑一次 `su -c id` 代价太高：探测超时 5 秒，权限健康页每次进入都探测
     * 会让界面卡住。这里缓存 [CACHE_TTL_MS]，超时后自动重新探测——
     * 用户可能刚在 Magisk 里放行或撤销，永久缓存会显示过期状态。
     */
    suspend fun probe(): Availability {
        val cached = cachedAvailability
        val age = System.currentTimeMillis() - cachedAtMs
        if (cached != null && age in 0 until CACHE_TTL_MS) return cached
        return probeFresh()
    }

    /** 强制重新探测，忽略缓存。用户在设置页点「重新检测」时用。 */
    suspend fun probeFresh(): Availability {
        val result = runProbe()
        cachedAvailability = result
        cachedAtMs = System.currentTimeMillis()
        return result
    }

    private suspend fun runProbe(): Availability = withContext(Dispatchers.IO) {
        val su = RootSupport.findSu()
            ?: return@withContext Availability.NotRooted("设备上没有 su，可能未 root")

        val out = runCatching {
            RootSupport.exec(su, "id", PROBE_TIMEOUT_MS)
        }.getOrElse { e ->
            return@withContext Availability.Denied("执行 su 失败：${e.message}")
        }

        if (out.exitCode != 0) {
            return@withContext Availability.Denied(
                "su 执行被拒绝或超时（退出码 ${out.exitCode}）"
            )
        }
        // `su -c id` 正常应输出 uid=0(root)。有些 root 方案返回 uid=0 但组不同，只认 uid。
        if (!out.output.contains("uid=0")) {
            return@withContext Availability.Denied(
                "su 未返回 root 身份：${out.output.take(80)}"
            )
        }
        val version = runCatching {
            RootSupport.exec(su, "getprop ro.build.version.release", PROBE_TIMEOUT_MS)
                .output.trim()
        }.getOrNull()?.ifBlank { null }
        Availability.Granted(su, version)
    }

    /**
     * 以 root 身份执行一条命令。
     *
     * 命令会先过 [RootTokenizer]：含 shell 元字符直接拒绝。
     * 这是防止 `su -c` 二次 shell 解释造成命令串联的唯一可靠手段。
     *
     * @throws RootDisabledException 用户没在设置里开
     * @throws RootUnavailableException 设备没 root 或授权被拒
     * @throws RootCommandRejectedException 命令含被拒绝的 shell 构造
     */
    suspend fun execute(argv: List<String>, timeoutMs: Long): RootSupport.Result =
        withContext(Dispatchers.IO) {
            if (!settings.isEnabled()) throw RootDisabledException()

            val su = RootSupport.findSu() ?: throw RootUnavailableException(
                "设备上没有 su，可能未 root"
            )

            val command = RootTokenizer.join(argv)
            FileLogger.d(TAG, "root exec (timeout=${timeoutMs}ms): $command")

            val result = try {
                RootSupport.exec(su, command, timeoutMs)
            } catch (e: TimeoutException) {
                throw RootUnavailableException(e.message ?: "命令超时")
            }

            if (result.exitCode != 0 &&
                result.output.contains("permission denied", ignoreCase = true)
            ) {
                throw RootUnavailableException("su 授权被拒绝，请在 root 管理器中放行本应用")
            }
            result
        }
}

/** 用户在设置里没开启 root 能力。 */
class RootDisabledException : Exception("未开启 root 权限，请在 设置 → 权限与后台 → Root 权限 中开启")

/** 设备没 root，或 su 授权被拒。 */
class RootUnavailableException(message: String) : Exception(message)

/** 命令含被拒绝的 shell 构造（管道、重定向、命令替换、串联等）。 */
class RootCommandRejectedException(message: String) : Exception(message)
