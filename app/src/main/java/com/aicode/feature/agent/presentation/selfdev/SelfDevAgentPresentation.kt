package com.aicode.feature.agent.presentation.selfdev

import com.aicode.feature.agent.domain.diagnostics.RequestSnapshot
import com.aicode.feature.agent.domain.diagnostics.SelfDevRequestDiagnostics
import com.aicode.feature.agent.domain.subagent.selfdev.SelfDevAutoDispatchQueueTracker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

internal class SelfDevAgentPresentation(
    scope: CoroutineScope,
    private val requestDiagnostics: SelfDevRequestDiagnostics,
    currentSessionId: StateFlow<String?>,
    autoDispatchQueueTracker: SelfDevAutoDispatchQueueTracker
) {
    val currentSessionAutoDispatchQueuedCount: StateFlow<Int> = combine(
        currentSessionId,
        autoDispatchQueueTracker.queuedCounts
    ) { id, queued ->
        if (id.isNullOrBlank()) 0 else queued[id] ?: 0
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), 0)

    fun recentRequestSnapshots(): List<RequestSnapshot> = requestDiagnostics.snapshots()
}
