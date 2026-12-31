package com.aicode.feature.agent.domain.tool.browser.selfdev

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevBrowserUserScriptStoreTest {
    private class FakeStorage(private var raw: String? = null) : SelfDevBrowserUserScriptStorage {
        override fun load(): String? = raw
        override fun save(raw: String) {
            this.raw = raw
        }
    }

    @Test
    fun matchesUrlSupportsWildcardAndPrefix() {
        assertTrue(matchesUrl("https://example.com/*", "https://example.com/a/b"))
        assertTrue(matchesUrl("*://*.example.com/*", "https://api.example.com/v1"))
        assertFalse(matchesUrl("*://*.example.com/*", "https://example.org/v1"))
        assertTrue(matchesUrl("https://example.com/app", "https://example.com/app/page"))
        assertFalse(matchesUrl("https://example.com/app", "https://example.com/other"))
        assertFalse(matchesUrl("", "https://example.com"))
        assertFalse(matchesUrl("*", ""))
        assertTrue(matchesUrl("*", "https://example.com"))
    }

    @Test
    fun crudListAndEnabledMatchingPersist() {
        val storage = FakeStorage()
        val store = SelfDevBrowserUserScriptStore(storage)
        val added = store.add(
            SelfDevBrowserUserScript(
                id = "",
                name = "demo",
                urlPattern = "https://example.com/*",
                js = "console.log('ok');",
                enabled = true
            )
        )
        assertTrue(added.id.isNotBlank())
        assertEquals(1, store.list().size)

        val reloaded = SelfDevBrowserUserScriptStore(storage)
        assertEquals(added, reloaded.find(added.id))
        assertEquals(1, reloaded.enabledScriptsForUrl("https://example.com/page").size)
        assertTrue(reloaded.enabledScriptsForUrl("https://other.com/page").isEmpty())

        assertTrue(reloaded.setEnabled(added.id, false))
        assertTrue(reloaded.enabledScriptsForUrl("https://example.com/page").isEmpty())
        assertFalse(reloaded.find(added.id)!!.enabled)

        assertTrue(reloaded.update(added.copy(name = "renamed", enabled = true, js = "var x = 1;")))
        val updated = reloaded.find(added.id)
        assertNotNull(updated)
        assertEquals("renamed", updated!!.name)
        assertEquals("var x = 1;", updated.js)

        assertFalse(reloaded.update(added.copy(id = "missing")))
        assertFalse(reloaded.delete("missing"))
        assertTrue(reloaded.delete(added.id))
        assertNull(reloaded.find(added.id))
        assertTrue(reloaded.list().isEmpty())
    }

    @Test
    fun corruptStorageReturnsEmptyList() {
        val store = SelfDevBrowserUserScriptStore(FakeStorage("not-json"))
        assertTrue(store.list().isEmpty())
    }
}
