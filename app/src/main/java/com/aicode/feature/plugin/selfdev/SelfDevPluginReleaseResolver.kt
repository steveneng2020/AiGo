package com.aicode.feature.plugin.selfdev

import com.aicode.feature.plugin.data.index.NoMatchingReleaseException
import com.aicode.feature.plugin.data.index.PluginIndexPlugin
import com.aicode.feature.plugin.data.index.PluginReleaseAsset
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * 不消耗 GitHub API 配额的 Release 解析：公开 releases.atom 拿 tag，再按 tag 拼下载直链；
 * 资产的真实存在性与大小由 HEAD 的 Content-Length 响应头确认。
 */
internal class SelfDevPluginReleaseResolver(
    private val http: OkHttpClient,
    private val assetName: (String, String) -> String,
    private val assetVersion: (String, String) -> String?
) {
    /**
     * atom 与 releases/download 都不受限流影响；镜像加速仍作用于下载地址。
     */
    fun resolve(owner: String, repo: String, plugin: PluginIndexPlugin): PluginReleaseAsset {
        val expected = plugin.version?.let { assetName(plugin.id, it) }
        // 先试主流命名约定 plugin/<短 id>/<版本>，它不依赖 atom 能返回多少条；
        // atom 只给最近 10 个 Release，旧版本插件很可能不在里面。
        val shortId = plugin.id.substringAfterLast('.')
        val tagCandidates = buildList {
            plugin.version?.let { add("plugin/$shortId/$it") }
            addAll(fetchReleaseTags(owner, repo))
            plugin.version?.let {
                add(it)
                add("v$it")
            }
        }.distinct()
        if (tagCandidates.isEmpty()) throw NoMatchingReleaseException("未获取到 Release 列表: $owner/$repo")
        val candidates: List<Pair<String, String>> = if (expected != null) {
            tagCandidates.map { tag -> tag to expected }
        } else {
            tagCandidates.flatMap { tag -> assetNamesOf(owner, repo, tag).map { name -> tag to name } }
        }
        for ((tag, name) in candidates) {
            if (!name.startsWith("${plugin.id}_") || !name.endsWith(".zip")) continue
            val version = plugin.version ?: assetVersion(plugin.id, name) ?: continue
            val url = "https://github.com/$owner/$repo/releases/download/$tag/$name"
            val size = probeAssetSize(url) ?: continue
            return PluginReleaseAsset(pluginId = plugin.id, version = version, name = name, url = url, size = size)
        }
        throw NoMatchingReleaseException("未找到插件资产: ${expected ?: "${plugin.id}_*.zip"}")
    }

    /** 公开的 releases.atom：不消耗 API 配额，按时间倒序返回最近 10 个 Release 的 tag。 */
    private fun fetchReleaseTags(owner: String, repo: String): List<String> = runCatching {
        val request = Request.Builder()
            .url("https://github.com/$owner/$repo/releases.atom")
            .header("User-Agent", "aicode-plugin-index")
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@use emptyList()
            val body = response.body?.string().orEmpty()
            // atom 里的 tag 是 URL 编码的（plugin%2Fname%2F1.0.0），解码后才能拼下载路径。
            Regex("""/releases/tag/([^"<]+)""")
                .findAll(body)
                .map { it.groupValues[1] }
                .map { runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }
                .distinct()
                .toList()
        }
    }.getOrDefault(emptyList())

    /** Release 页面的资产文件名（HTML 展开列表），同样不经过 API。 */
    private fun assetNamesOf(owner: String, repo: String, tag: String): List<String> = runCatching {
        val request = Request.Builder()
            .url("https://github.com/$owner/$repo/releases/expanded_assets/$tag")
            .header("User-Agent", "aicode-plugin-index")
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@use emptyList()
            val body = response.body?.string().orEmpty()
            Regex("""/releases/download/[^"]*/([^"/]+\.zip)""")
                .findAll(body)
                .map { it.groupValues[1] }
                .distinct()
                .toList()
        }
    }.getOrDefault(emptyList())

    /** 探测下载地址是否真实存在，顺便取回字节数；失败返回 null。 */
    private fun probeAssetSize(url: String): Long? = runCatching {
        val request = Request.Builder()
            .url(url)
            .head()
            .header("User-Agent", "aicode-plugin-index")
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@use null
            // OkHttp 把 HEAD 视为无正文，response.body.contentLength() 恒为 0；
            // 真实大小只能读原始 Content-Length 响应头，否则所有候选都会被当不存在。
            response.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0 }
        }
    }.getOrNull()
}
