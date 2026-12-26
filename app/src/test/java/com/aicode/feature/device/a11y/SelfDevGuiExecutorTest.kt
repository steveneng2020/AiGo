package com.aicode.feature.device.a11y

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import kotlinx.coroutines.test.runTest

/**
 * 闭环状态机单测：actor / verifier 全部注入 fake，不依赖无障碍服务与真机。
 */
class SelfDevGuiExecutorTest {

    private val nodeAnchor = GuiAnchor(resourceId = "com.app:id/btn", text = "确定")
    private val coordAnchor = GuiAnchor(x = 100f, y = 200f)

    private class FakeActor(private val handler: (GuiAction, GuiAnchor) -> Boolean) : GuiActor {
        val calls = mutableListOf<Pair<GuiAction, GuiAnchor>>()

        override suspend fun act(action: GuiAction, anchor: GuiAnchor): Boolean {
            calls += action to anchor
            return handler(action, anchor)
        }
    }

    @Test
    fun `一次成功即返回且只尝试首个锚点`() = runTest {
        val actor = FakeActor { _, _ -> true }
        val executor = SelfDevGuiExecutor(actor = actor)
        val action = GuiAction.Click(listOf(nodeAnchor, coordAnchor))

        val outcome = executor.execute(action, verify = { true })

        assertTrue(outcome.isSuccess)
        assertEquals(nodeAnchor, (outcome as GuiOutcome.Success).anchor)
        assertEquals(1, outcome.attempts.size)
        assertEquals(1, actor.calls.size)
        assertEquals(action, actor.calls.single().first)
        assertTrue(outcome.attempts.single().verified)
    }

    @Test
    fun `失败重试换锚点且语义锚点优先于坐标`() = runTest {
        // 调用方故意把坐标放在前面，状态机仍应先试语义锚点、失败后换坐标。
        val actor = FakeActor { _, anchor -> anchor == coordAnchor }
        val executor = SelfDevGuiExecutor(actor = actor)
        val action = GuiAction.Click(listOf(coordAnchor, nodeAnchor))

        val outcome = executor.execute(action, verify = { true })

        assertTrue(outcome.isSuccess)
        assertEquals(coordAnchor, (outcome as GuiOutcome.Success).anchor)
        assertEquals(listOf(nodeAnchor, coordAnchor), actor.calls.map { it.second })
        assertEquals(2, outcome.attempts.size)
        assertFalse(outcome.attempts[0].acted)
        assertEquals("act_failed", outcome.attempts[0].reason)
        assertTrue(outcome.attempts[1].verified)
    }

    @Test
    fun `verify 不变判失败并超限返回证据`() = runTest {
        val actor = FakeActor { _, _ -> true }
        var hashCalls = 0
        val executor = SelfDevGuiExecutor(
            actor = actor,
            maxAttempts = 3,
            captureScreenshotHash = { hashCalls++; "fakehash0123456789abcdef" },
        )
        val action = GuiAction.Click(listOf(nodeAnchor, coordAnchor))

        val outcome = executor.execute(action, verify = { false })

        assertFalse(outcome.isSuccess)
        val failure = outcome as GuiOutcome.Failure
        assertEquals("verify_unchanged", failure.reason)
        assertEquals(3, failure.attempts.size)
        assertTrue(failure.attempts.all { it.acted && !it.verified })
        assertEquals(listOf(nodeAnchor, coordAnchor), failure.candidates)
        assertEquals("fakehash0123456789abcdef", failure.screenshotHash)
        assertEquals(1, hashCalls)
        assertEquals(3, actor.calls.size)
        assertTrue(failure.describe().contains("截图hash=fakehash01234567"))
    }

    @Test
    fun `act 全失败超限返回候选与尝试证据`() = runTest {
        val actor = FakeActor { _, _ -> false }
        val executor = SelfDevGuiExecutor(
            actor = actor,
            maxAttempts = 2,
            captureScreenshotHash = { "hash" },
        )

        val outcome = executor.execute(GuiAction.Click(listOf(nodeAnchor, coordAnchor)), verify = { true })

        val failure = outcome as GuiOutcome.Failure
        assertEquals("act_failed", failure.reason)
        assertEquals(2, failure.attempts.size)
        assertEquals(listOf(nodeAnchor, coordAnchor), failure.attempts.map { it.anchor })
        assertTrue(failure.attempts.none { it.acted || it.verified })
        assertEquals("hash", failure.screenshotHash)
    }

    @Test
    fun `锚点用尽后重复最后一个锚点直到超限`() = runTest {
        val actor = FakeActor { _, _ -> true }
        val executor = SelfDevGuiExecutor(actor = actor, maxAttempts = 3)

        val outcome = executor.execute(GuiAction.Click(listOf(coordAnchor)), verify = { false })

        val failure = outcome as GuiOutcome.Failure
        assertEquals(3, failure.attempts.size)
        assertTrue(failure.attempts.all { it.anchor == coordAnchor })
    }

    @Test
    fun `verify 首次不变第二次变化则重试成功`() = runTest {
        val actor = FakeActor { _, _ -> true }
        var verifyCalls = 0
        val executor = SelfDevGuiExecutor(actor = actor)

        val outcome = executor.execute(GuiAction.Click(listOf(nodeAnchor))) {
            verifyCalls++
            verifyCalls >= 2
        }

        assertTrue(outcome.isSuccess)
        assertEquals(2, outcome.attempts.size)
        assertEquals("verify_unchanged", outcome.attempts[0].reason)
        assertEquals("ok", outcome.attempts[1].reason)
    }

    @Test
    fun `actor 抛异常记为 act_error 并继续重试`() = runTest {
        var calls = 0
        val actor = FakeActor { _, _ ->
            calls++
            if (calls == 1) throw IllegalStateException("gesture rejected")
            true
        }
        val executor = SelfDevGuiExecutor(actor = actor)

        val outcome = executor.execute(GuiAction.Click(listOf(nodeAnchor, coordAnchor)), verify = { true })

        assertTrue(outcome.isSuccess)
        assertEquals("act_error:gesture rejected", outcome.attempts[0].reason)
        assertEquals(2, outcome.attempts.size)
    }

    @Test
    fun `verify 抛异常记为 verify_error`() = runTest {
        val executor = SelfDevGuiExecutor(actor = FakeActor { _, _ -> true }, maxAttempts = 1)

        val outcome = executor.execute(GuiAction.Click(listOf(nodeAnchor))) {
            throw IllegalStateException("dump failed")
        }

        val failure = outcome as GuiOutcome.Failure
        assertEquals("verify_error:dump failed", failure.reason)
        assertTrue(failure.attempts.single().acted)
        assertNull(failure.screenshotHash)
    }

    @Test
    fun `截图哈希采集失败不影响失败证据返回`() = runTest {
        val executor = SelfDevGuiExecutor(
            actor = FakeActor { _, _ -> true },
            maxAttempts = 1,
            captureScreenshotHash = { throw IllegalStateException("no screenshot") },
        )

        val outcome = executor.execute(GuiAction.Click(listOf(nodeAnchor)), verify = { false })

        val failure = outcome as GuiOutcome.Failure
        assertNull(failure.screenshotHash)
        assertEquals("verify_unchanged", failure.reason)
    }

    @Test
    fun `空锚点列表直接拒绝`() = runTest {
        val executor = SelfDevGuiExecutor(actor = FakeActor { _, _ -> true })
        try {
            executor.execute(GuiAction.Click(emptyList()), verify = { true })
            fail("空锚点应当抛出 IllegalArgumentException")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("锚点"))
        }
    }

    @Test
    fun `快照节点树变化即判生效`() {
        val before = GuiSnapshot(tree = "旧界面", pixels = null, screenshotHash = null)
        assertTrue(before.changedTo(GuiSnapshot(tree = "新界面", pixels = null, screenshotHash = null)))
        assertFalse(before.changedTo(GuiSnapshot(tree = "旧界面", pixels = null, screenshotHash = null)))
    }

    @Test
    fun `快照像素差低于阈值视为噪声不判生效`() {
        val base = IntArray(1024) { 0xFF808080.toInt() }
        val noisy = base.copyOf().also { px -> repeat(5) { px[it] = 0xFF000000.toInt() } }
        val changed = base.copyOf().also { px -> repeat(40) { px[it] = 0xFF000000.toInt() } }
        val before = GuiSnapshot(tree = "t", pixels = base, screenshotHash = null)

        assertFalse(before.changedTo(GuiSnapshot(tree = "t", pixels = noisy, screenshotHash = null)))
        assertTrue(before.changedTo(GuiSnapshot(tree = "t", pixels = changed, screenshotHash = null)))
    }
}