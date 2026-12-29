package com.aicode.feature.agent.presentation.sessionmgmt.selfdev

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import com.aicode.core.ui.AppIcon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.aicode.R
import com.aicode.core.theme.Radius
import com.aicode.core.theme.Spacing
import compose.icons.FeatherIcons
import compose.icons.feathericons.Archive
import compose.icons.feathericons.Calendar
import compose.icons.feathericons.Check
import compose.icons.feathericons.CheckSquare
import compose.icons.feathericons.Clock
import compose.icons.feathericons.FolderPlus

/**
 * 抽屉工作区「…」菜单追加的目录组织四项：新建文件夹 / 已归档 / 多选 / 排序（最近活动 | 创建时间）。
 * 行版式对齐 WorkspaceMoreSheet 的 WorkspaceAddActionRow（该行为 private，此处自绘同版式）；
 * 排序两项用勾选标记当前模式，不只靠颜色区分。
 */
@Composable
fun SelfDevDrawerOrganizeMenu(
    sortMode: SessionSortMode,
    onNewFolder: () -> Unit,
    onOpenArchived: () -> Unit,
    onBatchSelect: () -> Unit,
    onSortModeChange: (SessionSortMode) -> Unit
) {
    Text(
        text = stringResource(R.string.session_drawer_organize_menu),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = Spacing.xs, vertical = Spacing.sm)
    )
    OrganizeMenuRow(
        icon = FeatherIcons.FolderPlus,
        label = stringResource(R.string.session_folder_new),
        onClick = onNewFolder
    )
    OrganizeMenuRow(
        icon = FeatherIcons.Archive,
        label = stringResource(R.string.session_archived_title),
        onClick = onOpenArchived
    )
    OrganizeMenuRow(
        icon = FeatherIcons.CheckSquare,
        label = stringResource(R.string.chat_batch_select),
        onClick = onBatchSelect
    )
    OrganizeMenuRow(
        icon = FeatherIcons.Clock,
        label = stringResource(R.string.session_sort_recent),
        selected = sortMode == SessionSortMode.RECENT_ACTIVITY,
        onClick = { onSortModeChange(SessionSortMode.RECENT_ACTIVITY) }
    )
    OrganizeMenuRow(
        icon = FeatherIcons.Calendar,
        label = stringResource(R.string.session_sort_created),
        selected = sortMode == SessionSortMode.CREATED_AT,
        onClick = { onSortModeChange(SessionSortMode.CREATED_AT) }
    )
}

@Composable
private fun OrganizeMenuRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    selected: Boolean = false
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.sm))
            .clickable(onClick = onClick)
            .padding(horizontal = Spacing.xs, vertical = Spacing.md),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AppIcon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(Spacing.md))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        if (selected) {
            AppIcon(
                imageVector = FeatherIcons.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}
