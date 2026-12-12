package com.aicode.feature.agent.presentation.component

import org.junit.Assert.assertEquals
import org.junit.Test

class SelfDevMemoryChipTest {
    @Test
    fun usedBytesAndTruncatedPercentComeFromTheSameSample() {
        val gib = 1L shl 30
        val stat = DeviceMemoryStat(totalBytes = 12 * gib, availBytes = 4 * gib)
        assertEquals(8 * gib, stat.usedBytes)
        assertEquals(66, stat.percent)
    }

    @Test
    fun missingOrInconsistentMemoryInfoShowsZeroUsage() {
        assertEquals(0, DeviceMemoryStat(totalBytes = 0, availBytes = 0).percent)
        val stat = DeviceMemoryStat(totalBytes = 100, availBytes = 120)
        assertEquals(0L, stat.usedBytes)
        assertEquals(0, stat.percent)
    }
}
