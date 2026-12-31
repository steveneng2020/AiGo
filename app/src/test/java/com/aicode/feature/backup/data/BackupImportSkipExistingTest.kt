package com.aicode.feature.backup.data

import com.aicode.feature.agent.data.local.dao.AgentMessageDao
import com.aicode.feature.agent.data.local.dao.ChatSessionDao
import com.aicode.feature.agent.data.local.dao.TodoItemDao
import com.aicode.feature.agent.data.local.entity.AgentMessageEntity
import com.aicode.feature.agent.data.local.entity.ChatSessionEntity
import com.aicode.feature.agent.data.local.entity.TodoItemEntity
import com.aicode.feature.backup.domain.AgentMessageDto
import com.aicode.feature.backup.domain.BackupMetadata
import com.aicode.feature.backup.domain.ChatSessionDto
import com.aicode.feature.backup.domain.TodoItemDto
import android.content.Context
import com.aicode.feature.plugin.runtime.PluginBackupArchiveService
import com.aicode.feature.workspace.domain.repository.WorkspaceRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream

class BackupImportSkipExistingTest {

    @get:Rule val temp = TemporaryFolder()

    private val chatSessionDao = mockk<ChatSessionDao>()
    private val agentMessageDao = mockk<AgentMessageDao>()
    private val todoItemDao = mockk<TodoItemDao>()
    private val pluginArchive = mockk<PluginBackupArchiveService>(relaxed = true)
    private val workspaceRepository = mockk<WorkspaceRepository>()
    private val context = mockk<Context>()
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    init {
        every { context.cacheDir } answers { temp.root }
        every { workspaceRepository.workspaces } returns MutableStateFlow(emptyList())
        every { workspaceRepository.activeWorkspace() } returns null
    }

    private val manager = BackupManagerImpl(
        context = context,
        aiProviderDao = mockk(relaxed = true),
        remoteConnectionDao = mockk(relaxed = true),
        chatSessionDao = chatSessionDao,
        agentMessageDao = agentMessageDao,
        todoItemDao = todoItemDao,
        mcpConfigRepository = mockk(relaxed = true),
        mcpManager = mockk(relaxed = true),
        permissionRulesRepository = mockk(relaxed = true),
        themeSettingsRepository = mockk(relaxed = true),
        keepaliveSettingsRepository = mockk(relaxed = true),
        liveNotificationSettingsRepository = mockk(relaxed = true),
        approvalNotificationSettingsRepository = mockk(relaxed = true),
        screenOnSettingsRepository = mockk(relaxed = true),
        agentSoundSettingsRepository = mockk(relaxed = true),
        generalSettingsRepository = mockk(relaxed = true),
        logSettingsRepository = mockk(relaxed = true),
        visionModelSettingsRepository = mockk(relaxed = true),
        compactionModelSettingsRepository = mockk(relaxed = true),
        syncSettingsRepository = mockk(relaxed = true),
        workspaceRepository = workspaceRepository,
        pluginArchive = pluginArchive
    )

    private fun buildBackup(): InputStream {
        val metadata = BackupMetadata(schemaVersion = 1, createdAt = 1L)
        val sessions = listOf(
            ChatSessionDto(id = "existing", title = "Old", createdAt = 1, updatedAt = 2),
            ChatSessionDto(id = "new", title = "New", createdAt = 3, updatedAt = 4)
        ).joinToString("\n") { json.encodeToString(ChatSessionDto.serializer(), it) }
        val messages = listOf(
            AgentMessageDto(id = "m1", sessionId = "existing", role = "USER", content = "old", timestamp = 1),
            AgentMessageDto(id = "m2", sessionId = "new", role = "USER", content = "new", timestamp = 2)
        ).joinToString("\n") { json.encodeToString(AgentMessageDto.serializer(), it) }
        val todos = listOf(
            TodoItemDto(id = "t1", sessionId = "existing", subject = "old", createdAt = 1, updatedAt = 1),
            TodoItemDto(id = "t2", sessionId = "new", subject = "new", createdAt = 2, updatedAt = 2)
        ).joinToString("\n") { json.encodeToString(TodoItemDto.serializer(), it) }

        val bos = ByteArrayOutputStream()
        GzipCompressorOutputStream(bos).use { gz ->
            TarArchiveOutputStream(gz).use { tar ->
                tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_GNU)
                listOf(
                    "metadata.json" to json.encodeToString(BackupMetadata.serializer(), metadata),
                    "chatSessions.jsonl" to sessions,
                    "messages.jsonl" to messages,
                    "todoItems.jsonl" to todos
                ).forEach { (name, text) ->
                    val bytes = text.toByteArray(Charsets.UTF_8)
                    tar.putArchiveEntry(TarArchiveEntry(name).apply { size = bytes.size.toLong() })
                    tar.write(bytes)
                    tar.closeArchiveEntry()
                }
            }
        }
        return ByteArrayInputStream(bos.toByteArray())
    }

    @Test
    fun previewReportsExistingSessionsAndOnlyNewData() = runBlocking {
        coEvery { chatSessionDao.getAllIdsOnce() } returns listOf("existing")
        val preview = manager.previewImport(buildBackup(), null).getOrThrow()
        assertEquals(2, preview.chatSessions)
        assertEquals(1, preview.existingChatSessions)
        assertEquals(1, preview.newChatSessions)
        assertEquals(1, preview.agentMessages)
        assertEquals(1, preview.todoItems)
        coVerify(exactly = 0) { chatSessionDao.upsertAll(any()) }
    }

    @Test
    fun importSkipsExistingSessionsAndTheirMessagesAndTodos() = runBlocking {
        coEvery { chatSessionDao.getAllIdsOnce() } returns listOf("existing")
        val sessionSlot = slot<List<ChatSessionEntity>>()
        coEvery { chatSessionDao.upsertAll(capture(sessionSlot)) } returns Unit
        val messageSlot = slot<List<AgentMessageEntity>>()
        coEvery { agentMessageDao.insertAll(capture(messageSlot)) } returns Unit
        val todoSlot = slot<List<TodoItemEntity>>()
        coEvery { todoItemDao.upsertAll(capture(todoSlot)) } returns Unit

        val stats = manager.import(buildBackup(), null, null).getOrThrow()

        assertEquals(1, stats.chatSessions)
        assertEquals(1, stats.skippedChatSessions)
        assertEquals(1, stats.agentMessages)
        assertEquals(1, stats.todoItems)
        assertEquals(listOf("new"), sessionSlot.captured.map { it.id })
        assertEquals(listOf("m2"), messageSlot.captured.map { it.id })
        assertEquals(listOf("t2"), todoSlot.captured.map { it.id })
        coVerify(exactly = 1) { chatSessionDao.upsertAll(any()) }
    }
}
