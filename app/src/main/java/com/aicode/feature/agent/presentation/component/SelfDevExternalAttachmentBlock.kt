package com.aicode.feature.agent.presentation.component

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import com.aicode.R
import com.aicode.core.theme.Radius
import com.aicode.core.theme.Spacing
import com.aicode.core.ui.ImageSource
import com.aicode.core.ui.ImageViewerRequest
import com.aicode.core.ui.ImageViewer
import com.aicode.core.ui.LocalImageViewer
import com.aicode.feature.agent.domain.model.AgentAttachment
import com.aicode.feature.agent.presentation.AIAgentViewModel
import compose.icons.FeatherIcons
import compose.icons.feathericons.Image
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

@Composable
internal fun SelfDevExternalImageAttachmentBlock(attachment: AgentAttachment, topPadding: Dp) {
    val context = LocalContext.current
    val opener = LocalAttachmentOpener.current
    val viewer = LocalImageViewer.current
    val scope = rememberCoroutineScope()
    var file by remember(attachment, opener) { mutableStateOf<File?>(null) }
    var failed by remember(attachment, opener) { mutableStateOf(false) }
    var loading by remember(attachment, opener) { mutableStateOf(false) }

    val isCurrent = opener.isExternalCurrent(attachment)
    val currentFile = file.takeIf { isCurrent }
    if (currentFile != null) {
        ImageAttachmentBlock(
            attachment = attachment.copy(localPath = currentFile.absolutePath, containerPath = ""),
            topPadding = topPadding,
            canUseFile = { opener.isExternalCurrent(attachment) }
        )
        return
    }

    val requestLoad = {
        if (!loading && opener.isExternalCurrent(attachment)) {
            loading = true
            failed = false
            scope.launch {
                val loaded = loadCurrentExternalAttachmentFile(attachment, opener)
                loading = false
                if (loaded == null) {
                    failed = true
                    Toast.makeText(
                        context,
                        context.getString(R.string.chat_attachment_load_failed),
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    file = loaded
                    viewer.show(
                        ImageViewerRequest(
                            sources = listOf(ImageSource.LocalFile(loaded.absolutePath)),
                            title = attachment.fileName
                        )
                    )
                }
            }
        }
    }

    Surface(
        shape = RoundedCornerShape(Radius.md),
        color = chatMutedSurfaceColor(),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = topPadding)
            .clip(RoundedCornerShape(Radius.md))
            .clickable(
                enabled = opener.isExternalCurrent(attachment) && !loading,
                onClickLabel = stringResource(R.string.chat_attachment_preview, attachment.fileName),
                onClick = requestLoad
            )
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(4f / 3f),
            contentAlignment = Alignment.Center
        ) {
            when {
                loading -> CircularProgressIndicator(strokeWidth = Spacing.xs / 2)
                failed -> Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs)
                ) {
                    Text(
                        text = stringResource(R.string.chat_attachment_load_failed),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (isCurrent) {
                        TextButton(onClick = requestLoad) {
                            Text(text = stringResource(R.string.common_retry))
                        }
                    }
                }
                else -> Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs)
                ) {
                    Icon(
                        imageVector = FeatherIcons.Image,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = stringResource(R.string.chat_attachment_preview, attachment.fileName),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

internal suspend fun loadCurrentExternalAttachmentFile(
    attachment: AgentAttachment,
    opener: AttachmentOpener
): File? {
    return try {
        if (!attachment.hasExternalSource || !opener.isExternalCurrent(attachment)) return null
        val file = opener.loadExternal(attachment) ?: return null
        coroutineContext.ensureActive()
        val isReadable = withContext(Dispatchers.IO) { file.isFile && file.length() > 0L }
        coroutineContext.ensureActive()
        if (isReadable && opener.isExternalCurrent(attachment)) file else null
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
}

internal fun createSelfDevAttachmentOpener(
    context: android.content.Context,
    viewer: ImageViewer,
    viewModel: AIAgentViewModel,
    scope: CoroutineScope
): AttachmentOpener = object : AttachmentOpener {
    override fun open(attachment: AgentAttachment) {
        if (attachment.hasExternalSource) {
            val opener = this
            scope.launch {
                val file = loadCurrentExternalAttachmentFile(attachment, opener)
                if (file == null) {
                    Toast.makeText(
                        context,
                        context.getString(R.string.chat_attachment_load_failed),
                        Toast.LENGTH_SHORT
                    ).show()
                } else if (attachment.isPreviewableImage) {
                    viewer.show(
                        ImageViewerRequest(
                            sources = listOf(ImageSource.LocalFile(file.absolutePath)),
                            title = attachment.fileName
                        )
                    )
                } else {
                    openSentAttachment(
                        context,
                        attachment.copy(localPath = file.absolutePath, containerPath = ""),
                        viewModel.fileAccess
                    )
                }
            }
        } else {
            scope.launch { openSentAttachment(context, attachment, viewModel.fileAccess) }
        }
    }

    override fun isExternalCurrent(attachment: AgentAttachment): Boolean =
        attachment.hasExternalSource && viewModel.isExternalAttachmentCurrent(attachment)

    override suspend fun loadExternal(attachment: AgentAttachment): File? {
        if (!isExternalCurrent(attachment)) return null
        return viewModel.loadExternalAttachment(attachment)
            ?.takeIf { isExternalCurrent(attachment) }
    }
}
