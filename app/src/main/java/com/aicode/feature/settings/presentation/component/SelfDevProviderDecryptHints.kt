package com.aicode.feature.settings.presentation.component

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aicode.R
import com.aicode.core.theme.Spacing
import com.aicode.feature.agent.domain.repository.ProviderSecretField

/** 解密失败提示：独立自研组件，避免插入上游活跃的 ProviderEditorScreen 主体逻辑。 */
@Composable
internal fun SelfDevProviderDecryptBanner(
    fields: Set<ProviderSecretField>,
    modifier: Modifier = Modifier
) {
    if (fields.isEmpty()) return
    val labels = fields.sortedBy { it.ordinal }.map { stringResource(it.labelRes()) }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.errorContainer
    ) {
        Text(
            text = stringResource(R.string.provider_secret_decrypt_failed_fields, labels.joinToString(" / ")),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.sm)
        )
    }
}

@Composable
internal fun SelfDevProviderDecryptHintText(
    field: ProviderSecretField,
    modifier: Modifier = Modifier
) {
    Text(
        text = stringResource(
            R.string.provider_secret_field_decrypt_failed,
            stringResource(field.labelRes())
        ),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
        modifier = modifier
    )
}

@Composable
internal fun SelfDevProviderDecryptListHint(modifier: Modifier = Modifier) {
    Text(
        text = stringResource(R.string.provider_secret_decrypt_failed),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
        modifier = modifier
    )
}

private fun ProviderSecretField.labelRes(): Int = when (this) {
    ProviderSecretField.API_KEY -> R.string.provider_secret_field_api_key
    ProviderSecretField.API_KEYS -> R.string.provider_secret_field_api_keys
    ProviderSecretField.PROXY_PASSWORD -> R.string.provider_secret_field_proxy_password
    ProviderSecretField.CUSTOM_HEADERS -> R.string.provider_secret_field_custom_headers
    ProviderSecretField.SCRIPT_PARAMS -> R.string.provider_secret_field_script_params
}

/** 编辑页中该字段是否仍未重新填写（填了非空值即隐藏旧失败提示，保存后由仓储清除状态）。 */
internal fun ProviderSecretField.isUnresolvedInEditor(state: ProviderEditorState): Boolean = when (this) {
    ProviderSecretField.API_KEY -> state.apiKey.isBlank()
    ProviderSecretField.API_KEYS -> state.apiKeys.none { it.value.isNotBlank() }
    ProviderSecretField.PROXY_PASSWORD -> state.proxyPassword.isBlank()
    ProviderSecretField.CUSTOM_HEADERS -> state.customHeaders.none { it.first.isNotBlank() }
    ProviderSecretField.SCRIPT_PARAMS -> state.scriptParams.none { it.first.isNotBlank() }
}
