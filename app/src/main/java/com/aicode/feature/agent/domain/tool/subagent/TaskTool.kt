package com.aicode.feature.agent.domain.tool.subagent

import android.content.Context
import com.aicode.R
import com.aicode.core.util.FileLogger
import dagger.hilt.android.qualifiers.ApplicationContext
import com.aicode.feature.agent.domain.model.AgentContext
import com.aicode.feature.agent.domain.model.AgentMode
import com.aicode.feature.agent.domain.model.ReasoningEffort
import com.aicode.feature.agent.domain.session.SessionUseCase
import com.aicode.feature.agent.domain.subagent.AgentDefinition
import com.aicode.feature.agent.domain.subagent.AgentDefinitionRepository
import com.aicode.feature.agent.domain.subagent.SubAgentEvent
import com.aicode.feature.agent.domain.subagent.SubAgentEventBus
import com.aicode.feature.agent.domain.subagent.SubAgentEventType
import com.aicode.feature.agent.domain.subagent.ResolvedSubagentModel
import com.aicode.feature.agent.domain.subagent.SubagentModelFallback
import com.aicode.feature.agent.domain.subagent.SubagentModelResolver
import com.aicode.feature.agent.domain.subagent.SubagentModelTier
import com.aicode.feature.agent.domain.subagent.SubagentTierSelection
import com.aicode.feature.agent.domain.subagent.selfdev.SelfDevAutoDispatchPolicy
import com.aicode.feature.agent.domain.subagent.selfdev.SelfDevAutoDispatchQueueTracker
import com.aicode.feature.agent.domain.subagent.selfdev.SelfDevSubAgentTaskLedger
import com.aicode.feature.agent.domain.subagent.selfdev.SelfDevSubAgentBudgetMonitor
import com.aicode.feature.agent.domain.subagent.selfdev.SelfDevSubAgentResumeLifecycle
import com.aicode.feature.agent.domain.subagent.selfdev.SelfDevSubAgentForkPolicy
import com.aicode.feature.agent.domain.subagent.selfdev.SelfDevSubAgentResultSpill
import com.aicode.feature.agent.domain.tool.AbstractContextualTool
import com.aicode.feature.agent.domain.tool.ParameterType
import com.aicode.feature.agent.domain.tool.ToolCapability
import com.aicode.feature.agent.domain.tool.ToolParameter
import com.aicode.feature.agent.domain.tool.ToolPermissionPolicy
import com.aicode.feature.agent.domain.tool.ToolResult
import com.aicode.feature.agent.domain.model.MessageRole
import com.aicode.feature.agent.domain.preferences.AgentRuntimeSettings
import com.aicode.feature.agent.domain.repository.AIProviderRepository
import com.aicode.feature.agent.domain.repository.ChatSessionRepository
import com.aicode.feature.agent.domain.repository.MessageRepository
import com.aicode.feature.agent.data.repository.SubagentTierSettingsRepository
import com.aicode.feature.agent.domain.subagent.SubagentTierFallbackNotice
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import javax.inject.Inject

/**
 * 子代理工具 `task`：统一管理子代理的生命周期。
 *
 * 通过 `action` 参数区分操作类型：
 * - `create`（默认）：创建一个子代理会话并让 AI 替用户向其发消息，子代理自动开始回复。
 * - `send`：向指定子代理发送一条消息（可反复发送）。运行中的子代理会在下一批工具结果里搭车收到，
 *   已完成的子代理会被重新唤醒；消息按发送顺序送达。
 * - `read`：读取指定子代理的最后输出（最后一条助手回复）。
 * - `stop`：停止指定子代理的执行（取消其 AI 任务）。
 * - `del`：删除指定子代理会话及其全部消息。
 * - `list`：列出当前会话的全部子代理及其状态。
 *
 * 每个父会话各自允许一定数量的运行中子代理（create 时检查上限，默认 20 个，
 * 可在偏好设置调整）。子代理不能嵌套创建子代理（其工具集中不含 `task`）。
 *
 * `create` 可用 `agent` 参数指定自定义子代理定义（`agents/<name>.md`），
 * 由定义决定该子会话的模型、工具集与系统提示词；省略则用继承父会话模型的默认通用子代理。
 */
class TaskTool @Inject constructor(
    private val sessionUseCase: SessionUseCase,
    private val chatSessionRepository: ChatSessionRepository,
    private val messageRepository: MessageRepository,
    private val eventBus: SubAgentEventBus,
    private val agentDefinitionRepository: AgentDefinitionRepository,
    private val aiProviderRepository: AIProviderRepository,
    private val subagentTierSettings: SubagentTierSettingsRepository,
    private val generalSettingsRepository: AgentRuntimeSettings,
    private val tierFallbackNotice: SubagentTierFallbackNotice,
    @param:ApplicationContext private val appContext: Context,
    private val selfDevSubAgentBudgetMonitor: SelfDevSubAgentBudgetMonitor,
    private val selfDevSubAgentResumeLifecycle: SelfDevSubAgentResumeLifecycle,
    private val selfDevAutoDispatchQueueTracker: SelfDevAutoDispatchQueueTracker,
    private val selfDevSubAgentTaskLedger: SelfDevSubAgentTaskLedger
) : AbstractContextualTool() {

    private companion object {
        const val TAG = "TaskTool"
        const val TASK_DESCRIPTION_MAX = 30
        /** 未指定 agent 时子会话记录的类型标识。 */
        const val DEFAULT_SUBAGENT_TYPE = "subagent"
        const val AUTO_DISPATCH_QUEUE_POLL_MS = 250L
    }

    override val name = "task"
    override val permissionPolicy = ToolPermissionPolicy.ASK
    override val capabilities = setOf(ToolCapability.MODIFY_SESSION_STATE)

    override fun effectiveCapabilities(args: Map<String, JsonElement>): Set<ToolCapability> {
        val action = (args["action"] as? JsonPrimitive)?.content?.trim()?.lowercase() ?: "create"
        return when (action) {
            "read", "list", "send" -> emptySet()
            else -> setOf(ToolCapability.MODIFY_SESSION_STATE)
        }
    }

    override val description = "管理子代理：创建、发消息、读取结果、停止、删除、列出、续跑。子代理拥有独立上下文，按所选代理的工具集工作，不能嵌套创建子代理；自动派工：多个互不依赖的任务应使用 tasks 数组批量并发提交，系统自动按运行中/待处理任务数、子代理并发上限与供应商并发上限动态调整，不需要询问用户选择并发数；超过并发上限自动排队，等待名额释放或上限变化后自动续派；并发名额按派发它的会话隔离，每个会话默认最多同时运行 20 个（可在偏好设置调整）。任务完成后会通知主会话，无需轮询；运行中也可能主动发消息。用 send 可追加指令或继续追问已完成的子代理；resume 可给已结束或超时停止的子代理续时间预算并继续同一上下文。创建时可用 tier 按任务难度选择模型档位（light 只读探索与机械活 / standard 单文件修改与常规修复 / strong 跨模块重构与疑难排查）；档位是否可用取决于用户在设置里的配置，未配置时按继承处理。通知的 status 为 completed / error / stopped；error 附原生 error_code，用 send 重新唤起续跑后 run 递增。fork 复制父会话最近纯文本上下文；readOnly 强制 PLAN 只读沙箱；maxTokens/maxMinutes 设 token 与时间预算。"

    /** tasks 数组中单个任务项的 JSON Schema */
    private val taskItemSchema: Map<String, Any> = mapOf(
        "type" to "object",
        "properties" to mapOf(
            "prompt" to mapOf(
                "type" to "string",
                "description" to "给子代理的完整指令（必填）。写明目标、已知信息、约束与预期产出"
            ),
            "description" to mapOf(
                "type" to "string",
                "description" to "子代理任务描述（可选，作为子会话标题，如「修复登录 bug」）"
            ),
            "agent" to mapOf(
                "type" to "string",
                "description" to "自定义子代理名（可选）：取系统提示词「可用子代理」清单中的名称"
            ),
            "tier" to mapOf(
                "type" to "string",
                "enum" to SubagentModelTier.entries.map { it.apiValue },
                "description" to "模型档位（可选）：light / standard / strong"
            ),
            "fork" to mapOf(
                "type" to "boolean",
                "description" to "是否把父会话最近几轮纯文本对话复制给子代理作为上下文（可选，默认 false）"
            ),
            "readOnly" to mapOf(
                "type" to "boolean",
                "description" to "是否强制子代理运行在只读 PLAN 边界（可选，默认 false）"
            ),
            "maxTokens" to mapOf(
                "type" to "integer",
                "description" to "子代理 token 预算（输入+输出，0=不限）；累计超过后自动停止"
            ),
            "maxMinutes" to mapOf(
                "type" to "integer",
                "description" to "子代理时间预算（分钟，0=不限）；到 80% 提醒父会话，到期自动停止"
            )
        ),
        "required" to listOf("prompt")
    )

    override val parameters: Map<String, ToolParameter> = mapOf(
        "action" to ToolParameter(
            name = "action",
            type = ParameterType.STRING,
            description = "操作类型：create（默认，创建子代理并执行任务）/ send（向子代理发一条消息，可反复发送）/ resume（给已结束或超时子代理续时间预算并继续同一上下文）/ read（读取子代理的最后输出）/ stop（停止子代理的执行）/ del（删除子代理会话及其消息）/ list（列出当前会话的全部子代理）",
            required = false
        ),
        "id" to ToolParameter(
            name = "id",
            type = ParameterType.STRING,
            description = "子会话 id（read/send/resume/stop/del 必填，取自 task 返回的 id）",
            required = false
        ),
        "page" to ToolParameter(
            name = "page",
            type = ParameterType.INTEGER,
            description = "read 读取超限结果时的分页页码（1 开始）；结果超 8000 字自动分页落盘到工作区 .aigo/subagent-results/ 并默认返回第 1 页",
            required = false
        ),
        "description" to ToolParameter(
            name = "description",
            type = ParameterType.STRING,
            description = "子代理任务描述（create 用，作为子会话标题，如「修复登录 bug」）",
            required = false
        ),
        "prompt" to ToolParameter(
            name = "prompt",
            type = ParameterType.STRING,
            description = "给子代理的完整指令（create 必填）。子代理看不到主会话上下文，需写明目标、已知信息、约束与预期产出",
            required = false
        ),
        "agent" to ToolParameter(
            name = "agent",
            type = ParameterType.STRING,
            description = "自定义子代理名（create 可选）：取系统提示词「可用子代理」清单中的名称，按其专属提示词、模型与工具集运行；省略则用继承本会话模型的默认通用子代理",
            required = false
        ),
        "tier" to ToolParameter(
            name = "tier",
            type = ParameterType.STRING,
            description = "模型档位（create 可选）：light（只读探索、批量定位、机械改名）/ standard（单文件修改、常规修复）/ strong（跨模块重构、疑难排查、方案设计）。按本次任务的难度选，不必固定用同一个档位。档位对应的具体模型由用户在设置里配置；未配置或对应提供商不可用时会自动降级并在结果里说明。子代理定义里写死了 model 时该参数被忽略。",
            required = false,
            enum = SubagentModelTier.entries.map { it.apiValue }
        ),
        "fork" to ToolParameter(
            name = "fork",
            type = ParameterType.BOOLEAN,
            description = "上下文派生（create 可选，默认 false）：把父会话最近几轮纯文本对话复制到子代理会话，让子代理接着父会话上下文工作；不复制工具调用与压缩摘要。",
            required = false
        ),
        "readOnly" to ToolParameter(
            name = "readOnly",
            type = ParameterType.BOOLEAN,
            description = "只读沙箱（create 可选，默认 false）：强制子代理运行在 PLAN 只读边界，即使父会话是 BUILD/AUTO 也无法写入或执行。",
            required = false
        ),
        "maxTokens" to ToolParameter(
            name = "maxTokens",
            type = ParameterType.INTEGER,
            description = "token 预算（create 可选，输入+输出累计，0 或省略=不限）。超过预算后自动停止该子代理。",
            required = false
        ),
        "maxMinutes" to ToolParameter(
            name = "maxMinutes",
            type = ParameterType.INTEGER,
            description = "时间预算（create 可选，单位分钟，0 或省略=不限）。到 80% 提醒父会话，到期自动停止。",
            required = false
        ),
        "minutes" to ToolParameter(
            name = "minutes",
            type = ParameterType.INTEGER,
            description = "续跑时长（resume 可选，单位分钟）；不给则只重新唤醒，不续期。",
            required = false
        ),
        "tasks" to ToolParameter(
            name = "tasks",
            type = ParameterType.ARRAY,
            description = "批量创建任务列表（create 可选，与单个 prompt 二选一）：每个元素为一个包含 prompt（必填）、description（可选）、agent（可选）、tier（可选）的对象。一次性批量派发多个子代理。",
            required = false,
            itemsSchema = taskItemSchema
        ),
        "message" to ToolParameter(
            name = "message",
            type = ParameterType.STRING,
            description = "发给子代理的消息正文（send 必填）。可反复调用；运行中的子代理会尽快收到，已完成的会被重新唤醒",
            required = false
        )
    )

    override suspend fun executeWithContext(args: Map<String, JsonElement>, context: AgentContext): ToolResult {
        val action = (args["action"] as? JsonPrimitive)?.content?.trim()?.lowercase() ?: "create"
        return when (action) {
            "create" -> createSubagent(args, context)
            "send" -> sendToSubagent(args, context)
            "resume" -> resumeSubagent(args, context)
            "read" -> readSubagent(args, context)
            "stop" -> stopSubagent(args, context)
            "del" -> deleteSubagent(args, context)
            "list" -> listSubagents(context)
            else -> ToolResult.Error("未知的 action：$action，支持：create / send / resume / read / stop / del / list", "INVALID_ARGS")
        }
    }

    private data class SubagentTaskSpec(
        val prompt: String,
        val description: String,
        val agent: String?,
        val tier: String?,
        val fork: Boolean = false,
        val readOnly: Boolean = false,
        val maxTokens: Int = 0,
        val maxMinutes: Int = 0,
        val rawArgs: Map<String, JsonElement>
    )

    private data class CreatedSubagentInfo(
        val id: String,
        val agent: String?,
        val description: String,
        val tier: String,
        val model: String,
        val warning: String?,
        val fork: Boolean = false,
        val readOnly: Boolean = false,
        val maxTokens: Int = 0,
        val maxMinutes: Int = 0
    )

    /** 创建子代理并启动执行（支持单任务与批量任务）。 */
    private suspend fun createSubagent(args: Map<String, JsonElement>, context: AgentContext): ToolResult {
        val parentSessionId = context.sessionId ?: return ToolResult.Error("缺少会话上下文", "NO_SESSION")
        val parentSession = sessionUseCase.getSessionById(parentSessionId)
            ?: return ToolResult.Error("当前会话不存在", "SESSION_NOT_FOUND")

        val tasksArray = args["tasks"] as? JsonArray
        val specs: List<SubagentTaskSpec> = if (tasksArray != null && tasksArray.isNotEmpty()) {
            val list = mutableListOf<SubagentTaskSpec>()
            for (element in tasksArray) {
                val obj = element as? JsonObject ?: continue
                val p = (obj["prompt"] as? JsonPrimitive)?.contentOrNull?.trim()
                if (p.isNullOrBlank()) {
                    return ToolResult.Error("参数无效：tasks 中的 prompt 不能为空", "INVALID_ARGS")
                }
                val desc = (obj["description"] as? JsonPrimitive)?.contentOrNull?.trim()
                    ?.replace(Regex("\\s+"), " ")
                    ?.take(TASK_DESCRIPTION_MAX)
                    ?: p.lineSequence().firstOrNull()?.trim()?.take(TASK_DESCRIPTION_MAX)
                    ?: "子代理任务"
                val agent = (obj["agent"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
                val tier = (obj["tier"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
                list.add(
                    SubagentTaskSpec(
                        prompt = p,
                        description = desc,
                        agent = agent,
                        tier = tier,
                        fork = (obj["fork"] as? JsonPrimitive)?.booleanOrNull ?: false,
                        readOnly = (obj["readOnly"] as? JsonPrimitive)?.booleanOrNull ?: false,
                        maxTokens = ((obj["maxTokens"] as? JsonPrimitive)?.intOrNull ?: 0).coerceAtLeast(0),
                        maxMinutes = ((obj["maxMinutes"] as? JsonPrimitive)?.intOrNull ?: 0).coerceAtLeast(0),
                        rawArgs = obj
                    )
                )
            }
            list
        } else {
            val prompt = (args["prompt"] as? JsonPrimitive)?.contentOrNull?.trim()
            if (prompt.isNullOrBlank()) {
                return ToolResult.Error("参数无效：prompt 或 tasks 不能为空", "INVALID_ARGS")
            }
            val description = (args["description"] as? JsonPrimitive)?.contentOrNull?.trim()
                ?.replace(Regex("\\s+"), " ")
                ?.take(TASK_DESCRIPTION_MAX)
                ?: prompt.lineSequence().firstOrNull()?.trim()?.take(TASK_DESCRIPTION_MAX)
                ?: "子代理任务"
            val agent = (args["agent"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
            val tier = (args["tier"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
            listOf(
                SubagentTaskSpec(
                    prompt = prompt,
                    description = description,
                    agent = agent,
                    tier = tier,
                    fork = (args["fork"] as? JsonPrimitive)?.booleanOrNull ?: false,
                    readOnly = (args["readOnly"] as? JsonPrimitive)?.booleanOrNull ?: false,
                    maxTokens = ((args["maxTokens"] as? JsonPrimitive)?.intOrNull ?: 0).coerceAtLeast(0),
                    maxMinutes = ((args["maxMinutes"] as? JsonPrimitive)?.intOrNull ?: 0).coerceAtLeast(0),
                    rawArgs = args
                )
            )
        }

        if (specs.isEmpty()) {
            return ToolResult.Error("参数无效：未提供任何有效的子代理任务", "INVALID_ARGS")
        }

        // 预检查指定的 agent 是否都存在（一次扫描本地匹配，避免逐任务重复读盘）
        val enabledDefinitions = agentDefinitionRepository.listEnabled()
        val definitions = mutableMapOf<SubagentTaskSpec, AgentDefinition?>()
        for (spec in specs) {
            if (spec.agent == null) {
                definitions[spec] = null
                continue
            }
            val def = enabledDefinitions.firstOrNull {
                it.definition.name.equals(spec.agent, ignoreCase = true)
            }?.definition
            if (def == null) {
                val available = enabledDefinitions.map { it.definition.name }
                val hint = if (available.isEmpty()) "当前未定义任何自定义子代理" else "可用：${available.joinToString(", ")}"
                return ToolResult.Error("子代理定义不存在：${spec.agent}（$hint）", "AGENT_NOT_FOUND")
            }
            definitions[spec] = def
        }

        // 批量创建共用的快照：提供商与三档配置只冷读一次，不随任务数放大
        val allProviders = runCatching { aiProviderRepository.getAllProviders().first() }.getOrDefault(emptyList())
        val enabledProviderIds = allProviders.filter { it.isEnabled }.map { it.id }.toSet()
        val tierSelections = runCatching { subagentTierSettings.snapshot() }.getOrDefault(emptyMap())
        val matchProviderId: (String?) -> String? = { raw ->
            if (raw.isNullOrBlank()) null
            else allProviders.firstOrNull { it.id == raw }?.id
                ?: allProviders.firstOrNull { it.name.equals(raw, ignoreCase = true) }?.id
        }

        // 自动派工闭环：逐任务占一个名额；满载时在当前调用里自动排队，
        // 子代理完成/失败/停止或设置、供应商上限变化后自动续派，不再因超限拒绝整批任务。
        val queueToken = java.util.UUID.randomUUID().toString()
        val createdList = mutableListOf<CreatedSubagentInfo>()
        try {
            for ((index, spec) in specs.withIndex()) {
                var waitAttempt = 0
                while (true) {
                    val providersNow = if (waitAttempt == 0) allProviders else runCatching {
                        aiProviderRepository.getAllProviders().first()
                    }.getOrDefault(allProviders)
                    val limitNow = SelfDevAutoDispatchPolicy.effectiveLimit(
                        configuredLimit = generalSettingsRepository.subagentMaxRunning(),
                        providerLimit = providersNow.firstOrNull { it.id == parentSession.providerId }?.maxConcurrentRequests
                    )
                    if (eventBus.tryReserveSlots(parentSessionId, 1, limitNow)) {
                        selfDevAutoDispatchQueueTracker.clear(parentSessionId, queueToken)
                        break
                    }
                    selfDevAutoDispatchQueueTracker.setQueued(parentSessionId, queueToken, specs.size - index)
                    waitAttempt++
                    delay(AUTO_DISPATCH_QUEUE_POLL_MS)
                }
                var slotConsumed = false
                try {
                val definition = definitions[spec]
                val definitionProviderId = matchProviderId(definition?.providerId)
                val modelBinding = resolveModel(
                    args = spec.rawArgs,
                    definition = definition,
                    definitionProviderId = definitionProviderId,
                    enabledProviderIds = enabledProviderIds,
                    tierSelections = tierSelections
                )
                val subSession = sessionUseCase.newSubSession(
                    title = spec.description,
                    parentId = parentSessionId,
                    parent = parentSession,
                    subagentType = definition?.name ?: DEFAULT_SUBAGENT_TYPE,
                    providerId = modelBinding.providerId,
                    model = modelBinding.model,
                    reasoningEffort = definition?.reasoningEffort?.let { effort ->
                        ReasoningEffort.entries.firstOrNull { it.apiValue == effort }
                    },
                    mode = if (spec.readOnly) AgentMode.PLAN else definition?.mode
                )
                sessionUseCase.upsertSession(subSession)
                val subSessionId = subSession.id

                if (spec.fork) {
                    val parentMessages = messageRepository.getMessagesBySessionOnce(parentSessionId)
                    val forkMessages = SelfDevSubAgentForkPolicy.buildForkMessages(
                        parentMessages.map { com.aicode.feature.agent.data.local.entity.AgentMessageEntity.fromDomain(it) },
                        subSessionId
                    )
                    if (forkMessages.isNotEmpty()) {
                        messageRepository.insertAll(
                            forkMessages.map { it.toDomain() }
                        )
                    }
                }
                if (spec.maxTokens > 0 || spec.maxMinutes > 0) {
                    selfDevSubAgentBudgetMonitor.register(
                        subSessionId,
                        parentSessionId,
                        spec.maxTokens.toLong(),
                        spec.maxMinutes
                    )
                }

                eventBus.emit(
                    SubAgentEvent(
                        subSessionId = subSessionId,
                        parentSessionId = parentSessionId,
                        type = SubAgentEventType.SPAWNED,
                        detail = spec.prompt
                    )
                )
                slotConsumed = true
                selfDevSubAgentTaskLedger.register(
                    subSessionId = subSessionId,
                    parentSessionId = parentSessionId,
                    prompt = spec.prompt,
                    title = spec.description,
                    agentName = definition?.name,
                    requestedTier = spec.tier,
                    // 钉死模型且未显式要求档位时能力未知，保守按强力档处理，禁止自动换路降级。
                    capabilityFloorTier = when {
                        !definition?.model.isNullOrBlank() && spec.tier.isNullOrBlank() ->
                            SubagentModelTier.STRONG.apiValue
                        else -> (modelBinding.tier ?: SubagentModelTier.fromToken(spec.tier))?.apiValue
                    },
                    fork = spec.fork,
                    readOnly = spec.readOnly,
                    maxTokens = spec.maxTokens,
                    maxMinutes = spec.maxMinutes,
                    providerId = modelBinding.providerId ?: parentSession.providerId,
                    model = modelBinding.model ?: parentSession.model
                )
                FileLogger.i(TAG, "子代理已创建: session=$subSessionId parent=$parentSessionId agent=${definition?.name ?: "-"}")

                // 与 capabilitySummary 同口径：定义钉死 mode: plan 时即便父会话是 BUILD，
                // 子代理也在只读边界运行，派发结果里同样要给出 PLAN 只读警告。
                val effectiveMode = if (spec.readOnly) AgentMode.PLAN else definition?.effectiveMode(context.mode) ?: context.mode
                val writeCapped = effectiveMode == AgentMode.PLAN && (definition?.canModifyOrExecute() ?: true)
                val warnings = buildList {
                    // 定义写了 provider 却解析不到（打错名/已删除）：实际会拼成「父会话提供商 + 定义模型」，
                    // 跨提供商的组合大概率无法调用，不说明的话主代理只会在派发失败上一头雾水
                    if (definition?.providerId != null && definitionProviderId == null) {
                        add(
                            appContext.getString(
                                R.string.tool_subagent_provider_unresolved,
                                definition.providerId,
                                modelBinding.model ?: "inherit"
                            )
                        )
                    }
                    if (writeCapped) add(appContext.getString(R.string.tool_subagent_plan_readonly_warning))
                    val requestedTier = modelBinding.requestedTier
                    val fallback = modelBinding.fallback
                    if (requestedTier != null && fallback != null &&
                        tierFallbackNotice.firstTime(parentSessionId, requestedTier, fallback, modelBinding.tier)
                    ) {
                        describeModelFallback(modelBinding)?.let { add(it) }
                    }
                }

                createdList.add(
                    CreatedSubagentInfo(
                        id = subSessionId,
                        agent = definition?.name,
                        description = spec.description,
                        tier = modelBinding.tier?.apiValue ?: "inherit",
                        model = modelBinding.model ?: "inherit",
                        warning = warnings.joinToString("\n").takeIf { it.isNotBlank() },
                        fork = spec.fork,
                        readOnly = spec.readOnly,
                        maxTokens = spec.maxTokens,
                        maxMinutes = spec.maxMinutes
                    )
                )
                } catch (failure: Throwable) {
                    if (!slotConsumed) eventBus.releaseSlots(parentSessionId, 1)
                    throw failure
                }
            }
        } finally {
            selfDevAutoDispatchQueueTracker.clear(parentSessionId, queueToken)
        }

        val first = createdList.first()
        return ToolResult.Success(
            buildJsonObject {
                put("count", createdList.size)
                put("subagents", buildJsonArray {
                    createdList.forEach { item ->
                        addJsonObject {
                            put("id", item.id)
                            item.agent?.let { put("agent", it) }
                            put("description", item.description)
                            put("tier", item.tier)
                            put("model", item.model)
                            item.warning?.let { put("warning", it) }
                            if (item.fork) put("fork", true)
                            if (item.readOnly) put("readOnly", true)
                            if (item.maxTokens > 0) put("maxTokens", item.maxTokens)
                            if (item.maxMinutes > 0) put("maxMinutes", item.maxMinutes)
                            put("state", "running")
                        }
                    }
                })
                // 保留首项平铺字段以保持对既有单会话消费逻辑与单元测试的 100% 兼容
                put("id", first.id)
                put("state", "running")
                first.agent?.let { put("agent", it) }
                put("tier", first.tier)
                put("model", first.model)
                first.warning?.let { put("warning", it) }
                if (first.fork) put("fork", true)
                if (first.readOnly) put("readOnly", true)
                if (first.maxTokens > 0) put("maxTokens", first.maxTokens)
                if (first.maxMinutes > 0) put("maxMinutes", first.maxMinutes)
                put("mode", context.mode.name)
                put(
                    "message",
                    if (createdList.size > 1) {
                        "已批量创建 ${createdList.size} 个子代理并开始执行，各任务完成后会收到通知。"
                    } else {
                        "子代理已创建并开始执行，任务完成后会收到通知。可用 task(action=\"read\", id=...) 读取输出，" +
                            "task(action=\"stop\", id=...) 主动关闭。"
                    }
                )
            }
        )
    }

    /**
     * 解析本次派发实际使用的模型。提供商可用性与三档快照由调用方批量取一次传入，
     * 这里只做纯解析（[SubagentModelResolver] 是纯函数）。
     */
    private fun resolveModel(
        args: Map<String, JsonElement>,
        definition: AgentDefinition?,
        definitionProviderId: String?,
        enabledProviderIds: Set<String>,
        tierSelections: Map<SubagentModelTier, SubagentTierSelection>
    ): ResolvedSubagentModel {
        val requestedTier = SubagentModelTier.fromToken(
            (args["tier"] as? JsonPrimitive)?.contentOrNull
        )
        return SubagentModelResolver.resolve(
            requestedTier = requestedTier,
            definitionModel = definition?.model,
            definitionProviderId = definitionProviderId,
            selections = tierSelections,
            isProviderAvailable = { id -> id in enabledProviderIds }
        )
    }

    /**
     * 档位没按请求生效时给主代理的解释。Claude Code 同款做法：不隐藏，讲清请求与实际，
     * 免得主代理以为换了模型还在等它的效果。
     */
    private fun describeModelFallback(binding: ResolvedSubagentModel): String? {
        val requested = binding.requestedTier ?: return null
        val requestedLabel = tierLabel(requested)
        return when (binding.fallback) {
            SubagentModelFallback.DEFINITION_PINNED -> appContext.getString(
                R.string.tool_subagent_tier_pinned,
                binding.model ?: "inherit",
                requestedLabel
            )
            SubagentModelFallback.TIER_UNAVAILABLE -> binding.tier?.let { applied ->
                appContext.getString(
                    R.string.tool_subagent_tier_fallback,
                    requestedLabel,
                    tierLabel(applied),
                    binding.model ?: "inherit"
                )
            } ?: appContext.getString(R.string.tool_subagent_tier_unavailable, requestedLabel)
            null -> null
        }
    }

    private fun tierLabel(tier: SubagentModelTier): String = appContext.getString(
        when (tier) {
            SubagentModelTier.LIGHT -> R.string.settings_subagent_tier_light
            SubagentModelTier.STANDARD -> R.string.settings_subagent_tier_standard
            SubagentModelTier.STRONG -> R.string.settings_subagent_tier_strong
        }
    )

    /**
     * 向指定子代理发送一条消息（可反复发送）。
     *
     * 事件交由 ViewModel 按收件人状态分发：运行中的子代理把消息入通知队列、在下一批工具结果里搭车送达；
     * 已完成的子代理则被重新唤醒并起新一轮。不在工具层直接投递，以复用同一套忙碌/空闲分发逻辑。
     */
    private suspend fun sendToSubagent(args: Map<String, JsonElement>, context: AgentContext): ToolResult {
        val parentSessionId = context.sessionId ?: return ToolResult.Error("缺少会话上下文", "NO_SESSION")
        val subSessionId = (args["id"] as? JsonPrimitive)?.contentOrNull?.trim()
        if (subSessionId.isNullOrBlank()) {
            return ToolResult.Error("参数无效：id 不能为空", "INVALID_ARGS")
        }
        val message = (args["message"] as? JsonPrimitive)?.contentOrNull?.trim()
        if (message.isNullOrBlank()) {
            return ToolResult.Error("参数无效：message 不能为空", "INVALID_ARGS")
        }
        val sub = sessionUseCase.getSessionById(subSessionId)
            ?: return ToolResult.Error("子会话不存在：$subSessionId", "SESSION_NOT_FOUND")
        if (sub.parentId != parentSessionId) {
            return ToolResult.Error("只能向当前会话派生的子代理发消息", "NOT_YOUR_SUBAGENT")
        }

        eventBus.emit(
            SubAgentEvent(
                subSessionId = subSessionId,
                parentSessionId = parentSessionId,
                type = SubAgentEventType.MESSAGE_FROM_PARENT,
                detail = message
            )
        )
        FileLogger.i(TAG, "向子代理发送消息: session=$subSessionId parent=$parentSessionId")
        return ToolResult.Success(
            buildJsonObject {
                put("id", subSessionId)
                put("state", "delivered")
                put("message", appContext.getString(R.string.tool_subagent_message_delivered))
            }
        )
    }

    /** 续跑已结束或超时停止的子代理：可选延长时间预算，并在同一子会话上下文里继续。 */
    private suspend fun resumeSubagent(args: Map<String, JsonElement>, context: AgentContext): ToolResult {
        val parentSessionId = context.sessionId ?: return ToolResult.Error("缺少会话上下文", "NO_SESSION")
        val subSessionId = (args["id"] as? JsonPrimitive)?.contentOrNull?.trim()
        if (subSessionId.isNullOrBlank()) return ToolResult.Error("参数无效：id 不能为空", "INVALID_ARGS")
        val sub = sessionUseCase.getSessionById(subSessionId)
            ?: return ToolResult.Error("子会话不存在：$subSessionId", "SESSION_NOT_FOUND")
        if (sub.parentId != parentSessionId) {
            return ToolResult.Error("只能续跑当前会话派生的子代理", "NOT_YOUR_SUBAGENT")
        }
        val minutes = ((args["minutes"] as? JsonPrimitive)?.intOrNull ?: 0).coerceAtLeast(0)
        val message = (args["message"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
            ?: "继续执行该任务，接着上次的进度完成。"
        val parent = sessionUseCase.getSessionById(parentSessionId)
            ?: return ToolResult.Error("父会话不存在：$parentSessionId", "SESSION_NOT_FOUND")
        val providers = runCatching { aiProviderRepository.getAllProviders().first() }
            .getOrDefault(emptyList())
        val limit = SelfDevAutoDispatchPolicy.effectiveLimit(
            configuredLimit = generalSettingsRepository.subagentMaxRunning(),
            providerLimit = providers.firstOrNull { it.id == parent.providerId }?.maxConcurrentRequests
        )
        when (selfDevSubAgentResumeLifecycle.resume(
            parentSessionId = parentSessionId,
            subSessionId = subSessionId,
            detail = message,
            minutes = minutes,
            limit = limit
        )) {
            SelfDevSubAgentResumeLifecycle.Result.STARTED -> Unit
            SelfDevSubAgentResumeLifecycle.Result.ALREADY_RUNNING ->
                return ToolResult.Error("子代理仍在运行，无需续跑", "ALREADY_RUNNING")
            SelfDevSubAgentResumeLifecycle.Result.NO_SLOT ->
                return ToolResult.Error("子代理并发已满，暂时无法续跑", "CONCURRENCY_LIMIT")
        }
        FileLogger.i(TAG, "续跑子代理: session=$subSessionId parent=$parentSessionId minutes=$minutes")
        return ToolResult.Success(
            buildJsonObject {
                put("id", subSessionId)
                put("state", "resumed")
                if (minutes > 0) put("extendedMinutes", minutes)
                put("message", "已请求续跑子代理")
            }
        )
    }

    /** 读取指定子代理的最后输出。 */
    private suspend fun readSubagent(args: Map<String, JsonElement>, context: AgentContext): ToolResult {
        val subSessionId = (args["id"] as? JsonPrimitive)?.contentOrNull?.trim()
        if (subSessionId.isNullOrBlank()) {
            return ToolResult.Error("参数无效：id 不能为空", "INVALID_ARGS")
        }
        val sub = sessionUseCase.getSessionById(subSessionId)
            ?: return ToolResult.Error("子会话不存在：$subSessionId", "SESSION_NOT_FOUND")
        if (sub.parentId != context.sessionId) {
            return ToolResult.Error("只能读取当前会话派生的子代理", "NOT_YOUR_SUBAGENT")
        }

        val messages = messageRepository.getMessagesBySessionOnce(subSessionId)
        // 取最后一条有内容的助手回复（跳过 reasoning-only 的中间消息）
        val lastAssistant = messages.lastOrNull {
            it.role == MessageRole.ASSISTANT && it.content.isNotBlank()
        }
        val fallback = messages.lastOrNull { it.role == MessageRole.USER }
        val content = when {
            lastAssistant != null -> lastAssistant.content
            fallback != null -> "（子代理尚未回复）请求内容：${fallback.content.take(500)}"
            else -> "（子代理会话为空）"
        }
        val last = runCatching { messages.lastOrNull()?.timestamp ?: 0L }.getOrDefault(0L)
        if (SelfDevSubAgentResultSpill.needsSpill(content)) {
            val spill = runCatching {
                SelfDevSubAgentResultSpill.spill(context.projectRoot, subSessionId, content)
            }.getOrNull()
            val pages = spill?.pages ?: SelfDevSubAgentResultSpill.pageCount(content)
            val requested = (((args["page"] as? JsonPrimitive)?.intOrNull) ?: 1).coerceIn(1, maxOf(1, pages))
            return ToolResult.Success(
                buildJsonObject {
                    put("id", subSessionId)
                    put("title", sub.title)
                    put("updatedAt", last)
                    put("spilled", true)
                    put("page", requested)
                    put("pages", pages)
                    put("totalChars", content.length)
                    spill?.let {
                        put("spillDir", it.relativeDir)
                        if (it.truncated) put("spillTruncated", true)
                    }
                    if (requested < pages) put("nextPage", requested + 1)
                    put("lastOutput", SelfDevSubAgentResultSpill.page(content, requested))
                }
            )
        }
        return ToolResult.Success(
            buildJsonObject {
                put("id", subSessionId)
                put("title", sub.title)
                put("updatedAt", last)
                put("lastOutput", content)
            }
        )
    }

    /** 停止指定子代理的执行。 */
    private suspend fun stopSubagent(args: Map<String, JsonElement>, context: AgentContext): ToolResult {
        val subSessionId = (args["id"] as? JsonPrimitive)?.contentOrNull?.trim()
        if (subSessionId.isNullOrBlank()) {
            return ToolResult.Error("参数无效：id 不能为空", "INVALID_ARGS")
        }
        val sub = sessionUseCase.getSessionById(subSessionId)
            ?: return ToolResult.Error("子会话不存在：$subSessionId", "SESSION_NOT_FOUND")
        if (sub.parentId != context.sessionId) {
            return ToolResult.Error("只能关闭当前会话派生的子代理", "NOT_YOUR_SUBAGENT")
        }

        eventBus.emit(
            SubAgentEvent(
                subSessionId = subSessionId,
                parentSessionId = context.sessionId!!,
                type = SubAgentEventType.STOPPED
            )
        )
        return ToolResult.Success(
            buildJsonObject {
                put("id", subSessionId)
                put("state", "stopping")
                put("message", "已请求停止子代理，正在取消其 AI 任务。")
            }
        )
    }

    /** 删除指定子代理会话（含其消息）。若仍在运行先请求停止。 */
    private suspend fun deleteSubagent(args: Map<String, JsonElement>, context: AgentContext): ToolResult {
        val subSessionId = (args["id"] as? JsonPrimitive)?.contentOrNull?.trim()
        if (subSessionId.isNullOrBlank()) {
            return ToolResult.Error("参数无效：id 不能为空", "INVALID_ARGS")
        }
        val sub = sessionUseCase.getSessionById(subSessionId)
            ?: return ToolResult.Error("子会话不存在：$subSessionId", "SESSION_NOT_FOUND")
        if (sub.parentId != context.sessionId) {
            return ToolResult.Error("只能删除当前会话派生的子代理", "NOT_YOUR_SUBAGENT")
        }
        if (eventBus.activeSubSessionIds.value.contains(subSessionId)) {
            // 用 DELETED 而非 STOPPED：会话马上被删库，收集方须清运行时状态而不是走停止收尾，
            // 否则取消中的 job 会对着已删除的会话补送通知（白烧一轮 LLM、落孤儿消息）。
            eventBus.emit(
                SubAgentEvent(
                    subSessionId = subSessionId,
                    parentSessionId = context.sessionId!!,
                    type = SubAgentEventType.DELETED
                )
            )
        }
        sessionUseCase.deleteSession(subSessionId)
        FileLogger.i(TAG, "子代理已删除: session=$subSessionId parent=${context.sessionId}")
        return ToolResult.Success(
            buildJsonObject {
                put("id", subSessionId)
                put("state", "deleted")
                put("message", "子代理已删除（含其全部消息）。")
            }
        )
    }

    /** 列出当前会话的全部子代理。 */
    private suspend fun listSubagents(context: AgentContext): ToolResult {
        val parentSessionId = context.sessionId ?: return ToolResult.Error("缺少会话上下文", "NO_SESSION")
        val subs = chatSessionRepository.getSubSessionsByParentOnce(parentSessionId)
        val activeIds = eventBus.activeSubSessionIds.value
        val maxRunning = generalSettingsRepository.subagentMaxRunning()

        val jsonArray = buildJsonArray {
            subs.forEach { sub ->
                addJsonObject {
                    put("id", sub.id)
                    put("title", sub.title)
                    put("state", if (sub.id in activeIds) "running" else "completed")
                    put("createdAt", sub.createdAt)
                    put("updatedAt", sub.updatedAt)
                }
            }
        }

        return ToolResult.Success(
            buildJsonObject {
                put("subagents", jsonArray)
                put("count", subs.size)
                put("runningCount", subs.count { it.id in activeIds })
                put("maxRunning", maxRunning)
            }
        )
    }
}