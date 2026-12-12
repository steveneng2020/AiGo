package com.aicode.feature.settings.presentation

import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aicode.core.util.FileLogger
import com.aicode.feature.agent.domain.root.RootManager
import com.aicode.feature.agent.domain.root.RootSettingsRepository
import com.aicode.feature.agent.domain.virtualdisplay.VirtualDisplayController
import com.aicode.feature.agent.domain.virtualdisplay.VirtualDisplayScreenshot
import com.aicode.feature.agent.domain.virtualdisplay.VirtualDisplayStreamClient
import com.aicode.feature.agent.domain.virtualdisplay.VirtualDisplayStreamSettings
import com.aicode.feature.agent.domain.virtualdisplay.VirtualDisplaySupport
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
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
    private val screenshot: VirtualDisplayScreenshot,
    private val streamSettings: VirtualDisplayStreamSettings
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

    private val streamClient = VirtualDisplayStreamClient()

    /** 实时预览帧；未开流或已断开时为 null。 */
    val streamFrame: StateFlow<Bitmap?> = streamClient.frame
    val streamConnected: StateFlow<Boolean> = streamClient.connected

    private val _streamEnabled = MutableStateFlow(false)
    val streamEnabled: StateFlow<Boolean> = _streamEnabled.asStateFlow()

    val streamFps: StateFlow<Int> = streamSettings.fpsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 2)

    val streamQuality: StateFlow<Float> = streamSettings.qualityFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0.75f)

    /** 开实时预览：先让桥进程开 socket 服务，再由客户端连上收帧。 */
    fun startStream() {
        val active = display.value as? VirtualDisplayController.Snapshot.Active ?: return
        viewModelScope.launch {
            _displayBusy.value = true
            _displayError.value = null
            val fps = streamSettings.fps()
            val quality = streamSettings.quality()
            val name = "aigo_vd_stream_${active.displayId}_${System.currentTimeMillis()}"
            runCatching {
                virtualDisplay.startStream(name, fps, quality)
                streamClient.start(viewModelScope, name)
                _streamEnabled.value = true
            }.onFailure {
                FileLogger.w(TAG, "开实时预览失败：${it.message}")
                _displayError.value = it.message ?: "开实时预览失败"
            }
            _displayBusy.value = false
        }
    }

    fun stopStream() {
        streamClient.stop()
        _streamEnabled.value = false
        viewModelScope.launch { runCatching { virtualDisplay.stopStream() } }
    }

    /** 改帧率/清晰度：正在推流时重开一次，否则只存设置。 */
    fun setStreamFps(fps: Int) {
        viewModelScope.launch {
            streamSettings.setFps(fps)
            if (_streamEnabled.value) restartStream()
        }
    }

    fun setStreamQuality(quality: Float) {
        viewModelScope.launch {
            streamSettings.setQuality(quality)
            if (_streamEnabled.value) restartStream()
        }
    }

    private suspend fun restartStream() {
        val active = display.value as? VirtualDisplayController.Snapshot.Active ?: return
        streamClient.stop()
        runCatching { virtualDisplay.stopStream() }
        val name = "aigo_vd_stream_${active.displayId}_${System.currentTimeMillis()}"
        runCatching {
            virtualDisplay.startStream(name, streamSettings.fps(), streamSettings.quality())
            streamClient.start(viewModelScope, name)
        }.onFailure { _displayError.value = it.message ?: "重开实时预览失败" }
    }

    /** 把任务从主屏交回虚拟屏（台前处理完之后）。 */
    fun handBackToDisplay() {
        val active = display.value as? VirtualDisplayController.Snapshot.Active ?: return
        viewModelScope.launch {
            _displayBusy.value = true
            _displayError.value = null
            runCatching { virtualDisplay.moveToDisplay(active.displayId) }
                .onFailure {
                    FileLogger.w(TAG, "交回虚拟屏失败：${it.message}")
                    _displayError.value = it.message ?: "交回虚拟屏失败"
                }
            _displayBusy.value = false
        }
    }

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
        streamClient.stop()
        _streamEnabled.value = false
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
