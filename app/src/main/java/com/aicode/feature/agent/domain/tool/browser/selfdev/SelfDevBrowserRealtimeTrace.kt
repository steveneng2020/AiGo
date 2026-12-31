package com.aicode.feature.agent.domain.tool.browser.selfdev

import java.util.Locale

/** WebSocket / EventSource 元数据轨迹：只记录事件类型、事件名与连接状态，不记录消息正文。 */
internal data class BrowserRealtimeEntry(
    val kind: String,
    val url: String,
    val event: String,
    val status: Int = 0,
    val eventName: String? = null,
    val error: String? = null
)

internal object SelfDevBrowserRealtimeTrace {
    const val MAX_ENTRIES = 200
    const val KIND_WS = "WS"
    const val KIND_SSE = "SSE"
    private const val MAX_URL_LENGTH = 2048
    private const val MAX_TEXT_LENGTH = 200

    fun append(logs: ArrayDeque<BrowserRealtimeEntry>, entry: BrowserRealtimeEntry) {
        val normalized = normalize(entry) ?: return
        synchronized(logs) {
            if (logs.size >= MAX_ENTRIES) logs.removeFirst()
            logs.addLast(normalized)
        }
    }

    fun appendFromBridge(
        logs: ArrayDeque<BrowserRealtimeEntry>,
        kind: String,
        url: String,
        event: String,
        status: Int,
        eventName: String,
        error: String
    ) {
        append(
            logs,
            BrowserRealtimeEntry(
                kind = kind,
                url = url,
                event = event,
                status = status,
                eventName = eventName.takeIf { it.isNotBlank() },
                error = error.takeIf { it.isNotBlank() }
            )
        )
    }

    fun filter(
        logs: List<BrowserRealtimeEntry>,
        kind: String? = null,
        urlContains: String? = null
    ): List<BrowserRealtimeEntry> {
        val kindFilter = kind?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
        val urlFilter = urlContains?.trim()?.takeIf { it.isNotEmpty() }
        return logs.filter { entry ->
            (kindFilter == null || entry.kind == kindFilter) &&
                (urlFilter == null || entry.url.contains(urlFilter, ignoreCase = true))
        }
    }

    fun snapshot(logs: ArrayDeque<BrowserRealtimeEntry>): List<BrowserRealtimeEntry> =
        synchronized(logs) { logs.toList() }

    fun clear(logs: ArrayDeque<BrowserRealtimeEntry>) {
        synchronized(logs) { logs.clear() }
    }

    private fun normalize(entry: BrowserRealtimeEntry): BrowserRealtimeEntry? {
        val kind = entry.kind.trim().uppercase(Locale.ROOT)
        if (kind != KIND_WS && kind != KIND_SSE) return null
        val url = entry.url.trim()
        if (url.isEmpty()) return null
        return entry.copy(
            kind = kind,
            url = url.take(MAX_URL_LENGTH),
            event = entry.event.trim().take(MAX_TEXT_LENGTH),
            status = entry.status,
            eventName = entry.eventName?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_TEXT_LENGTH),
            error = entry.error?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_TEXT_LENGTH)
        )
    }
}
