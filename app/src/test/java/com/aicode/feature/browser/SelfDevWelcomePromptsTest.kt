package com.aicode.feature.browser

import com.aicode.feature.agent.presentation.component.SELF_DEV_WELCOME_PROMPT_RES
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevWelcomePromptsTest {
    @Test
    fun welcomePromptsHaveFourDistinctResources() {
        assertEquals(4, SELF_DEV_WELCOME_PROMPT_RES.size)
        assertEquals(4, SELF_DEV_WELCOME_PROMPT_RES.distinct().size)
        assertTrue(SELF_DEV_WELCOME_PROMPT_RES.all { it != 0 })
    }
}
