package com.aicode.feature.plugin.presentation

import com.aicode.feature.plugin.domain.PluginError
import com.aicode.feature.plugin.domain.PluginErrorCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginBatchQueueTest {

    @Test
    fun keepsSelectionOrderAndNeverPreviewsAhead() {
        val queue = PluginBatchQueue(listOf("a", "b", "c"))

        assertEquals("a", queue.currentItem)
        assertEquals(PluginBatchStep.PREVIEW, queue.step)

        queue.previewSucceeded(requiresConfirmation = false)
        assertEquals(PluginBatchStep.INSTALL, queue.step)
        assertEquals("a", queue.currentItem)
        assertEquals(0, queue.currentIndex)
        assertEquals(0, queue.results.size)

        queue.installSucceeded()
        assertEquals(PluginBatchStep.PREVIEW, queue.step)
        assertEquals("b", queue.currentItem)
        assertEquals(1, queue.currentIndex)
        assertEquals(listOf("a"), queue.results.map { it.item })
        assertEquals(PluginBatchOutcome.INSTALLED, queue.results.single().outcome)
    }

    @Test
    fun previewFailureRecordsFailureAndContinuesWithNextItem() {
        val queue = PluginBatchQueue(listOf("a", "b"))
        val error = PluginError(PluginErrorCode.ARCHIVE_UNREADABLE)

        queue.previewFailed(error)

        assertEquals(PluginBatchStep.PREVIEW, queue.step)
        assertEquals("b", queue.currentItem)
        assertEquals(PluginBatchOutcome.FAILED, queue.results.single().outcome)
        assertEquals(error, queue.results.single().error)
    }

    @Test
    fun waitingForConfirmationPausesWithoutRequestingNextPreview() {
        val queue = PluginBatchQueue(listOf("a", "b"))

        queue.previewSucceeded(requiresConfirmation = true)

        assertEquals(PluginBatchStep.AWAITING_CONFIRMATION, queue.step)
        assertEquals("a", queue.currentItem)
        assertEquals(0, queue.currentIndex)
        assertEquals(0, queue.results.size)

        assertTrue(queue.confirmCurrent())
        assertEquals(PluginBatchStep.INSTALL, queue.step)
        assertEquals("a", queue.currentItem)
        assertEquals(0, queue.currentIndex)

        queue.installSucceeded()
        assertEquals(PluginBatchStep.PREVIEW, queue.step)
        assertEquals("b", queue.currentItem)
        assertEquals(1, queue.currentIndex)
    }

    @Test
    fun skipCurrentInConfirmationAdvancesWithoutInstalling() {
        val queue = PluginBatchQueue(listOf("a", "b"))
        queue.previewSucceeded(requiresConfirmation = true)

        assertTrue(queue.skipCurrent())

        assertEquals(PluginBatchStep.PREVIEW, queue.step)
        assertEquals("b", queue.currentItem)
        assertEquals(PluginBatchOutcome.SKIPPED, queue.results.single().outcome)
        assertEquals(PluginBatchSkipReason.USER_SKIPPED, queue.results.single().skipReason)
    }

    @Test
    fun stopInConfirmationSkipsCurrentAndRemaining() {
        val queue = PluginBatchQueue(listOf("a", "b", "c"))
        queue.previewSucceeded(requiresConfirmation = true)

        assertTrue(queue.requestStop())

        assertTrue(queue.isFinished)
        assertEquals(PluginBatchStep.FINISHED, queue.step)
        assertEquals(3, queue.results.size)
        assertTrue(queue.results.all { it.outcome == PluginBatchOutcome.SKIPPED })
        assertTrue(queue.results.all { it.skipReason == PluginBatchSkipReason.STOPPED })
    }

    @Test
    fun stopDuringInstallWaitsForCurrentTransactionThenStopsRemaining() {
        val queue = PluginBatchQueue(listOf("a", "b", "c"))
        queue.previewSucceeded(requiresConfirmation = false)

        assertTrue(queue.requestStop())
        assertEquals(PluginBatchStep.INSTALL, queue.step)
        assertFalse(queue.isFinished)
        assertEquals("a", queue.currentItem)

        queue.installSucceeded()

        assertTrue(queue.isFinished)
        assertEquals(PluginBatchOutcome.INSTALLED, queue.results.first().outcome)
        assertEquals("a", queue.results.first().item)
        assertEquals(
            listOf(PluginBatchOutcome.SKIPPED, PluginBatchOutcome.SKIPPED),
            queue.results.drop(1).map { it.outcome }
        )
        assertTrue(queue.results.drop(1).all { it.skipReason == PluginBatchSkipReason.STOPPED })
    }

    @Test
    fun installFailureDuringStopStillRecordsFailureThenStopsRemaining() {
        val queue = PluginBatchQueue(listOf("a", "b"))
        queue.previewSucceeded(requiresConfirmation = false)
        queue.requestStop()
        val error = PluginError(PluginErrorCode.STORAGE_FAILED)

        queue.installFailed(error)

        assertTrue(queue.isFinished)
        assertEquals(PluginBatchOutcome.FAILED, queue.results.first().outcome)
        assertEquals(error, queue.results.first().error)
        assertEquals(PluginBatchOutcome.SKIPPED, queue.results.last().outcome)
        assertEquals(PluginBatchSkipReason.STOPPED, queue.results.last().skipReason)
    }

    @Test
    fun stopDuringPreviewSkipsCurrentAndRemainingImmediately() {
        val queue = PluginBatchQueue(listOf("a", "b"))

        assertTrue(queue.requestStop())

        assertTrue(queue.isFinished)
        assertEquals(2, queue.results.size)
        assertTrue(queue.results.all { it.outcome == PluginBatchOutcome.SKIPPED })
        assertTrue(queue.results.all { it.skipReason == PluginBatchSkipReason.STOPPED })
    }

    @Test
    fun skipIsNotAllowedDuringInstallTransaction() {
        val queue = PluginBatchQueue(listOf("a", "b"))
        queue.previewSucceeded(requiresConfirmation = false)

        assertFalse(queue.skipCurrent())
        assertEquals(PluginBatchStep.INSTALL, queue.step)
        assertEquals("a", queue.currentItem)
        assertTrue(queue.results.isEmpty())
    }

    @Test
    fun emptySelectionFinishesImmediately() {
        val queue = PluginBatchQueue(emptyList<String>())

        assertTrue(queue.isFinished)
        assertNull(queue.currentItem)
        assertTrue(queue.results.isEmpty())
    }
}
