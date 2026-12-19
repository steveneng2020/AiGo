package com.aicode.feature.schedule.selfdev

import com.aicode.feature.agent.domain.model.TodoItem
import com.aicode.feature.agent.domain.model.TodoStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevScheduledTaskLinkageTest {

    @Test
    fun `appendTodoContext lists open todos and skips completed`() {
        val todos = listOf(
            TodoItem(id = "1", sessionId = "s", subject = "写测试", status = TodoStatus.IN_PROGRESS, createdAt = 1, updatedAt = 1),
            TodoItem(id = "2", sessionId = "s", subject = "已完成", status = TodoStatus.COMPLETED, createdAt = 1, updatedAt = 1),
            TodoItem(id = "3", sessionId = "s", subject = "发版", description = "注意版本号", status = TodoStatus.PENDING, createdAt = 1, updatedAt = 1)
        )
        val prompt = SelfDevScheduledTaskLinkage.appendTodoContext("继续推进", todos)
        assertTrue(prompt.contains("继续推进"))
        assertTrue(prompt.contains("[进行中] 写测试"))
        assertTrue(prompt.contains("[待办] 发版 — 注意版本号"))
        assertFalse(prompt.contains("已完成"))

        assertEquals("继续推进", SelfDevScheduledTaskLinkage.appendTodoContext("继续推进", emptyList()))
    }
}
