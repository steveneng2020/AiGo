package com.aicode.feature.agent.presentation.component

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.aicode.core.theme.Spacing
import com.aicode.core.ui.ThumbnailCache
import com.aicode.feature.agent.domain.model.AgentAttachment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 排队项下最多铺几张缩略图，超出用「+N」表示。 */
private const val MAX_QUEUED_THUMBNAILS = 5

/** 排队消息尚未落库，在队列项下展示本机可预览的图片。 */
@Composable
internal fun QueuedImageThumbnails(attachments: List<AgentAttachment>) {
    val queuedImages = attachments.filter { it.isPreviewableImage && it.localPath.isNotBlank() }
    if (queuedImages.isEmpty()) return

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 40.dp, end = Spacing.md, bottom = Spacing.xs),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        queuedImages.take(MAX_QUEUED_THUMBNAILS).forEach { att ->
            val bmp by produceState<ImageBitmap?>(
                initialValue = ThumbnailCache.peek(att.localPath),
                att.localPath
            ) {
                if (value == null) {
                    value = withContext(Dispatchers.IO) {
                        ThumbnailCache.load(att.localPath)
                    }
                }
            }
            val current = bmp
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            ) {
                if (current != null) {
                    Image(
                        bitmap = current,
                        contentDescription = att.fileName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
        val hidden = queuedImages.size - MAX_QUEUED_THUMBNAILS
        if (hidden > 0) {
            Box(
                modifier = Modifier.size(44.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "+$hidden",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
