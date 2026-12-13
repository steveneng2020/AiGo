package com.aicode.feature.editor.presentation

import java.net.URLDecoder
import java.nio.file.Paths
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** 本地资源的发现和有界预取；文件后端、缓存与 WebView 均由调用方持有。 */
internal object MarkdownLocalAssetPrefetchPolicy {
    private const val MAX_PREFETCHES = 16
    private const val MAX_DEPTH = 2
    private const val MAX_TEXT_BYTES = 512 * 1024
    private val scheme = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")
    private val referencePattern = Regex(
        """!?\[[^]]*\]\(([^)]+)\)|<img\b[^>]*\bsrc=["']([^"']+)["']""",
        RegexOption.IGNORE_CASE
    )

    fun relativeDirOf(parent: String?, workspaceRoot: String): String {
        val dir = parent?.trimEnd('/') ?: return ""
        return if (dir.startsWith("$workspaceRoot/")) dir.removePrefix("$workspaceRoot/") else ""
    }

    // URL 路径不是表单值，字面 + 不代表空格。只解码引用，不解码已经是文件名的 baseDir。
    private fun decodePath(encoded: String): String? = try {
        URLDecoder.decode(encoded.replace("+", "%2B"), "UTF-8")
    } catch (_: IllegalArgumentException) {
        null
    }

    fun containerPathOf(encoded: String, workspaceRoot: String): String? =
        decodePath(encoded)?.let { containerPathFromDecoded(it, workspaceRoot) }

    fun containerPathFromDecoded(decoded: String, workspaceRoot: String): String? {
        if (decoded.isEmpty() || decoded.startsWith('/')) return null
        val normalized = runCatching { Paths.get("/$decoded").normalize().toString() }.getOrNull() ?: return null
        return normalized.trimStart('/').takeIf { it.isNotEmpty() }?.let { "$workspaceRoot/$it" }
    }

    private fun references(text: String, baseDir: String, workspaceRoot: String): Sequence<String> =
        referencePattern.findAll(text).mapNotNull { match ->
            val ref = (match.groups[1]?.value ?: match.groups[2]?.value)?.trim() ?: return@mapNotNull null
            val path = ref.substringBefore('#').substringBefore('?')
            if (path.isEmpty() || path.startsWith('/') || scheme.containsMatchIn(path)) return@mapNotNull null
            val decoded = decodePath(path) ?: return@mapNotNull null
            if (decoded.startsWith('/')) return@mapNotNull null
            containerPathFromDecoded(if (baseDir.isEmpty()) decoded else "$baseDir/$decoded", workspaceRoot)
        }

    suspend fun prefetch(
        text: String,
        path: String,
        workspaceRoot: String,
        directoryOf: suspend (String) -> String,
        readAndCache: suspend (String) -> ByteArray?
    ) = coroutineScope {
        val documents = ArrayDeque<Triple<String, String, Int>>()
        documents.addLast(Triple(path, text, 0))
        val visited = mutableSetOf<String>()
        val reads = Semaphore(4)
        while (documents.isNotEmpty() && visited.size < MAX_PREFETCHES) {
            val (documentPath, documentText, depth) = documents.removeFirst()
            val remaining = MAX_PREFETCHES - visited.size
            val paths = references(documentText, directoryOf(documentPath), workspaceRoot)
                .filter { visited.add(it) }.take(remaining).toList()
            paths.map { asset -> async { asset to reads.withPermit { readAndCache(asset) } } }.awaitAll()
                .forEach { (asset, bytes) ->
                    if (depth < MAX_DEPTH && bytes != null && bytes.size <= MAX_TEXT_BYTES && isMarkdown(asset)) {
                        documents.addLast(Triple(asset, bytes.toString(Charsets.UTF_8), depth + 1))
                    }
                }
        }
    }

    fun isMarkdown(path: String): Boolean =
        path.substringAfterLast('.', "").let { it.equals("md", true) || it.equals("markdown", true) }
}
