package com.aicode.feature.plugin.selfdev

import com.aicode.feature.plugin.presentation.normalizeRepositoryInput

/**
 * 非官方插件安装确认的 30 秒免重复确认记录。
 *
 * 只保存在内存中：同一进程内刚完成确认的插件再次进入确认入口时可自动放行。
 * key 由插件 ID、版本与归一化仓库地址组成，不同来源或版本不会共享确认。
 */
class SelfDevPluginConfirmTracker(
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L }
) {
    private val confirmedAt = HashMap<String, Long>()

    @Synchronized
    fun shouldSkipConfirmation(key: String, now: Long = clock()): Boolean {
        val recordedAt = confirmedAt[key] ?: return false
        if (isRecordExpired(recordedAt, now)) {
            confirmedAt.remove(key)
            return false
        }
        return true
    }

    @Synchronized
    fun recordConfirmed(key: String, now: Long = clock()) {
        confirmedAt[key] = now
    }

    /** 没有确认记录也视为已过期；恰好到达 TTL 边界即过期。 */
    @Synchronized
    fun isExpired(key: String, now: Long = clock()): Boolean {
        val recordedAt = confirmedAt[key] ?: return true
        if (isRecordExpired(recordedAt, now)) {
            confirmedAt.remove(key)
            return true
        }
        return false
    }

    private fun isRecordExpired(recordedAt: Long, now: Long): Boolean {
        val elapsed = now - recordedAt
        return elapsed < 0 || elapsed >= ttlMs
    }

    companion object {
        const val DEFAULT_TTL_MS = 30_000L

        val shared: SelfDevPluginConfirmTracker = SelfDevPluginConfirmTracker()

        /** 同一插件版本与仓库归为同一个确认 key；仓库地址先按现有规则归一化。 */
        fun key(pluginId: String, version: String?, repository: String?): String {
            val normalizedRepository = repository?.takeIf { it.isNotBlank() }
                ?.let(::normalizeRepositoryInput)
                .orEmpty()
            return "$pluginId|${version.orEmpty()}|$normalizedRepository"
        }
    }
}
