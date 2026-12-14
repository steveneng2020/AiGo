package com.aicode.feature.settings.domain.changelog

/** 更新日记里的一小节，如「新增」「优化」「修复」「上游同步」。 */
data class ChangelogSection(
    val title: String,
    val entries: List<ChangelogEntry>
)

/**
 * 一条改动。
 *
 * [title] 是粗体短语（如「后台虚拟屏」），[detail] 是冒号后的说明；
 * 原文没有粗体短语时 [title] 为空，整行都是 [detail]。
 */
data class ChangelogEntry(
    val title: String,
    val detail: String
)

/** 一个版本的更新日记。 */
data class ChangelogRelease(
    /** 版本名，如 `v1.0.0-rc2`。 */
    val version: String,
    /** 发布日期，原文形如 `2026-12-05`，缺失时为空串。 */
    val date: String,
    /** 版本标题下的一句话概括正文。 */
    val summary: List<String>,
    val sections: List<ChangelogSection>
) {
    /** 粗略条目数：概括段 + 各小节条目，用于「共 N 个版本」以外的辅助展示。 */
    val entryCount: Int
        get() = sections.sumOf { it.entries.size }
}

/**
 * `CHANGELOG.md` 解析器。
 *
 * 只认本项目约定的格式（见 CHANGELOG.md 顶部「格式」一节）：
 * - 版本标题：`## vX.Y.Z — YYYY-MM-DD`
 * - 小节标题：`### 新增`
 * - 条目：`- **短语**：说明` 或 `- 纯文本`
 *
 * 「撰写规则」「格式」这类说明性二级标题不是版本，直接跳过；
 * `#` 一级标题（文档总标题）也跳过。遇到不认识的写法不抛异常，
 * 当正文段落处理，宁可多显示一行也不整份解析失败。
 */
object ChangelogParser {

    // 版本号必须是真实的数字版本（v1.0.0、v1.0.0-rc2 这类），排除 `vX.Y.Z` 这种占位标题。
    // 与 scripts/parse-changelog.py 的 VERSION_HEADING 保持同一条约束：
    // 那份用 `v[\d.]+` 作门槛，两处必须一致，否则会出现「Release 页不显示的版本在应用内显示」。
    private val VERSION_HEADING =
        Regex("^##\\s+(v[0-9][0-9A-Za-z.\\-]*)\\s*[—-]?\\s*(\\d{4}-\\d{2}-\\d{2})?\\s*$")
    private val SECTION_HEADING = Regex("^###\\s+(.+?)\\s*$")
    private val BULLET = Regex("^-\\s+(.*)$")
    // 粗体短语与冒号之间允许一个括注：条目惯例写成「**短语**（标识符）：说明」，
    // 那个括号里是实现符号，不属于标题也不属于正文。写成 `[：:]` 紧接在后面时，
    // 这种带括注的条目会整行匹配失败，退化成「标题为空、正文是带星号原文」——
    // 关于页上就会看到 `· **强制插话：…**（thenRun）：…` 这种没渲染的原始写法。
    private val BOLD_LEAD =
        Regex("^\\*\\*(.+?)\\*\\*\\s*(?:[（(][^）)]*[）)])?\\s*[：:]\\s*(.*)$")
    private val BOLD_ONLY = Regex("^\\*\\*(.+?)\\*\\*\\s*$")
    // 行尾的隐藏源码证据：`<!-- Sym1,Sym2 -->`。
    // 更新日记是给用户看的，实现标识符写在标题里会把每条都变成半句技术参数；
    // 改成 HTML 注释后渲染时不显示，而门禁仍能拿到「这条声明对应哪段源码」的证据。
    private val HIDDEN_EVIDENCE = Regex("\\s*<!--.*?-->\\s*")
    // 版本之间的 Markdown 分隔线（`---`）：不参与内容，不能拼到上一条正文后面。
    private val HORIZONTAL_RULE = Regex("^(?:-{3,}|\\*{3,}|_{3,})$")

    fun parse(markdown: String): List<ChangelogRelease> {
        val releases = mutableListOf<ChangelogRelease>()
        var version: String? = null
        var date: String = ""
        val summary = mutableListOf<String>()
        val sections = mutableListOf<MutableSection>()
        // 代码块里的示例不能被当成真实内容（文档顶部就有格式样例）
        var inFence = false

        fun flush() {
            val v = version ?: return
            releases += ChangelogRelease(
                version = v,
                date = date,
                summary = summary.toList(),
                sections = sections.map { ChangelogSection(it.title, it.entries.toList()) }
            )
            summary.clear()
            sections.clear()
        }

        markdown.lineSequence().forEach { rawLine ->
            val line = rawLine.trimEnd()
            if (line.trimStart().startsWith("```")) {
                inFence = !inFence
                return@forEach
            }
            if (inFence) return@forEach

            val versionMatch = VERSION_HEADING.matchEntire(line)
            if (versionMatch != null) {
                flush()
                version = versionMatch.groupValues[1]
                date = versionMatch.groupValues[2]
                return@forEach
            }

            if (version == null) return@forEach

            val sectionMatch = SECTION_HEADING.matchEntire(line)
            if (sectionMatch != null) {
                sections += MutableSection(sectionMatch.groupValues[1])
                return@forEach
            }

            val trimmed = line.trim()
            if (trimmed.isEmpty()) return@forEach
            if (HORIZONTAL_RULE.matches(trimmed)) return@forEach

            val bullet = BULLET.matchEntire(trimmed)
            if (bullet != null) {
                val body = bullet.groupValues[1].trim()
                if (sections.isNotEmpty()) {
                    sections.last().entries += toEntry(body)
                } else {
                    // 版本标题后、首个小节前的列表，归入无标题小节
                    sections += MutableSection("")
                    sections.last().entries += toEntry(body)
                }
                return@forEach
            }

            if (sections.isNotEmpty()) {
                // 小节的续行（长条目折行）
                val last = sections.last()
                if (last.entries.isNotEmpty()) {
                    val prev = last.entries.removeAt(last.entries.lastIndex)
                    last.entries += prev.copy(detail = (prev.detail + " " + trimmed).trim())
                    return@forEach
                }
                last.entries += toEntry(trimmed)
                return@forEach
            }

            summary += trimmed
        }
        flush()
        return releases
    }

    private fun toEntry(body: String): ChangelogEntry {
        // 先把隐藏证据注释去掉，否则它会跟着正文一起显示出来。
        val cleaned = body.replace(HIDDEN_EVIDENCE, "").trim()
        BOLD_LEAD.matchEntire(cleaned)?.let {
            return ChangelogEntry(it.groupValues[1].trim(), it.groupValues[2].trim())
        }
        BOLD_ONLY.matchEntire(cleaned)?.let {
            return ChangelogEntry(it.groupValues[1].trim(), "")
        }
        return ChangelogEntry("", cleaned)
    }

    private class MutableSection(val title: String) {
        val entries = mutableListOf<ChangelogEntry>()
    }
}
