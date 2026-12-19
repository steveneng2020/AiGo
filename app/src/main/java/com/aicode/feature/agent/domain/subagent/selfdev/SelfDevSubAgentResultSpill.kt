package com.aicode.feature.agent.domain.subagent.selfdev

import java.io.File

/**
 * 子代理超限结果分页落盘（自研）：结果过长时不把全文塞进工具结果，
 * 按固定页大小写入工作区 `.aigo/subagent-results/<session>/page-NNN.txt`，调用方按 `page` 读取。
 */
internal object SelfDevSubAgentResultSpill {
    const val PAGE_CHARS = 8_000
    const val MAX_SPILL_CHARS = 2_000_000

    data class Info(val relativeDir: String, val pages: Int, val chars: Int, val truncated: Boolean)

    fun needsSpill(text: String): Boolean = text.length > PAGE_CHARS

    fun pageCount(text: String): Int = if (text.isEmpty()) 0 else (text.length + PAGE_CHARS - 1) / PAGE_CHARS

    fun page(text: String, page: Int): String {
        if (text.isEmpty()) return ""
        val index = page.coerceAtLeast(1) - 1
        val start = index * PAGE_CHARS
        if (start >= text.length) return ""
        return text.substring(start, minOf(text.length, start + PAGE_CHARS))
    }

    fun spill(projectRoot: String, subSessionId: String, text: String): Info {
        val safeId = subSessionId.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val relative = ".aigo/subagent-results/$safeId"
        val dir = File(projectRoot, relative)
        dir.mkdirs()
        val capped = if (text.length > MAX_SPILL_CHARS) text.take(MAX_SPILL_CHARS) else text
        val pages = pageCount(capped)
        for (index in 1..pages) {
            File(dir, "page-%03d.txt".format(index)).writeText(page(capped, index))
        }
        File(dir, "index.txt").writeText(
            "session=$subSessionId\npages=$pages\nchars=${capped.length}\ntruncated=${text.length > MAX_SPILL_CHARS}\n"
        )
        return Info(relative, pages, capped.length, text.length > MAX_SPILL_CHARS)
    }
}
