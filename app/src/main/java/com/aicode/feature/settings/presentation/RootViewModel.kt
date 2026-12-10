package com.aicode.feature.settings.presentation

import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aicode.core.util.FileLogger
import com.aicode.feature.agent.domain.root.RootManager
import com.aicode.feature.agent.domain.root.RootSettingsRepository
import com.aicode.feature.agent.domain.virtualdisplay.VirtualDisplayController
import com.aicode.feature.agent.domain.virtualdisplay.VirtualDisplayScreenshot
import com.aicode.feature.agent.domain.virtualdisplay.VirtualDisplaySupport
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
    private val settings: RootSettingsRepository,
    private val virtualDisplay: VirtualDisplayController,
    private val screenshot: VirtualDisplayScreenshot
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

    /** 虚拟屏状态，直接透传控制器，不另存一份。 */
    val display: StateFlow<VirtualDisplayController.Snapshot> = virtualDisplay.snapshot

    /** 手动自测的最近一张截图；未截图时为 null。 */
    private val _preview = MutableStateFlow<Bitmap?>(null)
    val preview: StateFlow<Bitmap?> = _preview.asStateFlow()

    /** 自测操作的进行中标志与错误，成功路径不提示（画面本身即结果）。 */
    private val _displayBusy = MutableStateFlow(false)
    val displayBusy: StateFlow<Boolean> = _displayBusy.asStateFlow()

    private val _displayError = MutableStateFlow<String?>(null)
    val displayError: StateFlow<String?> = _displayError.asStateFlow()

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

    /**
     * 建一块默认尺寸的虚拟屏。
     *
     * 用默认尺寸而不是让用户填：这里是自测入口，目的是确认「能不能建起来」，
     * 尺寸调参是后续让 AI 在会话里做的事。
     */
    fun createDisplay() {
        viewModelScope.launch {
            _displayBusy.value = true
            _displayError.value = null
            clearPreview()
            runCatching { virtualDisplay.ensureDisplay() }
                .onFailure {
                    FileLogger.w(TAG, "建虚拟屏失败：${it.message}")
                    _displayError.value = it.message ?: "建屏失败"
                }
            _displayBusy.value = false
        }
    }

    private fun clearPreview() {
        _preview.value = null
    }

    /** 截一张虚拟屏画面当预览。走 screencap -d，不需要额外授权。 */
    fun captureDisplay() {
        viewModelScope.launch {
            _displayBusy.value = true
            _displayError.value = null
            runCatching { screenshot.capture(scale = 0.5f) }
                .onSuccess {
                    if (it.ok) _preview.value = it.bitmap
                    else {
                        _displayError.value = it.error ?: "截图失败"
                    }
                }
                .onFailure {
                    FileLogger.w(TAG, "截虚拟屏失败：${it.message}")
                    _displayError.value = it.message ?: "截图失败"
                }
            _displayBusy.value = false
        }
    }

    /** 释放虚拟屏。不释放的话它会一直挂在系统里，直到进程退出或重启。 */
    fun releaseDisplay() {
        virtualDisplay.close()
        clearPreview()
        _displayError.value = null
    }

    /** 在虚拟屏上启动应用。空屏截图是黑的，自测前必须先拉起一个应用。 */
    fun launchOnDisplay(packageName: String) {
        viewModelScope.launch {
            _displayBusy.value = true
            _displayError.value = null
            runCatching { virtualDisplay.launchOnDisplay(packageName) }
                .onFailure {
                    FileLogger.w(TAG, "在虚拟屏启动 $packageName 失败：${it.message}")
                    _displayError.value = it.message ?: "启动失败"
                }
            _displayBusy.value = false
        }
    }

    /** 把虚拟屏上的任务迁回主屏交给用户。遇到验证码、收银台时用。 */
    fun presentToMain() {
        viewModelScope.launch {
            _displayBusy.value = true
            _displayError.value = null
            runCatching { virtualDisplay.moveToMainDisplay() }
                .onFailure {
                    FileLogger.w(TAG, "迁回主屏失败：${it.message}")
                    _displayError.value = it.message ?: "迁回主屏失败"
                }
            _displayBusy.value = false
        }
    }
}
