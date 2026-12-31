package com.aicode.feature.plugin.selfdev

import com.aicode.core.plugin.LocalizedText
import com.aicode.feature.plugin.data.index.PluginIndexPlugin
import com.aicode.feature.plugin.data.index.PluginIndexSource
import com.aicode.feature.plugin.presentation.PluginStoreItem
import org.junit.Assert.assertEquals
import org.junit.Test

class SelfDevPluginStoreDedupeTest {
    private fun item(id: String, version: String?, source: String = "s") = PluginStoreItem(
        plugin = PluginIndexPlugin(
            id = id,
            name = LocalizedText.single(id),
            description = LocalizedText.single(""),
            author = "a",
            repository = "https://github.com/a/$id",
            version = version
        ),
        source = PluginIndexSource(
            id = source,
            name = source,
            indexUrl = "https://example.com/$source.json",
            official = false
        ),
        installedVersion = null,
        updateAvailable = false,
        compatible = true,
        official = false
    )

    @Test
    fun keepsHighestVersion() {
        val low = item("demo", "1.0.0", "a")
        val high = item("demo", "1.2.0", "b")
        val other = item("other", "1.0.0")
        assertEquals(listOf(high, other), SelfDevPluginStoreDedupe.dedupe(listOf(low, other, high)))
    }

    @Test
    fun sameVersionKeepsFirstAndInvalidFallsBackToZero() {
        val first = item("demo", "1.0.0", "a")
        val duplicate = item("demo", "1.0.0", "b")
        assertEquals(listOf(first), SelfDevPluginStoreDedupe.dedupe(listOf(first, duplicate)))
        assertEquals(
            listOf(item("x", "0.1.0")),
            SelfDevPluginStoreDedupe.dedupe(listOf(item("x", null), item("x", "0.1.0")))
        )
    }
}
