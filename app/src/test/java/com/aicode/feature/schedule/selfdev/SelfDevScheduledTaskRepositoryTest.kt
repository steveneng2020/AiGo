package com.aicode.feature.schedule.selfdev

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SelfDevScheduledTaskRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val context = mockk<Context>()
    private val hold = SelfDevScheduledSessionHold()

    private fun repository(dir: File = tempFolder.root): SelfDevScheduledTaskRepository {
        every { context.filesDir } returns dir
        return SelfDevScheduledTaskRepository(context, hold)
    }

    private fun task(sessionId: String = "s1", keepSessionActive: Boolean = true) =
        SelfDevScheduledTask(
            id = "task-$sessionId",
            title = "定时任务",
            prompt = "继续",
            sessionId = sessionId,
            schedule = "0 8 * * *",
            createdAt = 1L,
            keepSessionActive = keepSessionActive
        )

    @Test
    fun `读取失败不固化空列表 也不允许覆盖原文件`() = runTest {
        val file = File(tempFolder.root, "scheduled_tasks.json")
        file.writeText("{broken")
        val repository = repository()

        assertTrue(repository.load().isEmpty())
        assertNotNull(repository.lastError)

        assertFalse(repository.save(task()))
        assertFalse(repository.create(
            title = "新任务",
            prompt = "继续",
            sessionId = "s1",
            schedule = "0 8 * * *"
        ) != null)
        assertEquals("{broken", file.readText())
    }

    @Test
    fun `写入失败不更新内存与持有集合`() = runTest {
        val missingDir = File(tempFolder.root, "missing")
        val repository = repository(missingDir)

        assertFalse(repository.save(task()))
        assertTrue(repository.tasks.value.isEmpty())
        assertFalse(hold.isHeld("s1"))
        assertNotNull(repository.lastError)
    }

    @Test
    fun `更新任务期间任务被删除时不会重新创建`() = runTest {
        val repository = repository()
        val existing = task()
        assertTrue(repository.save(existing))
        assertTrue(repository.delete(existing.id))

        assertEquals(null, repository.updateExisting(existing.id) { it.copy(prompt = "旧 worker 结果") })
        assertTrue(repository.load().isEmpty())
        assertFalse(hold.isHeld(existing.sessionId))
    }

    @Test
    fun `更新运行结果以锁内最新用户编辑为基准`() = runTest {
        val repository = repository()
        val original = task()
        assertTrue(repository.save(original))
        val edited = original.copy(prompt = "用户编辑", enabled = false, schedule = "0 9 * * *")
        assertTrue(repository.save(edited))

        val updated = repository.updateExisting(original.id) { current ->
            current.copy(lastStatus = "success", lastResult = "done")
        }

        assertEquals("用户编辑", updated?.prompt)
        assertEquals("0 9 * * *", updated?.schedule)
        assertFalse(updated?.enabled ?: true)
        assertEquals("success", updated?.lastStatus)
        assertEquals("done", updated?.lastResult)
    }

    @Test
    fun `写入成功后同步内存与持有集合`() = runTest {
        val repository = repository()

        assertTrue(repository.save(task()))
        assertEquals(listOf("task-s1"), repository.tasks.value.map { it.id })
        assertTrue(hold.isHeld("s1"))
    }
}