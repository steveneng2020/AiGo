package com.aicode.feature.agent.presentation.sessionmgmt.selfdev

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.aicode.R
import com.aicode.core.theme.Spacing
import com.aicode.core.theme.semanticColors
import compose.icons.FeatherIcons
import compose.icons.feathericons.Archive
import compose.icons.feathericons.Folder
import compose.icons.feathericons.Share2

/**
 * 会话菜单的目录组织三行：移到文件夹 / 归档 / 分享。
 * 版式与 SessionManagementPanels 的 ManagedSheetActionRow 一致（该行为 private，此处自绘同版式）；
 * 归档行带副标题提示会停掉进行中的一轮。分享实现由调用方经 onShare 接入 SelfDevSessionShare。
 */
@Composable
fun SelfDevSessionOrganizeRows(
    onMoveFolder: () -> Unit,
    onArchive: () -> Unit,
    onShare: () -> Unit
) {
    OrganizeSheetRow(
        icon = FeatherIcons.Folder,
        label = stringResource(R.string.session_folder_move_to),
        tint = MaterialTheme.colorScheme.onSurface,
        onClick = onMoveFolder
    )
    OrganizeSheetRow(
        icon = FeatherIcons.Archive,
        label = stringResource(R.string.session_archive),
        subtitle = stringResource(R.string.session_archive_confirm_running),
        tint = MaterialTheme.colorScheme.onSurface,
        onClick = onArchive
    )
    OrganizeSheetRow(
        icon = FeatherIcons.Share2,
        label = stringResource(R.string.session_share),
        tint = MaterialTheme.colorScheme.onSurface,
        onClick = onShare
    )
}

@Composable
private fun OrganizeSheetRow(
    icon: ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit,
    subtitle: String? = null
) {
    Surface(onClick = onClick, color = Color.Transparent) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.lg, vertical = Spacing.md),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = tint)
            Spacer(Modifier.width(Spacing.lg))
            Column {
                Text(text = label, style = MaterialTheme.typography.bodyLarge, color = tint)
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.semanticColors.subtleText
                    )
                }
            }
        }
    }
}
