package com.aicode.feature.schedule.selfdev

import com.aicode.core.util.FileLogger
import com.aicode.feature.agent.domain.model.AgentContext
import com.aicode.feature.agent.domain.tool.AbstractContextualTool
import com.aicode.feature.agent.domain.tool.ParameterType
import com.aicode.feature.agent.domain.tool.ToolCapability
import com.aicode.feature.agent.domain.tool.ToolParameter
import com.aicode.feature.agent.domain.tool.ToolPermissionPolicy
import com.aicode.feature.agent.domain.tool.ToolResult
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import javax.inject.Inject

/**
 * AI 定时任务工具：在当前会话里创建 / 查看 / 开关 / 删除定时任务。
 * 任务执行结果会写回绑定的会话，并发出通知。
 */
class SelfDevScheduleTool @Inject constructor(
    private val repository: SelfDevScheduledTaskRepository,
    private val scheduler: SelfDevScheduledTaskScheduler,
    private val runner: dagger.Lazy<SelfDevScheduledTaskRunner>
) : AbstractContextualTool() {

    override val name = "schedule"
    override val description = "管理定时任务：支持 5 字段 cron、in 30m / at yyyy-MM-dd HH:mm / tomorrow HH:mm，以及中文计划（每天 08:00 / 每周一 09:30 / 工作日 09:00 / 每 30 分钟 / 30 分钟后 / 每月 1 号 08:00）。任务绑定当前会话，到点触发后结果落到该会话；支持通知策略（always/on_change/silent）、执行历史与失败计数。进阶编排：triggerKind=completion 等指定任务完成后触发（completionSourceTaskId 指定源任务，prompt 中的 {{result}} 会被替换为源任务结果）；keepSessionActive 保持绑定会话；prefillToolName/prefillToolArgs 在触发前先执行指定只读工具并把结果交给模型；retryLimit/retryDelaySeconds 配置失败自动重试次数与间隔。action=create 创建、update 编辑、list 查看、toggle 开关、delete 删除、run_now 立即执行。"
    override val permissionPolicy = ToolPermissionPolicy.ASK
    override val capabilities = setOf(ToolCapability.MODIFY_SESSION_STATE)

    override fun effectiveCapabilities(args: Map<String, JsonElement>): Set<ToolCapability> {
        val action = (args["action"] as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase() ?: "create"
        return when (action) {
            "list" -> emptySet()
            else -> setOf(ToolCapability.MODIFY_SESSION_STATE)
        }
    }

    override val parameters: Map<String, ToolParameter> = mapOf(
        "action" to ToolParameter(
            name = "action",
            type = ParameterType.STRING,
            description = "操作类型：create（默认）/ update / list / toggle / delete / run_now",
            required = false,
            enum = listOf("create", "update", "list", "toggle", "delete", "run_now")
        ),
        "title" to ToolParameter(
            name = "title",
            type = ParameterType.STRING,
            description = "任务标题（create 可选）",
            required = false
        ),
        "prompt" to ToolParameter(
            name = "prompt",
            type = ParameterType.STRING,
            description = "到点后发给 AI 的指令（create 必填）",
            required = false
        ),
        "schedule" to ToolParameter(
            name = "schedule",
            type = ParameterType.STRING,
            description = "计划表达式（create 必填）：5 字段 cron（如 0 8 * * *）、in 30m、at 2026-12-16 08:00、tomorrow 08:00",
            required = false
        ),
        "id" to ToolParameter(
            name = "id",
            type = ParameterType.STRING,
            description = "任务 id（toggle / delete / run_now 必填）",
            required = false
        ),
        "enabled" to ToolParameter(
            name = "enabled",
            type = ParameterType.BOOLEAN,
            description = "toggle 时的目标开关状态",
            required = false
        ),
        "notifyMode" to ToolParameter(
            name = "notifyMode",
            type = ParameterType.STRING,
            description = "通知策略（可选）：always（总是通知）/ on_change（仅结果变化或失败时）/ silent（静默）",
            required = false,
            enum = listOf("always", "on_change", "silent")
        ),
        "triggerKind" to ToolParameter(
            name = "triggerKind",
            type = ParameterType.STRING,
            description = "触发方式（create 可选）：schedule（默认，按计划）/ completion（等指定任务完成后触发）",
            required = false,
            enum = listOf("schedule", "completion")
        ),
        "completionSourceTaskId" to ToolParameter(
            name = "completionSourceTaskId",
            type = ParameterType.STRING,
            description = "triggerKind=completion 时指定源任务 id（create/list 可见）",
            required = false
        ),
        "keepSessionActive" to ToolParameter(
            name = "keepSessionActive",
            type = ParameterType.BOOLEAN,
            description = "是否保持绑定会话活跃等待（默认 false）",
            required = false
        ),
        "prefillToolName" to ToolParameter(
            name = "prefillToolName",
            type = ParameterType.STRING,
            description = "预填工具名（可选）：触发前先执行该工具并把真实结果交给模型，省一轮工具决策",
            required = false
        ),
        "prefillToolArgs" to ToolParameter(
            name = "prefillToolArgs",
            type = ParameterType.STRING,
            description = "预填工具参数 JSON（可选），如 {\"path\":\"~/workspace/a.md\"}",
            required = false
        ),
        "useTodoContext" to ToolParameter(
            name = "useTodoContext",
            type = ParameterType.BOOLEAN,
            description = "触发前是否把当前会话未完成待办附在指令后（默认 false）",
            required = false
        ),
        "triggerHandoffCheck" to ToolParameter(
            name = "triggerHandoffCheck",
            type = ParameterType.BOOLEAN,
            description = "任务结束后是否触发自动交接候选检查（默认 false）",
            required = false
        ),
        "retryLimit" to ToolParameter(
            name = "retryLimit",
            type = ParameterType.INTEGER,
            description = "失败后本次执行自动重试的最大次数（0=不重试，最大 5；默认 0）",
            required = false
        ),
        "retryDelaySeconds" to ToolParameter(
            name = "retryDelaySeconds",
            type = ParameterType.INTEGER,
            description = "失败重试间隔（秒，5~3600，默认 60）",
            required = false
        )
    )

    override suspend fun executeWithContext(args: Map<String, JsonElement>, context: AgentContext): ToolResult {
        val action = (args["action"] as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase() ?: "create"
        return try {
            when (action) {
                "create" -> create(args, context)
                "update" -> update(args, context)
                "list" -> list(context)
                "toggle" -> toggle(args, context)
                "delete" -> delete(args, context)
                "run_now" -> runNow(args, context)
                else -> ToolResult.Error("未知 action：$action，支持 create / update / list / toggle / delete / run_now", "INVALID_ARGS")
            }
        } catch (e: Exception) {
            FileLogger.e(TAG, "schedule 工具失败: ${e.message}", e)
            ToolResult.Error("定时任务操作失败：${e.message}")
        }
    }

    private suspend fun create(args: Map<String, JsonElement>, context: AgentContext): ToolResult {
        val sessionId = context.sessionId ?: return ToolResult.Error("缺少会话上下文", "NO_SESSION")
        val prompt = (args["prompt"] as? JsonPrimitive)?.contentOrNull?.trim()
        if (prompt.isNullOrBlank()) return ToolResult.Error("参数无效：prompt 不能为空", "INVALID_ARGS")
        val triggerKind = (args["triggerKind"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val normalizedTrigger = SelfDevScheduledTaskRepository.normalizeTriggerKind(triggerKind)
        val completionSourceId = (args["completionSourceTaskId"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val schedule = (args["schedule"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (normalizedTrigger == SelfDevScheduledTask.TRIGGER_COMPLETION) {
            if (completionSourceId.isBlank()) {
                return ToolResult.Error("参数无效：triggerKind=completion 时 completionSourceTaskId 必填", "INVALID_ARGS")
            }
        } else {
            if (schedule.isBlank()) return ToolResult.Error("参数无效：schedule 不能为空", "INVALID_ARGS")
            SelfDevScheduleParser.validate(schedule)?.let { return ToolResult.Error(it, "INVALID_SCHEDULE") }
        }
        val title = (args["title"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
            ?: prompt.lineSequence().firstOrNull()?.trim()?.take(30)
            ?: "定时任务"
        val notifyMode = (args["notifyMode"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val keepSessionActive = (args["keepSessionActive"] as? JsonPrimitive)?.booleanOrNull ?: false
        val prefillToolName = (args["prefillToolName"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val prefillToolArgs = (args["prefillToolArgs"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val useTodoContext = (args["useTodoContext"] as? JsonPrimitive)?.booleanOrNull ?: false
        val triggerHandoffCheck = (args["triggerHandoffCheck"] as? JsonPrimitive)?.booleanOrNull ?: false
        val retryLimit = (args["retryLimit"] as? JsonPrimitive)?.intOrNull
            ?: SelfDevScheduledTaskRetryPolicy.normalizeLimit(0)
        val retryDelaySeconds = (args["retryDelaySeconds"] as? JsonPrimitive)?.intOrNull
            ?: SelfDevScheduledTaskRetryPolicy.DEFAULT_DELAY_SECONDS
        val task = repository.create(
            title, prompt, sessionId, schedule, notifyMode,
            triggerKind = normalizedTrigger,
            completionSourceTaskId = completionSourceId,
            keepSessionActive = keepSessionActive,
            prefillToolName = prefillToolName,
            prefillToolArgs = prefillToolArgs,
            useTodoContext = useTodoContext,
            triggerHandoffCheck = triggerHandoffCheck,
            retryLimit = retryLimit,
            retryDelaySeconds = retryDelaySeconds
        ) ?: return ToolResult.Error(repository.lastError ?: "无法创建定时任务", "STORE_FAILED")
        if (task.triggerKind == SelfDevScheduledTask.TRIGGER_SCHEDULE) scheduler.schedule(task)
        return ToolResult.Success(
            buildJsonObject {
                put("id", task.id)
                put("title", task.title)
                put("schedule", task.schedule)
                put("notifyMode", task.notifyMode)
                put("triggerKind", task.triggerKind)
                put("completionSourceTaskId", task.completionSourceTaskId)
                put("keepSessionActive", task.keepSessionActive)
                put("prefillToolName", task.prefillToolName)
                put("useTodoContext", task.useTodoContext)
                put("triggerHandoffCheck", task.triggerHandoffCheck)
                put("retryLimit", task.retryLimit)
                put("retryDelaySeconds", task.retryDelaySeconds)
                put("nextRunAt", task.nextRunAt)
                put("enabled", task.enabled)
                put("message", if (task.triggerKind == SelfDevScheduledTask.TRIGGER_COMPLETION) "完成触发任务已创建" else "定时任务已创建，下次触发时间戳 ${task.nextRunAt}")
            }
        )
    }

    private suspend fun update(args: Map<String, JsonElement>, context: AgentContext): ToolResult {
        val task = findOwnedTask(args, context) ?: return TaskNotFound()
        val prompt = optionalString(args, "prompt")
        val title = optionalString(args, "title")
        val newSchedule = optionalString(args, "schedule") ?: task.schedule
        val notifyMode = optionalString(args, "notifyMode")
        val triggerKind = SelfDevScheduledTaskRepository.normalizeTriggerKind(
            optionalString(args, "triggerKind") ?: task.triggerKind
        )
        val completionSourceTaskId = (optionalString(args, "completionSourceTaskId") ?: task.completionSourceTaskId).trim()
        val keepSessionActive = optionalBoolean(args, "keepSessionActive") ?: task.keepSessionActive
        val prefillToolName = optionalString(args, "prefillToolName") ?: task.prefillToolName
        val prefillToolArgs = optionalString(args, "prefillToolArgs") ?: task.prefillToolArgs
        val useTodoContext = optionalBoolean(args, "useTodoContext") ?: task.useTodoContext
        val triggerHandoffCheck = optionalBoolean(args, "triggerHandoffCheck") ?: task.triggerHandoffCheck
        val retryLimit = optionalInt(args, "retryLimit") ?: task.retryLimit
        val retryDelaySeconds = optionalInt(args, "retryDelaySeconds") ?: task.retryDelaySeconds
        val now = System.currentTimeMillis()
        val nextRunAt = if (triggerKind == SelfDevScheduledTask.TRIGGER_COMPLETION) {
            if (completionSourceTaskId.isBlank()) {
                return ToolResult.Error("参数无效：triggerKind=completion 时 completionSourceTaskId 必填", "INVALID_ARGS")
            }
            0L
        } else {
            SelfDevScheduleParser.validate(newSchedule, now)?.let { return ToolResult.Error(it, "INVALID_SCHEDULE") }
            val next = SelfDevScheduleParser.nextRunAt(newSchedule, now)
                ?: return ToolResult.Error("无法计算下一次触发时间：$newSchedule", "INVALID_SCHEDULE")
            if (task.enabled) next else task.nextRunAt
        }
        val updated = task.copy(
            title = title?.takeIf { it.isNotBlank() } ?: task.title,
            prompt = prompt?.takeIf { it.isNotBlank() } ?: task.prompt,
            schedule = newSchedule,
            notifyMode = notifyMode?.let { SelfDevScheduledTaskRepository.normalizeNotifyMode(it) } ?: task.notifyMode,
            triggerKind = triggerKind,
            completionSourceTaskId = completionSourceTaskId,
            keepSessionActive = keepSessionActive,
            prefillToolName = prefillToolName,
            prefillToolArgs = prefillToolArgs,
            useTodoContext = useTodoContext,
            triggerHandoffCheck = triggerHandoffCheck,
            retryLimit = SelfDevScheduledTaskRetryPolicy.normalizeLimit(retryLimit),
            retryDelaySeconds = SelfDevScheduledTaskRetryPolicy.normalizeDelay(retryDelaySeconds),
            retryAttempt = 0,
            nextRunAt = nextRunAt
        )
        if (!repository.save(updated)) {
            return ToolResult.Error(repository.lastError ?: "保存定时任务失败", "STORE_FAILED")
        }
        scheduler.reconcile(updated.id)
        return ToolResult.Success(
            buildJsonObject {
                put("id", updated.id)
                put("title", updated.title)
                put("schedule", updated.schedule)
                put("notifyMode", updated.notifyMode)
                put("triggerKind", updated.triggerKind)
                put("completionSourceTaskId", updated.completionSourceTaskId)
                put("keepSessionActive", updated.keepSessionActive)
                put("prefillToolName", updated.prefillToolName)
                put("prefillToolArgs", updated.prefillToolArgs)
                put("useTodoContext", updated.useTodoContext)
                put("triggerHandoffCheck", updated.triggerHandoffCheck)
                put("retryLimit", updated.retryLimit)
                put("retryDelaySeconds", updated.retryDelaySeconds)
                put("nextRunAt", updated.nextRunAt)
            }
        )
    }

    private suspend fun list(context: AgentContext): ToolResult {
        val sessionId = context.sessionId
        val tasks = repository.load().filter { it.sessionId == sessionId }
        return ToolResult.Success(
            buildJsonObject {
                put("count", tasks.size)
                put("tasks", buildJsonArray {
                    tasks.forEach { task ->
                        addJsonObject {
                            put("id", task.id)
                            put("title", task.title)
                            put("schedule", task.schedule)
                            put("enabled", task.enabled)
                            put("nextRunAt", task.nextRunAt)
                            put("lastRunAt", task.lastRunAt)
                            put("lastStatus", task.lastStatus)
                            put("lastResult", task.lastResult.take(200))
                            put("notifyMode", task.notifyMode)
                            put("triggerKind", task.triggerKind)
                            put("completionSourceTaskId", task.completionSourceTaskId)
                            put("keepSessionActive", task.keepSessionActive)
                            put("prefillToolName", task.prefillToolName)
                            put("useTodoContext", task.useTodoContext)
                            put("triggerHandoffCheck", task.triggerHandoffCheck)
                            put("retryLimit", task.retryLimit)
                            put("retryDelaySeconds", task.retryDelaySeconds)
                            put("retryAttempt", task.retryAttempt)
                            put("failureCount", task.failureCount)
                            put("consecutiveFailures", task.consecutiveFailures)
                            put("history", buildJsonArray {
                                task.history.takeLast(5).forEach { run ->
                                    addJsonObject {
                                        put("at", run.at)
                                        put("status", run.status)
                                        put("result", run.result.take(120))
                                    }
                                }
                            })
                        }
                    }
                })
            }
        )
    }

    private suspend fun toggle(args: Map<String, JsonElement>, context: AgentContext): ToolResult {
        val task = findOwnedTask(args, context) ?: return TaskNotFound()
        val enabled = (args["enabled"] as? JsonPrimitive)?.booleanOrNull
            ?: return ToolResult.Error("参数无效：enabled 必填", "INVALID_ARGS")
        val now = System.currentTimeMillis()
        val updated = when (val result = SelfDevScheduledTaskTogglePolicy.apply(task, enabled, now)) {
            is SelfDevScheduledTaskTogglePolicy.Result.Error ->
                return ToolResult.Error(result.message, "INVALID_SCHEDULE")
            is SelfDevScheduledTaskTogglePolicy.Result.Updated -> result.task
        }
        if (!repository.save(updated)) {
            return ToolResult.Error(repository.lastError ?: "保存定时任务失败", "STORE_FAILED")
        }
        scheduler.reconcile(updated.id)
        return ToolResult.Success(
            buildJsonObject {
                put("id", updated.id)
                put("enabled", updated.enabled)
                put("nextRunAt", updated.nextRunAt)
            }
        )
    }

    private suspend fun delete(args: Map<String, JsonElement>, context: AgentContext): ToolResult {
        val task = findOwnedTask(args, context) ?: return TaskNotFound()
        if (!repository.delete(task.id)) {
            return ToolResult.Error(repository.lastError ?: "删除定时任务失败", "STORE_FAILED")
        }
        scheduler.cancel(task.id)
        return ToolResult.Success(
            buildJsonObject {
                put("id", task.id)
                put("deleted", true)
            }
        )
    }

    private suspend fun runNow(args: Map<String, JsonElement>, context: AgentContext): ToolResult {
        val task = findOwnedTask(args, context) ?: return TaskNotFound()
        val status = runner.get().runTask(task)
        return ToolResult.Success(
            buildJsonObject {
                put("id", task.id)
                put("status", status)
            }
        )
    }

    private suspend fun findOwnedTask(args: Map<String, JsonElement>, context: AgentContext): SelfDevScheduledTask? {
        val id = (args["id"] as? JsonPrimitive)?.contentOrNull?.trim()
        if (id.isNullOrBlank()) return null
        val task = repository.get(id) ?: return null
        return task.takeIf { it.sessionId == context.sessionId }
    }

    private fun TaskNotFound(): ToolResult =
        ToolResult.Error("任务不存在或不属于当前会话", "TASK_NOT_FOUND")

    private fun optionalString(args: Map<String, JsonElement>, key: String): String? =
        (args[key] as? JsonPrimitive)?.contentOrNull?.trim()

    private fun optionalBoolean(args: Map<String, JsonElement>, key: String): Boolean? =
        (args[key] as? JsonPrimitive)?.booleanOrNull

    private fun optionalInt(args: Map<String, JsonElement>, key: String): Int? =
        (args[key] as? JsonPrimitive)?.intOrNull

    companion object {
        private const val TAG = "SelfDevScheduleTool"
    }
}
