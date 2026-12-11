package com.aicode.feature.handoff.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 交接触发条件。
 *
 * 这段逻辑难在多个条件互相牵制（开关、阈值、snooze 水位、已交接标记），
 * 手点验证容易只覆盖「会弹」和「不弹」两种，漏掉 snooze 重提醒的边界。
 */
class HandoffTriggerTest {

    private val trigger = HandoffTrigger()

    private val threshold = 60_000_000L

    private fun prompt(
        enabled: Boolean = true,
        tokens: Long = 60_000_000L,
        snoozeUntil: Long = 0L,
        handedOff: Boolean = false,
    ) = trigger.shouldPrompt(
        enabled = enabled,
        totalInputTokens = tokens,
        threshold = threshold,
        snoozeUntil = snoozeUntil,
        alreadyHandedOff = handedOff,
    )

    @Test
    fun `关闭时不提示`() {
        assertFalse(prompt(enabled = false, tokens = threshold * 2))
    }

    @Test
    fun `未达阈值不提示`() {
        assertFalse(prompt(tokens = threshold - 1))
    }

    @Test
    fun `刚好达到阈值即提示`() {
        assertTrue(prompt(tokens = threshold))
    }

    @Test
    fun `已交接过不再提示`() {
        assertTrue(prompt(tokens = threshold))
        assertFalse(prompt(tokens = threshold * 3, handedOff = true))
    }

    @Test
    fun `点过不再提醒后立刻不提示`() {
        // 用户刚在阈值处点了「不再提醒」
        assertFalse(prompt(tokens = threshold, snoozeUntil = threshold))
    }

    @Test
    fun `不再提醒后涨幅不足两成仍不提示`() {
        // 阈值 60M，重新提醒线是 60M * 1.2 = 72M
        assertFalse(prompt(tokens = 71_000_000, snoozeUntil = threshold))
    }

    @Test
    fun `不再提醒后涨过重新提醒线才提示`() {
        assertTrue(prompt(tokens = 72_000_000, snoozeUntil = threshold))
    }

    @Test
    fun `重新提醒线从 snooze 水位再涨两成`() {
        // 用户在 100M 处点了不再提醒：新的提醒线是 100M + 60M*0.2 = 112M，
        // 而不是「阈值 72M」或「水位刚到就提醒」。
        assertFalse(prompt(tokens = 111_999_999, snoozeUntil = 100_000_000))
        assertTrue(prompt(tokens = 112_000_000, snoozeUntil = 100_000_000))
    }

    @Test
    fun `snoozeUntil 为零表示没点过`() {
        assertTrue(prompt(tokens = threshold, snoozeUntil = 0))
    }
}
