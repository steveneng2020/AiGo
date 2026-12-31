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
    val detail: String,
    val internal: Boolean
)

/** 一个版本的更新日记。 */
data class ChangelogRelease(
    /** 版本名，如 `v1.0.0-rc2`。 */
    val version: String,
    /** 发布日期，原文形如 `2026-12-05`，缺失时为空串。 */
    val date: String,
    /** 版本标题下的一句话概括正文。 */
    val summary: List<String>,
    val sections: List<ChangelogSection>,
    /** 当前安装版本对应的 versionCode；历史版本无从得知，为 null。 */
    val versionCode: Long? = null,
    /** 该版本发版时写入的 versionCode（`<!-- aigo-release-vc:N -->`）；未发版草稿为 null。 */
    val publishedVersionCode: Long? = null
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
    private val INTERNAL_MARKER = Regex("<!--\\s*aigo-internal\\s*-->")
    // 版本之间的 Markdown 分隔线（`---`）：不参与内容，不能拼到上一条正文后面。
    private val HORIZONTAL_RULE = Regex("^(?:-{3,}|\\*{3,}|_{3,})$")
    // 版本发布锚点：只有已发布版本才写，草稿（尚未发版）不写，用于按 versionCode 定位更新日记。
    private val RELEASE_VC_LINE = Regex("^<!--\\s*aigo-release-vc:(\\d+)\\s*-->$")

    fun parse(markdown: String): List<ChangelogRelease> = parse(markdown, includeInternal = false)

    fun parse(markdown: String, includeInternal: Boolean): List<ChangelogRelease> {
        val releases = mutableListOf<ChangelogRelease>()
        var version: String? = null
        var date: String = ""
        var publishedVersionCode: Long? = null
        val summary = mutableListOf<String>()
        val sections = mutableListOf<MutableSection>()
        // 代码块里的示例不能被当成真实内容（文档顶部就有格式样例）
        var inFence = false
        var skipInternalContinuation = false

        fun flush() {
            val v = version ?: return
            releases += ChangelogRelease(
                version = v,
                date = date,
                summary = summary.toList(),
                sections = sections
                    .map { ChangelogSection(it.title, it.entries.toList()) }
                    .filter { it.entries.isNotEmpty() },
                publishedVersionCode = publishedVersionCode
            )
            summary.clear()
            sections.clear()
            publishedVersionCode = null
        }

        markdown.lineSequence().forEach { rawLine ->
            val isInternal = INTERNAL_MARKER.containsMatchIn(rawLine)
            val line = INTERNAL_MARKER.replace(rawLine, "").trimEnd()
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
                skipInternalContinuation = false
                return@forEach
            }

            if (version == null) return@forEach

            val trimmed = line.trim()
            if (trimmed.startsWith("<!--") && trimmed.endsWith("-->")) {
                RELEASE_VC_LINE.matchEntire(trimmed)?.let {
                    publishedVersionCode = it.groupValues[1].toLongOrNull()
                }
                return@forEach
            }

            val sectionMatch = SECTION_HEADING.matchEntire(line)
            if (sectionMatch != null) {
                sections += MutableSection(sectionMatch.groupValues[1])
                skipInternalContinuation = false
                return@forEach
            }

            if (trimmed.isEmpty()) return@forEach
            if (HORIZONTAL_RULE.matches(trimmed)) return@forEach

            val bullet = BULLET.matchEntire(trimmed)
            if (bullet != null) {
                if (isInternal && !includeInternal) {
                    skipInternalContinuation = true
                    return@forEach
                }
                skipInternalContinuation = false
                val body = bullet.groupValues[1].trim()
                if (sections.isNotEmpty()) {
                    sections.last().entries += toEntry(body, isInternal)
                } else {
                    // 版本标题后、首个小节前的列表，归入无标题小节
                    sections += MutableSection("")
                    sections.last().entries += toEntry(body, isInternal)
                }
                return@forEach
            }

            if (skipInternalContinuation) return@forEach

            if (sections.isNotEmpty()) {
                // 小节的续行（长条目折行）
                val last = sections.last()
                if (last.entries.isNotEmpty()) {
                    val prev = last.entries.removeAt(last.entries.lastIndex)
                    last.entries += prev.copy(detail = (prev.detail + " " + trimmed).trim())
                    return@forEach
                }
                last.entries += toEntry(trimmed, isInternal)
                return@forEach
            }

            summary += trimmed
        }
        flush()
        return releases
    }

    /** 版本标题是否对应当前安装版本（忽略 dev/构建后缀）。 */
    fun matchesInstalledVersion(releaseVersion: String, versionName: String): Boolean {
        val release = VersionValue.parse(releaseVersion) ?: return false
        val installed = VersionValue.parse(versionName) ?: return false
        return release.compareTo(installed) == 0
    }

    /**
     * 关于页「更新内容」顶部展示未发布草稿（如 rc3），其后保留已发布版本历史供「更多更新日记」展开；
     * 带发布锚点的版本按 versionCode 过滤，没有锚点的早期日志仍按版本名兼容过滤。
     */
    fun visibleForVersion(
        releases: List<ChangelogRelease>,
        versionName: String,
        versionCode: Long? = null
    ): List<ChangelogRelease> {
        val hasReleaseCodes = releases.any { it.publishedVersionCode != null }
        if (versionCode == null || !hasReleaseCodes) return legacyVisibleForVersion(releases, versionName)
        return visibleDraftThenHistory(releases, versionName, versionCode)
    }

    private fun visibleDraftThenHistory(
        releases: List<ChangelogRelease>,
        versionName: String,
        versionCode: Long
    ): List<ChangelogRelease> {
        val visible = mutableListOf<ChangelogRelease>()
        val current = VersionValue.parse(versionName)
        val latestPublishedVc = releases.mapNotNull { it.publishedVersionCode }.maxOrNull()
        var reachedPublished = false
        for ((index, release) in releases.withIndex()) {
            val published = release.publishedVersionCode
            if (published != null) {
                reachedPublished = true
                if (published <= versionCode) visible += release
            } else if (!reachedPublished && index == 0) {
                // 只有最顶部、未锚定的章节可以是当前草稿。历史章节缺锚点时必须隐藏，
                // 否则它会被误当成草稿并继承当前 APK 的 versionCode。
                if (latestPublishedVc == null || versionCode > latestPublishedVc) visible += release
            }
        }
        return visible
    }

    /**
     * 给展示的条目挂上 versionCode：已发布章节优先用发布锚点；只有顶部的未发布草稿
     * 属于当前安装构建，才挂当前安装 versionCode。历史章节缺锚点时不继承当前 vc。
     */
    fun withDisplayVersionCodes(
        releases: List<ChangelogRelease>,
        installedVersionName: String,
        installedVersionCode: Long?
    ): List<ChangelogRelease> {
        if (installedVersionCode == null) return releases
        val hasAnchors = releases.any { it.publishedVersionCode != null }
        var beforeFirstPublished = hasAnchors
        return releases.mapIndexed { index, release ->
            val published = release.publishedVersionCode
            val displayCode = when {
                published != null -> {
                    beforeFirstPublished = false
                    published
                }
                hasAnchors && beforeFirstPublished && index == 0 -> installedVersionCode
                else -> null
            }
            if (displayCode != null) release.copy(versionCode = displayCode) else release
        }
    }

    private fun legacyVisibleForVersion(releases: List<ChangelogRelease>, versionName: String): List<ChangelogRelease> {
        val current = VersionValue.parse(versionName) ?: return releases
        return releases.filter { release ->
            val candidate = VersionValue.parse(release.version) ?: return@filter true
            candidate.compareTo(current) <= 0
        }
    }

    private class VersionValue(
        private val core: List<Int>,
        private val prerelease: List<String>
    ) : Comparable<VersionValue> {
        override fun compareTo(other: VersionValue): Int {
            val length = maxOf(core.size, other.core.size)
            for (i in 0 until length) {
                val left = core.getOrElse(i) { 0 }
                val right = other.core.getOrElse(i) { 0 }
                if (left != right) return left.compareTo(right)
            }
            // 无预发布后缀的正式版大于同核心号的预发布版。
            if (prerelease.isEmpty() || other.prerelease.isEmpty()) {
                return when {
                    prerelease.isEmpty() && other.prerelease.isEmpty() -> 0
                    prerelease.isEmpty() -> 1
                    else -> -1
                }
            }
            val count = minOf(prerelease.size, other.prerelease.size)
            for (i in 0 until count) {
                val result = compareIdentifier(prerelease[i], other.prerelease[i])
                if (result != 0) return result
            }
            return prerelease.size.compareTo(other.prerelease.size)
        }

        companion object {
            private val DEV_BUILD_SUFFIX =
                Regex("-dev(?:\\.\\d+)?(?:-g[0-9a-fA-F]+)?(?:-dirty)?$")

            fun parse(raw: String): VersionValue? {
                var value = raw.trim().removePrefix("v").substringBefore('+')
                // 本地构建的 versionName 带 -dev.N / -dev 后缀（git describe 产出），比较前去掉构建位；
                // fast_release 传入的版本名还会带 -g<hash> 后缀（如 1.0.0-dev.17-g3bbce679）。
                value = value.replace(DEV_BUILD_SUFFIX, "")
                val coreText = value.substringBefore('-')
                val core = coreText.split('.').map { it.toIntOrNull() ?: return null }
                val preText = value.substringAfter('-', "")
                val prerelease = if (preText.isEmpty()) emptyList() else preText.split('.')
                return VersionValue(core, prerelease)
            }

            private fun compareIdentifier(a: String, b: String): Int {
                val left = Regex("\\d+|\\D+").findAll(a).map { it.value }.toList()
                val right = Regex("\\d+|\\D+").findAll(b).map { it.value }.toList()
                val count = minOf(left.size, right.size)
                for (i in 0 until count) {
                    val l = left[i]
                    val r = right[i]
                    val lNum = l.toIntOrNull()
                    val rNum = r.toIntOrNull()
                    val result = when {
                        lNum != null && rNum != null -> lNum.compareTo(rNum)
                        lNum != null -> -1 // 数字标识符 < 字母标识符
                        rNum != null -> 1
                        else -> l.compareTo(r)
                    }
                    if (result != 0) return result
                }
                return left.size.compareTo(right.size)
            }
        }
    }

    private fun toEntry(body: String, internal: Boolean): ChangelogEntry {
        // 先把隐藏证据注释去掉，否则它会跟着正文一起显示出来。
        val cleaned = body.replace(HIDDEN_EVIDENCE, "").replace(INTERNAL_MARKER, "").trim()
        BOLD_LEAD.matchEntire(cleaned)?.let {
            return ChangelogEntry(it.groupValues[1].trim(), it.groupValues[2].trim(), internal)
        }
        BOLD_ONLY.matchEntire(cleaned)?.let {
            return ChangelogEntry(it.groupValues[1].trim(), "", internal)
        }
        return ChangelogEntry("", cleaned, internal)
    }

    private class MutableSection(val title: String) {
        val entries = mutableListOf<ChangelogEntry>()
    }
}
