package com.aicode.feature.settings.presentation.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.aicode.R

/**
 * 多 Key 的备注输入行。
 *
 * 独立成块：备注是 AiGo 自加字段，不塞进上游 Key 卡片的编辑逻辑；
 * 上游若以后支持备注，删掉本文件与调用点即可。
 */
@Composable
internal fun SelfDevProviderKeyNoteRow(
    note: String,
    onNoteChange: (String) -> Unit
) {
    ProviderTextFieldRow(
        label = stringResource(R.string.provider_key_note),
        value = note,
        onValueChange = onNoteChange,
        placeholder = stringResource(R.string.provider_key_note_placeholder),
        trailing = null,
        isError = false,
        supportingText = null
    )
}
