package com.aicode.feature.agent.domain.provider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OpenAIRequestPolicyTest {
    @Test
    fun serviceTier_mapsFastToAutoAndOmitsStandardMode() {
        assertEquals("auto", OpenAIRequestPolicy.serviceTier(true))
        assertNull(OpenAIRequestPolicy.serviceTier(false))
    }
}
