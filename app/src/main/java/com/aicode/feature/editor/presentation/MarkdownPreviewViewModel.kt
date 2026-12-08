package com.aicode.feature.editor.presentation

import android.content.Context
import android.net.Uri
import android.util.Base64
import android.webkit.WebResourceResponse
import androidx.lifecycle.ViewModel
import androidx.webkit.WebViewAssetLoader
import com.aicode.core.util.FileLogger
import com.aicode.feature.workspace.domain.FileAccessProvider
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.net.URLDecoder
import java.nio.file.Paths
import javax.inject.Inject
import kotlin.coroutines.CoroutineContext

/**
 * Markdown 预览页（WebView 渲染）的后端：组装渲染 HTML，并为其提供图片资源。
 *
 * 预览页资源分两路经 [WebViewAssetLoader] 加载：
 * - `/assets/` 由内置 [WebViewAssetLoader.AssetsPathHandler] 提供渲染所需的 JS/CSS；
 * - `/local/` 由 [LocalAssetPathHandler] 从 [FileAccessProvider] 读取（本地模式直读，远程模式 SFTP 下载），
 *   让 README 这类文档里的相对路径图片在两种执行模式下都能显示。
 *
 * `/local/` 后面的路径是「相对工作区根」的路径（由 [baseUrl] 以被预览文件所在目录为基准拼出），
 * 不把 `~` 放进 URL——`~` 在部分 WebView 版本里会被当作需要特殊处理的字符，导致相对资源解析异常。
 */
@HiltViewModel
class MarkdownPreviewViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val fileAccess: FileAccessProvider
) : ViewModel() {

    companion object {
        /** [WebViewAssetLoader] 的默认虚拟 host。 */
        const val ASSET_HOST = "appassets.androidplatform.net"

        private const val ASSET_BASE = "https://$ASSET_HOST/assets/plugin-ui/markdown/"
        private const val LOCAL_PREFIX = "/local/"
        private const val TAG = "MarkdownPreview"

        /** 工作区在容器内的根路径，与 [com.aicode.feature.workspace.domain.WorkspacePathMapper.CONTAINER_ROOT] 一致。 */
        private const val WS_ROOT = "~/workspace"

        /** 深色模式下页面底色，与 github-markdown-css 的 dark 主题一致。 */
        private const val BG_DARK = "#0d1117"
        private const val BG_LIGHT = "#ffffff"
    }

    private val template: String by lazy {
        context.assets.open("plugin-ui/markdown/preview.html").bufferedReader().use { it.readText() }
    }

    /** 最近一次渲染使用的深浅色，供 [LocalAssetPathHandler] 渲染跳转到的 Markdown 时沿用。 */
    @Volatile
    private var currentDark: Boolean = false

    fun assetLoader(execution: CoroutineContext): WebViewAssetLoader = WebViewAssetLoader.Builder()
        .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
        .addPathHandler(LOCAL_PREFIX, LocalAssetPathHandler(execution))
        .build()

    /** 把 markdown 原文注入模板生成预览 HTML；[dark] 决定套用明/暗两套 GitHub 样式。 */
    suspend fun buildHtml(text: String, dark: Boolean): String = withContext(Dispatchers.IO) {
        // 每次预览新文档时清空资源缓存：用户可能刚改过图片/样式，
        // 沿用旧缓存会让预览显示过期内容。
        // 注意不能放在 buildHtmlInternal 里——那个函数也被 LocalAssetPathHandler
        // 用于渲染 Markdown 链接跳转，在那种场景下清缓存会把刚加载的资源全丢掉。
        if (assetCache.isNotEmpty()) {
            assetCache.clear()
            assetCacheBytes = 0L
        }
        buildHtmlInternal(text, dark)
    }

    private fun buildHtmlInternal(text: String, dark: Boolean): String {
        currentDark = dark
        val b64 = Base64.encodeToString(text.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        return template
            .replace("__ASSET_BASE__", ASSET_BASE)
            .replace("__MD_CSS__", if (dark) "github-markdown-dark.css" else "github-markdown-light.css")
            .replace("__HL_CSS__", if (dark) "highlight-github-dark.min.css" else "highlight-github.min.css")
            .replace("__BG__", if (dark) BG_DARK else BG_LIGHT)
            .replace("__MD_B64__", b64)
    }

    /**
     * 预览页 baseUrl：以被预览文件所在目录为基准，markdown 里的相对图片路径（如 `docs/a.png`）
     * 会解析到 `/local/<相对工作区根的目录>/docs/a.png`，由 [containerPathOf] 还原成容器路径读取。
     */
    suspend fun baseUrl(path: String, execution: CoroutineContext): String {
        val dir = withContext(execution) { relativeDirOf(path) }
        val encoded = Uri.encode(dir, "/")
        return if (encoded.isEmpty()) {
            "https://$ASSET_HOST$LOCAL_PREFIX"
        } else {
            "https://$ASSET_HOST$LOCAL_PREFIX$encoded/"
        }
    }

    /**
     * `/local/` 之后的相对路径（相对工作区根）还原为容器路径；解析不出内容时返回 null。
     * 传入的是 WebViewAssetLoader 去掉注册前缀后的 suffix 路径，不带 `/local/`。
     * 归一化把 `..` 收在根内，避免请求跳出工作区。
     */
    fun containerPathOf(relativePath: String): String? {
        val decoded = runCatching { URLDecoder.decode(relativePath, "UTF-8") }.getOrNull() ?: return null
        if (decoded.isEmpty()) return null
        val normalized = runCatching { Paths.get("/$decoded").normalize().toString() }.getOrNull() ?: return null
        val trimmed = normalized.trimStart('/')
        if (trimmed.isEmpty()) return null
        return "$WS_ROOT/$trimmed"
    }

    /** 预览页内某个 URL 指向工作区文件时返回其容器路径；非本地 URL 返回 null。 */
    fun containerPathForUrl(url: Uri): String? {
        if (url.host != ASSET_HOST) return null
        val path = url.path ?: return null
        if (!path.startsWith(LOCAL_PREFIX)) return null
        return containerPathOf(path.removePrefix(LOCAL_PREFIX))
    }

    /** 被预览文件所在目录相对工作区根的路径（无前后斜杠）；不在工作区内时退回工作区根。 */
    private fun relativeDirOf(path: String): String {
        val parent = fileAccess.parentPath(path)?.trimEnd('/') ?: return ""
        return when {
            parent == WS_ROOT -> ""
            parent.startsWith("$WS_ROOT/") -> parent.removePrefix("$WS_ROOT/")
            else -> ""
        }
    }

    /**
     * 预览资源的读取缓存：path → 字节。
     *
     * 为什么需要：`WebViewAssetLoader.PathHandler.handle()` 是**同步**接口，
     * 返回 `WebResourceResponse?`，无法改成 suspend。远程 SFTP 模式下，
     * 一次 Markdown 渲染可能触发几十个图片/样式请求，每个都走一次网络往返，
     * 会把 WebView 的资源加载线程长时间占住（页面白屏、滑不动）。
     *
     * 有缓存后：同一资源只读一次；配合下面的超时，单次最坏等待有上界。
     *
     * 2026-12-08 审计 C 的 S4 指出这个 `runBlocking` 是真实的主线程阻塞。
     * 完整修法需要改 WebView 资源加载方式（自定义 SchemeHandler + 异步预取），
     * 属独立排期；这里先把「同资源重复读」和「无限等待」两个最痛的点消掉。
     */
    private val assetCache = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()

    /**
     * 缓存容量上限（字节）。超限即整体清空。
     *
     * 为什么需要：Markdown 里的图片可能很大（截图、设计稿），无上限的
     * ConcurrentHashMap 会随预览过的文档无限增长，最终 OOM。
     * 不清单个 key 而是整体清空：实现简单，且清空后重建的代价可接受
     * （下一次预览本来就会重新读）。
     */
    private val assetCacheLimitBytes = 32L * 1024 * 1024

    @Volatile
    private var assetCacheBytes = 0L

    /** 缓存条目数与体积的粗略计数，超限时整体清空。 */
    private fun putAsset(path: String, bytes: ByteArray) {
        assetCache[path]?.let { assetCacheBytes -= it.size }
        assetCache[path] = bytes
        assetCacheBytes += bytes.size
        if (assetCacheBytes > assetCacheLimitBytes) {
            FileLogger.d(TAG, "预览资源缓存 ${assetCacheBytes / 1024}KB 超限，整体清空")
            assetCache.clear()
            assetCacheBytes = 0L
        }
    }

    /** 单次读取的超时上界。超时返回 null，由调用方渲染 404 而不是让 WebView 线程一直挂着。 */
    private val assetReadTimeoutMs = 8_000L

    private inner class LocalAssetPathHandler(private val execution: CoroutineContext) : WebViewAssetLoader.PathHandler {
        override fun handle(path: String): WebResourceResponse? {
            val containerPath = containerPathOf(path)
            FileLogger.v(TAG, "预览本地资源: $path -> ${containerPath ?: "null"}")
            if (containerPath == null) {
                FileLogger.w(TAG, "预览资源路径无法解析: $path")
                return notFound()
            }
            // 1) 命中缓存直接返回，不再走网络/磁盘
            val cached = assetCache[containerPath]
            val bytes = cached ?: runCatching {
                // 2) 未命中：带超时读。runBlocking 无法避免（PathHandler 是同步接口），
                //    但用 withTimeoutOrNull 给等待设上界，避免 SFTP 卡死拖住 WebView 线程。
                runBlocking(execution) {
                    kotlinx.coroutines.withTimeoutOrNull(assetReadTimeoutMs) {
                        fileAccess.readBytes(containerPath)
                    }
                }
            }
                .onFailure { FileLogger.w(TAG, "读取预览资源失败: $containerPath", it) }
                .getOrNull()
                ?.also { putAsset(containerPath, it) }

            if (bytes == null) {
                FileLogger.w(TAG, "预览资源读取超时或失败（${assetReadTimeoutMs}ms）: $containerPath")
                return notFound()
            }
            // 预览页里点击本地 Markdown 链接时，直接把目标文件渲染成预览页（浏览器式导航）
            if (isMarkdown(containerPath)) {
                val html = buildHtmlInternal(bytes.toString(Charsets.UTF_8), currentDark)
                return WebResourceResponse(
                    "text/html", "utf-8", 200, "OK", emptyMap(),
                    ByteArrayInputStream(html.toByteArray(Charsets.UTF_8))
                )
            }
            return WebResourceResponse(mimeOf(containerPath), null, ByteArrayInputStream(bytes))
        }
    }

    private fun isMarkdown(path: String): Boolean =
        path.substringAfterLast('.', "").lowercase() in setOf("md", "markdown")

    /** 已命中 `/local/` 但取不到内容：返回 404 而非 null，避免 WebView 当作未拦截而回退去访问网络。 */
    private fun notFound(): WebResourceResponse =
        WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))

    private fun mimeOf(path: String): String = when (val ext = path.substringAfterLast('.', "").lowercase()) {
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "bmp" -> "image/bmp"
        "svg" -> "image/svg+xml"
        "ico" -> "image/x-icon"
        // 文本类（含无扩展名的 LICENSE / README 等）按纯文本返回，预览页里能直接显示而不被当成下载
        "txt", "text", "log", "json", "jsonc", "yml", "yaml", "toml", "ini", "conf", "cfg", "properties",
        "xml", "html", "htm", "css", "js", "mjs", "ts", "tsx", "jsx", "kt", "kts", "java", "py", "rb",
        "go", "rs", "c", "h", "cpp", "hpp", "cs", "php", "swift", "sh", "bash", "zsh", "sql", "gradle",
        "gitignore", "env", "csv" -> "text/plain"
        else -> if (ext.isEmpty()) "text/plain" else "application/octet-stream"
    }
}
