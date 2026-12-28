package com.aicode.feature.agent.presentation.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.aicode.R
import com.aicode.core.theme.Spacing
import compose.icons.FeatherIcons
import compose.icons.feathericons.Image
import compose.icons.feathericons.X

/**
 * 输入框上方的图片插入提示条。
 *
 * 来源可能是剪贴板里的图片，也可能是系统新截图（有些系统截屏只存相册不进剪贴板），
 * 这条提示让用户一键把它变成附件，省掉「点 + → 选图片 → 翻相册找刚截的图」这一步。
 *
 * 整行可点（插入图片）：X 在左侧只收起提示不插入；右端由调用方传入语音麦克风（有提示条时
 * 麦克风上移占用原 X 的位置）。
 */
@Composable
internal fun ClipboardImageHint(
    fromScreenshot: Boolean,
    onClick: () -> Unit,
    onDismiss: () -> Unit,
    trailing: @Composable () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.xs)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(start = 2.dp, end = 2.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // X 只收起提示、不插入：不想用这张图时不必等它自己消失
        //（提示条只在回到聊天页/窗口重新获焦时重查，否则会一直挂着）。
        IconButton(
            onClick = onDismiss,
            modifier = Modifier.size(28.dp)
        ) {
            Icon(
                imageVector = FeatherIcons.X,
                contentDescription = stringResource(R.string.chat_clipboard_image_dismiss),
                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                modifier = Modifier.size(14.dp)
            )
        }
        Spacer(Modifier.width(2.dp))
        Icon(
            imageVector = FeatherIcons.Image,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(14.dp)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = stringResource(
                if (fromScreenshot) R.string.chat_screenshot_image_hint else R.string.chat_clipboard_image_hint
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f)
        )
        trailing()
    }
}
