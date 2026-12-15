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
    override val description = "管理定时任务：按周期（5 字段 cron）或一次性时间（in 30m / at yyyy-MM-dd HH:mm / tomorrow HH:mm）在后台自动执行 prompt。任务绑定当前会话，到点触发后结果落到该会话并通知。action=create 创建、list 查看、toggle 开关、delete 删除、run_now 立即执行。"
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
            description = "操作类型：create（默认）/ list / toggle / delete / run_now",
            required = false,
            enum = listOf("create", "list", "toggle", "delete", "run_now")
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
        )
    )

    override suspend fun executeWithContext(args: Map<String, JsonElement>, context: AgentContext): ToolResult {
        val action = (args["action"] as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase() ?: "create"
        return try {
            when (action) {
                "create" -> create(args, context)
                "list" -> list(context)
                "toggle" -> toggle(args, context)
                "delete" -> delete(args, context)
                "run_now" -> runNow(args, context)
                else -> ToolResult.Error("未知 action：$action，支持 create / list / toggle / delete / run_now", "INVALID_ARGS")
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
        val schedule = (args["schedule"] as? JsonPrimitive)?.contentOrNull?.trim()
        if (schedule.isNullOrBlank()) return ToolResult.Error("参数无效：schedule 不能为空", "INVALID_ARGS")
        SelfDevScheduleParser.validate(schedule)?.let { return ToolResult.Error(it, "INVALID_SCHEDULE") }
        val title = (args["title"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
            ?: prompt.lineSequence().firstOrNull()?.trim()?.take(30)
            ?: "定时任务"
        val task = repository.create(title, prompt, sessionId, schedule)
            ?: return ToolResult.Error("无法计算下一次触发时间：$schedule", "INVALID_SCHEDULE")
        scheduler.schedule(task)
        return ToolResult.Success(
            buildJsonObject {
                put("id", task.id)
                put("title", task.title)
                put("schedule", task.schedule)
                put("nextRunAt", task.nextRunAt)
                put("enabled", task.enabled)
                put("message", "定时任务已创建，下次触发时间戳 ${task.nextRunAt}")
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
        val next = if (enabled) SelfDevScheduleParser.nextRunAt(task.schedule, now) else task.nextRunAt
        if (enabled && next == null) {
            return ToolResult.Error("计划已过期或无法解析，无法启用：${task.schedule}", "INVALID_SCHEDULE")
        }
        val updated = task.copy(enabled = enabled, nextRunAt = next ?: 0L)
        repository.save(updated)
        if (enabled) scheduler.schedule(updated) else scheduler.cancel(updated.id)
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
        scheduler.cancel(task.id)
        repository.delete(task.id)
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

    companion object {
        private const val TAG = "SelfDevScheduleTool"
    }
}
