package com.aicode.feature.settings.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aicode.core.util.FileLogger
import com.aicode.feature.agent.domain.root.RootManager
import com.aicode.feature.agent.domain.root.RootSettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 「Root 权限」设置页的状态与操作。
 *
 * 三样状态分开持有而不是合成一个大对象：
 * 开关变化很频繁（用户连续拨），探测结果变化很少（只在进页面和点重测时），
 * 合成一个会让每次拨开关都触发一次重组整个探测卡片。
 */
@HiltViewModel
class RootViewModel @Inject constructor(
    private val rootManager: RootManager,
    private val settings: RootSettingsRepository
) : ViewModel() {

    private companion object {
        const val TAG = "RootViewModel"
    }

    private val _probe = MutableStateFlow<RootManager.Availability?>(null)
    val probe: StateFlow<RootManager.Availability?> = _probe.asStateFlow()

    private val _probing = MutableStateFlow(false)
    val probing: StateFlow<Boolean> = _probing.asStateFlow()

    val enabled: StateFlow<Boolean>
    val skipConfirm: StateFlow<Boolean>
    val privateDataAllowed: StateFlow<Boolean>

    init {
        // 三个开关都用 stateIn 式的收集：DataStore 是冷流，每个订阅各自读一次盘，
        // 页面重组时会重复读。转成 StateFlow 后共享一份。
        enabled = settings.enabledFlow.toStateFlow(initial = false)
        skipConfirm = settings.skipConfirmFlow.toStateFlow(initial = false)
        privateDataAllowed = settings.privateDataFlow.toStateFlow(initial = false)
        refresh(force = true)
    }

    private fun kotlinx.coroutines.flow.Flow<Boolean>.toStateFlow(initial: Boolean): StateFlow<Boolean> {
        val flow = MutableStateFlow(initial)
        viewModelScope.launch {
            runCatching { collect { flow.value = it } }
                .onFailure { FileLogger.w(TAG, "读取 root 开关失败：${it.message}") }
        }
        return flow.asStateFlow()
    }

    /**
     * 重新探测。
     *
     * @param force true 时忽略缓存；进页面用 false（30 秒内不重复执行 su），
     *              用户点「重新检测」用 true。
     */
    fun refresh(force: Boolean = false) {
        viewModelScope.launch {
            _probing.value = true
            runCatching { if (force) rootManager.probeFresh() else rootManager.probe() }
                .onSuccess { _probe.value = it }
                .onFailure {
                    FileLogger.w(TAG, "探测 root 失败：${it.message}")
                    _probe.value = RootManager.Availability.Denied("探测异常：${it.message}")
                }
            _probing.value = false
        }
    }

    fun setEnabled(value: Boolean) {
        viewModelScope.launch { runCatching { settings.setEnabled(value) } }
    }

    fun setSkipConfirm(value: Boolean) {
        viewModelScope.launch { runCatching { settings.setSkipConfirm(value) } }
    }

    fun setPrivateDataAllowed(value: Boolean) {
        viewModelScope.launch { runCatching { settings.setPrivateDataAllowed(value) } }
    }
}
