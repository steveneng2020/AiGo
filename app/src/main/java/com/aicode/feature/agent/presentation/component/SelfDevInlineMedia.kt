package com.aicode.feature.agent.presentation.component

import android.annotation.SuppressLint
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import com.aicode.core.theme.Spacing

private val SELFDEV_VIDEO = Regex("""https?://[^\s<>"']+\.(?:mp4|webm|m3u8)(?:\?[^\s<>"']*)?""", RegexOption.IGNORE_CASE)
private val SELFDEV_HTML = Regex("""(?is)<(?:html|body|div|table|section|article|details|iframe)\b.*?>""")

/**
 * 消息里的视频链接与 HTML 片段：内联渲染，不跳浏览器。
 *
 * 视频用系统 VideoView（带控制条、点击才播放）；HTML 用禁用 JS、禁止文件访问与网络加载的
 * WebView，避免消息内容读取本地文件或外发数据。两者都限高并裁圆角，失败不影响正文。
 */
@Composable
internal fun SelfDevInlineMedia(text: String) {
    val videoUrl = SELFDEV_VIDEO.find(text)?.value
    if (videoUrl != null) {
        AndroidView(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = Spacing.xs)
                .height(220.dp)
                .clip(RoundedCornerShape(12.dp)),
            factory = { context ->
                VideoView(context).apply {
                    setMediaController(MediaController(context).also { it.setAnchorView(this) })
                    setVideoURI(videoUrl.toUri())
                    setOnPreparedListener { it.isLooping = false }
                }
            }
        )
        return
    }
    if (!text.contains('<') || !SELFDEV_HTML.containsMatchIn(text)) return
    val html = text.substring(text.indexOf('<')).take(64_000)
    AndroidView(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = Spacing.xs)
            .height(260.dp)
            .clip(RoundedCornerShape(12.dp)),
        factory = { context -> createSandboxedWebView(context) },
        update = { it.loadDataWithBaseURL(null, html, "text/html", "utf-8", null) }
    )
}

@SuppressLint("SetJavaScriptEnabled")
private fun createSandboxedWebView(context: android.content.Context): WebView =
    WebView(context).apply {
        settings.javaScriptEnabled = false
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.domStorageEnabled = false
        settings.blockNetworkLoads = true
        // 让 WebView 不吞掉纵向滑动：消息列表在它外面滚动，HTML 只做静态展示。
        isNestedScrollingEnabled = true
        overScrollMode = android.view.View.OVER_SCROLL_NEVER
        webViewClient = WebViewClient()
    }
