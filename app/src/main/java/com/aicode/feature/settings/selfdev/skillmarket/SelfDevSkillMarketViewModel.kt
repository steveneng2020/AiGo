package com.aicode.feature.settings.selfdev.skillmarket

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aicode.feature.workspace.data.repository.WorkspaceRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@HiltViewModel
class SelfDevSkillMarketViewModel @Inject constructor(
    private val repository: SelfDevSkillMarketRepository,
    private val workspaceRepository: WorkspaceRepository
) : ViewModel() {

    private val _entries = MutableStateFlow<List<SelfDevSkillMarketEntry>>(emptyList())
    val entries: StateFlow<List<SelfDevSkillMarketEntry>> = _entries.asStateFlow()

    private val _projectKind = MutableStateFlow(SelfDevProjectKind.GENERAL)
    val projectKind: StateFlow<SelfDevProjectKind> = _projectKind.asStateFlow()

    private val _customImporting = MutableStateFlow(false)
    val customImporting: StateFlow<Boolean> = _customImporting.asStateFlow()

    private val _customImportError = MutableStateFlow<String?>(null)
    val customImportError: StateFlow<String?> = _customImportError.asStateFlow()

    private val customEntries = linkedMapOf<String, SelfDevSkillMarketEntry>()

    private val _installed = MutableStateFlow<Set<String>>(emptySet())
    val installed: StateFlow<Set<String>> = _installed.asStateFlow()

    private val _records = MutableStateFlow<Map<String, SelfDevSkillMarketInstallRecord>>(emptyMap())
    val records: StateFlow<Map<String, SelfDevSkillMarketInstallRecord>> = _records.asStateFlow()

    private val _availableUpdateIds = MutableStateFlow<Set<String>>(emptySet())
    val availableUpdateIds: StateFlow<Set<String>> = _availableUpdateIds.asStateFlow()

    private val _unseenUpdateIds = MutableStateFlow<Set<String>>(emptySet())
    val unseenUpdateIds: StateFlow<Set<String>> = _unseenUpdateIds.asStateFlow()

    private var seenUpdates: Map<String, String> = emptyMap()

    private val _previews = MutableStateFlow<Map<String, String>>(emptyMap())
    val previews: StateFlow<Map<String, String>> = _previews.asStateFlow()

    private val _previewLoadingId = MutableStateFlow<String?>(null)
    val previewLoadingId: StateFlow<String?> = _previewLoadingId.asStateFlow()

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _installingId = MutableStateFlow<String?>(null)
    val installingId: StateFlow<String?> = _installingId.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    init {
        viewModelScope.launch {
            seenUpdates = withContext(Dispatchers.IO) {
                runCatching { repository.seenUpdates() }.getOrDefault(emptyMap())
            }
            val bundled = repository.loadBundled()
            _entries.value = withCustom(bundled)
            refreshInstalled()
            _loading.value = true
            val remote = repository.loadRemote()
            if (!remote.isNullOrEmpty()) _entries.value = withCustom(remote)
            _loading.value = false
            refreshInstalled()
        }
        viewModelScope.launch {
            workspaceRepository.current.map { it?.path }.distinctUntilChanged().collect { path ->
                _projectKind.value = withContext(Dispatchers.IO) {
                    SelfDevSkillMarketRecommendation.detect(path)
                }
            }
        }
    }

    fun setQuery(value: String) {
        _query.value = value
    }

    fun refresh() {
        if (_loading.value) return
        viewModelScope.launch {
            _loading.value = true
            val remote = repository.loadRemote()
            if (!remote.isNullOrEmpty()) {
                _entries.value = withCustom(remote)
                _message.value = "已刷新技能市场（${remote.size} 项）"
            } else {
                val bundled = repository.loadBundled()
                if (bundled.isNotEmpty()) _entries.value = withCustom(bundled)
                _message.value = "远程注册表不可用，继续显示内置列表"
            }
            _loading.value = false
            refreshInstalled()
        }
    }

    fun install(entry: SelfDevSkillMarketEntry) {
        if (_installingId.value != null) return
        viewModelScope.launch {
            _installingId.value = entry.id
            _message.value = "正在下载并校验「${entry.name}」…"
            val result = installInternal(entry)
            _installingId.value = null
            _message.value = installMessage(entry, result)
            refreshInstalled()
        }
    }

    fun installBundle(bundle: SelfDevSkillMarketBundle) {
        if (_installingId.value != null) return
        viewModelScope.launch {
            val targets = _entries.value.filter { it.id in bundle.entryIds }
            if (targets.isEmpty()) {
                _message.value = "场景包「${bundle.name}」没有可用技能包"
                return@launch
            }
            var installedCount = 0
            val failed = mutableListOf<String>()
            for (entry in targets) {
                _installingId.value = entry.id
                _message.value = "场景包「${bundle.name}」：正在安装 ${entry.name}…"
                when (val result = installInternal(entry)) {
                    is SelfDevSkillInstallResult.Success -> installedCount++
                    is SelfDevSkillInstallResult.Failure -> failed += "${entry.name}（${result.reason}）"
                }
            }
            _installingId.value = null
            _message.value = if (failed.isEmpty()) {
                "场景包「${bundle.name}」安装完成：${targets.size} 个技能包"
            } else {
                "场景包「${bundle.name}」完成 $installedCount/${targets.size}，失败：${failed.joinToString("；")}"
            }
            refreshInstalled()
        }
    }

    fun uninstall(entry: SelfDevSkillMarketEntry) {
        if (_installingId.value != null) return
        viewModelScope.launch {
            _installingId.value = entry.id
            _message.value = "正在卸载「${entry.name}」…"
            val result = runCatching { repository.uninstall(entry) }
                .getOrElse { SelfDevSkillInstallResult.Failure(it.message ?: "卸载失败") }
            _installingId.value = null
            _message.value = when (result) {
                is SelfDevSkillInstallResult.Success -> "已卸载 ${result.installed.size} 个技能：${result.installed.take(5).joinToString("、")}"
                is SelfDevSkillInstallResult.Failure -> "卸载失败：${result.reason}"
            }
            refreshInstalled()
        }
    }

    fun loadPreview(entry: SelfDevSkillMarketEntry) {
        if (_previewLoadingId.value != null || _previews.value.containsKey(entry.id)) return
        viewModelScope.launch {
            _previewLoadingId.value = entry.id
            val result = runCatching { repository.previewSkillMarkdown(entry) }
            _previewLoadingId.value = null
            result.onSuccess { text ->
                _previews.value = _previews.value + (entry.id to text)
            }.onFailure {
                _message.value = "预览失败：${it.message ?: "未知错误"}"
            }
        }
    }

    fun clearCustomImportError() {
        _customImportError.value = null
    }

    fun importCustomGitHub(rawUrl: String, onSuccess: () -> Unit = {}) {
        if (_customImporting.value) return
        viewModelScope.launch {
            _customImporting.value = true
            _customImportError.value = null
            runCatching { repository.entryFromGitHubUrl(rawUrl) }
                .onSuccess { entry ->
                    addCustomEntry(entry)
                    _message.value = "已添加自定义技能条目：${entry.name}"
                    onSuccess()
                }
                .onFailure { error -> _customImportError.value = error.message ?: "GitHub 仓库解析失败" }
            _customImporting.value = false
        }
    }

    fun importCustomLocalZip(fileName: String, bytes: ByteArray, onSuccess: () -> Unit = {}) {
        if (_customImporting.value) return
        viewModelScope.launch {
            _customImporting.value = true
            _customImportError.value = null
            runCatching { repository.entryFromLocalZip(fileName, bytes) }
                .onSuccess { entry ->
                    addCustomEntry(entry)
                    _message.value = "已添加本地技能条目：${entry.name}（仅本次运行有效）"
                    onSuccess()
                }
                .onFailure { error -> _customImportError.value = error.message ?: "本地 ZIP 解析失败" }
            _customImporting.value = false
        }
    }

    private fun addCustomEntry(entry: SelfDevSkillMarketEntry) {
        customEntries[entry.id] = entry
        _entries.value = withCustom(_entries.value)
    }

    private fun withCustom(entries: List<SelfDevSkillMarketEntry>): List<SelfDevSkillMarketEntry> {
        if (customEntries.isEmpty()) return entries
        val custom = customEntries.values.toList()
        return custom + entries.filter { it.id !in customEntries }
    }

    fun clearMessage() {
        _message.value = null
    }

    /** 用户点击「查看」后记录当前更新版本，后续注册表未再变化时不重复提醒。 */
    fun acknowledgeUpdates() {
        val acknowledgements = SelfDevSkillMarketUpdatePolicy.acknowledgements(
            _entries.value,
            _records.value,
            seenUpdates
        )
        if (acknowledgements.isEmpty()) return
        seenUpdates = seenUpdates + acknowledgements
        recomputeUpdateReminders()
        viewModelScope.launch {
            val persisted = runCatching {
                withContext(Dispatchers.IO) { repository.markUpdatesSeen(acknowledgements) }
            }.getOrNull() ?: return@launch
            seenUpdates = seenUpdates + persisted
            recomputeUpdateReminders()
        }
    }

    private suspend fun installInternal(entry: SelfDevSkillMarketEntry): SelfDevSkillInstallResult =
        runCatching { repository.install(entry, overwrite = true) }
            .getOrElse { SelfDevSkillInstallResult.Failure(it.message ?: "安装失败") }

    private fun installMessage(entry: SelfDevSkillMarketEntry, result: SelfDevSkillInstallResult): String =
        when (result) {
            is SelfDevSkillInstallResult.Success -> {
                val skipped = if (result.skipped.isNotEmpty()) "，跳过 ${result.skipped.size} 个同名技能" else ""
                "已安装 ${result.installed.size} 个技能${skipped}：${result.installed.take(5).joinToString("、")}"
            }
            is SelfDevSkillInstallResult.Failure -> "安装失败：${result.reason}"
        }

    private suspend fun refreshInstalled() {
        _installed.value = withContext(Dispatchers.IO) {
            runCatching { repository.installedSkillNames() }.getOrDefault(emptySet())
        }
        _records.value = withContext(Dispatchers.IO) {
            runCatching { repository.installedRecords() }.getOrDefault(emptyMap())
        }
        recomputeUpdateReminders()
    }

    private fun recomputeUpdateReminders() {
        val entries = _entries.value
        val records = _records.value
        _availableUpdateIds.value = SelfDevSkillMarketUpdatePolicy.availableUpdateIds(entries, records)
        _unseenUpdateIds.value = SelfDevSkillMarketUpdatePolicy.unseenUpdateIds(entries, records, seenUpdates)
    }
}
