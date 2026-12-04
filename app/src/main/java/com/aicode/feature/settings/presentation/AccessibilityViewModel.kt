package com.aicode.feature.settings.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aicode.core.util.FileLogger
import com.aicode.feature.device.a11y.AccessibilityGuard
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 「无障碍服务」设置页的状态。
 *
 * 展示三件事，顺序对应「现在能不能用 → 为什么不能用 → 怎么让它一直能用」：
 * 1. 服务是否连上（权威判据是系统设置里的启用列表，不是内存里的实例）
 * 2. 累计被系统关闭次数（用户看到「第 3 次了」才知道要不要去查省电策略）
 * 3. 自动保持开关 + 当前保护等级（有 root 才能自动写回）
 */
@HiltViewModel
class AccessibilityViewModel @Inject constructor(
    private val guard: AccessibilityGuard
) : ViewModel() {

    private companion object {
        const val TAG = "AccessibilityViewModel"
    }

    /** 界面用的快照。 */
    data class UiState(
        val connected: Boolean = false,
        val inEnabledList: Boolean = false,
        val switchOn: Boolean = false,
        val disabledCount: Int = 0,
        val level: AccessibilityGuard.Level = AccessibilityGuard.Level.OBSERVE_ONLY,
        val keepEnabled: Boolean = false,
        val loading: Boolean = true,
    ) {
        /** 服务是否可用：在启用列表里且总开关打开。 */
        val usable: Boolean get() = inEnabledList && switchOn

        /** 是否被系统从列表里关掉了（用户开过但现在没了）。 */
        val disabledBySystem: Boolean get() = disabledCount > 0 && !usable
    }

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            runCatching { guard.status() }
                .onSuccess { s ->
                    _state.value = UiState(
                        connected = s.connected,
                        inEnabledList = s.inEnabledList,
                        switchOn = s.switchOn,
                        disabledCount = s.disabledCount,
                        level = s.level,
                        keepEnabled = guard.isKeepEnabled(),
                        loading = false,
                    )
                }
                .onFailure {
                    FileLogger.w(TAG, "读取无障碍状态失败：${it.message}")
                    _state.value = _state.value.copy(loading = false)
                }
        }
    }

    fun setKeepEnabled(enabled: Boolean) {
        guard.setKeepEnabled(enabled)
        _state.value = _state.value.copy(keepEnabled = enabled)
    }

    /** 跳系统无障碍设置页。应用层无法自行开启，必须由用户点。 */
    fun openSystemSettings() {
        guard.openSystemSettings()
    }
}
