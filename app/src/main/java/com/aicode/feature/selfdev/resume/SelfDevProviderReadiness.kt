package com.aicode.feature.selfdev.resume

import com.aicode.feature.settings.data.repository.DefaultModelSettingsRepository
import com.aicode.feature.settings.domain.repository.AIProviderRepository
import kotlinx.coroutines.delay
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 自动续跑前的 AI 供应商链路就绪等待（自研）。
 *
 * 覆盖安装后应用进程被杀，重新拉起时插件型网关（如 magpie）往往还没启动完成；
 * 此时立即发续跑请求会首个请求就失败。这里解析会话实际使用的 provider：
 * 本地端点（127.0.0.1 / localhost / ::1）轮询 TCP 连通性，直到可连接或超时；
 * 远程供应商、未配置或找不到 provider 时直接放行，由下游给正常错误。
 */
@Singleton
class SelfDevProviderReadiness @Inject constructor(
    private val aiProviderRepository: AIProviderRepository,
    private val defaultModelSettingsRepository: DefaultModelSettingsRepository
) {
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

    /** 解析会话实际使用的 provider id：会话绑定优先，回退默认模型。 */
    suspend fun resolveProviderId(boundProviderId: String?): String? {
        if (!boundProviderId.isNullOrBlank()) return boundProviderId
        return defaultModelSettingsRepository.getDefaultProviderId().takeIf { it.isNotBlank() }
    }

    /**
     * 等待 provider 的本地端点可连接。返回 true 表示可继续（无需等待或已连通）；
     * 本地端点超时未就绪返回 false。
     */
    suspend fun awaitReady(providerId: String?, timeoutMs: Long): Boolean {
        if (providerId.isNullOrBlank()) return true
        val config = aiProviderRepository.getProviderById(providerId) ?: return true
        val endpoint = localEndpoint(config.baseUrl) ?: return true
        val deadline = nowMillis() + timeoutMs.coerceAtLeast(0L)
        while (true) {
            if (probe(endpoint.first, endpoint.second)) return true
            if (nowMillis() >= deadline) return false
            delay(POLL_INTERVAL_MS)
        }
    }

    private fun localEndpoint(baseUrl: String): Pair<String, Int>? {
        val uri = runCatching { URI(baseUrl.trim()) }.getOrNull() ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (host !in LOCAL_HOSTS) return null
        val port = if (uri.port > 0) uri.port else if (uri.scheme.equals("https", ignoreCase = true)) 443 else 80
        return host to port
    }

    private companion object {
        val LOCAL_HOSTS = setOf("127.0.0.1", "localhost", "::1", "0.0.0.0")
        const val CONNECT_TIMEOUT_MS = 800
        const val POLL_INTERVAL_MS = 2_000L
    }
}
