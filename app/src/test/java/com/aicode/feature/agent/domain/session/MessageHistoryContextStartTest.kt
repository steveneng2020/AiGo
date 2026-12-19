package com.aicode.feature.agent.domain.session

import android.content.Context
import androidx.room.InvalidationTracker
import com.aicode.feature.agent.data.local.dao.AgentMessageDao
import com.aicode.feature.agent.data.local.dao.ChatSessionDao
import com.aicode.feature.agent.data.local.database.AgentDatabase
import com.aicode.feature.agent.data.local.entity.AgentMessageEntity
import com.aicode.feature.agent.data.local.entity.ChatSessionEntity
import com.aicode.feature.agent.domain.model.id
import com.aicode.feature.plugin.runtime.PluginObservationEvents
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class MessageHistoryContextStartTest {
    @Test
    fun `setting moving and clearing the start affect warm history without any message write`() = runTest {
        val messages = mockk<AgentMessageDao>()
        val sessions = mockk<ChatSessionDao>()
        val db = mockk<AgentDatabase>()
        val tracker = mockk<InvalidationTracker>(relaxUnitFun = true)
        every { db.invalidationTracker } returns tracker
        every { db.chatSessionDao() } returns sessions
        var session = ChatSessionEntity(id = "s", title = "s", createdAt = 1, updatedAt = 1)
        coEvery { sessions.getById("s") } answers { session }
        coEvery { sessions.updateContextStartAt("s", any()) } answers {
            session = session.copy(contextStartAt = secondArg())
        }
        val first = AgentMessageEntity(id = "old", sessionId = "s", role = "USER", content = "old", timestamp = 1)
        coEvery { messages.getMessagesBySessionOnce("s") } returns listOf(
            first,
            first.copy(id = "call", role = "ASSISTANT", timestamp = 2, content = "",
                toolCallsJson = """[{"id":"tc","name":"read","arguments":{}}]"""),
            first.copy(id = "result", role = "TOOL", timestamp = 3, toolCallId = "tc", content = "result"),
            first.copy(id = "cut", timestamp = 3),
            first.copy(id = "compacted", timestamp = 4, isCompacted = true),
            first.copy(id = "excluded", timestamp = 5, isContextExcluded = true),
            first.copy(id = "latest", timestamp = 6)
        )
        val persistence = MessagePersistenceUseCase(messages, db, PluginObservationEvents { null })
        val editor = SessionUseCase(sessions, messages, mockk<Context>(relaxed = true))
        suspend fun replay(marker: String = "[running]") = persistence.buildHistory("s", marker)

        val full = replay()
        assertEquals(listOf("old", "call", "result", "cut", "latest"), full.map { it.id })
        assertSame(full, replay())
        coVerify(exactly = 1) { messages.getMessagesBySessionOnce("s") }

        editor.setContextStartAt("s", 3)
        assertEquals(listOf("cut", "latest"), replay().map { it.id }) // orphan result is omitted
        editor.setContextStartAt("s", 6)
        assertEquals(listOf("latest"), replay().map { it.id })
        editor.setContextStartAt("s", 0)
        assertEquals(full, replay())
        assertEquals(listOf("old", "cut", "latest"), replay(marker = "result").map { it.id })
    }
}
