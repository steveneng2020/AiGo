package com.aicode.feature.schedule.selfdev

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicode.feature.agent.presentation.AIAgentViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** 定时任务请求把某个会话拉到主聊天界面；供 Runner 与 UI 导航宿主解耦。 */
@Singleton
class SelfDevScheduledTaskNavigation @Inject constructor() {
    private val _pendingSessionId = MutableStateFlow<String?>(null)
    val pendingSessionId: StateFlow<String?> = _pendingSessionId.asStateFlow()

    fun requestOpen(sessionId: String) {
        if (sessionId.isNotBlank()) _pendingSessionId.value = sessionId
    }

    fun consumeOpen(sessionId: String) {
        if (_pendingSessionId.value == sessionId) _pendingSessionId.value = null
    }
}

@HiltViewModel
class SelfDevScheduledTaskNavigationViewModel @Inject constructor(
    private val navigation: SelfDevScheduledTaskNavigation
) : ViewModel() {
    val pendingSessionId: StateFlow<String?> = navigation.pendingSessionId

    fun consumeOpen(sessionId: String) = navigation.consumeOpen(sessionId)
}

/** 全局宿主：收到定时任务打开会话请求后切到聊天页并选中目标会话。 */
@Composable
fun SelfDevScheduledTaskNavigationHost(
    agentViewModel: AIAgentViewModel,
    onOpenChat: () -> Unit,
    viewModel: SelfDevScheduledTaskNavigationViewModel = hiltViewModel()
) {
    val pending by viewModel.pendingSessionId.collectAsStateWithLifecycle()
    LaunchedEffect(pending) {
        val sessionId = pending ?: return@LaunchedEffect
        agentViewModel.selectSession(sessionId)
        viewModel.consumeOpen(sessionId)
        onOpenChat()
    }
}
