package com.aicode.feature.agent.domain.subagent.selfdev

import javax.inject.Inject
import javax.inject.Singleton

enum class SelfDevSubAgentTaskState {
    RUNNING,
    RETRYING,
    COMPLETED,
    BLOCKED
}

data class SelfDevSubAgentTaskRecord(
    val taskId: String,
    val parentSessionId: String,
    var subSessionId: String,
    val prompt: String,
    val title: String,
    val agentName: String?,
    val requestedTier: String?,
    val capabilityFloorTier: String?,
    val fork: Boolean,
    val readOnly: Boolean,
    val maxTokens: Int,
    val maxMinutes: Int,
    var providerId: String?,
    var model: String?,
    var attempts: Int = 0,
    var state: SelfDevSubAgentTaskState = SelfDevSubAgentTaskState.RUNNING,
    var lastFailure: String? = null
)

/**
 * 子代理任务台账：保留每个派发任务的完整规格，失败换路重试时沿用同一任务身份，
 * 不会因某个子代理失败而丢失任务；仅内存保存，随当前宿主进程存活。
 */
@Singleton
class SelfDevSubAgentTaskLedger @Inject constructor() {
    private val lock = Any()
    private val bySubSession = mutableMapOf<String, SelfDevSubAgentTaskRecord>()

    fun register(
        subSessionId: String,
        parentSessionId: String,
        prompt: String,
        title: String,
        agentName: String?,
        requestedTier: String?,
        capabilityFloorTier: String?,
        fork: Boolean,
        readOnly: Boolean,
        maxTokens: Int,
        maxMinutes: Int,
        providerId: String?,
        model: String?
    ): SelfDevSubAgentTaskRecord = synchronized(lock) {
        val record = SelfDevSubAgentTaskRecord(
            taskId = subSessionId,
            parentSessionId = parentSessionId,
            subSessionId = subSessionId,
            prompt = prompt,
            title = title,
            agentName = agentName,
            requestedTier = requestedTier,
            capabilityFloorTier = capabilityFloorTier,
            fork = fork,
            readOnly = readOnly,
            maxTokens = maxTokens,
            maxMinutes = maxMinutes,
            providerId = providerId,
            model = model
        )
        bySubSession[subSessionId] = record
        record
    }

    fun findBySubSession(subSessionId: String): SelfDevSubAgentTaskRecord? = synchronized(lock) {
        bySubSession[subSessionId]
    }

    fun markCompleted(subSessionId: String) {
        synchronized(lock) {
            bySubSession[subSessionId]?.state = SelfDevSubAgentTaskState.COMPLETED
        }
    }

    fun markRetrying(record: SelfDevSubAgentTaskRecord, failure: String) {
        synchronized(lock) {
            record.state = SelfDevSubAgentTaskState.RETRYING
            record.lastFailure = failure
        }
    }

    fun markBlocked(record: SelfDevSubAgentTaskRecord, failure: String) {
        synchronized(lock) {
            record.state = SelfDevSubAgentTaskState.BLOCKED
            record.lastFailure = failure
        }
    }

    fun activateRetry(
        oldSubSessionId: String,
        newSubSessionId: String,
        target: SelfDevFailoverTarget,
        failure: String
    ): SelfDevSubAgentTaskRecord? = synchronized(lock) {
        val record = bySubSession.remove(oldSubSessionId) ?: return null
        record.subSessionId = newSubSessionId
        record.providerId = target.providerId
        record.model = target.model
        record.attempts += 1
        record.state = SelfDevSubAgentTaskState.RUNNING
        record.lastFailure = failure
        bySubSession[newSubSessionId] = record
        record
    }

    fun allTasks(): List<SelfDevSubAgentTaskRecord> = synchronized(lock) {
        bySubSession.values.toList()
    }
}
