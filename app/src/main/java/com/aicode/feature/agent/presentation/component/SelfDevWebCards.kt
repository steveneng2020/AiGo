package com.aicode.feature.agent.presentation.component

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import com.aicode.core.ui.AppIcon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.aicode.core.theme.Radius
import com.aicode.core.theme.Spacing
import com.aicode.core.theme.semanticColors
import compose.icons.FeatherIcons
import compose.icons.feathericons.Globe
import compose.icons.feathericons.Link

/**
 * 消息正文里的网页链接卡片：域名 + 路径，点击用系统浏览器打开。
 *
 * 独立成块，不解析 Markdown 结构、不联网取标题：正文仍由 Markdown 渲染，
 * 这里只把其中出现的 URL 额外列成可点击卡片，失败也不会影响正文。
 */
@Composable
internal fun SelfDevWebCards(text: String) {
    val urls = extractSelfDevUrls(text)
    if (urls.isEmpty()) return
    val context = LocalContext.current
    Column(modifier = Modifier.fillMaxWidth().padding(top = Spacing.xs)) {
        urls.forEach { url ->
            val host = runCatching { url.toUri().host }.getOrNull().orEmpty()
            if (host.isBlank()) return@forEach
            val path = runCatching { url.toUri().path }.getOrNull().orEmpty()
            var meta by remember(url) { mutableStateOf<SelfDevWebMeta?>(null) }
            LaunchedEffect(url) { meta = SelfDevWebMetadata.fetch(url) }
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = Spacing.xs)
                    .clickable {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
                        }
                    },
                shape = RoundedCornerShape(Radius.md),
                color = MaterialTheme.semanticColors.cardSurface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.sm),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AppIcon(
                        imageVector = FeatherIcons.Globe,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(Spacing.sm))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = meta?.title ?: host,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!meta?.description.isNullOrBlank()) {
                            Text(
                                text = meta!!.description!!,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.semanticColors.subtleText,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        } else if (path.isNotBlank()) {
                            Text(
                                text = path,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.semanticColors.subtleText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    AppIcon(
                        imageVector = FeatherIcons.Link,
                        contentDescription = null,
                        tint = MaterialTheme.semanticColors.subtleText,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

private val SELFDEV_URL = Regex("""https?://[^\s<>"']+""")

private fun extractSelfDevUrls(text: String): List<String> {
    if (!text.contains("http")) return emptyList()
    return SELFDEV_URL.findAll(text)
        .map { it.value.trimEnd('.', ',', ';', ')', ']', '。', '，', '；', '）') }
        .filter { it.length in 8..2048 }
        .distinct()
        .take(3)
        .toList()
}
