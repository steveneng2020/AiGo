package com.aicode.feature.agent.presentation.component

import com.aicode.feature.agent.presentation.component.ContextUsageIndicator.Tone
import org.junit.Assert.assertEquals
import org.junit.Test

class SelfDevContextUsageButtonTest {
    @Test
    fun warningStartsAt85PercentOfTheConfiguredThreshold() {
        assertEquals(Tone.NORMAL, ContextUsageIndicator(0.679f, 80).tone)
        assertEquals(Tone.WARNING, ContextUsageIndicator(0.68f, 80).tone)
        assertEquals(Tone.WARNING, ContextUsageIndicator(0.799f, 80).tone)
        assertEquals(Tone.DANGER, ContextUsageIndicator(0.80f, 80).tone)
    }

    @Test
    fun toneUsesFractionalPercentEvenWhenTheLabelIsUnchanged() {
        val below = ContextUsageIndicator(0.721f, 85)
        val above = ContextUsageIndicator(0.729f, 85)
        assertEquals(72, below.labelPercent)
        assertEquals(72, above.labelPercent)
        assertEquals(Tone.NORMAL, below.tone)
        assertEquals(Tone.WARNING, above.tone)
    }

    @Test
    fun labelIsClampedToZeroThroughOneHundred() {
        assertEquals(0, ContextUsageIndicator(-0.1f, 85).labelPercent)
        assertEquals(100, ContextUsageIndicator(1.2f, 85).labelPercent)
    }
}
