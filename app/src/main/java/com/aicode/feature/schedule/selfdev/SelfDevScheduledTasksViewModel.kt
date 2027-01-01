package com.aicode.feature.schedule.selfdev

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aicode.feature.agent.domain.repository.ChatSessionRepository
import com.aicode.feature.agent.domain.session.SessionUseCase
import com.aicode.feature.settings.selfdev.skillmarket.SelfDevSkillMarketRefreshStatus
import com.aicode.feature.settings.selfdev.skillmarket.SelfDevSkillMarketUpdater
import com.aicode.feature.workspace.domain.repository.WorkspaceRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SelfDevRunConflict(
    val taskId: String,
    val title: String,
    val targetSessionId: String
)

@HiltViewModel
class SelfDevScheduledTasksViewModel @Inject constructor(
    private val repository: SelfDevScheduledTaskRepository,
    private val scheduler: SelfDevScheduledTaskScheduler,
    private val runner: SelfDevScheduledTaskRunner,
    private val workspaceRepository: WorkspaceRepository,
    private val sessionUseCase: SessionUseCase,
    private val chatSessionRepository: ChatSessionRepository,
    private val skillMarketUpdater: SelfDevSkillMarketUpdater
) : ViewModel() {

    val tasks: StateFlow<List<SelfDevScheduledTask>> = repository.tasks
    val runningTaskIds: StateFlow<Set<String>> = runner.runningTaskIdsFlow

    val healthReport: StateFlow<SelfDevScheduledTaskHealthReport> = repository.tasks
        .map { tasks -> SelfDevScheduledTaskHealthChecker.check(tasks, System.currentTimeMillis()) }
        .stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            SelfDevScheduledTaskHealthChecker.check(emptyList(), System.currentTimeMillis())
        )

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _skillMarketStatus = MutableStateFlow<SelfDevSkillMarketRefreshStatus?>(null)
    val skillMarketStatus: StateFlow<SelfDevSkillMarketRefreshStatus?> = _skillMarketStatus.asStateFlow()

    private val _runConflict = MutableStateFlow<SelfDevRunConflict?>(null)
    val runConflict: StateFlow<SelfDevRunConflict?> = _runConflict.asStateFlow()

    init {
        viewModelScope.launch { repository.load() }
        refreshSkillMarketStatus()
    }

    fun refreshSkillMarketStatus() {
        viewModelScope.launch {
            _skillMarketStatus.value = runCatching { skillMarketUpdater.readRefreshStatus() }.getOrNull()
        }
    }

    fun create(
        title: String,
        prompt: String,
        schedule: String,
        notifyMode: String = SelfDevScheduledTask.NOTIFY_ALWAYS,
        triggerKind: String = SelfDevScheduledTask.TRIGGER_SCHEDULE,
        completionSourceTaskId: String = "",
        keepSessionActive: Boolean = false,
        prefillToolName: String = "",
        prefillToolArgs: String = "",
        useTodoContext: Boolean = false,
        triggerHandoffCheck: Boolean = false,
        sessionId: String? = null,
        retryLimit: Int = 0,
        retryDelaySeconds: Int = SelfDevScheduledTaskRetryPolicy.DEFAULT_DELAY_SECONDS
    ) {
        viewModelScope.launch {
            val p = prompt.trim()
            val s = schedule.trim()
            if (p.isBlank()) { _message.value = "请输入任务指令"; return@launch }
            val trigger = SelfDevScheduledTaskRepository.normalizeTriggerKind(triggerKind)
            if (trigger == SelfDevScheduledTask.TRIGGER_SCHEDULE) {
                SelfDevScheduleParser.validate(s)?.let { _message.value = it; return@launch }
            } else if (completionSourceTaskId.isBlank()) {
                _message.value = "请指定源任务"; return@launch
            }
            val targetSessionId = if (!sessionId.isNullOrBlank()) {
                sessionUseCase.getSessionById(sessionId)?.takeIf { it.parentId == null }?.id
            } else {
                val ws = workspaceRepository.activeWorkspace()
                if (ws == null) { _message.value = "当前没有可用工作区，无法创建定时任务"; return@launch }
                runCatching {
                    val existing = chatSessionRepository.getLatestRootSessionByWorkspaceRef(ws.instanceId, ws.id)?.id
                    if (existing != null) existing else {
                        val session = sessionUseCase.newSession(ws.ref, ws.path)
                        sessionUseCase.upsertSession(session)
                        session.id
                    }
                }.getOrNull()
            }
            if (targetSessionId == null) {
                _message.value = if (!sessionId.isNullOrBlank()) "绑定的会话不存在或已删除" else "无法准备绑定会话"
                return@launch
            }
            val task = repository.create(
                title = title.trim().ifBlank { "定时任务" },
                prompt = p,
                sessionId = targetSessionId,
                schedule = s,
                notifyMode = notifyMode,
                triggerKind = trigger,
                completionSourceTaskId = completionSourceTaskId,
                keepSessionActive = keepSessionActive,
                prefillToolName = prefillToolName,
                prefillToolArgs = prefillToolArgs,
                useTodoContext = useTodoContext,
                triggerHandoffCheck = triggerHandoffCheck,
                retryLimit = SelfDevScheduledTaskRetryPolicy.normalizeLimit(retryLimit),
                retryDelaySeconds = SelfDevScheduledTaskRetryPolicy.normalizeDelay(retryDelaySeconds)
            )
            if (task == null) {
                _message.value = repository.lastError ?: "无法计算下一次触发时间"
            } else {
                if (task.triggerKind == SelfDevScheduledTask.TRIGGER_SCHEDULE) scheduler.schedule(task)
                _message.value = "已创建定时任务：${task.title}"
            }
        }
    }

    fun update(
        id: String,
        title: String,
        prompt: String,
        schedule: String,
        notifyMode: String,
        triggerKind: String = SelfDevScheduledTask.TRIGGER_SCHEDULE,
        completionSourceTaskId: String = "",
        keepSessionActive: Boolean = false,
        prefillToolName: String = "",
        prefillToolArgs: String = "",
        useTodoContext: Boolean = false,
        triggerHandoffCheck: Boolean = false,
        retryLimit: Int = 0,
        retryDelaySeconds: Int = SelfDevScheduledTaskRetryPolicy.DEFAULT_DELAY_SECONDS
    ) {
        viewModelScope.launch {
            val task = repository.get(id) ?: return@launch
            val p = prompt.trim()
            val s = schedule.trim()
            if (p.isBlank()) { _message.value = "请输入任务指令"; return@launch }
            val trigger = SelfDevScheduledTaskRepository.normalizeTriggerKind(triggerKind)
            if (trigger == SelfDevScheduledTask.TRIGGER_SCHEDULE) {
                SelfDevScheduleParser.validate(s)?.let { _message.value = it; return@launch }
            } else if (completionSourceTaskId.isBlank()) {
                _message.value = "请指定源任务"; return@launch
            }
            val now = System.currentTimeMillis()
            val next = if (trigger == SelfDevScheduledTask.TRIGGER_SCHEDULE) SelfDevScheduleParser.nextRunAt(s, now) else 0L
            if (task.enabled && trigger == SelfDevScheduledTask.TRIGGER_SCHEDULE && next == null) {
                _message.value = "无法计算下一次触发时间"
                return@launch
            }
            val updated = task.copy(
                title = title.trim().ifBlank { task.title },
                prompt = p,
                schedule = s,
                notifyMode = SelfDevScheduledTaskRepository.normalizeNotifyMode(notifyMode),
                triggerKind = trigger,
                completionSourceTaskId = completionSourceTaskId.trim(),
                keepSessionActive = keepSessionActive,
                prefillToolName = prefillToolName.trim(),
                prefillToolArgs = prefillToolArgs.trim(),
                useTodoContext = useTodoContext,
                triggerHandoffCheck = triggerHandoffCheck,
                retryLimit = SelfDevScheduledTaskRetryPolicy.normalizeLimit(retryLimit),
                retryDelaySeconds = SelfDevScheduledTaskRetryPolicy.normalizeDelay(retryDelaySeconds),
                retryAttempt = 0,
                nextRunAt = if (task.enabled) next ?: 0L else task.nextRunAt
            )
            if (!repository.save(updated)) {
                _message.value = repository.lastError ?: "保存定时任务失败"
                return@launch
            }
            scheduler.reconcile(updated.id)
            _message.value = "已保存定时任务：${updated.title}"
        }
    }

    fun toggle(id: String, enabled: Boolean) {
        viewModelScope.launch {
            val task = repository.get(id) ?: return@launch
            val now = System.currentTimeMillis()
            val updated = when (val result = SelfDevScheduledTaskTogglePolicy.apply(task, enabled, now)) {
                is SelfDevScheduledTaskTogglePolicy.Result.Error -> {
                    _message.value = result.message
                    return@launch
                }
                is SelfDevScheduledTaskTogglePolicy.Result.Updated -> result.task
            }
            if (!repository.save(updated)) {
                _message.value = repository.lastError ?: "保存定时任务失败"
                return@launch
            }
            scheduler.reconcile(updated.id)
        }
    }

    fun delete(id: String) {
        viewModelScope.launch {
            if (!repository.delete(id)) {
                _message.value = repository.lastError ?: "删除定时任务失败"
                return@launch
            }
            scheduler.cancel(id)
            _message.value = "已删除定时任务"
        }
    }

    fun runNow(id: String) {
        viewModelScope.launch {
            val task = repository.get(id)
            if (task == null) {
                _message.value = "任务不存在，可能已被删除"
                return@launch
            }
            val targetId = runner.resolveTargetSessionId(task)
            if (targetId == null) {
                _message.value = "未找到该任务可用的绑定会话"
                return@launch
            }
            if (runner.isSessionBusy(targetId)) {
                _runConflict.value = SelfDevRunConflict(task.id, task.title, targetId)
                return@launch
            }
            launchRun(task, targetId, interrupt = false, wait = false)
        }
    }

    fun resolveRunConflict(interrupt: Boolean) {
        val conflict = _runConflict.value ?: return
        _runConflict.value = null
        viewModelScope.launch {
            val task = repository.get(conflict.taskId)
            if (task == null) {
                _message.value = "任务不存在，可能已被删除"
                return@launch
            }
            launchRun(task, conflict.targetSessionId, interrupt = interrupt, wait = !interrupt)
        }
    }

    fun cancelRunConflict() {
        _runConflict.value = null
    }

    private fun launchRun(
        task: SelfDevScheduledTask,
        targetSessionId: String,
        interrupt: Boolean,
        wait: Boolean
    ) {
        val started = runner.launchNow(
            task = task,
            targetSessionId = targetSessionId,
            interruptCurrent = interrupt,
            waitIfBusy = wait
        )
        _message.value = when {
            !started -> "任务正在执行中：${task.title}"
            interrupt -> "已中断当前任务并开始执行：${task.title}"
            wait -> "已排队：等待当前任务完成后执行「${task.title}」"
            else -> "已开始执行：${task.title}（正在打开目标会话）"
        }
    }

    fun clearMessage() {
        _message.value = null
    }
}
