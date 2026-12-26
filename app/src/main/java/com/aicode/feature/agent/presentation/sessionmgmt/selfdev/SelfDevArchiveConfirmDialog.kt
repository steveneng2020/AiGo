package com.aicode.feature.agent.presentation.sessionmgmt.selfdev

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.aicode.R

/**
 * 归档进行中会话的二次确认：归档会先停掉当前轮（见 SelfDevSessionOrganizer.archiveSessions），
 * 误触的代价是进行中的一轮被中断，所以必须先确认。会话管理页与抽屉批量归档共用。
 */
@Composable
fun SelfDevArchiveConfirmDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.session_archive)) },
        text = { Text(stringResource(R.string.session_archive_confirm_running)) },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(stringResource(R.string.session_archive)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        }
    )
}
