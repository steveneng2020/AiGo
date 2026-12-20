package com.aicode.feature.plugin.presentation

import com.aicode.feature.plugin.domain.PluginInstallOrigin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginRepositoryConfirmationTest {

    @Test
    fun shortGitHubRepositoryMatchesFullAddress() {
        assertEquals(
            normalizeRepositoryInput("https://github.com/wxichen/aicode-plugins"),
            normalizeRepositoryInput("wxichen/aicode-plugins")
        )
    }

    @Test
    fun differentRepositoryDoesNotMatch() {
        assertNotEquals(
            normalizeRepositoryInput("wxichen/aicode-plugins"),
            normalizeRepositoryInput("wxichen/other-plugin")
        )
    }

    @Test
    fun expectedRepositoryPrefillsInputRegardlessOfImmediateInstall() {
        assertEquals(
            "https://github.com/wxichen/aicode-plugins",
            repositoryInputInitialValue("https://github.com/wxichen/aicode-plugins")
        )
        assertEquals("", repositoryInputInitialValue(null))
    }

    @Test
    fun prefilledRepositoryMatchesNormalizedInput() {
        assertTrue(
            repositoryInputMatches(
                "https://github.com/wxichen/aicode-plugins",
                "https://github.com/wxichen/aicode-plugins"
            )
        )
        assertTrue(repositoryInputMatches("wxichen/aicode-plugins", "https://github.com/wxichen/aicode-plugins"))
        assertFalse(repositoryInputMatches("wxichen/other-plugin", "https://github.com/wxichen/aicode-plugins"))
        assertFalse(repositoryInputMatches("wxichen/aicode-plugins", null))
    }

    @Test
    fun officialRepositorySkipsManualSourceConfirmation() {
        val source = resolveLocalPluginSource("https://github.com/steveneng2020/official-plugin")

        assertFalse(source.requiresManualConfirmation)
        assertTrue(source.officialSource)
        assertNull(source.expectedRepository)
    }

    @Test
    fun communityRepositoryRequiresManualConfirmationWithPrefilledAddress() {
        val repository = "https://github.com/community/plugin"
        val source = resolveLocalPluginSource(repository)

        assertTrue(source.requiresManualConfirmation)
        assertFalse(source.officialSource)
        assertEquals(repository, source.expectedRepository)
    }

    @Test
    fun localZipOriginStaysDefaultLocalOrigin() {
        val origin = PluginInstallOrigin()

        assertEquals(PluginInstallOrigin.KIND_LOCAL, origin.kind)
        assertFalse(origin.official)
        assertNull(origin.repository)
    }
}
