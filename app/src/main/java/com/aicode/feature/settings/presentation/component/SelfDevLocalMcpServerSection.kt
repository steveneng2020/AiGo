package com.aicode.feature.settings.presentation.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicode.R
import com.aicode.core.theme.Spacing
import com.aicode.core.theme.semanticColors
import com.aicode.core.ui.AppSwitch
import com.aicode.core.ui.SettingsDivider
import com.aicode.core.ui.SettingsGroup
import com.aicode.core.ui.SettingsGroupHeader
import com.aicode.core.ui.SettingsRow
import com.aicode.feature.agent.domain.mcp.selfdev.SelfDevLocalMcpServer
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

@HiltViewModel
class SelfDevLocalMcpServerViewModel @Inject constructor(
    private val server: SelfDevLocalMcpServer
) : ViewModel() {
    val state = server.state

    fun setEnabled(enabled: Boolean) = server.setEnabled(enabled)
}

@Composable
internal fun SelfDevLocalMcpServerSection(
    viewModel: SelfDevLocalMcpServerViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    SettingsGroupHeader(text = stringResource(R.string.settings_local_mcp_title))
    SettingsGroup {
        SettingsRow(
            icon = null,
            iconKey = null,
            title = stringResource(R.string.settings_local_mcp_toggle),
            subtitle = if (state.running) {
                stringResource(R.string.settings_local_mcp_running, state.endpoint)
            } else {
                state.error ?: stringResource(R.string.settings_local_mcp_stopped)
            },
            trailing = {
                AppSwitch(checked = state.running, onCheckedChange = viewModel::setEnabled, modifier = Modifier, enabled = true)
            },
            onClick = null,
            enabled = true,
            modifier = Modifier
        )
        if (state.running) {
            SettingsDivider()
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.lg, vertical = Spacing.sm)) {
                Text(
                    text = stringResource(R.string.settings_local_mcp_token, state.token),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.semanticColors.subtleText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = stringResource(R.string.settings_local_mcp_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.semanticColors.subtleText
                )
            }
        }
    }
}
