package com.aicode.feature.agent.presentation.component

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReasoningCollapsePolicyTest {
    @Test
    fun completedReasoningCanCollapseEvenWhenFirstMountedAfterCompletion() {
        assertTrue(shouldAutoCollapseReasoning(live = false, defaultExpanded = true, expandedOverride = null))
        assertFalse(shouldAutoCollapseReasoning(live = true, defaultExpanded = true, expandedOverride = null))
        assertFalse(shouldAutoCollapseReasoning(live = false, defaultExpanded = false, expandedOverride = null))
    }

    @Test
    fun eitherManualChoiceDisablesAutoCollapse() {
        for (override in listOf(true, false)) {
            assertFalse(shouldAutoCollapseReasoning(live = false, defaultExpanded = true, expandedOverride = override))
        }
    }
}
