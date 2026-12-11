package com.aicode.feature.agent.presentation.component

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** 网页标题与摘要：只抓前 256KB，失败静默回退到域名。 */
internal data class SelfDevWebMeta(val title: String?, val description: String?)

internal object SelfDevWebMetadata {
    private const val MAX_BYTES = 256 * 1024
    private val client = OkHttpClient()
    private val cache = ConcurrentHashMap<String, SelfDevWebMeta>()

    suspend fun fetch(url: String): SelfDevWebMeta? {
        cache[url]?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                val request = Request.Builder().url(url).header("User-Agent", "AiGo/1.0").build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use null
                    val body = response.body ?: return@use null
                    val bytes = body.byteStream().readNBytes(MAX_BYTES)
                    val html = bytes.toString(Charsets.UTF_8)
                    val title = Regex("(?is)<title[^>]*>(.*?)</title>").find(html)
                        ?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
                    val description = Regex(
                        "(?is)<meta[^>]+(?:name|property)=[\"'](?:description|og:description)[\"'][^>]+content=[\"'](.*?)[\"']"
                    ).find(html)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
                        ?: Regex(
                            "(?is)<meta[^>]+content=[\"'](.*?)[\"'][^>]+(?:name|property)=[\"'](?:description|og:description)[\"']"
                        ).find(html)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
                    SelfDevWebMeta(title, description).also { cache[url] = it }
                }
            }.getOrNull()
        }
    }
}
