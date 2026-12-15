package com.aicode.feature.agent.domain.subagent.selfdev

import com.aicode.feature.agent.domain.subagent.SubAgentEventBus
import com.aicode.feature.agent.domain.tool.scopedFileKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 子代理写路径租约：同一子代理在任务期间独占某个文件的写权，其他子代理再写同一路径会被拒绝。
 *
 * 与 [com.aicode.feature.agent.domain.tool.WorkspaceFileLock] 的区别：路径锁是单次工具调用的
 * 全局互斥（拿到即写、写完即放），租约则跨多次编辑持有，覆盖「读 → 多次改 → 写」整个区间，
 * 减少并行子代理互相覆盖。租约只约束子代理之间；主会话（Lead）不受租约阻塞。
 *
 * 租约随子代理从 [SubAgentEventBus.activeSubSessionIds] 消失而回收，另有 TTL 兜底防止
 * 异常残留（例如进程内状态丢失后复用路径）。
 */
@Singleton
class SelfDevSubAgentWriteLease @Inject constructor(
    private val eventBus: SubAgentEventBus
) {
    data class Lease(val holderSessionId: String, val expiresAt: Long)

    data class AcquireResult(val granted: Boolean, val holderSessionId: String? = null)

    private val lock = Any()
    private val leases = ConcurrentHashMap<String, Lease>()

    init {
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            eventBus.activeSubSessionIds.collect { active ->
                synchronized(lock) {
                    leases.entries.removeAll { it.value.holderSessionId !in active }
                }
            }
        }
    }

    /**
     * 尝试为 [sessionId] 取得 [pathKey] 的写租约。
     *
     * 不是活跃子代理（主会话、外部会话）直接放行且不登记；同一子代理重复写会续租；
     * 被其他子代理持有时返回冲突及持有者 id。
     */
    fun acquire(sessionId: String, pathKey: String, now: Long = System.currentTimeMillis()): AcquireResult {
        val key = scopedFileKey(pathKey)
        if (sessionId !in eventBus.activeSubSessionIds.value) return AcquireResult(granted = true)
        synchronized(lock) {
            val existing = leases[key]
            if (existing != null && existing.holderSessionId != sessionId && existing.expiresAt > now) {
                return AcquireResult(granted = false, holderSessionId = existing.holderSessionId)
            }
            leases[key] = Lease(sessionId, now + LEASE_TTL_MS)
            return AcquireResult(granted = true)
        }
    }

    fun release(sessionId: String) {
        synchronized(lock) {
            leases.entries.removeAll { it.value.holderSessionId == sessionId }
        }
    }

    /** 当前持有该路径租约的子代理 id；未持有或已过期为 null。 */
    fun holderOf(pathKey: String, now: Long = System.currentTimeMillis()): String? {
        val key = scopedFileKey(pathKey)
        synchronized(lock) {
            val existing = leases[key] ?: return null
            if (existing.expiresAt <= now) {
                leases.remove(key)
                return null
            }
            return existing.holderSessionId
        }
    }

    internal fun activeLeaseCount(): Int = synchronized(lock) { leases.size }

    internal fun clearAll() = synchronized(lock) { leases.clear() }

    companion object {
        /** 单条租约有效期；子代理每次写入会续租，结束后由活跃集合回收。 */
        const val LEASE_TTL_MS = 10 * 60_000L
    }
}
