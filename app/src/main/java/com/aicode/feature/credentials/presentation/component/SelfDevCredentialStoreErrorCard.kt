package com.aicode.feature.credentials.presentation.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aicode.R
import com.aicode.core.theme.Spacing
import com.aicode.feature.credentials.domain.repository.CredentialStoreState

/** 凭据文件不可读/不可解密时的自研提示卡片：保留原文件，仅提供用户显式重置入口。 */
@Composable
internal fun SelfDevCredentialStoreErrorCard(
    state: CredentialStoreState,
    onReset: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (state == CredentialStoreState.READABLE) return
    val decryptFailed = state == CredentialStoreState.DECRYPT_FAILED
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.errorContainer
    ) {
        Column(
            modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.md)
        ) {
            Text(
                text = stringResource(
                    if (decryptFailed) R.string.credential_store_decrypt_failed_title
                    else R.string.credential_store_unreadable_title
                ),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
            Text(
                text = stringResource(
                    if (decryptFailed) R.string.credential_store_decrypt_failed_desc
                    else R.string.credential_store_unreadable_desc
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.padding(top = Spacing.xs)
            )
            TextButton(
                onClick = onReset,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onErrorContainer),
                modifier = Modifier.padding(top = Spacing.xs)
            ) {
                Text(stringResource(R.string.credential_reset_store))
            }
        }
    }
}
