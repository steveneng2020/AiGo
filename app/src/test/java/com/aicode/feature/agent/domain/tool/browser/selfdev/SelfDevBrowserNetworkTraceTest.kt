package com.aicode.feature.agent.domain.tool.browser.selfdev

import com.aicode.feature.agent.domain.tool.browser.BrowserNetworkEntry
import org.junit.Assert.assertEquals
import org.junit.Test

class SelfDevBrowserNetworkTraceTest {
    @Test
    fun capsEntriesAndMarksStatus() {
        val logs = ArrayDeque<BrowserNetworkEntry>()
        repeat(205) { SelfDevBrowserNetworkTrace.append(logs, BrowserNetworkEntry("GET", "https://e/$it", false, 0)) }
        SelfDevBrowserNetworkTrace.append(logs, BrowserNetworkEntry("POST", "https://e/api", true, 0))
        assertEquals(200, logs.size)
        SelfDevBrowserNetworkTrace.markStatus(logs, "https://e/api", 500)
        assertEquals(500, logs.last().status)
    }
}
