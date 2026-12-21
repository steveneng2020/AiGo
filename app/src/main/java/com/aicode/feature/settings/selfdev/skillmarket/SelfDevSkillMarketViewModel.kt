package com.aicode.feature.settings.selfdev.skillmarket

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aicode.feature.workspace.domain.repository.WorkspaceRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

internal fun clearStalePreviewFailure(message: String?): String? =
    message?.takeUnless { it.startsWith("预览失败：") }

@HiltViewModel
class SelfDevSkillMarketViewModel @Inject constructor(
    private val repository: SelfDevSkillMarketRepository,
    private val workspaceRepository: WorkspaceRepository,
    private val onlineSearchService: SelfDevOnlineSkillSearchService,
    private val updater: SelfDevSkillMarketUpdater,
    private val feedbackStore: SelfDevSkillMarketFeedbackStore,
    private val skillConfigRepository: com.aicode.feature.agent.domain.skill.SkillConfigRepository
) : ViewModel() {

    private var baseEntries: List<SelfDevSkillMarketEntry> = emptyList()
    private var onlineSearchJob: Job? = null

    private val _onlineSearch = MutableStateFlow(SelfDevOnlineSearchUiState())
    val onlineSearch: StateFlow<SelfDevOnlineSearchUiState> = _onlineSearch.asStateFlow()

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

    private val _feedback = MutableStateFlow<Map<String, SelfDevSkillMarketFeedback>>(emptyMap())
    val feedback: StateFlow<Map<String, SelfDevSkillMarketFeedback>> = _feedback.asStateFlow()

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
            _loading.value = true
            val loaded = withContext(Dispatchers.IO) {
                runCatching { repository.loadCachedOrBundled() }.getOrDefault(emptyList())
            }
            val records = withContext(Dispatchers.IO) {
                runCatching { repository.installedRecords() }.getOrDefault(emptyMap())
            }
            val feedbackMap = withContext(Dispatchers.IO) {
                runCatching { feedbackStore.load() }.getOrDefault(emptyMap())
            }
            baseEntries = loaded
            _records.value = records
            _feedback.value = feedbackMap
            rebuildEntries()
            _loading.value = false
            refreshInstalled()
        }
        viewModelScope.launch {
            repository.catalogRevision.collect {
                val cached = withContext(Dispatchers.IO) {
                    runCatching { repository.loadCachedCatalog() }.getOrNull()
                }
                if (!cached.isNullOrEmpty()) {
                    baseEntries = cached
                    rebuildEntries()
                }
            }
        }
        viewModelScope.launch {
            workspaceRepository.current.map { it?.path }.distinctUntilChanged().collect { path ->
                _projectKind.value = withContext(Dispatchers.IO) {
                    SelfDevSkillMarketRecommendation.detect(path)
                }
            }
        }
        viewModelScope.launch {
            skillConfigRepository.changes.collect {
                refreshInstalled()
            }
        }
        viewModelScope.launch {
            repository.recordsRevision.collect {
                refreshInstalled()
            }
        }
    }

    fun saveFeedback(entryId: String, rating: Int, comment: String) {
        viewModelScope.launch {
            val updated = withContext(Dispatchers.IO) {
                runCatching { feedbackStore.save(entryId, rating, comment) }.getOrNull()
            } ?: return@launch
            _feedback.value = updated
            _message.value = if (updated.containsKey(entryId)) "已保存评分与评论" else "已清除评分与评论"
        }
    }

    fun clearFeedback(entryId: String) {
        viewModelScope.launch {
            val updated = withContext(Dispatchers.IO) {
                runCatching { feedbackStore.clear(entryId) }.getOrNull()
            } ?: return@launch
            _feedback.value = updated
            _message.value = "已清除评分与评论"
        }
    }

    fun setQuery(value: String) {
        _query.value = value
        scheduleOnlineSearch(value, immediate = false)
    }

    fun searchOnlineNow() {
        scheduleOnlineSearch(_query.value, immediate = true)
    }

    fun retryOnlineSearch() {
        searchOnlineNow()
    }

    fun loadMoreOnline() {
        val current = _onlineSearch.value
        if (current.loading || current.loadingMore || !current.hasMore || current.query.length < 2) return
        val query = current.query
        onlineSearchJob?.cancel()
        _onlineSearch.value = current.copy(loadingMore = true, error = null)
        onlineSearchJob = viewModelScope.launch {
            when (val outcome = onlineSearchService.search(query, current.page + 1)) {
                is SelfDevOnlineSearchOutcome.Success -> {
                    val page = outcome.page
                    val merged = (_onlineSearch.value.results + page.results).distinctBy { it.key }
                    _onlineSearch.value = _onlineSearch.value.copy(
                        loadingMore = false,
                        results = merged,
                        provider = providerLabel(page.provider),
                        page = current.page + 1,
                        hasMore = page.hasMore,
                        fromCache = page.fromCache,
                        error = null
                    )
                }
                is SelfDevOnlineSearchOutcome.Failure -> {
                    _onlineSearch.value = _onlineSearch.value.copy(
                        loadingMore = false,
                        error = outcome.message
                    )
                }
            }
        }
    }

    private fun scheduleOnlineSearch(rawQuery: String, immediate: Boolean) {
        onlineSearchJob?.cancel()
        val query = rawQuery.trim()
        if (query.length < 2) {
            _onlineSearch.value = SelfDevOnlineSearchUiState()
            return
        }
        _onlineSearch.value = SelfDevOnlineSearchUiState(query = query, loading = true)
        onlineSearchJob = viewModelScope.launch {
            if (!immediate) delay(700)
            when (val outcome = onlineSearchService.search(query, page = 1)) {
                is SelfDevOnlineSearchOutcome.Success -> {
                    val page = outcome.page
                    _onlineSearch.value = SelfDevOnlineSearchUiState(
                        query = query,
                        loading = false,
                        results = page.results,
                        provider = providerLabel(page.provider),
                        page = 1,
                        hasMore = page.hasMore,
                        fromCache = page.fromCache,
                        error = null
                    )
                }
                is SelfDevOnlineSearchOutcome.Failure -> {
                    _onlineSearch.value = SelfDevOnlineSearchUiState(
                        query = query,
                        loading = false,
                        error = outcome.message
                    )
                }
            }
        }
    }

    private fun providerLabel(provider: String): String = when (provider) {
        "github" -> "GitHub 仓库搜索"
        "skillsmp" -> "SkillsMP 目录"
        else -> provider
    }

    fun refresh() {
        if (_loading.value) return
        viewModelScope.launch {
            _loading.value = true
            val result = runCatching { updater.refreshIfDue(force = true) }.getOrNull()
            if (result?.success == true) {
                val cached = withContext(Dispatchers.IO) {
                    runCatching { repository.loadCachedCatalog() }.getOrNull()
                }
                if (!cached.isNullOrEmpty()) baseEntries = cached
                rebuildEntries()
                _message.value = when {
                    result.fromCache -> "远程目录不可用，继续显示上次缓存"
                    result.changed -> "已刷新技能目录（${baseEntries.size} 项）"
                    else -> "技能目录已是最新"
                }
            } else if (result == null) {
                _message.value = "刚刚已检查过，请稍后再试"
            } else {
                _message.value = result.message ?: "远程目录不可用，继续显示内置列表"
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
                is SelfDevSkillInstallResult.Success -> "已卸载 ${result.installed.size} 个技能：${result.installed.take(5).joinToString("、")}" +
                    if (result.skipped.isEmpty()) "" else "（${result.skipped.size} 个失败/跳过）"
                is SelfDevSkillInstallResult.Failure -> "卸载失败：${result.reason}"
            }
            refreshInstalled()
        }
    }

    fun loadPreview(entry: SelfDevSkillMarketEntry) {
        val key = entry.id
        if (_previewLoadingId.value != null || _previews.value.containsKey(key)) return
        viewModelScope.launch {
            _previewLoadingId.value = key
            val result = runCatching { repository.previewSkillMarkdown(entry) }
            _previewLoadingId.value = null
            result.onSuccess { text ->
                _previews.value = _previews.value + (key to text)
                _message.value = clearStalePreviewFailure(_message.value)
            }.onFailure {
                _message.value = "预览失败：${it.message ?: "未知错误"}"
            }
        }
    }

    fun loadOnlinePreview(candidate: SelfDevOnlineSkillResult) {
        val key = "online:${candidate.key}"
        if (_previewLoadingId.value != null || _previews.value.containsKey(key)) return
        viewModelScope.launch {
            _previewLoadingId.value = key
            val result = runCatching { repository.previewOnline(candidate) }
            _previewLoadingId.value = null
            result.onSuccess { text ->
                _previews.value = _previews.value + (key to text)
                _message.value = clearStalePreviewFailure(_message.value)
            }.onFailure {
                _message.value = "预览失败：${it.message ?: "未知错误"}"
            }
        }
    }

    fun onlinePreviewKey(candidate: SelfDevOnlineSkillResult): String = "online:${candidate.key}"

    fun onlinePreviewFor(key: String): String? = _previews.value[key]

    fun isOnlinePreviewLoading(candidate: SelfDevOnlineSkillResult): Boolean =
        _previewLoadingId.value == onlinePreviewKey(candidate)

    fun installOnline(candidate: SelfDevOnlineSkillResult) {
        if (_installingId.value != null) return
        val key = "online:${candidate.key}"
        viewModelScope.launch {
            _installingId.value = key
            _message.value = "正在下载并安装「${candidate.name}」…"
            val result = runCatching { repository.installOnline(candidate) }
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

    fun onlineInstalled(candidate: SelfDevOnlineSkillResult): Boolean =
        _records.value.values.any { it.onlineKey == candidate.key }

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

    private fun rebuildEntries() {
        _entries.value = withCustom(withInstalledSnapshots(baseEntries, _records.value))
        recomputeUpdateReminders()
    }

    /** 已安装但在当前目录中消失/在线来源的条目，用安装记录里的快照继续展示与卸载。 */
    private fun withInstalledSnapshots(
        entries: List<SelfDevSkillMarketEntry>,
        records: Map<String, SelfDevSkillMarketInstallRecord>
    ): List<SelfDevSkillMarketEntry> {
        val known = entries.mapTo(HashSet()) { it.id }
        val snapshots = records.values.asSequence()
            .filter { record ->
                val snapshot = record.snapshot ?: return@filter false
                snapshot.id !in known && (record.online || snapshot.online || record.entryId !in known)
            }
            .mapNotNull { record ->
                record.snapshot?.copy(online = record.online || record.snapshot.online, hot = false)
            }
            .distinctBy { it.id }
            .toList()
        return entries + snapshots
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
        rebuildEntries()
    }

    private fun recomputeUpdateReminders() {
        val entries = _entries.value
        val records = _records.value
        _availableUpdateIds.value = SelfDevSkillMarketUpdatePolicy.availableUpdateIds(entries, records)
        _unseenUpdateIds.value = SelfDevSkillMarketUpdatePolicy.unseenUpdateIds(entries, records, seenUpdates)
    }
}
