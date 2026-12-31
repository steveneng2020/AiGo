package com.aicode.feature.settings.presentation.component
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevSecretTapCounterTest {
    @Test
    fun `six quick taps trigger once and reset`() {
        val counter = SelfDevSecretTapCounter(requiredTaps = 6, maxGapMs = 2_000L)
        assertFalse(counter.onTap(0L))
        assertFalse(counter.onTap(500L))
        assertFalse(counter.onTap(1_000L))
        assertFalse(counter.onTap(1_500L))
        assertFalse(counter.onTap(2_000L))
        assertTrue(counter.onTap(2_500L))
        assertFalse(counter.onTap(3_000L))
    }

    @Test
    fun `gap over window resets progress`() {
        val counter = SelfDevSecretTapCounter(requiredTaps = 6, maxGapMs = 2_000L)
        repeat(5) { assertFalse(counter.onTap(it * 100L)) }
        assertFalse(counter.onTap(3_000L))
        repeat(4) { assertFalse(counter.onTap(3_100L + it * 100L)) }
        assertTrue(counter.onTap(3_600L))
    }
}
