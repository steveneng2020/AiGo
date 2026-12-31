package com.aicode.feature.agent.domain.tool.browser.selfdev

import com.aicode.feature.agent.domain.tool.browser.BrowserNetworkEntry

/** 浏览器请求轨迹缓冲：只记录方法、URL、主框架标记与状态，不记录请求体/响应体。 */
internal object SelfDevBrowserNetworkTrace {
    const val MAX_ENTRIES = 200

    fun append(logs: ArrayDeque<BrowserNetworkEntry>, entry: BrowserNetworkEntry) {
        if (logs.size >= MAX_ENTRIES) logs.removeFirst()
        logs.addLast(entry)
    }

    fun markStatus(logs: ArrayDeque<BrowserNetworkEntry>, url: String, status: Int) {
        val index = logs.indexOfLast { it.url == url && it.status == 0 }
        if (index >= 0) {
            val old = logs[index]
            logs.removeAt(index)
            logs.addLast(old.copy(status = status))
        }
    }
}
