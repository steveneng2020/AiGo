package com.aicode.feature.agent.domain.tool.browser.selfdev

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevBrowserRealtimeTraceTest {
    @Test
    fun capsEntriesAtMax() {
        val logs = ArrayDeque<BrowserRealtimeEntry>()
        repeat(205) {
            SelfDevBrowserRealtimeTrace.append(
                logs,
                BrowserRealtimeEntry(kind = "WS", url = "wss://example.com/ws/$it", event = "message")
            )
        }
        assertEquals(SelfDevBrowserRealtimeTrace.MAX_ENTRIES, logs.size)
        assertEquals("wss://example.com/ws/5", logs.first().url)
        assertEquals("wss://example.com/ws/204", logs.last().url)
    }

    @Test
    fun filtersInvalidEntriesAndNormalizesFields() {
        val logs = ArrayDeque<BrowserRealtimeEntry>()
        SelfDevBrowserRealtimeTrace.append(logs, BrowserRealtimeEntry("http", "https://e/x", "open"))
        SelfDevBrowserRealtimeTrace.append(logs, BrowserRealtimeEntry("WS", "   ", "open"))
        SelfDevBrowserRealtimeTrace.appendFromBridge(
            logs, "sse", "https://e/events", " message ", 1, " update ", " "
        )
        assertEquals(1, logs.size)
        val entry = logs.single()
        assertEquals(SelfDevBrowserRealtimeTrace.KIND_SSE, entry.kind)
        assertEquals("https://e/events", entry.url)
        assertEquals("message", entry.event)
        assertEquals("update", entry.eventName)
        assertNull(entry.error)
    }

    @Test
    fun filtersByKindAndUrlAndClears() {
        val logs = ArrayDeque<BrowserRealtimeEntry>()
        SelfDevBrowserRealtimeTrace.append(logs, BrowserRealtimeEntry("WS", "wss://a/ws", "open"))
        SelfDevBrowserRealtimeTrace.append(logs, BrowserRealtimeEntry("SSE", "https://a/events", "message"))
        val all = SelfDevBrowserRealtimeTrace.snapshot(logs)
        assertEquals(1, SelfDevBrowserRealtimeTrace.filter(all, kind = "ws").size)
        assertEquals(1, SelfDevBrowserRealtimeTrace.filter(all, urlContains = "events").size)
        assertTrue(SelfDevBrowserRealtimeTrace.filter(all, kind = "SSE", urlContains = "/ws").isEmpty())
        assertFalse(SelfDevBrowserRealtimeTrace.filter(all).isEmpty())
        SelfDevBrowserRealtimeTrace.clear(logs)
        assertTrue(SelfDevBrowserRealtimeTrace.snapshot(logs).isEmpty())
    }
}
