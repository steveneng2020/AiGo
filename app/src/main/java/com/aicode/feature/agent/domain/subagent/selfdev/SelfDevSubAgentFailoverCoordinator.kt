package com.aicode.feature.agent.domain.subagent.selfdev

import com.aicode.core.util.FileLogger
import com.aicode.feature.agent.data.local.dao.AgentMessageDao
import com.aicode.feature.agent.domain.model.AgentMode
import com.aicode.feature.agent.domain.model.ReasoningEffort
import com.aicode.feature.agent.domain.model.ChatSession
import com.aicode.feature.agent.domain.session.SessionUseCase
import com.aicode.feature.agent.domain.subagent.AgentDefinitionRepository
import com.aicode.feature.agent.domain.subagent.SubAgentEvent
import com.aicode.feature.agent.domain.subagent.SubAgentEventBus
import com.aicode.feature.agent.domain.subagent.SubAgentEventType
import com.aicode.feature.agent.domain.subagent.SubagentModelTier
import com.aicode.feature.settings.data.repository.GeneralSettingsRepository
import com.aicode.feature.agent.data.repository.SubagentTierSettingsRepository
import com.aicode.feature.agent.domain.repository.AIProviderRepository
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * 子代理自动故障转移协调器：
 * 上游账号/额度/限流/网络类失败时保留原任务规格，避开失败通道并换路重试；
 * 其他同批子代理不受影响；重试耗尽后标记 blocked 并通知父会话接手。
 */
@Singleton
class SelfDevSubAgentFailoverCoordinator @Inject constructor(
    private val ledger: SelfDevSubAgentTaskLedger,
    private val eventBus: SubAgentEventBus,
    private val sessionUseCase: SessionUseCase,
    private val agentMessageDao: AgentMessageDao,
    private val agentDefinitionRepository: AgentDefinitionRepository,
    private val aiProviderRepository: AIProviderRepository,
    private val subagentTierSettings: SubagentTierSettingsRepository,
    private val generalSettingsRepository: GeneralSettingsRepository,
    private val queueTracker: SelfDevAutoDispatchQueueTracker,
    private val budgetMonitor: SelfDevSubAgentBudgetMonitor
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cooldownLock = Any()
    private val cooldowns = mutableMapOf<String, Long>()

    fun onSubAgentCompleted(subSessionId: String) {
        ledger.markCompleted(subSessionId)
    }

    /**
     * 在父会话收到失败通知前调用。返回 true 表示已安排自动换路重试，调用方不应再通知父会话；
     * 返回 false 表示按原链路发出失败通知（分类不可重试或重试次数已用完）。
     */
    fun tryScheduleRetry(failedSubSessionId: String, error: String): Boolean {
        val record = ledger.findBySubSession(failedSubSessionId) ?: return false
        if (record.state == SelfDevSubAgentTaskState.COMPLETED ||
            record.state == SelfDevSubAgentTaskState.BLOCKED
        ) {
            return false
        }
        if (!SelfDevSubAgentFailoverPolicy.isRetryableProviderFailure(error)) {
            ledger.markBlocked(record, error)
            return false
        }
        val failedKey = SelfDevSubAgentFailoverPolicy.modelKey(record.providerId, record.model)
        if (failedKey != null) {
            synchronized(cooldownLock) {
                cooldowns[failedKey] = System.currentTimeMillis() + SelfDevSubAgentFailoverPolicy.COOLDOWN_MS
            }
        }
        if (record.attempts >= SelfDevSubAgentFailoverPolicy.MAX_RETRIES) {
            ledger.markBlocked(record, error)
            return false
        }
        ledger.markRetrying(record, error)
        eventBus.release(failedSubSessionId)
        scope.launch {
            runRetry(record, failedSubSessionId, error)
        }
        return true
    }

    private suspend fun runRetry(
        record: SelfDevSubAgentTaskRecord,
        failedSubSessionId: String,
        failure: String
    ) {
        val parent = runCatching { sessionUseCase.getSessionById(record.parentSessionId) }.getOrNull()
        if (parent == null) {
            blockAndNotify(
                record,
                failedSubSessionId,
                "自动重试失败：父会话不存在或已删除。最后错误：$failure"
            )
            return
        }
        val providers = runCatching { aiProviderRepository.getAllProviders().first() }
            .getOrDefault(emptyList())
        val selections = runCatching { subagentTierSettings.snapshot() }.getOrDefault(emptyMap())
        val failedProvider = record.providerId ?: parent.providerId
        val failedModel = record.model ?: parent.model
        val cooldownSnapshot = synchronized(cooldownLock) { cooldowns.toMap() }
        val targets = SelfDevSubAgentFailoverPolicy.candidates(
            requestedTier = SubagentModelTier.fromToken(record.requestedTier),
            minimumTier = SubagentModelTier.fromToken(record.capabilityFloorTier ?: record.requestedTier),
            originalModel = failedModel.orEmpty(),
            failedProviderId = failedProvider,
            failedModel = failedModel,
            parentProviderId = parent.providerId,
            parentModel = parent.model,
            selections = selections,
            providers = providers,
            cooldownUntil = cooldownSnapshot,
            now = System.currentTimeMillis()
        )
        if (targets.isEmpty()) {
            blockAndNotify(
                record,
                failedSubSessionId,
                "自动重试失败：没有可用的备用模型。最后错误：$failure"
            )
            return
        }
        for (target in targets) {
            val ok = runCatching {
                launchRetry(record, parent, failedSubSessionId, target, failure, providers)
            }.onFailure { error ->
                SelfDevSubAgentFailoverPolicy.modelKey(target.providerId, target.model)?.let { key ->
                    synchronized(cooldownLock) {
                        cooldowns[key] = System.currentTimeMillis() +
                            SelfDevSubAgentFailoverPolicy.COOLDOWN_MS
                    }
                }
                FileLogger.w(
                    TAG,
                    "子代理换路重试启动失败: task=${record.taskId} target=${target.providerId}/${target.model} ${error.message}",
                    error
                )
            }.getOrDefault(false)
            if (ok) return
        }
        blockAndNotify(
            record,
            failedSubSessionId,
            "自动重试失败：候选模型均未能启动。最后错误：$failure"
        )
    }

    private suspend fun launchRetry(
        record: SelfDevSubAgentTaskRecord,
        parent: ChatSession,
        failedSubSessionId: String,
        target: SelfDevFailoverTarget,
        failure: String,
        providers: List<com.aicode.feature.agent.domain.provider.model.AIProviderConfig>
    ): Boolean {
        val provider = providers.firstOrNull { it.id == target.providerId }
        val providerLimit = provider?.maxConcurrentRequests
        val queueToken = UUID.randomUUID().toString()
        var limit = SelfDevAutoDispatchPolicy.effectiveLimit(
            configuredLimit = generalSettingsRepository.subagentMaxRunning(),
            providerLimit = providerLimit
        )
        try {
            while (!eventBus.tryReserveSlots(record.parentSessionId, 1, limit)) {
                queueTracker.setQueued(record.parentSessionId, queueToken, 1)
                delay(RETRY_QUEUE_POLL_MS)
                limit = SelfDevAutoDispatchPolicy.effectiveLimit(
                    configuredLimit = generalSettingsRepository.subagentMaxRunning(),
                    providerLimit = providerLimit
                )
            }
            queueTracker.clear(record.parentSessionId, queueToken)
        } catch (failure: Throwable) {
            queueTracker.clear(record.parentSessionId, queueToken)
            throw failure
        }

        var slotConsumed = false
        try {
            val definition = record.agentName?.let { name ->
                agentDefinitionRepository.listEnabled()
                    .firstOrNull { it.definition.name.equals(name, ignoreCase = true) }
                    ?.definition
            }
            val newSession = sessionUseCase.newSubSession(
                title = "重试 · ${record.title}",
                parentId = record.parentSessionId,
                parent = parent,
                subagentType = record.agentName ?: DEFAULT_SUBAGENT_TYPE,
                providerId = target.providerId,
                model = target.model,
                reasoningEffort = definition?.reasoningEffort?.let { effort ->
                    ReasoningEffort.entries.firstOrNull { it.apiValue == effort }
                },
                mode = if (record.readOnly) AgentMode.PLAN else definition?.mode
            )
            sessionUseCase.upsertSession(newSession)
            val newSubSessionId = newSession.id
            if (record.fork) {
                val parentMessages = agentMessageDao.getMessagesBySessionOnce(record.parentSessionId)
                val forkMessages = SelfDevSubAgentForkPolicy.buildForkMessages(parentMessages, newSubSessionId)
                if (forkMessages.isNotEmpty()) agentMessageDao.insertAll(forkMessages)
            }
            if (record.maxTokens > 0 || record.maxMinutes > 0) {
                budgetMonitor.register(
                    newSubSessionId,
                    record.parentSessionId,
                    record.maxTokens.toLong(),
                    record.maxMinutes
                )
            }
            eventBus.emit(
                SubAgentEvent(
                    subSessionId = newSubSessionId,
                    parentSessionId = record.parentSessionId,
                    type = SubAgentEventType.SPAWNED,
                    detail = record.prompt
                )
            )
            slotConsumed = true
            val updated = ledger.activateRetry(failedSubSessionId, newSubSessionId, target, failure)
            FileLogger.i(
                TAG,
                "子代理自动换路重试: task=${updated?.taskId ?: record.taskId} attempt=${updated?.attempts ?: 0} " +
                    "target=${target.providerId}/${target.model}"
            )
            return true
        } catch (failure: Throwable) {
            if (!slotConsumed) eventBus.releaseSlots(record.parentSessionId, 1)
            throw failure
        }
    }

    private fun blockAndNotify(
        record: SelfDevSubAgentTaskRecord,
        failedSubSessionId: String,
        detail: String
    ) {
        ledger.markBlocked(record, detail)
        eventBus.emit(
            SubAgentEvent(
                subSessionId = failedSubSessionId,
                parentSessionId = record.parentSessionId,
                type = SubAgentEventType.FAILED,
                detail = detail
            )
        )
        FileLogger.w(TAG, "子代理自动重试耗尽: task=${record.taskId} $detail")
    }

    private companion object {
        const val TAG = "SelfDevSubAgentFailover"
        const val DEFAULT_SUBAGENT_TYPE = "subagent"
        const val RETRY_QUEUE_POLL_MS = 250L
    }
}
