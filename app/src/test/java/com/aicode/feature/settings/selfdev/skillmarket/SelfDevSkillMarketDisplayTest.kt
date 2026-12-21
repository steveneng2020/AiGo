package com.aicode.feature.settings.selfdev.skillmarket

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SelfDevSkillMarketDisplayTest {

    @Test
    fun `small archives show bytes instead of rounding down to 0 KB`() {
        assertEquals("512 B", SelfDevSkillMarketDisplay.formatSize(512L))
        assertEquals("1.5 KB", SelfDevSkillMarketDisplay.formatSize(1536L))
        assertEquals("2.0 MB", SelfDevSkillMarketDisplay.formatSize(2L * 1024L * 1024L))
    }

    @Test
    fun `unknown archive size is hidden`() {
        assertNull(SelfDevSkillMarketDisplay.formatSize(0L))
        assertNull(SelfDevSkillMarketDisplay.formatSize(-1L))
    }
}
