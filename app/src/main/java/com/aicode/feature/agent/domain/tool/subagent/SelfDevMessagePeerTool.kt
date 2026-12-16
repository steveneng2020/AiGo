package com.aicode.feature.agent.domain.tool.subagent

import com.aicode.core.util.FileLogger
import com.aicode.feature.agent.data.local.dao.ChatSessionDao
import com.aicode.feature.agent.domain.model.AgentContext
import com.aicode.feature.agent.domain.session.SessionUseCase
import com.aicode.feature.agent.domain.subagent.SubAgentEvent
import com.aicode.feature.agent.domain.subagent.SubAgentEventBus
import com.aicode.feature.agent.domain.subagent.SubAgentEventType
import com.aicode.feature.agent.domain.tool.AbstractContextualTool
import com.aicode.feature.agent.domain.tool.ParameterType
import com.aicode.feature.agent.domain.tool.ToolParameter
import com.aicode.feature.agent.domain.tool.ToolResult
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import javax.inject.Inject

/**
 * 专家模式下的子代理对等直连工具 `messagePeer`。
 *
 * - `send`（默认）：按 peerId 向同一父会话派生的兄弟子代理发消息；
 * - `list`：返回自己与同组兄弟子代理的 id / 名称 / 状态，供专家在不依赖
 *   Lead 转述 id 的情况下自行发现协作对象。
 *
 * 仅在子代理会话中可用——主会话与普通会话的工具集剔除了它。
 */
class SelfDevMessagePeerTool @Inject constructor(
    private val sessionUseCase: SessionUseCase,
    private val chatSessionDao: ChatSessionDao,
    private val eventBus: SubAgentEventBus
) : AbstractContextualTool() {

    private companion object {
        const val TAG = "SelfDevMessagePeerTool"
        const val MESSAGE_MAX = 4000
    }

    override val name = "messagePeer"

    override val description =
        "与同组专家子代理协作：action=send（默认）按 peerId 直接发消息（异步不阻塞，不解析正文里的名字）；" +
            "action=list 查看自己与同组专家的会话 id、名称与运行状态。仅子代理会话可用。"

    override val parameters: Map<String, ToolParameter> = mapOf(
        "action" to ToolParameter(
            name = "action",
            type = ParameterType.STRING,
            description = "操作类型：send（默认，需 peerId 与 message）/ list（查看自己与同组专家）",
            required = false,
            enum = listOf("send", "list")
        ),
        "peerId" to ToolParameter(
            name = "peerId",
            type = ParameterType.STRING,
            description = "目标兄弟子代理的会话 id（send 必填；可用 action=list 查询）",
            required = false
        ),
        "message" to ToolParameter(
            name = "message",
            type = ParameterType.STRING,
            description = "发给目标子代理的消息正文（send 必填）",
            required = false
        )
    )

    override suspend fun executeWithContext(args: Map<String, JsonElement>, context: AgentContext): ToolResult {
        val sessionId = context.sessionId ?: return ToolResult.Error("缺少会话上下文", "NO_SESSION")
        val action = (args["action"] as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase() ?: "send"
        if (action == "list") return listPeers(sessionId)
        if (action != "send") {
            return ToolResult.Error("未知的 action：$action，支持 send / list", "INVALID_ARGS")
        }
        val me = sessionUseCase.getSessionById(sessionId)
            ?: return ToolResult.Error("当前会话不存在：$sessionId", "SESSION_NOT_FOUND")
        val parentId = me.parentId
            ?: return ToolResult.Error("当前会话不是子代理，无法使用 messagePeer", "NO_PARENT")
        val peerId = (args["peerId"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (peerId.isBlank()) {
            return ToolResult.Error("参数无效：peerId 不能为空", "INVALID_ARGS")
        }
        if (peerId == sessionId) {
            return ToolResult.Error("不能给自己发消息", "INVALID_ARGS")
        }
        val peer = sessionUseCase.getSessionById(peerId)
            ?: return ToolResult.Error("目标子代理不存在：$peerId", "SESSION_NOT_FOUND")
        if (peer.parentId != parentId) {
            return ToolResult.Error("只能给同一父会话派生的兄弟子代理发消息", "NOT_SIBLING")
        }
        val message = (args["message"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (message.isBlank()) {
            return ToolResult.Error("参数无效：message 不能为空", "INVALID_ARGS")
        }
        if (message.length > MESSAGE_MAX) {
            return ToolResult.Error("消息过长（上限 $MESSAGE_MAX 字）", "INVALID_ARGS")
        }

        eventBus.emit(
            SubAgentEvent(
                subSessionId = sessionId,
                parentSessionId = parentId,
                type = SubAgentEventType.MESSAGE_FROM_PEER,
                detail = message,
                targetSessionId = peerId
            )
        )
        FileLogger.i(TAG, "子代理向兄弟子代理发消息: from=$sessionId to=$peerId parent=$parentId")
        return ToolResult.Success(
            buildJsonObject {
                put("state", "sent")
                put("peerId", peerId)
                put("message", "消息已发送给该专家子代理，可继续手头工作，回复会稍后送达。")
            }
        )
    }

    /** 返回自己与同一父会话派生的兄弟子代理，供专家自行发现协作对象。 */
    private suspend fun listPeers(sessionId: String): ToolResult {
        val me = sessionUseCase.getSessionById(sessionId)
            ?: return ToolResult.Error("当前会话不存在：$sessionId", "SESSION_NOT_FOUND")
        val parentId = me.parentId
            ?: return ToolResult.Error("当前会话不是子代理，无法使用 messagePeer", "NO_PARENT")
        val activeIds = eventBus.activeSubSessionIds.value
        val siblings = chatSessionDao.getSubSessionsByParentOnce(parentId).filter { it.id != sessionId }
        return ToolResult.Success(
            buildJsonObject {
                put("selfId", sessionId)
                put("parentId", parentId)
                put("name", me.title)
                put("count", siblings.size)
                put("peers", buildJsonArray {
                    siblings.forEach { sibling ->
                        addJsonObject {
                            put("id", sibling.id)
                            put("name", sibling.title)
                            sibling.subagentType?.takeIf { it.isNotBlank() }?.let { put("agent", it) }
                            put("state", if (sibling.id in activeIds) "running" else "completed")
                            put("updatedAt", sibling.updatedAt)
                        }
                    }
                })
            }
        )
    }
}
