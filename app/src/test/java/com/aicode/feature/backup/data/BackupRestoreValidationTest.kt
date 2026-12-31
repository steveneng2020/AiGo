package com.aicode.feature.backup.data

import android.content.Context
import com.aicode.core.workspace.model.Workspace
import com.aicode.feature.agent.data.local.dao.AgentMessageDao
import com.aicode.feature.agent.data.local.dao.ChatSessionDao
import com.aicode.feature.agent.data.local.dao.TodoItemDao
import com.aicode.feature.backup.domain.BackupMetadata
import com.aicode.feature.backup.domain.ChatSessionDto
import com.aicode.feature.backup.domain.WorkspaceBackupMeta
import com.aicode.feature.plugin.runtime.PluginBackupArchiveService
import com.aicode.feature.workspace.domain.repository.WorkspaceRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

class BackupRestoreValidationTest {
    @get:Rule val temp = TemporaryFolder()

    private val chatSessionDao = mockk<ChatSessionDao>()
    private val agentMessageDao = mockk<AgentMessageDao>()
    private val todoItemDao = mockk<TodoItemDao>()
    private val pluginArchive = mockk<PluginBackupArchiveService>(relaxed = true)
    private val workspaceRepository = mockk<WorkspaceRepository>()
    private val context = mockk<Context>()
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    private val workspaces = MutableStateFlow<List<Workspace>>(emptyList())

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

    init {
        every { context.cacheDir } answers { temp.root }
        every { workspaceRepository.workspaces } returns workspaces
        coEvery { chatSessionDao.getAllIdsOnce() } returns emptyList()
    }

    private fun metadataText(metadata: BackupMetadata): String =
        json.encodeToString(BackupMetadata.serializer(), metadata)

    private fun tarStream(entries: List<Pair<String, String>>): TarArchiveInputStream {
        val bos = ByteArrayOutputStream()
        TarArchiveOutputStream(bos).use { tar ->
            tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_GNU)
            entries.forEach { (name, text) ->
                val bytes = text.toByteArray(Charsets.UTF_8)
                tar.putArchiveEntry(TarArchiveEntry(name).apply { size = bytes.size.toLong() })
                tar.write(bytes)
                tar.closeArchiveEntry()
            }
        }
        return TarArchiveInputStream(ByteArrayInputStream(bos.toByteArray()))
    }

    private fun tarGz(entries: List<Pair<String, String>>): ByteArray {
        val bos = ByteArrayOutputStream()
        GzipCompressorOutputStream(bos).use { gz ->
            TarArchiveOutputStream(gz).use { tar ->
                tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_GNU)
                entries.forEach { (name, text) ->
                    val bytes = text.toByteArray(Charsets.UTF_8)
                    tar.putArchiveEntry(TarArchiveEntry(name).apply { size = bytes.size.toLong() })
                    tar.write(bytes)
                    tar.closeArchiveEntry()
                }
            }
        }
        return bos.toByteArray()
    }

    @Test
    fun importRejectsInvalidMetadataBeforeAnyWriteEvenWhenMetadataIsLast() = runBlocking {
        val session = json.encodeToString(
            ChatSessionDto.serializer(),
            ChatSessionDto(id = "s1", title = "t", createdAt = 1, updatedAt = 2)
        )
        val invalidMetadata = metadataText(BackupMetadata(schemaVersion = 1, formatVersion = 2, createdAt = 0))
        val archive = tarGz(
            listOf(
                "chatSessions.jsonl" to session,
                "metadata.json" to invalidMetadata
            )
        )
        val result = manager.import(ByteArrayInputStream(archive), null, null)
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("格式版本") == true)
        coVerify(exactly = 0) { chatSessionDao.getAllIdsOnce() }
        coVerify(exactly = 0) { chatSessionDao.upsertAll(any()) }
    }

    @Test
    fun restoreRejectsUndeclaredWorkspaceEntry() = runBlocking {
        val metadata = metadataText(BackupMetadata(schemaVersion = 1, createdAt = 0, workspaces = emptyList()))
        val tar = tarStream(
            listOf(
                "metadata.json" to metadata,
                "workspaces/undeclared/a.txt" to "hello"
            )
        )
        tar.use {
            val error = runCatching { manager.restoreFromTar(tar, null) }.exceptionOrNull()
            assertTrue(error is IllegalStateException)
            assertTrue(error?.message?.contains("metadata.workspaces") == true)
        }
        assertFalse(File(temp.root, "undeclared").exists())
    }

    @Test
    fun restoreRejectsWorkspaceFileCountMismatch() = runBlocking {
        val wsDir = File(temp.root, "demo").apply { mkdirs() }
        workspaces.value = listOf(Workspace(name = "demo", path = wsDir.absolutePath))
        val metadata = metadataText(
            BackupMetadata(
                schemaVersion = 1,
                createdAt = 0,
                workspaces = listOf(WorkspaceBackupMeta("demo", 2))
            )
        )
        val tar = tarStream(
            listOf(
                "metadata.json" to metadata,
                "workspaces/demo/a.txt" to "hello"
            )
        )
        tar.use {
            val error = runCatching { manager.restoreFromTar(tar, null) }.exceptionOrNull()
            assertTrue(error is IllegalStateException)
            assertTrue(error?.message?.contains("文件数不一致") == true)
        }
    }

    @Test
    fun restoreCountsWorkspaceEntriesEvenWhenWorkspaceIsNotSelected() = runBlocking {
        val wsDir = File(temp.root, "demo").apply { mkdirs() }
        workspaces.value = listOf(Workspace(name = "demo", path = wsDir.absolutePath))
        val metadata = metadataText(
            BackupMetadata(
                schemaVersion = 1,
                createdAt = 0,
                workspaces = listOf(WorkspaceBackupMeta("demo", 1))
            )
        )
        val tar = tarStream(
            listOf(
                "metadata.json" to metadata,
                "workspaces/demo/a.txt" to "hello"
            )
        )
        tar.use {
            val stats = manager.restoreFromTar(tar, emptySet())
            assertEquals(0, stats.workspaceFiles)
        }
        assertFalse(File(wsDir, "a.txt").exists())
    }

    @Test
    fun restoreWritesDeclaredWorkspaceFileWhenCountMatches() = runBlocking {
        val wsDir = File(temp.root, "demo").apply { mkdirs() }
        workspaces.value = listOf(Workspace(name = "demo", path = wsDir.absolutePath))
        val metadata = metadataText(
            BackupMetadata(
                schemaVersion = 1,
                createdAt = 0,
                workspaces = listOf(WorkspaceBackupMeta("demo", 1))
            )
        )
        val tar = tarStream(
            listOf(
                "metadata.json" to metadata,
                "workspaces/demo/a.txt" to "hello"
            )
        )
        tar.use {
            val stats = manager.restoreFromTar(tar, null)
            assertEquals(1, stats.workspaceFiles)
        }
        assertEquals("hello", File(wsDir, "a.txt").readText())
    }

    @Test
    fun restorePureSessionBackupStillCreatesWorkspaceFromSessionPath() = runBlocking {
        val created = Workspace(name = "demo", path = File(temp.root, "demo").apply { mkdirs() }.absolutePath)
        coEvery { workspaceRepository.createWorkspace("demo") } returns created
        coEvery { chatSessionDao.upsertAll(any()) } returns Unit
        workspaces.value = emptyList()
        val session = json.encodeToString(
            ChatSessionDto.serializer(),
            ChatSessionDto(
                id = "s1",
                title = "t",
                createdAt = 1,
                updatedAt = 2,
                workspacePath = "/root/demo"
            )
        )
        val metadata = metadataText(BackupMetadata(schemaVersion = 1, createdAt = 0))
        val tar = tarStream(
            listOf(
                "metadata.json" to metadata,
                "chatSessions.jsonl" to session
            )
        )
        tar.use {
            val stats = manager.restoreFromTar(tar, null)
            assertEquals(1, stats.chatSessions)
        }
        coVerify(exactly = 1) { workspaceRepository.createWorkspace("demo") }
    }
}
