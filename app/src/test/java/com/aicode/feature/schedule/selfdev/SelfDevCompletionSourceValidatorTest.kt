package com.aicode.feature.schedule.selfdev

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SelfDevCompletionSourceValidatorTest {

    private fun task(
        id: String,
        sessionId: String = "s1",
        sourceId: String = ""
    ) = SelfDevScheduledTask(
        id = id,
        title = id,
        prompt = "继续",
        sessionId = sessionId,
        schedule = "",
        createdAt = 1L,
        triggerKind = if (sourceId.isBlank()) SelfDevScheduledTask.TRIGGER_SCHEDULE
        else SelfDevScheduledTask.TRIGGER_COMPLETION,
        completionSourceTaskId = sourceId
    )

    @Test
    fun `missing source is rejected`() {
        assertEquals(
            "源任务不存在：missing",
            SelfDevCompletionSourceValidator.validate(emptyList(), "missing", "s1")
        )
    }

    @Test
    fun `self source is rejected`() {
        assertNotNull(
            SelfDevCompletionSourceValidator.validate(
                listOf(task("a")),
                sourceId = "a",
                sessionId = "s1",
                selfId = "a"
            )
        )
    }

    @Test
    fun `cross session source is rejected`() {
        assertEquals(
            "源任务必须与当前任务属于同一会话",
            SelfDevCompletionSourceValidator.validate(
                listOf(task("a", sessionId = "s2")),
                sourceId = "a",
                sessionId = "s1"
            )
        )
    }

    @Test
    fun `cycle is rejected`() {
        val tasks = listOf(
            task("a", sourceId = "b"),
            task("b", sourceId = "a")
        )
        assertEquals(
            "源任务存在循环依赖",
            SelfDevCompletionSourceValidator.validate(tasks, "a", "s1", selfId = "c")
        )
    }

    @Test
    fun `same session acyclic source is accepted`() {
        assertNull(
            SelfDevCompletionSourceValidator.validate(
                listOf(task("a")),
                sourceId = "a",
                sessionId = "s1",
                selfId = "b"
            )
        )
    }
}