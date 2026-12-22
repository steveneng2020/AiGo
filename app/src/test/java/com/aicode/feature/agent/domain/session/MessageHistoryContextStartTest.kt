package com.aicode.feature.agent.domain.session

import android.content.Context
import com.aicode.feature.agent.domain.model.AgentMessageRecord
import com.aicode.feature.agent.domain.model.ChatSession
import com.aicode.feature.agent.domain.model.MessageRole
import com.aicode.feature.agent.domain.model.id
import com.aicode.feature.agent.domain.repository.ChatSessionRepository
import com.aicode.feature.agent.domain.repository.MessageRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class MessageHistoryContextStartTest {
    @Test
    fun settingAndClearingContextStartAffectsWarmHistoryWithoutMessageWrites() = runTest {
        val messages = mockk<MessageRepository>()
        val sessions = mockk<ChatSessionRepository>()
        every { messages.messageTableInvalidations } returns MutableSharedFlow()
        every { messages.messageTableVersion } returns 0L
        var session = ChatSession(id = "s", title = "s", createdAt = 1, updatedAt = 1)
        coEvery { sessions.getById("s") } answers { session }
        coEvery { sessions.upsert(any()) } answers { session = firstArg() }
        val first = AgentMessageRecord(
            id = "old", sessionId = "s", role = MessageRole.USER, content = "old", timestamp = 1
        )
        coEvery { messages.getMessagesBySessionOnce("s") } returns listOf(
            first,
            first.copy(
                id = "call",
                role = MessageRole.ASSISTANT,
                timestamp = 2,
                content = "",
                toolCallsJson = """[{"id":"tc","name":"read","arguments":{}}]"""
            ),
            first.copy(
                id = "result",
                role = MessageRole.TOOL,
                timestamp = 3,
                toolCallId = "tc",
                content = "result"
            ),
            first.copy(id = "cut", timestamp = 3),
            first.copy(id = "compacted", timestamp = 4, isCompacted = true),
            first.copy(id = "excluded", timestamp = 5, isContextExcluded = true),
            first.copy(id = "latest", timestamp = 6)
        )
        val events = mockk<ChatObservationEvents>(relaxed = true)
        val persistence = MessagePersistenceUseCase(messages, events, sessions)
        val editor = SessionUseCase(sessions, messages, mockk<Context>(relaxed = true), events, com.aicode.feature.schedule.selfdev.SelfDevScheduledSessionHold())
        suspend fun replay(marker: String = "[running]") = persistence.buildHistory("s", marker)

        val full = replay()
        assertEquals(listOf("old", "call", "result", "cut", "latest"), full.map { it.id })
        assertSame(full, replay())
        coVerify(exactly = 1) { messages.getMessagesBySessionOnce("s") }
        coVerify(exactly = 0) { messages.insert(any()) }
        coVerify(exactly = 0) { messages.insertAll(any()) }

        editor.setContextStartAt("s", 3)
        assertEquals(listOf("cut", "latest"), replay().map { it.id })
        editor.setContextStartAt("s", 6)
        assertEquals(listOf("latest"), replay().map { it.id })
        editor.setContextStartAt("s", 0)
        assertEquals(full, replay())
        assertEquals(listOf("old", "cut", "latest"), replay(marker = "result").map { it.id })
        coVerify(exactly = 0) { messages.insert(any()) }
        coVerify(exactly = 0) { messages.insertAll(any()) }
        coVerify(exactly = 0) { messages.updateMessageContent(any(), any()) }
        coVerify(exactly = 0) { messages.deleteMessageById(any()) }
        coVerify(exactly = 0) { messages.deleteBySession(any()) }
        coVerify(exactly = 0) { messages.rewindConversation(any(), any()) }
    }
}
