package com.aicode.feature.settings.data.remote

/** GitHub Releases Atom 条目（匿名 API 配额耗尽时的兜底来源）。 */
internal data class UpdateAtomEntry(
    val tag: String,
    val notes: String,
    val updated: String = ""
)

/**
 * 更新检查兜底解析：GitHub 匿名 API 配额按 IP 计（60 次/小时），公共网络下随时可能 403。
 * `releases.atom` 与 `releases/expanded_assets/<tag>` 是网页端通道，不消耗 API 配额，
 * 前者提供版本列表与说明，后者提供资产文件名/链接/sha256。
 */
internal object UpdateCheckAtomParser {

    private val ENTRY = Regex("<entry\\b[^>]*>(.*?)</entry>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val TITLE = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val CONTENT = Regex("<content\\b[^>]*>(.*?)</content>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val UPDATED = Regex("<updated[^>]*>(.*?)</updated>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val LINK = Regex("<link\\b[^>]*href=\"([^\"]+)\"", RegexOption.IGNORE_CASE)
    private val TAG_FROM_LINK = Regex("/releases/tag/([^/?#\"\\s]+)")
    private val TAG_FROM_TITLE = Regex("(?:AiGo\\s+)?(v?\\d+\\.\\d+\\.\\d+(?:-[0-9A-Za-z.-]+)?)")
    private val ASSET_ROW = Regex("<li\\b[^>]*>(.*?)</li>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val ASSET_HREF = Regex("<a\\b[^>]*href=\"([^\"]*?/releases/download/[^\"]+)\"", RegexOption.IGNORE_CASE)
    private val ASSET_NAME = Regex("<span[^>]*class=\"[^\"]*text-bold[^\"]*\"[^>]*>(.*?)</span>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val ASSET_SHA256 = Regex("sha256:([0-9a-fA-F]{64})")
    private val VERSION_CODE_IN_ASSET = Regex("-vc(\\d+)(?:-|\\.apk$)", RegexOption.IGNORE_CASE)
    private val ENTITY = Regex("&(#x[0-9a-fA-F]+|#\\d+|[A-Za-z]+);")
    private val SCRIPT_STYLE = Regex("(?is)<(script|style)\\b.*?</\\1>")
    private val BR = Regex("(?i)<br\\s*/?>")
    private val LIST_ITEM = Regex("(?i)<li[^>]*>")
    private val BLOCK_END = Regex("(?i)</(?:p|div|h[1-6]|li|ul|ol|pre|blockquote|tr|table)>")
    private val ANY_TAG = Regex("<[^>]+>")

    fun parseReleases(xml: String): List<UpdateAtomEntry> =
        ENTRY.findAll(xml).mapNotNull { match ->
            val block = match.groupValues[1]
            val href = LINK.find(block)?.groupValues?.get(1)
            val title = TITLE.find(block)?.groupValues?.get(1)?.let(::decodeEntities)?.trim().orEmpty()
            val tag = href?.let { TAG_FROM_LINK.find(it)?.groupValues?.get(1) }
                ?.let(::decodeEntities)
                ?.takeIf { it.isNotBlank() }
                ?: TAG_FROM_TITLE.find(title)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            val content = CONTENT.find(block)?.groupValues?.get(1).orEmpty()
            UpdateAtomEntry(
                tag = if (tag.startsWith("v")) tag else "v$tag",
                notes = htmlToPlainText(decodeEntities(content)),
                updated = UPDATED.find(block)?.groupValues?.get(1)?.trim().orEmpty()
            )
        }.toList()

    /** 把 GitHub release notes 的 HTML 转成纯文本（保留标题/列表的换行）。 */
    fun htmlToPlainText(rawHtml: String): String {
        val html = rawHtml.replace(SCRIPT_STYLE, "")
            .replace(BR, "\n")
            .replace(LIST_ITEM, "\n- ")
            .replace(BLOCK_END, "\n")
            .replace(ANY_TAG, "")
        return decodeEntities(html)
            .lines()
            .joinToString("\n") { it.trim() }
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
    }

    fun parseExpandedAssets(html: String): List<UpdateAsset> {
        val assets = mutableListOf<UpdateAsset>()
        ASSET_ROW.findAll(html).forEach { row ->
            val block = row.groupValues[1]
            if (!block.contains("/releases/download/")) return@forEach
            val href = ASSET_HREF.find(block)?.groupValues?.get(1) ?: return@forEach
            val name = ASSET_NAME.find(block)?.groupValues?.get(1)
                ?.let(::decodeEntities)?.trim()
                ?.takeIf { it.isNotBlank() } ?: return@forEach
            val url = decodeEntities(href).let {
                if (it.startsWith("http://") || it.startsWith("https://")) it else "https://github.com$it"
            }
            val sha = ASSET_SHA256.find(block)?.groupValues?.get(1)?.lowercase()
            assets += UpdateAsset(name = name, url = url, size = 0L, sha256 = sha)
        }
        return assets
    }

    fun assetVersionCode(asset: UpdateAsset): Long? =
        VERSION_CODE_IN_ASSET.find(asset.name)?.groupValues?.get(1)?.toLongOrNull()

    fun releaseVersionCode(assets: List<UpdateAsset>): Long? =
        assets.mapNotNull(::assetVersionCode).maxOrNull()

    private fun decodeEntities(input: String): String =
        ENTITY.replace(input) { match ->
            val token = match.groupValues[1]
            when {
                token.startsWith("#x", ignoreCase = true) ->
                    token.drop(2).toIntOrNull(16)?.let { codePoint(it) } ?: match.value
                token.startsWith("#") ->
                    token.drop(1).toIntOrNull()?.let { codePoint(it) } ?: match.value
                else -> when (token) {
                    "lt" -> "<"
                    "gt" -> ">"
                    "amp" -> "&"
                    "quot" -> "\""
                    "apos" -> "'"
                    "nbsp" -> " "
                    else -> match.value
                }
            }
        }

    private fun codePoint(value: Int): String =
        if (value in 0..0x10FFFF) String(Character.toChars(value)) else ""
}
