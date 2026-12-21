package com.aicode.feature.agent.domain.tool.subagent

import com.aicode.feature.agent.data.local.dao.ChatSessionDao
import com.aicode.feature.agent.domain.model.ChatSession
import com.aicode.feature.agent.data.local.entity.ChatSessionEntity
import com.aicode.feature.agent.domain.model.AgentContext
import com.aicode.feature.agent.domain.session.SessionUseCase
import com.aicode.feature.agent.domain.subagent.SubAgentEvent
import com.aicode.feature.agent.domain.subagent.SubAgentEventBus
import com.aicode.feature.agent.domain.subagent.SubAgentEventType
import com.aicode.feature.agent.domain.tool.ToolResult
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevMessagePeerToolTest {

    private fun session(id: String, parentId: String?, title: String = id, updatedAt: Long = 1L) =
        ChatSession(
            id = id, title = title, createdAt = 1L, updatedAt = updatedAt,
            parentId = parentId, subagentType = "Coder"
        )

    private fun context(id: String) = AgentContext(
        currentFile = null, selectedCode = null, projectRoot = "~/workspace",
        language = null, sessionId = id
    )

    private fun tool(
        sessions: Map<String, ChatSession>,
        siblings: List<ChatSessionEntity> = emptyList(),
        bus: SubAgentEventBus = SubAgentEventBus()
    ): SelfDevMessagePeerTool {
        val useCase = mockk<SessionUseCase>()
        coEvery { useCase.getSessionById(any()) } answers { sessions[firstArg()] }
        val dao = mockk<ChatSessionDao>()
        coEvery { dao.getSubSessionsByParentOnce(any()) } returns siblings
        return SelfDevMessagePeerTool(useCase, dao, bus)
    }

    @Test
    fun send_toSibling_emitsPeerEvent() = runBlocking {
        val bus = SubAgentEventBus()
        val tool = tool(mapOf("me" to session("me", "p"), "peer" to session("peer", "p")), bus = bus)
        val deferred = async(start = CoroutineStart.UNDISPATCHED) { bus.events.first() }
        val result = tool.executeWithContext(
            buildJsonObject { put("peerId", JsonPrimitive("peer")); put("message", JsonPrimitive("hi")) },
            context("me")
        )
        assertTrue(result is ToolResult.Success)
        val event = deferred.await()
        assertEquals(SubAgentEventType.MESSAGE_FROM_PEER, event.type)
        assertEquals("me", event.subSessionId)
        assertEquals("p", event.parentSessionId)
        assertEquals("peer", event.targetSessionId)
        assertEquals("hi", event.detail)
    }

    @Test
    fun send_toNonSibling_isRejected() = runBlocking {
        val tool = tool(mapOf("me" to session("me", "p"), "other" to session("other", "q")))
        val result = tool.executeWithContext(
            buildJsonObject { put("peerId", JsonPrimitive("other")); put("message", JsonPrimitive("hi")) },
            context("me")
        )
        assertTrue(result is ToolResult.Error)
        assertEquals("NOT_SIBLING", (result as ToolResult.Error).code)
    }

    @Test
    fun mainSession_cannotUsePeerMessaging() = runBlocking {
        val tool = tool(mapOf("main" to session("main", null)))
        val result = tool.executeWithContext(
            buildJsonObject { put("action", JsonPrimitive("list")) },
            context("main")
        )
        assertTrue(result is ToolResult.Error)
        assertEquals("NO_PARENT", (result as ToolResult.Error).code)
    }

    @Test
    fun list_returnsSiblingsExcludingSelf() = runBlocking {
        val bus = SubAgentEventBus()
        val me = session("me", "p", "实现专家")
        val peer = session("peer", "p", "审查专家")
        bus.emit(SubAgentEvent(subSessionId = "peer", parentSessionId = "p", type = SubAgentEventType.SPAWNED))
        val tool = tool(mapOf("me" to me, "peer" to peer), siblings = listOf(
            ChatSessionEntity(id = "me", title = "实现专家", createdAt = 1L, updatedAt = 1L, parentId = "p", subagentType = "Coder"),
            ChatSessionEntity(id = "peer", title = "审查专家", createdAt = 1L, updatedAt = 1L, parentId = "p", subagentType = "Coder")
        ), bus = bus)
        val result = tool.executeWithContext(
            buildJsonObject { put("action", JsonPrimitive("list")) },
            context("me")
        )
        assertTrue(result is ToolResult.Success)
        val data = (result as ToolResult.Success).data.jsonObject
        assertEquals("me", data["selfId"]!!.jsonPrimitive.content)
        val peers = data["peers"]!!.jsonArray
        assertEquals(1, peers.size)
        val peerObj = peers[0].jsonObject
        assertEquals("peer", peerObj["id"]!!.jsonPrimitive.content)
        assertEquals("审查专家", peerObj["name"]!!.jsonPrimitive.content)
        assertEquals("running", peerObj["state"]!!.jsonPrimitive.content)
    }
}
