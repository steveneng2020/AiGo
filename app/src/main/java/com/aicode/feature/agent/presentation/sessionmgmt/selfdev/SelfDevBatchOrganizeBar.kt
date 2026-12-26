package com.aicode.feature.agent.presentation.sessionmgmt.selfdev

import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.aicode.R
import com.aicode.core.ui.SelectionActionIconButton
import compose.icons.FeatherIcons
import compose.icons.feathericons.Archive
import compose.icons.feathericons.Folder
import compose.icons.feathericons.Share2

/**
 * selection 工具栏追加的批量目录组织按钮：批量归档 / 批量移文件夹 / 批量分享。
 * 条上已有全选与删除，窄屏放不下三个文字按钮，沿用 SelectionActionIconButton 的图标按钮惯例，
 * contentDescription 携带完整动作文案。
 */
@Composable
fun RowScope.SelfDevBatchOrganizeBar(
    enabled: Boolean,
    onBatchArchive: () -> Unit,
    onBatchMoveFolder: () -> Unit,
    onBatchShare: () -> Unit
) {
    SelectionActionIconButton(
        icon = FeatherIcons.Archive,
        contentDescription = stringResource(R.string.session_batch_archive),
        onClick = onBatchArchive,
        enabled = enabled
    )
    SelectionActionIconButton(
        icon = FeatherIcons.Folder,
        contentDescription = stringResource(R.string.session_batch_move_folder),
        onClick = onBatchMoveFolder,
        enabled = enabled
    )
    SelectionActionIconButton(
        icon = FeatherIcons.Share2,
        contentDescription = stringResource(R.string.session_batch_share),
        onClick = onBatchShare,
        enabled = enabled
    )
}
