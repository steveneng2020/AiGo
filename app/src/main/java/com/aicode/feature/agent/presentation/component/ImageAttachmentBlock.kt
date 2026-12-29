package com.aicode.feature.agent.presentation.component

import android.widget.Toast
import androidx.compose.foundation.Image as ComposeImage
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import com.aicode.core.ui.AppIcon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.aicode.R
import com.aicode.core.theme.Brand
import com.aicode.core.theme.Radius
import com.aicode.core.theme.Spacing
import com.aicode.core.ui.LocalImageViewer
import com.aicode.core.ui.ThumbnailCache
import com.aicode.feature.agent.domain.model.AgentAttachment
import compose.icons.FeatherIcons
import compose.icons.feathericons.Download
import compose.icons.feathericons.Share2
import compose.icons.feathericons.Image
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 图片附件：4:3 大图块 + 保存/分享操作行。
 *
 * 为什么固定 4:3 而不是按图片原始比例：聊天里同一段消息中的多张图会高低不齐，
 * 滚动时视线不断跳跃。统一裁切比例让每张图占据相同的视觉重量，
 * 点开全屏查看器再按原比例看细节。
 *
 * 用 ContentScale.Crop 而非 Fit：Fit 会在 4:3 的框里留下黑边或白边，
 * 图片反而显得更小。
 */
@Composable
internal fun ImageAttachmentBlock(
    attachment: AgentAttachment,
    topPadding: Dp,
    canUseFile: () -> Boolean
) {
    val context = LocalContext.current
    val viewer = LocalImageViewer.current
    val scope = rememberCoroutineScope()
    val file = remember(attachment.localPath) {
        attachment.localPath.takeIf { it.isNotBlank() }?.let { File(it) }
    }

    // 按实际显示宽度解码，不拿 180px 缩略图去铺 4:3 大图。
    // 图片块宽度 = 屏幕宽减两侧内边距，高度按 4:3 算；取长边（宽度）作为解码上限，
    // 夹在 320..1440：下限保证小屏也够清楚，上限防止大屏/横屏把原图整张解进内存。
    val density = LocalDensity.current
    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val maxEdgePx = remember(screenWidthDp, density) {
        with(density) { screenWidthDp.dp.toPx() }.toInt().coerceIn(320, 1440)
    }

    val bitmap by produceState<ImageBitmap?>(initialValue = null, attachment.localPath) {
        val path = attachment.localPath
        if (path.isBlank()) return@produceState
        value = ThumbnailCache.peek(path)
            ?: withContext(Dispatchers.IO) { ThumbnailCache.load(path, maxEdgePx) }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = topPadding),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        Surface(
            shape = RoundedCornerShape(Radius.md),
            color = chatMutedSurfaceColor(),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(Radius.md))
                .clickable(
                    onClickLabel = stringResource(R.string.chat_attachment_preview, attachment.fileName)
                ) {
                    if (canUseFile()) viewer.show(attachment.toViewerRequest())
                }
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    // 4:3 横图比例。用 aspectRatio 而不是固定高度：
                    // 手机竖屏下宽度撑满时高度才够，平板/横屏也不会变成一条细带。
                    .aspectRatio(4f / 3f),
                contentAlignment = Alignment.Center
            ) {
                val current = bitmap
                if (current != null) {
                    ComposeImage(
                        bitmap = current,
                        contentDescription = attachment.fileName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    AppIcon(
                        FeatherIcons.Image,
                        contentDescription = null,
                        tint = Brand.IconGray,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }
        }

        // 操作行：与截图一致，放在图片下方左对齐。
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.lg),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AttachmentAction(
                icon = FeatherIcons.Download,
                label = stringResource(R.string.chat_attachment_save),
                onClick = {
                    val src = file
                    if (!canUseFile()) {
                        Toast.makeText(
                            context, context.getString(R.string.chat_attachment_load_failed),
                            Toast.LENGTH_SHORT
                        ).show()
                    } else if (src == null || !src.exists()) {
                        Toast.makeText(
                            context, context.getString(R.string.chat_attachment_missing),
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        scope.launch {
                            if (!canUseFile()) return@launch
                            val ok = ImageAttachmentActions.saveToGallery(
                                context = context,
                                source = src,
                                displayName = attachment.fileName.ifBlank { "aigo-image.jpg" },
                                mimeType = attachment.mimeType
                            ) != null
                            Toast.makeText(
                                context,
                                context.getString(
                                    if (ok) R.string.chat_attachment_saved
                                    else R.string.chat_attachment_save_failed
                                ),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
            )
            AttachmentAction(
                icon = FeatherIcons.Share2,
                label = stringResource(R.string.chat_attachment_share),
                onClick = {
                    val src = file
                    if (!canUseFile()) {
                        Toast.makeText(
                            context, context.getString(R.string.chat_attachment_load_failed),
                            Toast.LENGTH_SHORT
                        ).show()
                    } else if (src == null || !src.exists()) {
                        Toast.makeText(
                            context, context.getString(R.string.chat_attachment_missing),
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        ImageAttachmentActions.share(
                            context = context,
                            source = src,
                            mimeType = attachment.mimeType,
                            chooserTitle = context.getString(R.string.chat_attachment_share)
                        )
                    }
                }
            )
        }
    }
}

/** 图片下方的文字操作按钮：图标 + 短标签，无背景，压低视觉重量。 */
@Composable
private fun AttachmentAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(Radius.sm))
            .clickable(onClick = onClick)
            .padding(horizontal = Spacing.xs, vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        AppIcon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(14.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
