package com.aicode.feature.plugin.selfdev

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevPluginImportRequestTest {

    @Test
    fun onlyContentAndFileSchemesAreSupported() {
        assertTrue(isSupportedPluginImportScheme("content"))
        assertTrue(isSupportedPluginImportScheme("FILE"))
        assertFalse(isSupportedPluginImportScheme("http"))
        assertFalse(isSupportedPluginImportScheme("https"))
        assertFalse(isSupportedPluginImportScheme(null))
    }

    @Test
    fun uriStringParsingRejectsWebLinksAndMissingScheme() {
        assertTrue(isSupportedPluginImportUri("content://com.example.provider/plugin.zip"))
        assertTrue(isSupportedPluginImportUri("file:///sdcard/plugin.zip"))
        assertTrue(isSupportedPluginImportUri("CONTENT://com.example.provider/plugin.zip"))
        assertFalse(isSupportedPluginImportUri("https://example.com/plugin.zip"))
        assertFalse(isSupportedPluginImportUri("http://example.com/plugin.zip"))
        assertFalse(isSupportedPluginImportUri("/sdcard/plugin.zip"))
        assertFalse(isSupportedPluginImportUri(""))
        assertFalse(isSupportedPluginImportUri(null))
    }

    @Test
    fun pendingStoreKeepsLatestRequestAndConsumesItOnce() {
        var id = 0L
        val store = SelfDevPluginPendingRequestStore<String>(
            isSupported = { it.endsWith(".zip") },
            nextId = { ++id }
        )

        assertFalse(store.submit("notes.txt"))
        assertNull(store.pending.value)

        assertTrue(store.submit("first.zip"))
        val first = requireNotNull(store.pending.value)
        assertEquals(1L, first.id)
        assertEquals("first.zip", first.value)

        assertTrue(store.submit("second.zip"))
        val second = requireNotNull(store.pending.value)
        assertEquals(2L, second.id)
        assertEquals("second.zip", second.value)

        assertNull(store.consume(first.id))
        assertEquals("second.zip", store.consume(second.id)?.value)
        assertNull(store.pending.value)
        assertNull(store.consume(second.id))
    }
}
