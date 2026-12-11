package com.aicode.feature.handoff.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aicode.core.util.FileLogger
import com.aicode.feature.handoff.domain.HandoffSettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * 「自动交接」设置页。
 *
 * 三个控件对应截图：开关、触发阈值（滑杆，单位 tokens）、摘要模型（点选）。
 *
 * 阈值用滑杆而不是输入框：这个数值的量级（千万级 tokens）用户很难凭感觉写出合理值，
 * 滑杆直接把可选范围框住。
 */
@HiltViewModel
class HandoffSettingsViewModel @Inject constructor(
    private val settings: HandoffSettingsRepository
) : ViewModel() {

    private companion object {
        const val TAG = "HandoffSettingsVM"
    }

    data class UiState(
        val enabled: Boolean = false,
        val threshold: Long = HandoffSettingsRepository.DEFAULT_THRESHOLD,
        val summaryProviderId: String = "",
        val summaryModel: String = "",
        val loading: Boolean = true,
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            runCatching {
                combine(
                    settings.enabledFlow,
                    settings.thresholdFlow,
                    settings.summaryProviderFlow,
                    settings.summaryModelFlow,
                ) { enabled, threshold, providerId, model ->
                    UiState(
                        enabled = enabled,
                        threshold = threshold,
                        summaryProviderId = providerId,
                        summaryModel = model,
                        loading = false,
                    )
                }.collect { _state.value = it }
            }.onFailure { FileLogger.w(TAG, "订阅交接设置失败：${it.message}") }
        }
    }

    fun setEnabled(value: Boolean) {
        _state.value = _state.value.copy(enabled = value)
        viewModelScope.launch { settings.setEnabled(value) }
    }

    fun setThreshold(value: Long) {
        _state.value = _state.value.copy(threshold = value)
        viewModelScope.launch { settings.setThreshold(value) }
    }

    fun setSummaryModel(providerId: String, model: String) {
        _state.value = _state.value.copy(summaryProviderId = providerId, summaryModel = model)
        viewModelScope.launch { settings.setSummaryModel(providerId, model) }
    }

    fun clearSummaryModel() {
        _state.value = _state.value.copy(summaryProviderId = "", summaryModel = "")
        viewModelScope.launch { settings.clearSummaryModel() }
    }
}
