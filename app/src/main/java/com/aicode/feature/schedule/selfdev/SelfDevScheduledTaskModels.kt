package com.aicode.feature.schedule.selfdev

import com.aicode.feature.agent.domain.model.TodoItem
import com.aicode.feature.agent.domain.model.TodoStatus
import com.aicode.feature.agent.domain.tool.AgentTool
import com.aicode.feature.agent.domain.tool.ToolCapability
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlin.math.roundToInt

/** 一次定时任务执行记录。 */
@Serializable
data class SelfDevScheduledRun(
    val at: Long,
    val status: String,
    val result: String = ""
)

/** 定时任务记录，持久化在应用私有 scheduled_tasks.json 中。 */
@Serializable
data class SelfDevScheduledTask(
    val id: String,
    val title: String,
    val prompt: String,
    val sessionId: String,
    /** 原始计划表达式：cron / in / at / tomorrow / 中文自然语言（每天 08:00 等） */
    val schedule: String,
    val createdAt: Long,
    val nextRunAt: Long = 0L,
    val lastRunAt: Long = 0L,
    val lastStatus: String = "",
    val lastResult: String = "",
    val enabled: Boolean = true,
    /** always / on_change / silent */
    val notifyMode: String = "always",
    /** schedule：按计划触发；completion：等待指定任务完成后触发 */
    val triggerKind: String = TRIGGER_SCHEDULE,
    val completionSourceTaskId: String = "",
    val keepSessionActive: Boolean = false,
    /** 触发前预先执行的只读工具（可为空），省掉一轮模型工具决策 */
    val prefillToolName: String = "",
    val prefillToolArgs: String = "",
    /** 触发前把当前会话未完成待办拼进指令（任务可读写当前待办）。 */
    val useTodoContext: Boolean = false,
    /** 任务结束后触发一次自动交接候选检查。 */
    val triggerHandoffCheck: Boolean = false,
    /** 失败后本次执行自动重试的最大次数；0=不重试，旧任务 JSON 缺省为 0。 */
    val retryLimit: Int = 0,
    /** 两次失败重试之间的间隔（秒）。 */
    val retryDelaySeconds: Int = 60,
    /** 当前这一轮已安排的重试次数；成功后清零，耗尽后回到正常计划。 */
    val retryAttempt: Int = 0,
    val failureCount: Int = 0,
    val consecutiveFailures: Int = 0,
    val history: List<SelfDevScheduledRun> = emptyList()
) {
    companion object {
        const val TRIGGER_SCHEDULE = "schedule"
        const val TRIGGER_COMPLETION = "completion"
        const val NOTIFY_ALWAYS = "always"
        const val NOTIFY_ON_CHANGE = "on_change"
        const val NOTIFY_SILENT = "silent"

        fun notifyLabel(mode: String): String = when (mode) {
            NOTIFY_ON_CHANGE -> "仅变化时提醒"
            NOTIFY_SILENT -> "静默执行"
            else -> "总是通知"
        }

        fun triggerLabel(kind: String): String = when (kind) {
            TRIGGER_COMPLETION -> "任务完成后"
            else -> "按计划"
        }
    }
}

/** 定时任务与待办的联动（自研）：把未完成待办拼成指令附加上下文，由 AI 用 todo 工具继续维护。 */
internal object SelfDevScheduledTaskLinkage {
    private const val MAX_TODOS = 12
    private const val MAX_DESCRIPTION = 120

    fun appendTodoContext(prompt: String, todos: List<TodoItem>): String {
        val open = todos.filter { it.status != TodoStatus.COMPLETED }.take(MAX_TODOS)
        if (open.isEmpty()) return prompt
        return buildString {
            appendLine(prompt.trim())
            appendLine()
            appendLine("【当前会话待办（${open.size} 条未完成；触发后请继续处理并用 todo 工具更新状态）】")
            open.forEachIndexed { index, item ->
                val mark = if (item.status == TodoStatus.IN_PROGRESS) "[进行中]" else "[待办]"
                val desc = item.description.trim().take(MAX_DESCRIPTION)
                appendLine("${index + 1}. $mark ${item.subject}${if (desc.isNotEmpty()) " — $desc" else ""}")
            }
        }.trimEnd()
    }
}

/**
 * 定时任务预填工具的能力约束。
 *
 * 任务字段文案承诺“只读工具”，但工具注册表里同时存在写文件、执行命令和插件工具；
 * 触发前直接执行任意工具会绕过聊天里的权限确认，因此这里用能力集合做硬白名单，
 * 只放行不会改变工作区、配置、容器或会话状态的工具。
 */
internal object SelfDevPrefillPolicy {
    private val READ_ONLY_CAPABILITIES = setOf(
        ToolCapability.READ_WORKSPACE,
        ToolCapability.READ_AGENT_CONFIG,
        ToolCapability.NETWORK_READ
    )

    fun isReadOnly(tool: AgentTool, args: Map<String, JsonElement>): Boolean {
        val capabilities = tool.effectiveCapabilities(args)
        return capabilities.isNotEmpty() && capabilities.all { it in READ_ONLY_CAPABILITIES }
    }
}

/**
 * completion 任务源任务的静态约束。
 *
 * 源任务必须真实存在且与当前任务属于同一会话：跨会话引用会让 A 会话的完成事件
 * 自动执行 B 会话的指令，既难排查也会把结果写进错误上下文。环路同样必须拒绝，
 * 否则完成事件会在两个任务之间递归触发（Runner 的深度限制只是最后一道兜底）。
 */
internal object SelfDevCompletionSourceValidator {
    fun validate(
        tasks: List<SelfDevScheduledTask>,
        sourceId: String,
        sessionId: String,
        selfId: String? = null
    ): String? {
        if (sourceId.isBlank()) return "完成触发任务必须指定源任务"
        val source = tasks.firstOrNull { it.id == sourceId } ?: return "源任务不存在：$sourceId"
        if (selfId != null && source.id == selfId) return "源任务不能是自身"
        if (source.sessionId != sessionId) return "源任务必须与当前任务属于同一会话"

        val visited = mutableSetOf(source.id)
        var cursor = source.completionSourceTaskId.takeIf { it.isNotBlank() }
        while (cursor != null) {
            if (selfId != null && cursor == selfId) return "源任务存在循环依赖"
            if (!visited.add(cursor)) return "源任务存在循环依赖"
            val next = tasks.firstOrNull { it.id == cursor } ?: break
            cursor = next.completionSourceTaskId.takeIf { it.isNotBlank() }
        }
        return null
    }
}

/**
 * 定时任务启停的统一规则。
 *
 * completion 任务没有日历计划，启用时不能走 `nextRunAt(schedule)`：否则空计划会永远
 * 无法启用，残留的旧计划还会被误排成闹钟。schedule 任务才计算下一次时间。
 */
internal object SelfDevScheduledTaskTogglePolicy {
    sealed interface Result {
        data class Updated(val task: SelfDevScheduledTask) : Result
        data class Error(val message: String) : Result
    }

    fun apply(task: SelfDevScheduledTask, enabled: Boolean, now: Long): Result {
        if (task.triggerKind == SelfDevScheduledTask.TRIGGER_COMPLETION) {
            return Result.Updated(task.copy(enabled = enabled, nextRunAt = 0L, retryAttempt = 0))
        }
        val next = if (enabled) SelfDevScheduleParser.nextRunAt(task.schedule, now) else task.nextRunAt
        if (enabled && next == null) {
            return Result.Error("计划已过期或无法解析，无法启用：${task.schedule}")
        }
        return Result.Updated(task.copy(enabled = enabled, nextRunAt = next ?: 0L, retryAttempt = 0))
    }

    fun shouldSchedule(task: SelfDevScheduledTask, enabled: Boolean): Boolean =
        enabled && task.triggerKind == SelfDevScheduledTask.TRIGGER_SCHEDULE
}

/**
 * 定时任务失败重试策略：纯计算，不直接改库。
 * - 只有开启且失败的“本轮执行”才安排重试；
 * - retryLimit 限制最多重试次数，间隔按 retryDelaySeconds 并夹到安全范围；
 * - 普通计划任务重试耗尽后回到下一次 cron；一次性/完成触发任务耗尽后关闭。
 */
internal object SelfDevScheduledTaskRetryPolicy {
    const val MAX_RETRY_LIMIT = 5
    const val MIN_DELAY_SECONDS = 5
    const val MAX_DELAY_SECONDS = 3600
    const val DEFAULT_DELAY_SECONDS = 60

    fun normalizeLimit(value: Int): Int = value.coerceIn(0, MAX_RETRY_LIMIT)

    fun normalizeDelay(value: Int): Int =
        if (value <= 0) DEFAULT_DELAY_SECONDS else value.coerceIn(MIN_DELAY_SECONDS, MAX_DELAY_SECONDS)

    /** 是否需要为当前失败安排一次重试；返回下一次触发时间戳。 */
    fun nextRetryAt(task: SelfDevScheduledTask, status: String, now: Long): Long? {
        if (status == "success") return null
        if (!task.enabled) return null
        val limit = normalizeLimit(task.retryLimit)
        if (limit <= 0 || task.retryAttempt >= limit) return null
        val delay = normalizeDelay(task.retryDelaySeconds)
        return now + delay * 1000L
    }

    /** 本次失败后是否已经用完重试次数。 */
    fun exhausted(task: SelfDevScheduledTask, status: String): Boolean =
        status != "success" && normalizeLimit(task.retryLimit) > 0 &&
            task.retryAttempt >= normalizeLimit(task.retryLimit)

    fun describe(limit: Int, delaySeconds: Int): String {
        if (limit <= 0) return "不重试"
        return "最多重试 ${normalizeLimit(limit)} 次 · 间隔 ${normalizeDelay(delaySeconds)} 秒"
    }
}

data class SelfDevScheduledRunReport(
    val total: Int,
    val success: Int,
    val failed: Int,
    val lastSuccessAt: Long?,
    val lastFailureAt: Long?,
    val successRatePercent: Int
)

fun SelfDevScheduledTask.runReport(): SelfDevScheduledRunReport {
    if (history.isEmpty()) {
        return SelfDevScheduledRunReport(
            total = 0,
            success = 0,
            failed = 0,
            lastSuccessAt = null,
            lastFailureAt = null,
            successRatePercent = 0
        )
    }
    val successRuns = history.filter { it.status == "success" }
    val failureRuns = history.filter { it.status != "success" }
    return SelfDevScheduledRunReport(
        total = history.size,
        success = successRuns.size,
        failed = failureRuns.size,
        lastSuccessAt = successRuns.maxOfOrNull { it.at },
        lastFailureAt = failureRuns.maxOfOrNull { it.at },
        successRatePercent = (successRuns.size * 100.0 / history.size).roundToInt()
    )
}
