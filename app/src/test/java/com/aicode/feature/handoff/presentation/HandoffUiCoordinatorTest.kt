package com.aicode.feature.handoff.presentation

import com.aicode.feature.agent.data.local.entity.AgentMessageEntity
import com.aicode.feature.agent.presentation.HandoffNotice
import com.aicode.feature.handoff.domain.HandoffDocument
import com.aicode.feature.workspace.domain.model.WorkspaceRef
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class HandoffUiCoordinatorTest {
    @get:Rule val folder = TemporaryFolder()

    private val ref = WorkspaceRef("local", "one")
    private var workspace = HandoffUiCoordinator.Workspace(ref, "/one")
    private val doc by lazy { HandoffDocument(folder.newFile("doc.md"), "handoff/doc.md") }
    private var history = listOf(AgentMessageEntity("a", "source", "ASSISTANT", " summary ", 1L, isContextSummary = true))
    private val events = mutableListOf<String>()
    private var seed: AgentMessageEntity? = null
    private var generate: suspend () -> Unit = {}
    private var insert: suspend () -> Unit = {}
    private val results = mutableListOf<Pair<Boolean, String?>>()
    private val recordResult: (Boolean, String?) -> Unit = { ok, detail -> results.add(ok to detail) }

    private fun coordinator(scope: CoroutineScope) = HandoffUiCoordinator(
        scope = scope,
        workspace = { workspace },
        loadMessages = { events.add("load:$it"); history },
        generateDocument = { path, transcript, summary, id ->
            events.add("generate:$path:$id")
            assertEquals("助手：summary\n\n", transcript)
            assertEquals("summary", summary)
            generate()
            doc.also { it.file.writeText("draft") }
        },
        createSession = { ref, path -> events.add("create:${ref.workspaceId}:$path"); "new" },
        inheritConfig = { target, source -> events.add("inherit:$target:$source") },
        nextTimestamp = { 42L },
        insertMessage = { events.add("insert"); insert(); seed = it },
        markHandedOff = { events.add("mark:$it") },
        selectSession = { events.add("select:$it") }
    )

    @Test fun previewBindsSourceButAcceptanceUsesCurrentWorkspaceAndFreshHistory() = runTest {
        val c = coordinator(this)
        val gate = CompletableDeferred<Unit>()
        generate = { gate.await() }
        c.performHandoff("source", recordResult)
        // 第二次调用发生在第一次被派发之前。
        c.performHandoff("duplicate", recordResult)
        assertTrue(c.inProgress.value)
        runCurrent()
        workspace = HandoffUiCoordinator.Workspace(ref.copy(workspaceId = "two"), "/two")
        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf(false to "正在生成交接文档，请稍候", true to doc.relativePath), results)
        assertEquals(PendingHandoff("source", doc, "draft"), c.pendingHandoff.value)
        assertFalse(c.inProgress.value)

        history = listOf(AgentMessageEntity("b", "source", "USER", "newest", 2L))
        val inserting = CompletableDeferred<Unit>()
        insert = { inserting.await() }
        c.confirmHandoff("edited")
        c.confirmHandoff("duplicate")
        runCurrent()
        c.performHandoff("another", recordResult)
        assertFalse(results.last().first)
        assertTrue(c.inProgress.value)
        assertNull(c.notice.value)
        inserting.complete(Unit)
        runCurrent()
        c.confirmHandoff("too late")
        runCurrent()
        assertEquals(listOf("load:source", "generate:/one:source", "create:two:/two", "inherit:new:source",
            "load:source", "insert", "mark:source", "select:new"), events)
        assertEquals("edited", doc.file.readText())
        val message = checkNotNull(seed)
        assertEquals("USER", message.role)
        assertEquals("new", message.sessionId)
        assertEquals(42L, message.timestamp)
        assertTrue(message.content.contains("edited"))
        assertTrue(message.content.contains("用户：newest"))
        assertNull(c.pendingHandoff.value)
        assertFalse(c.inProgress.value)
        assertEquals(HandoffNotice("new", doc.relativePath, doc.file.absolutePath), c.notice.value)
        c.dismissNotice()
        assertNull(c.notice.value)
    }

    @Test fun cancelDiscardsOnlyThePreview() = runTest {
        val c = coordinator(this)
        c.performHandoff("source", recordResult)
        runCurrent()
        c.cancelPendingHandoff()
        c.cancelPendingHandoff()
        c.confirmHandoff("unused")
        runCurrent()
        assertEquals("draft", doc.file.readText())
        assertEquals(listOf("load:source", "generate:/one:source"), events)
        assertNull(c.pendingHandoff.value)
        assertNull(c.notice.value)
    }

    @Test fun missingBackendAtGenerationKeepsFileWithoutPublishingPreview() = runTest {
        workspace = HandoffUiCoordinator.Workspace(null, "/one")
        generate = { workspace = HandoffUiCoordinator.Workspace(ref, "/two") }
        val c = coordinator(this)
        c.performHandoff("source", recordResult)
        runCurrent()
        val (ok, detail) = results.single()
        assertFalse(ok)
        assertTrue(detail.orEmpty().contains(doc.file.absolutePath))
        assertEquals("draft", doc.file.readText())
        assertNull(c.pendingHandoff.value)
        assertFalse(c.inProgress.value)
    }

    @Test fun timeoutReleasesBusyAndAllowsAnotherAttempt() = runTest {
        val c = coordinator(this)
        generate = { CompletableDeferred<Unit>().await() }
        c.performHandoff("source", recordResult)
        advanceUntilIdle()
        assertEquals(180_000L, testScheduler.currentTime)
        assertFalse(results.single().first)
        assertTrue(results.single().second.orEmpty().contains("180 秒"))
        assertNull(c.pendingHandoff.value)
        assertFalse(c.inProgress.value)
        generate = {}
        c.performHandoff("source", recordResult)
        runCurrent()
        assertTrue(results.last().first)
    }

    @Test fun failedInsertLeavesPreviewAndDoesNotMarkOrSelect() = runTest {
        val c = coordinator(this)
        c.performHandoff("source", recordResult)
        runCurrent()
        insert = { throw IOException("full") }
        c.confirmHandoff("edited")
        runCurrent()
        assertEquals("edited", doc.file.readText())
        assertEquals("insert", events.last())
        assertNotNull(c.pendingHandoff.value)
        assertNull(c.notice.value)
        assertFalse(c.inProgress.value)
    }

    @Test fun scopeCancelledBeforeDispatchReleasesBusyWithoutSideEffects() = runTest {
        val owner = CoroutineScope(coroutineContext + Job())
        val c = coordinator(owner)
        c.performHandoff("source", recordResult)
        owner.cancel()
        runCurrent()
        assertFalse(c.inProgress.value)
        assertTrue(events.isEmpty())
        assertNull(c.pendingHandoff.value)
    }
}
