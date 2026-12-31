package com.aicode.feature.plugin.selfdev

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevPluginConfirmTrackerTest {

    @Test
    fun confirmationSkipsUntilTtlBoundaryThenExpires() {
        var now = 1_000L
        val tracker = SelfDevPluginConfirmTracker(clock = { now })
        val key = SelfDevPluginConfirmTracker.key("demo", "1.0.0", "https://github.com/acme/demo")

        assertFalse(tracker.shouldSkipConfirmation(key))
        assertTrue(tracker.isExpired(key))

        tracker.recordConfirmed(key)
        assertTrue(tracker.shouldSkipConfirmation(key))
        assertFalse(tracker.isExpired(key))

        now += 29_999L
        assertTrue(tracker.shouldSkipConfirmation(key))

        now += 1L
        assertFalse(tracker.shouldSkipConfirmation(key))
        assertTrue(tracker.isExpired(key))
    }

    @Test
    fun differentPluginVersionIdOrRepositoryDoNotShareConfirmation() {
        val now = 5_000L
        val tracker = SelfDevPluginConfirmTracker(clock = { now })
        val confirmed = SelfDevPluginConfirmTracker.key("demo", "1.0.0", "https://github.com/acme/demo")
        tracker.recordConfirmed(confirmed)

        assertTrue(tracker.shouldSkipConfirmation(confirmed))
        assertFalse(tracker.shouldSkipConfirmation(SelfDevPluginConfirmTracker.key("demo", "1.1.0", "https://github.com/acme/demo")))
        assertFalse(tracker.shouldSkipConfirmation(SelfDevPluginConfirmTracker.key("demo", "1.0.0", "https://github.com/acme/other")))
        assertFalse(tracker.shouldSkipConfirmation(SelfDevPluginConfirmTracker.key("other", "1.0.0", "https://github.com/acme/demo")))
    }

    @Test
    fun recordingAgainRefreshesTimestampFromThatPoint() {
        var now = 0L
        val tracker = SelfDevPluginConfirmTracker(clock = { now })
        val key = SelfDevPluginConfirmTracker.key("demo", "1.0.0", "https://github.com/acme/demo")
        tracker.recordConfirmed(key)

        now = 20_000L
        tracker.recordConfirmed(key)
        now = 49_999L
        assertTrue(tracker.shouldSkipConfirmation(key))

        now = 50_000L
        assertFalse(tracker.shouldSkipConfirmation(key))
    }

    @Test
    fun clockMovingBackwardsIsTreatedAsExpired() {
        var now = 10_000L
        val tracker = SelfDevPluginConfirmTracker(clock = { now })
        val key = SelfDevPluginConfirmTracker.key("demo", "1.0.0", "https://github.com/acme/demo")
        tracker.recordConfirmed(key)

        now = 9_999L
        assertFalse(tracker.shouldSkipConfirmation(key))
        assertTrue(tracker.isExpired(key))
    }

    @Test
    fun keyNormalizesRepositoryAliases() {
        assertEquals(
            SelfDevPluginConfirmTracker.key("demo", "1.0.0", "https://github.com/acme/demo.git/"),
            SelfDevPluginConfirmTracker.key("demo", "1.0.0", "acme/demo")
        )
    }
}
