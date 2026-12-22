package com.aicode.feature.schedule.selfdev

import com.aicode.feature.agent.domain.model.AgentContext
import com.aicode.feature.agent.domain.tool.ToolResult
import io.mockk.CapturingSlot
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevScheduleToolTest {

    private val repository = mockk<SelfDevScheduledTaskRepository>()
    private val scheduler = mockk<SelfDevScheduledTaskScheduler>(relaxed = true)
    private val runner = mockk<SelfDevScheduledTaskRunner>(relaxed = true)
    private val tool = SelfDevScheduleTool(
        repository = repository,
        scheduler = scheduler,
        runner = object : dagger.Lazy<SelfDevScheduledTaskRunner> {
            override fun get(): SelfDevScheduledTaskRunner = runner
        }
    )

    private fun task(
        triggerKind: String = SelfDevScheduledTask.TRIGGER_SCHEDULE,
        schedule: String = "0 8 * * *",
        enabled: Boolean = true,
        completionSourceTaskId: String = "",
        keepSessionActive: Boolean = false,
        prefillToolName: String = "",
        prefillToolArgs: String = "",
        useTodoContext: Boolean = false,
        triggerHandoffCheck: Boolean = false
    ) = SelfDevScheduledTask(
        id = "t1",
        title = "old title",
        prompt = "old prompt",
        sessionId = "s1",
        schedule = schedule,
        createdAt = 1L,
        nextRunAt = 123L,
        enabled = enabled,
        notifyMode = SelfDevScheduledTask.NOTIFY_ALWAYS,
        triggerKind = triggerKind,
        completionSourceTaskId = completionSourceTaskId,
        keepSessionActive = keepSessionActive,
        prefillToolName = prefillToolName,
        prefillToolArgs = prefillToolArgs,
        useTodoContext = useTodoContext,
        triggerHandoffCheck = triggerHandoffCheck
    )

    private fun context() = AgentContext(
        currentFile = null,
        selectedCode = null,
        projectRoot = "~/workspace",
        language = null,
        sessionId = "s1"
    )

    private fun stubTask(task: SelfDevScheduledTask): CapturingSlot<SelfDevScheduledTask> {
        val saved = slot<SelfDevScheduledTask>()
        coEvery { repository.get(task.id) } returns task
        coEvery { repository.save(capture(saved)) } returns true
        return saved
    }

    private suspend fun update(vararg fields: Pair<String, JsonElement>): ToolResult {
        val args = buildJsonObject {
            put("action", "update")
            put("id", "t1")
            fields.forEach { (key, value) -> put(key, value) }
        }
        return tool.executeWithContext(args, context())
    }

    @Test
    fun `update clears advanced fields with explicit false and empty strings`() = runBlocking {
        val stored = stubTask(
            task(
                triggerKind = SelfDevScheduledTask.TRIGGER_SCHEDULE,
                completionSourceTaskId = "source-1",
                keepSessionActive = true,
                prefillToolName = "read_file",
                prefillToolArgs = "{\"path\":\"~/workspace/a.md\"}",
                useTodoContext = true,
                triggerHandoffCheck = true
            )
        )
        val result = update(
            "triggerKind" to JsonPrimitive("schedule"),
            "completionSourceTaskId" to JsonPrimitive(""),
            "keepSessionActive" to JsonPrimitive(false),
            "prefillToolName" to JsonPrimitive(""),
            "prefillToolArgs" to JsonPrimitive(""),
            "useTodoContext" to JsonPrimitive(false),
            "triggerHandoffCheck" to JsonPrimitive(false),
            "schedule" to JsonPrimitive("*/30 * * * *"),
            "notifyMode" to JsonPrimitive("silent")
        )

        assertTrue(result is ToolResult.Success)
        val saved = stored.captured
        assertEquals(SelfDevScheduledTask.TRIGGER_SCHEDULE, saved.triggerKind)
        assertEquals("", saved.completionSourceTaskId)
        assertFalse(saved.keepSessionActive)
        assertEquals("", saved.prefillToolName)
        assertEquals("", saved.prefillToolArgs)
        assertFalse(saved.useTodoContext)
        assertFalse(saved.triggerHandoffCheck)
        assertEquals("*/30 * * * *", saved.schedule)
        assertEquals(SelfDevScheduledTask.NOTIFY_SILENT, saved.notifyMode)
        assertTrue(saved.nextRunAt > 0L)

        verify(exactly = 1) { scheduler.reconcile("t1") }
        verify(exactly = 0) { scheduler.cancel(any()) }

        val data = (result as ToolResult.Success).data.jsonObject
        assertEquals("schedule", data["triggerKind"]!!.jsonPrimitive.content)
        assertEquals("", data["completionSourceTaskId"]!!.jsonPrimitive.content)
        assertEquals(false, data["keepSessionActive"]!!.jsonPrimitive.boolean)
        assertEquals("", data["prefillToolName"]!!.jsonPrimitive.content)
        assertEquals("", data["prefillToolArgs"]!!.jsonPrimitive.content)
        assertEquals(false, data["useTodoContext"]!!.jsonPrimitive.boolean)
        assertEquals(false, data["triggerHandoffCheck"]!!.jsonPrimitive.boolean)
        assertEquals("*/30 * * * *", data["schedule"]!!.jsonPrimitive.content)
        assertEquals("silent", data["notifyMode"]!!.jsonPrimitive.content)
        assertEquals(saved.nextRunAt, data["nextRunAt"]!!.jsonPrimitive.content.toLong())
    }

    @Test
    fun `update preserves omitted advanced fields`() = runBlocking {
        val stored = stubTask(
            task(
                triggerKind = SelfDevScheduledTask.TRIGGER_SCHEDULE,
                completionSourceTaskId = "source-1",
                keepSessionActive = true,
                prefillToolName = "read_file",
                prefillToolArgs = "{\"path\":\"~/workspace/a.md\"}",
                useTodoContext = true,
                triggerHandoffCheck = true
            )
        )
        val result = update("title" to JsonPrimitive("new title"))

        assertTrue(result is ToolResult.Success)
        val saved = stored.captured
        assertEquals("new title", saved.title)
        assertEquals(SelfDevScheduledTask.TRIGGER_SCHEDULE, saved.triggerKind)
        assertEquals("source-1", saved.completionSourceTaskId)
        assertTrue(saved.keepSessionActive)
        assertEquals("read_file", saved.prefillToolName)
        assertEquals("{\"path\":\"~/workspace/a.md\"}", saved.prefillToolArgs)
        assertTrue(saved.useTodoContext)
        assertTrue(saved.triggerHandoffCheck)
        assertTrue(saved.nextRunAt > 0L)
        verify(exactly = 1) { scheduler.reconcile("t1") }
    }

    @Test
    fun `update switching to completion validates source resets next run and cancels timer`() = runBlocking {
        val stored = stubTask(task(triggerKind = SelfDevScheduledTask.TRIGGER_SCHEDULE))
        val result = update(
            "triggerKind" to JsonPrimitive(SelfDevScheduledTask.TRIGGER_COMPLETION),
            "completionSourceTaskId" to JsonPrimitive("source-task")
        )

        assertTrue(result is ToolResult.Success)
        val saved = stored.captured
        assertEquals(SelfDevScheduledTask.TRIGGER_COMPLETION, saved.triggerKind)
        assertEquals("source-task", saved.completionSourceTaskId)
        assertEquals(0L, saved.nextRunAt)
        verify(exactly = 0) { scheduler.schedule(any()) }
        verify(exactly = 1) { scheduler.reconcile("t1") }

        val data = (result as ToolResult.Success).data.jsonObject
        assertEquals("completion", data["triggerKind"]!!.jsonPrimitive.content)
        assertEquals("source-task", data["completionSourceTaskId"]!!.jsonPrimitive.content)
        assertEquals("0", data["nextRunAt"]!!.jsonPrimitive.content)
    }

    @Test
    fun `update completion without source returns invalid args`() = runBlocking {
        coEvery { repository.get("t1") } returns task(triggerKind = SelfDevScheduledTask.TRIGGER_SCHEDULE)
        coEvery { repository.save(any()) } returns true
        val result = update(
            "triggerKind" to JsonPrimitive(SelfDevScheduledTask.TRIGGER_COMPLETION)
        )

        assertTrue(result is ToolResult.Error)
        assertEquals("INVALID_ARGS", (result as ToolResult.Error).code)
        coVerify(exactly = 0) { repository.save(any()) }
        verify(exactly = 0) { scheduler.schedule(any()) }
        verify(exactly = 0) { scheduler.cancel(any()) }
    }

    @Test
    fun `update completion task does not validate stale schedule`() = runBlocking {
        val stored = stubTask(
            task(
                triggerKind = SelfDevScheduledTask.TRIGGER_COMPLETION,
                schedule = "at 2000-01-01 00:00",
                completionSourceTaskId = "source-1",
                keepSessionActive = true
            )
        )
        val result = update("title" to JsonPrimitive("renamed"))

        assertTrue(result is ToolResult.Success)
        val saved = stored.captured
        assertEquals("renamed", saved.title)
        assertEquals("source-1", saved.completionSourceTaskId)
        assertTrue(saved.keepSessionActive)
        assertEquals(0L, saved.nextRunAt)
        verify(exactly = 0) { scheduler.schedule(any()) }
        verify(exactly = 1) { scheduler.reconcile("t1") }
    }

    @Test
    fun `update completing task to schedule validates schedule and schedules timer`() = runBlocking {
        val stored = stubTask(
            task(
                triggerKind = SelfDevScheduledTask.TRIGGER_COMPLETION,
                schedule = "",
                completionSourceTaskId = "source-1"
            )
        )
        val result = update(
            "triggerKind" to JsonPrimitive(SelfDevScheduledTask.TRIGGER_SCHEDULE),
            "schedule" to JsonPrimitive("every-invalid")
        )

        assertTrue(result is ToolResult.Error)
        assertEquals("INVALID_SCHEDULE", (result as ToolResult.Error).code)
        coVerify(exactly = 0) { repository.save(any()) }

        val ok = update(
            "triggerKind" to JsonPrimitive(SelfDevScheduledTask.TRIGGER_SCHEDULE),
            "schedule" to JsonPrimitive("in 30m")
        )
        assertTrue(ok is ToolResult.Success)
        val saved = stored.captured
        assertEquals(SelfDevScheduledTask.TRIGGER_SCHEDULE, saved.triggerKind)
        assertEquals("in 30m", saved.schedule)
        assertNotNull(saved.nextRunAt.takeIf { it > 0L })
        verify(exactly = 1) { scheduler.reconcile("t1") }
    }

    @Test
    fun `toggle completion task enables without schedule and cancels timer`() = runBlocking {
        val stored = stubTask(
            task(
                triggerKind = SelfDevScheduledTask.TRIGGER_COMPLETION,
                schedule = "at 2000-01-01 00:00",
                enabled = false,
                completionSourceTaskId = "source-1"
            )
        )
        val result = tool.executeWithContext(
            buildJsonObject {
                put("action", "toggle")
                put("id", "t1")
                put("enabled", true)
            },
            context()
        )

        assertTrue(result is ToolResult.Success)
        val saved = stored.captured
        assertTrue(saved.enabled)
        assertEquals(0L, saved.nextRunAt)
        verify(exactly = 0) { scheduler.schedule(any()) }
        verify(exactly = 1) { scheduler.reconcile("t1") }
    }

    @Test
    fun `update disabled schedule task cancels stale timer`() = runBlocking {
        val stored = stubTask(task(enabled = false))
        val result = update("title" to JsonPrimitive("still off"))

        assertTrue(result is ToolResult.Success)
        val saved = stored.captured
        assertFalse(saved.enabled)
        verify(exactly = 0) { scheduler.schedule(any()) }
        verify(exactly = 1) { scheduler.reconcile("t1") }
    }
}
