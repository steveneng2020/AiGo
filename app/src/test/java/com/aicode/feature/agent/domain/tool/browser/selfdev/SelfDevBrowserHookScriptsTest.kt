package com.aicode.feature.agent.domain.tool.browser.selfdev

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevBrowserHookScriptsTest {
    @Test
    fun realtimeHookWrapsWebSocketAndEventSourceAndReportsMetadata() {
        val script = SelfDevBrowserHookScripts.realtimeHookScript()
        assertTrue(script.contains("__browserBridge__"))
        assertTrue(script.contains("traceRealtime"))
        assertTrue(script.contains("WebSocket"))
        assertTrue(script.contains("EventSource"))
        assertTrue(script.contains("'WS'"))
        assertTrue(script.contains("'SSE'"))
        assertTrue(script.contains("'open'"))
        assertTrue(script.contains("'message'"))
        assertTrue(script.contains("'error'"))
        assertTrue(script.contains("'close'"))
        assertFalse(script.contains(".data"))
    }

    @Test
    fun userScriptInjectionWrapsInTryCatch() {
        val js = "window.__aigo_test = 1;"
        val wrapped = SelfDevBrowserHookScripts.userScriptInjectionScript(js)
        assertTrue(wrapped.contains("try{"))
        assertTrue(wrapped.contains("catch(e)"))
        assertTrue(wrapped.contains(js))
    }
}
