package com.aicode.feature.selfdev.provider

import com.aicode.core.util.FileLogger
import com.aicode.feature.plugin.runtime.PluginHookDispatcher
import com.aicode.feature.agent.domain.provider.PluginProviderIds
import com.aicode.feature.agent.domain.repository.AIProviderRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 插件型本地供应商端点守护（自研）。
 *
 * 插件提供的本地网关（如 magpie 的 127.0.0.1:3425）跑在 App 的子进程里，系统内存紧张时
 * 这些子进程会被外部 SIGKILL（exitCode=137）；被杀后插件不会自己重启，只在下一次调用时由宿主拉起，
 * 中间这段空窗期请求会直接连不上。
 *
 * 本类只处理「插件注册的本地端点」：
 * - 请求前 [ensureReady]：端点不通时向所属插件补发 `app.started` 并等端口就绪；
 * - 后台巡检 [start]：定时检查所有插件型本地端点，不通就重新拉起（带冷却，避免频繁重启）。
 *
 * 远程供应商不做探测；非插件注册的本机端点（用户自行启动的其他服务）无法由 App 拉起，
 * 直接放行，交给正常重试与错误提示处理。
 */
@Singleton
class SelfDevLocalProviderGuard @Inject constructor(
    private val aiProviderRepository: AIProviderRepository,
    private val pluginHookDispatcher: PluginHookDispatcher
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val reviveMutex = Mutex()
    private val lastReviveAt = ConcurrentHashMap<String, Long>()

    /** TCP 探针（测试可替换）。 */
    internal var probe: (String, Int) -> Boolean = { host, port ->
        runCatching {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
                true
            }
        }.getOrDefault(false)
    }

    /** 当前时钟（测试可替换）。 */
    internal var nowMillis: () -> Long = System::currentTimeMillis

    fun start() {
        scope.launch {
            while (true) {
                delay(SWEEP_INTERVAL_MS)
                try {
                    sweep()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    FileLogger.w(TAG, "本地供应商巡检失败: ${e.message}", e)
                }
            }
        }
    }

    /** 巡检一轮：对不通的插件型本地端点尝试拉起插件。返回本轮尝试拉起的端点数（测试用）。 */
    internal suspend fun sweep(): Int {
        val providers = runCatching { aiProviderRepository.getAllProviders().first() }.getOrNull() ?: return 0
        var attempted = 0
        for (provider in providers) {
            if (!provider.isEnabled) continue
            val endpoint = localEndpoint(provider.baseUrl) ?: continue
            if (probe(endpoint.first, endpoint.second)) continue
            if (reviveIfDue(provider.id, endpoint)) attempted++
        }
        return attempted
    }

    /**
     * 请求前确认本地端点可用：不通且属于插件供应商时补发一次插件启动事件并等待端口打开。
     * 返回 true 表示可以继续请求；非插件本地端点、远程供应商或找不到配置时直接返回 true。
     */
    suspend fun ensureReady(providerId: String?, timeoutMs: Long = READY_WAIT_MS): Boolean {
        if (providerId.isNullOrBlank() || !PluginProviderIds.isPluginId(providerId)) return true
        return withContext(Dispatchers.IO) {
            val config = runCatching { aiProviderRepository.getProviderById(providerId) }.getOrNull() ?: return@withContext true
            val endpoint = localEndpoint(config.baseUrl) ?: return@withContext true
            if (probe(endpoint.first, endpoint.second)) return@withContext true
            if (!reviveIfDue(providerId, endpoint)) return@withContext true
            val deadline = nowMillis() + timeoutMs.coerceAtLeast(0L)
            var ready = false
            while (!ready && nowMillis() < deadline) {
                delay(POLL_INTERVAL_MS)
                ready = probe(endpoint.first, endpoint.second)
            }
            ready
        }
    }

    /**
     * 仅在一次请求已经失败后恢复本地插件端点。端口仍可连时返回 false，调用方不得重放请求，
     * 以免把普通上游断流误判成网关重启并重复提交同一轮。
     */
    suspend fun recoverAfterFailure(providerId: String?, timeoutMs: Long = READY_WAIT_MS): Boolean {
        if (providerId.isNullOrBlank() || !PluginProviderIds.isPluginId(providerId)) return false
        return withContext(Dispatchers.IO) {
            val config = runCatching { aiProviderRepository.getProviderById(providerId) }.getOrNull() ?: return@withContext false
            val endpoint = localEndpoint(config.baseUrl) ?: return@withContext false
            if (probe(endpoint.first, endpoint.second)) return@withContext false
            if (!reviveIfDue(providerId, endpoint)) return@withContext false
            val deadline = nowMillis() + timeoutMs.coerceAtLeast(0L)
            var ready = false
            while (!ready && nowMillis() < deadline) {
                delay(POLL_INTERVAL_MS)
                ready = probe(endpoint.first, endpoint.second)
            }
            ready
        }
    }

    private suspend fun reviveIfDue(providerId: String, endpoint: Pair<String, Int>): Boolean {
        val pluginId = PluginProviderIds.pluginIdOf(providerId) ?: return false
        return reviveMutex.withLock {
            val now = nowMillis()
            val last = lastReviveAt[providerId]
            if (last != null && now - last < REVIVE_COOLDOWN_MS) return@withLock true
            lastReviveAt[providerId] = now
            val dispatched = pluginHookDispatcher.dispatchAppStartedTo(pluginId, "")
            if (dispatched) {
                FileLogger.i(
                    TAG,
                    "本地供应商端点未就绪，已请求插件重新拉起: provider=$providerId plugin=$pluginId " +
                        "endpoint=${endpoint.first}:${endpoint.second}"
                )
            }
            dispatched
        }
    }

    internal fun localEndpoint(baseUrl: String): Pair<String, Int>? {
        val uri = runCatching { URI(baseUrl.trim()) }.getOrNull() ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (host !in LOCAL_HOSTS) return null
        val port = if (uri.port > 0) uri.port else if (uri.scheme.equals("https", ignoreCase = true)) 443 else 80
        return host to port
    }

    private companion object {
        const val TAG = "SelfDevLocalProviderGuard"
        val LOCAL_HOSTS = setOf("127.0.0.1", "localhost", "::1", "0.0.0.0")
        const val CONNECT_TIMEOUT_MS = 800
        const val POLL_INTERVAL_MS = 500L
        const val SWEEP_INTERVAL_MS = 20_000L
        const val READY_WAIT_MS = 20_000L
        const val REVIVE_COOLDOWN_MS = 60_000L
    }
}
