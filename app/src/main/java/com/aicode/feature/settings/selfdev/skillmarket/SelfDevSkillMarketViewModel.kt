package com.aicode.feature.settings.selfdev.skillmarket

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@HiltViewModel
class SelfDevSkillMarketViewModel @Inject constructor(
    private val repository: SelfDevSkillMarketRepository
) : ViewModel() {

    private val _entries = MutableStateFlow<List<SelfDevSkillMarketEntry>>(emptyList())
    val entries: StateFlow<List<SelfDevSkillMarketEntry>> = _entries.asStateFlow()

    private val _installed = MutableStateFlow<Set<String>>(emptySet())
    val installed: StateFlow<Set<String>> = _installed.asStateFlow()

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
            val bundled = repository.loadBundled()
            _entries.value = bundled
            refreshInstalled()
            _loading.value = true
            val remote = repository.loadRemote()
            if (!remote.isNullOrEmpty()) _entries.value = remote
            _loading.value = false
            refreshInstalled()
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
                _entries.value = remote
                _message.value = "已刷新技能市场（${remote.size} 项）"
            } else {
                val bundled = repository.loadBundled()
                if (bundled.isNotEmpty()) _entries.value = bundled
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
            val result = runCatching { repository.install(entry, overwrite = true) }
                .getOrElse { SelfDevSkillInstallResult.Failure(it.message ?: "安装失败") }
            _installingId.value = null
            _message.value = when (result) {
                is SelfDevSkillInstallResult.Success -> {
                    val skipped = if (result.skipped.isNotEmpty()) "，跳过 ${result.skipped.size} 个同名技能" else ""
                    "已安装 ${result.installed.size} 个技能${skipped}：${result.installed.take(5).joinToString("、")}"
                }
                is SelfDevSkillInstallResult.Failure -> "安装失败：${result.reason}"
            }
            refreshInstalled()
        }
    }

    fun clearMessage() {
        _message.value = null
    }

    private suspend fun refreshInstalled() {
        _installed.value = withContext(Dispatchers.IO) {
            runCatching { repository.installedSkillNames() }.getOrDefault(emptySet())
        }
    }
}
