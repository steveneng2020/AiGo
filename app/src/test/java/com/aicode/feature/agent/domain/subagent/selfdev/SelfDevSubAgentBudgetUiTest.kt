package com.aicode.feature.agent.domain.subagent.selfdev

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevSubAgentBudgetUiTest {

    @Test
    fun formatBudgetTokens_abbreviatesThousandAndKeepsWholeUnitsShort() {
        assertEquals("999", formatBudgetTokens(999))
        assertEquals("1.2k", formatBudgetTokens(1_200))
        assertEquals("4k", formatBudgetTokens(4_000))
        assertEquals("1M", formatBudgetTokens(1_000_000))
        assertEquals("0", formatBudgetTokens(-5))
    }

    @Test
    fun tokenBudgetLine_coversNormalNearAndExhausted() {
        assertEquals("Token 预算：1.2k / 4k", formatTokenBudgetLine(1_200, 4_000))
        assertEquals("Token 预算即将耗尽：3.2k / 4k", formatTokenBudgetLine(3_200, 4_000))
        assertEquals("Token 预算已耗尽：4.5k / 4k", formatTokenBudgetLine(4_500, 4_000))
        assertNull(formatTokenBudgetLine(100, 0))
    }

    @Test
    fun timeBudgetLine_coversNormalNearAndExhausted() {
        assertEquals("时间预算：剩 3 分钟 / 共 10 分钟", formatTimeBudgetLine(180, 600))
        assertEquals("时间预算即将耗尽：剩 2 分钟 / 共 10 分钟", formatTimeBudgetLine(120, 600))
        assertEquals("时间预算已耗尽：共 10 分钟", formatTimeBudgetLine(0, 600))
        assertEquals("时间预算即将耗尽：剩 1 分钟 / 共 10 分钟", formatTimeBudgetLine(1, 600))
        assertNull(formatTimeBudgetLine(100, 0))
    }

    @Test
    fun buildBudgetUi_joinsExistingLinesAndNormalLevel() {
        val snapshot = SelfDevSubAgentBudgetSnapshot(
            subSessionId = "sub",
            parentSessionId = "parent",
            usedTokens = 1_200,
            tokenLimit = 4_000,
            timeLimitSeconds = 600,
            remainingSeconds = 180,
            nearExhausted = false,
            exhausted = false
        )

        val ui = buildSelfDevSubAgentBudgetUi(snapshot)

        assertEquals(
            "Token 预算：1.2k / 4k · 时间预算：剩 3 分钟 / 共 10 分钟",
            ui?.summary
        )
        assertEquals(SelfDevSubAgentBudgetLevel.NORMAL, ui?.level)
    }

    @Test
    fun buildBudgetUi_marksNearExhaustedAndExhausted() {
        val near = SelfDevSubAgentBudgetSnapshot(
            subSessionId = "sub",
            parentSessionId = "parent",
            usedTokens = 3_200,
            tokenLimit = 4_000,
            timeLimitSeconds = 600,
            remainingSeconds = 120,
            nearExhausted = true,
            exhausted = false
        )
        val nearUi = buildSelfDevSubAgentBudgetUi(near)
        assertEquals(SelfDevSubAgentBudgetLevel.NEAR_EXHAUSTED, nearUi?.level)
        assertTrue(nearUi!!.summary.contains("即将耗尽"))

        val exhausted = SelfDevSubAgentBudgetSnapshot(
            subSessionId = "sub",
            parentSessionId = "parent",
            usedTokens = 4_500,
            tokenLimit = 4_000,
            timeLimitSeconds = 600,
            remainingSeconds = 0,
            nearExhausted = false,
            exhausted = true
        )
        val exhaustedUi = buildSelfDevSubAgentBudgetUi(exhausted)
        assertEquals(SelfDevSubAgentBudgetLevel.EXHAUSTED, exhaustedUi?.level)
        assertTrue(exhaustedUi!!.summary.contains("Token 预算已耗尽"))
        assertTrue(exhaustedUi.summary.contains("时间预算已耗尽"))
    }

    @Test
    fun buildBudgetUi_onlyShowsConfiguredBudgetTypes() {
        val tokenOnly = SelfDevSubAgentBudgetSnapshot(
            subSessionId = "sub",
            parentSessionId = "parent",
            usedTokens = 500,
            tokenLimit = 1_000,
            timeLimitSeconds = 0,
            remainingSeconds = 0,
            nearExhausted = false,
            exhausted = false
        )
        assertEquals("Token 预算：500 / 1k", buildSelfDevSubAgentBudgetUi(tokenOnly)?.summary)

        val timeOnly = tokenOnly.copy(tokenLimit = 0, timeLimitSeconds = 300, remainingSeconds = 300)
        assertEquals("时间预算：剩 5 分钟 / 共 5 分钟", buildSelfDevSubAgentBudgetUi(timeOnly)?.summary)

        val none = tokenOnly.copy(tokenLimit = 0)
        assertNull(buildSelfDevSubAgentBudgetUi(none))
    }

    @Test
    fun snapshotBuilder_computesRemainingAndFlags() {
        val now = 100_000L
        val normal = buildSelfDevSubAgentBudgetSnapshot(
            subSessionId = "sub",
            parentSessionId = "parent",
            usedTokens = 500,
            tokenLimit = 1_000,
            timeLimitSeconds = 600,
            deadlineAt = now + 180_000,
            now = now
        )
        assertEquals(180L, normal.remainingSeconds)
        assertFalse(normal.nearExhausted)
        assertFalse(normal.exhausted)
        assertTrue(normal.hasBudget)
        assertTrue(normal.hasTokenBudget)

        val near = buildSelfDevSubAgentBudgetSnapshot(
            subSessionId = "sub",
            parentSessionId = "parent",
            usedTokens = 800,
            tokenLimit = 1_000,
            timeLimitSeconds = 600,
            deadlineAt = now + 590_000,
            now = now
        )
        assertEquals(590L, near.remainingSeconds)
        assertTrue(near.nearExhausted)
        assertFalse(near.exhausted)

        val exhausted = buildSelfDevSubAgentBudgetSnapshot(
            subSessionId = "sub",
            parentSessionId = "parent",
            usedTokens = 1_000,
            tokenLimit = 1_000,
            timeLimitSeconds = 600,
            deadlineAt = now + 100_000,
            now = now
        )
        assertTrue(exhausted.exhausted)
        assertFalse(exhausted.nearExhausted)
    }
}
