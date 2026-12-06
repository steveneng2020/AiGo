package com.aicode.feature.handoff.presentation.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicode.R
import com.aicode.core.theme.Spacing
import com.aicode.core.theme.semanticColors
import com.aicode.core.ui.AppSwitch
import com.aicode.feature.handoff.presentation.HandoffSettingsViewModel
import com.aicode.feature.settings.domain.model.ModelMetadata
import com.aicode.feature.settings.domain.model.AIProviderConfig
import com.aicode.feature.settings.presentation.component.ModelSelectionSheet
import com.aicode.feature.settings.presentation.component.SettingsGroup
import com.aicode.feature.settings.presentation.component.SettingsRow
import compose.icons.FeatherIcons
import compose.icons.feathericons.Cpu
import compose.icons.feathericons.RefreshCw

/** 阈值滑杆的档位：50M 到 2000M。 */
private val THRESHOLD_STEPS_MILLIONS = listOf(
    50, 60, 80, 100, 120, 150, 200, 300, 400, 500, 600, 800, 1000, 1500, 2000
)

/**
 * 「自动交接」设置页。
 *
 * 版式对齐截图：开关 → 阈值滑杆（右侧显示当前值）→ 摘要模型 → 底部机制说明。
 */
@Composable
internal fun HandoffSettingsSection(
    providers: List<AIProviderConfig>,
    modelMetadata: Map<String, ModelMetadata>,
    viewModel: HandoffSettingsViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var showModelSheet by remember { mutableStateOf(false) }

    val steps = THRESHOLD_STEPS_MILLIONS
    val currentStep = steps.indexOfFirst { it * 1_000_000 >= state.threshold }
        .let { if (it < 0) steps.lastIndex else it }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Spacing.lg)
            .padding(bottom = Spacing.xl),
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        SettingsGroup {
            SettingsRow(
                icon = FeatherIcons.RefreshCw,
                title = stringResource(R.string.handoff_enable),
                subtitle = stringResource(R.string.handoff_enable_summary),
                trailing = {
                    AppSwitch(
                        checked = state.enabled,
                        onCheckedChange = viewModel::setEnabled,
                    )
                }
            )
        }

        // 后两项只在开启后才有意义，关着时置灰但保留可见——
        // 让用户知道还有这些选项，而不是开关消失后以为没有。
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.sm),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.handoff_threshold),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (state.enabled) MaterialTheme.colorScheme.onSurface
                    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                )
                Text(
                    text = stringResource(R.string.handoff_threshold_value, steps[currentStep]),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = if (state.enabled) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                )
            }
            Slider(
                value = currentStep.toFloat(),
                onValueChange = { v ->
                    val idx = v.toInt().coerceIn(0, steps.lastIndex)
                    viewModel.setThreshold(steps[idx] * 1_000_000)
                },
                valueRange = 0f..steps.lastIndex.toFloat(),
                steps = steps.size - 2,
                enabled = state.enabled,
                colors = SliderDefaults.colors(
                    disabledThumbColor = MaterialTheme.colorScheme.outlineVariant,
                    disabledActiveTrackColor = MaterialTheme.colorScheme.outlineVariant,
                ),
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                text = stringResource(R.string.handoff_threshold_hint, steps[currentStep]),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.semanticColors.subtleText,
                modifier = Modifier.padding(horizontal = Spacing.sm)
            )
        }

        SettingsGroup {
            SettingsRow(
                icon = FeatherIcons.Cpu,
                title = stringResource(R.string.handoff_summary_model),
                subtitle = if (state.summaryModel.isBlank()) {
                    stringResource(R.string.handoff_summary_model_unset)
                } else {
                    state.summaryModel
                },
                enabled = state.enabled,
                onClick = { showModelSheet = true }
            )
        }

        Text(
            text = stringResource(R.string.handoff_mechanism_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.semanticColors.subtleText,
            modifier = Modifier.padding(horizontal = Spacing.sm)
        )
    }

    if (showModelSheet) {
        ModelSelectionSheet(
            title = stringResource(R.string.handoff_summary_model),
            noModelsText = stringResource(R.string.handoff_no_models),
            providers = providers,
            currentProviderId = state.summaryProviderId,
            currentModel = state.summaryModel,
            modelMetadata = modelMetadata,
            onSelect = { providerId, model ->
                viewModel.setSummaryModel(providerId, model)
                showModelSheet = false
            },
            onClear = {
                viewModel.clearSummaryModel()
                showModelSheet = false
            },
            onDismiss = { showModelSheet = false }
        )
    }
}
