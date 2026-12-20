package com.aicode.feature.settings.selfdev.skillmarket

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevSkillMarketFeedbackTest {

    @Test
    fun `rating and comment are normalized within limits`() {
        assertEquals(0, SelfDevSkillMarketFeedbackPolicy.normalizeRating(-1))
        assertEquals(5, SelfDevSkillMarketFeedbackPolicy.normalizeRating(9))
        assertEquals(3, SelfDevSkillMarketFeedbackPolicy.normalizeRating(3))
        assertEquals("好", SelfDevSkillMarketFeedbackPolicy.normalizeComment("  好  "))
        assertEquals(200, SelfDevSkillMarketFeedbackPolicy.normalizeComment("x".repeat(260)).length)
    }

    @Test
    fun `empty rating and comment are invalid`() {
        assertFalse(SelfDevSkillMarketFeedbackPolicy.isValid(0, "   "))
        assertTrue(SelfDevSkillMarketFeedbackPolicy.isValid(0, "只写评论"))
        assertTrue(SelfDevSkillMarketFeedbackPolicy.isValid(4, ""))
    }

    @Test
    fun `stars show filled and empty positions`() {
        assertEquals("★★★☆☆", SelfDevSkillMarketFeedbackPolicy.stars(3))
        assertEquals("☆☆☆☆☆", SelfDevSkillMarketFeedbackPolicy.stars(0))
        assertEquals("★★★★★", SelfDevSkillMarketFeedbackPolicy.stars(8))
    }
}
