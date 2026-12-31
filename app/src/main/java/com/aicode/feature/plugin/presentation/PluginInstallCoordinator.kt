package com.aicode.feature.plugin.presentation

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.aicode.core.plugin.LocalizedText
import com.aicode.core.util.FileLogger
import com.aicode.feature.plugin.data.PluginDevPackageBuilder
import com.aicode.feature.plugin.data.index.NoMatchingReleaseException
import com.aicode.feature.plugin.data.index.PluginIndexClient
import com.aicode.feature.plugin.data.index.PluginRepositoryApiException
import com.aicode.feature.plugin.data.index.PluginOfficialRepositories
import com.aicode.feature.plugin.data.index.PluginReleaseAsset
import com.aicode.feature.plugin.data.index.parseGitHubRepository
import com.aicode.feature.plugin.domain.PluginError
import com.aicode.feature.plugin.domain.PluginErrorCode
import com.aicode.feature.plugin.domain.PluginInstallOrigin
import com.aicode.feature.plugin.domain.PluginInstallResult
import com.aicode.feature.plugin.domain.PluginManager
import com.aicode.feature.plugin.domain.PluginManifest
import com.aicode.feature.plugin.domain.PluginManifestParser

import com.aicode.feature.plugin.domain.PluginPreview
import com.aicode.feature.plugin.domain.PluginPreviewResult
import com.aicode.feature.plugin.overlay.PluginOverlayManager
import com.aicode.feature.plugin.runtime.PluginHookDispatcher
import com.aicode.feature.plugin.runtime.PluginProviderRegistrar
import com.aicode.feature.plugin.runtime.PluginRuntimeManager
import com.aicode.feature.plugin.runtime.PluginTerminalRunner
import com.aicode.feature.plugin.runtime.PluginTipManager
import com.aicode.feature.plugin.selfdev.SelfDevPluginConfirmTracker
import com.aicode.feature.plugin.selfdev.SelfDevPluginProviderSync
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class RepositoryResolveRequestGeneration {
    private var current = 0L

    @Synchronized
    fun next(): Long = ++current

    @Synchronized
    fun runIfCurrent(request: Long, action: () -> Unit): Boolean {
        if (request != current) return false
        action()
        return true
    }
}

internal fun repositoryAssetIdentityMatches(
    manifest: PluginManifest,
    asset: PluginReleaseAsset,
    repository: String
): Boolean {
    val manifestRepository = parseGitHubRepository(normalizeRepositoryInput(manifest.repository)) ?: return false
    val selectedRepository = parseGitHubRepository(normalizeRepositoryInput(repository)) ?: return false
    return manifest.id == asset.pluginId &&
        manifest.version.toString() == asset.version &&
        manifestRepository.first.equals(selectedRepository.first, ignoreCase = true) &&
        manifestRepository.second.equals(selectedRepository.second, ignoreCase = true)
}


/**
 * 插件安装协调器：本地导入、在线预览、确认安装、启停与卸载，以及这些流程对运行时资源
 * （进程、终端、浮层、提示、提供商）与旧授权的收尾。
 *
 * 不持有协程作用域：所有动作经 [scope] 参数在调用方作用域执行。
 */
class PluginInstallCoordinator @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val manager: PluginManager,
    private val client: PluginIndexClient,
    private val pluginRuntimeManager: PluginRuntimeManager,
    private val pluginHookDispatcher: PluginHookDispatcher,
    private val overlayManager: PluginOverlayManager,
    private val pluginTerminalRunner: PluginTerminalRunner,
    private val pluginProviderRegistrar: PluginProviderRegistrar,
    private val tipManager: PluginTipManager,
    private val grants: PluginGrantsState,
    private val devProjects: PluginDevProjectsCoordinator
) {
    private val pluginProviderSync = SelfDevPluginProviderSync(pluginProviderRegistrar) { message, cause ->
        FileLogger.e(TAG, message, cause)
    }

    private val _importState = MutableStateFlow<PluginImportState>(PluginImportState.Idle)
    val importState: StateFlow<PluginImportState> = _importState.asStateFlow()

    private val _batchState = MutableStateFlow<PluginBatchUiState?>(null)
    val batchState: StateFlow<PluginBatchUiState?> = _batchState.asStateFlow()

    private var batchJob: Job? = null
    private var batchQueue: PluginBatchQueue<PluginBatchItem>? = null
    private var batchDecision: CompletableDeferred<PluginBatchDecision>? = null
    private val batchPluginNames = mutableMapOf<Int, LocalizedText>()

    private enum class PluginBatchDecision { CONFIRM, SKIP, STOP }

    private val _repositoryResolve = MutableStateFlow<PluginRepositoryResolveState>(PluginRepositoryResolveState.Idle)
    val repositoryResolve: StateFlow<PluginRepositoryResolveState> = _repositoryResolve.asStateFlow()
    private val repositoryResolveGeneration = RepositoryResolveRequestGeneration()


    private val pendingEnabled = ConcurrentHashMap<String, Boolean>()
    private val _pendingToggles = MutableStateFlow<Map<String, Boolean>>(emptyMap())

    /** 正在切换启停的插件及其目标状态；同一插件切换完成前再次点击会被忽略。 */
    val pendingToggles: StateFlow<Map<String, Boolean>> = _pendingToggles.asStateFlow()

    private fun beginToggle(id: String, enabled: Boolean): Boolean {
        if (pendingEnabled.putIfAbsent(id, enabled) != null) return false
        _pendingToggles.value = pendingEnabled.toMap()
        return true
    }

    private fun endToggle(id: String) {
        pendingEnabled.remove(id)
        _pendingToggles.value = pendingEnabled.toMap()
    }

    fun import(uri: Uri, scope: CoroutineScope) {
        importBatch(listOf(uri), scope)
    }

    /**
     * 按选择顺序逐个读取、安装；同一时刻只保留一个暂存包，
     * 当前项确认 / 完成 / 失败 / 跳过后才 preview 下一项。
     */
    fun importBatch(uris: List<Uri>, scope: CoroutineScope) {
        if (uris.isEmpty()) return
        if (isBatchActive()) return
        val current = _importState.value
        if (current !is PluginImportState.Idle && current !is PluginImportState.Failed) return
        _importState.value = PluginImportState.Idle
        val items = uris.map { uri -> PluginBatchItem(uri, queryDisplayName(uri)) }
        val queue = PluginBatchQueue(items)
        batchPluginNames.clear()
        batchQueue = queue
        batchDecision = null
        _batchState.value = batchUiState(
            queue = queue,
            phase = if (queue.isFinished) PluginBatchUiPhase.FINISHED else PluginBatchUiPhase.PROCESSING,
            currentItem = queue.currentItem,
            currentPluginName = null,
            installing = false
        )
        batchJob = scope.launch { runBatch(queue, scope) }
    }

    private suspend fun runBatch(queue: PluginBatchQueue<PluginBatchItem>, scope: CoroutineScope) {
        var pendingPreview: PluginPreview? = null
        var pendingItem: PluginBatchItem? = null
        try {
            while (!queue.isFinished) {
                when (queue.step) {
                    PluginBatchStep.PREVIEW -> {
                        val index = queue.currentIndex
                        val item = queue.currentItem ?: break
                        pendingPreview = null
                        pendingItem = item
                        publishBatch(queue, PluginBatchUiPhase.PROCESSING, item, null, installing = false)
                        val result = previewUri(item.uri)
                        // 读取期间用户跳过或停止：丢弃当前暂存包，不再进入确认 / 安装。
                        if (queue.isFinished || queue.currentIndex != index) {
                            if (result is PluginPreviewResult.Ready) manager.discard(result.preview.token)
                            pendingItem = null
                            continue
                        }
                        when (result) {
                            is PluginPreviewResult.Failed -> {
                                queue.previewFailed(
                                    result.errors.firstOrNull()
                                        ?: PluginError(PluginErrorCode.ARCHIVE_UNREADABLE)
                                )
                                pendingItem = null
                                publishBatch(queue, phaseFor(queue), queue.currentItem, null, installing = false)
                            }
                            is PluginPreviewResult.Ready -> {
                                val preview = result.preview
                                batchPluginNames[index] = preview.manifest.name
                                pendingPreview = preview
                                val source = resolveLocalPluginSource(preview.manifest.repository)
                                val requiresManualConfirmation = source.requiresManualConfirmation &&
                                    !SelfDevPluginConfirmTracker.shared.shouldSkipConfirmation(
                                        SelfDevPluginConfirmTracker.key(
                                            preview.manifest.id,
                                            preview.manifest.version.toString(),
                                            preview.manifest.repository
                                        )
                                    )
                                if (requiresManualConfirmation) {
                                    queue.previewSucceeded(true)
                                    batchDecision = CompletableDeferred()
                                    _importState.value = PluginImportState.Preview(
                                        preview = preview,
                                        origin = PluginInstallOrigin(),
                                        expectedRepository = source.expectedRepository,
                                        officialSource = source.officialSource,
                                        batchPosition = index + 1,
                                        batchTotal = queue.total
                                    )
                                    publishBatch(
                                        queue,
                                        PluginBatchUiPhase.AWAITING_CONFIRMATION,
                                        item,
                                        preview.manifest.name,
                                        installing = false
                                    )
                                } else {
                                    queue.previewSucceeded(false)
                                    publishBatch(
                                        queue,
                                        PluginBatchUiPhase.PROCESSING,
                                        item,
                                        preview.manifest.name,
                                        installing = true
                                    )
                                }
                            }
                        }
                    }
                    PluginBatchStep.AWAITING_CONFIRMATION -> {
                        val preview = pendingPreview
                        val decision = awaitBatchDecision()
                        batchDecision = null
                        if (preview == null) {
                            _importState.value = PluginImportState.Idle
                            if (queue.step == PluginBatchStep.AWAITING_CONFIRMATION) queue.skipCurrent()
                            pendingItem = null
                            publishBatch(queue, phaseFor(queue), queue.currentItem, null, installing = false)
                            continue
                        }
                        when (decision) {
                            PluginBatchDecision.CONFIRM -> {
                                if (queue.confirmCurrent()) {
                                    val state = _importState.value
                                    if (state is PluginImportState.Preview) {
                                        _importState.value = state.copy(installing = true, error = null)
                                    }
                                    publishBatch(
                                        queue,
                                        PluginBatchUiPhase.PROCESSING,
                                        pendingItem,
                                        preview.manifest.name,
                                        installing = true
                                    )
                                } else {
                                    manager.discard(preview.token)
                                    pendingPreview = null
                                    pendingItem = null
                                    _importState.value = PluginImportState.Idle
                                }
                            }
                            PluginBatchDecision.SKIP -> {
                                manager.discard(preview.token)
                                pendingPreview = null
                                pendingItem = null
                                _importState.value = PluginImportState.Idle
                                if (queue.step == PluginBatchStep.AWAITING_CONFIRMATION) queue.skipCurrent()
                                publishBatch(queue, phaseFor(queue), queue.currentItem, null, installing = false)
                            }
                            PluginBatchDecision.STOP -> {
                                manager.discard(preview.token)
                                pendingPreview = null
                                pendingItem = null
                                _importState.value = PluginImportState.Idle
                                queue.requestStop()
                                publishBatch(queue, phaseFor(queue), queue.currentItem, null, installing = false)
                            }
                        }
                    }
                    PluginBatchStep.INSTALL -> {
                        val preview = pendingPreview
                        val item = pendingItem
                        if (preview == null) {
                            _importState.value = PluginImportState.Idle
                            queue.installFailed(PluginError(PluginErrorCode.PREVIEW_EXPIRED))
                            pendingItem = null
                            publishBatch(queue, phaseFor(queue), queue.currentItem, null, installing = false)
                            continue
                        }
                        val origin = PluginInstallOrigin()
                        publishBatch(queue, PluginBatchUiPhase.PROCESSING, item, preview.manifest.name, installing = true)
                        val installResult = try {
                            withContext(Dispatchers.IO) { manager.install(preview.token, origin) }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            FileLogger.w(TAG, "安装插件异常: ${preview.manifest.id}", e)
                            PluginInstallResult.Failed(PluginError(PluginErrorCode.STORAGE_FAILED, e.javaClass.simpleName))
                        }
                        when (installResult) {
                            is PluginInstallResult.Installed -> {
                                try {
                                    withContext(Dispatchers.IO) {
                                        completePluginInstall(installResult.pluginId, preview, origin, sourceDirName = null, scope)
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    FileLogger.w(TAG, "插件安装收尾失败: ${installResult.pluginId}", e)
                                }
                                queue.installSucceeded()
                            }
                            is PluginInstallResult.Failed -> {
                                manager.discard(preview.token)
                                queue.installFailed(installResult.error)
                            }
                        }
                        pendingPreview = null
                        pendingItem = null
                        _importState.value = PluginImportState.Idle
                        publishBatch(queue, phaseFor(queue), queue.currentItem, null, installing = false)
                    }
                    PluginBatchStep.FINISHED -> Unit
                }
            }
        } catch (e: CancellationException) {
            pendingPreview?.let { runCatching { withContext(NonCancellable) { manager.discard(it.token) } } }
            throw e
        } finally {
            batchDecision = null
            _batchState.value = batchUiState(
                queue = queue,
                phase = PluginBatchUiPhase.FINISHED,
                currentItem = null,
                currentPluginName = null,
                installing = false
            )
            batchJob = null
            batchQueue = null
        }
    }

    private suspend fun previewUri(uri: Uri): PluginPreviewResult = withContext(Dispatchers.IO) {
        try {
            context.contentResolver.openInputStream(uri)?.use { manager.preview(it) }
                ?: PluginPreviewResult.Failed(listOf(PluginError(PluginErrorCode.ARCHIVE_UNREADABLE)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            FileLogger.w(TAG, "打开插件包失败", e)
            PluginPreviewResult.Failed(listOf(PluginError(PluginErrorCode.ARCHIVE_UNREADABLE)))
        } catch (e: SecurityException) {
            FileLogger.w(TAG, "没有读取插件包的权限", e)
            PluginPreviewResult.Failed(listOf(PluginError(PluginErrorCode.ARCHIVE_UNREADABLE)))
        } catch (e: Exception) {
            FileLogger.w(TAG, "读取插件包异常", e)
            PluginPreviewResult.Failed(listOf(PluginError(PluginErrorCode.ARCHIVE_UNREADABLE)))
        }
    }

    private suspend fun awaitBatchDecision(): PluginBatchDecision =
        (batchDecision ?: CompletableDeferred<PluginBatchDecision>().also { batchDecision = it }).await()

    private fun queryDisplayName(uri: Uri): String {
        val queried = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
        return queried ?: uri.lastPathSegment?.substringAfterLast('/') ?: uri.toString()
    }

    private fun isBatchActive(): Boolean = batchJob?.isActive == true

    private fun phaseFor(queue: PluginBatchQueue<*>): PluginBatchUiPhase = when (queue.step) {
        PluginBatchStep.AWAITING_CONFIRMATION -> PluginBatchUiPhase.AWAITING_CONFIRMATION
        PluginBatchStep.FINISHED -> PluginBatchUiPhase.FINISHED
        else -> PluginBatchUiPhase.PROCESSING
    }

    private fun publishBatch(
        queue: PluginBatchQueue<PluginBatchItem>,
        phase: PluginBatchUiPhase,
        currentItem: PluginBatchItem?,
        currentPluginName: LocalizedText?,
        installing: Boolean
    ) {
        _batchState.value = batchUiState(queue, phase, currentItem, currentPluginName, installing)
    }

    private fun batchUiState(
        queue: PluginBatchQueue<PluginBatchItem>,
        phase: PluginBatchUiPhase,
        currentItem: PluginBatchItem?,
        currentPluginName: LocalizedText?,
        installing: Boolean
    ): PluginBatchUiState {
        val item = currentItem ?: queue.currentItem
        return PluginBatchUiState(
            total = queue.total,
            currentIndex = queue.currentIndex,
            phase = phase,
            currentDisplayName = item?.displayName,
            currentPluginName = currentPluginName ?: batchPluginNames[queue.currentIndex],
            installing = installing,
            stopRequested = queue.stopRequested,
            results = queue.results.map { result ->
                PluginBatchEntryUi(
                    displayName = result.item.displayName,
                    pluginName = batchPluginNames[result.index],
                    outcome = result.outcome,
                    error = result.error,
                    skipReason = result.skipReason
                )
            }
        )
    }

    /** 等待确认页点击「确认并安装」。 */
    fun confirmBatchInstall() {
        val state = _importState.value as? PluginImportState.Preview ?: return
        if (state.batchPosition == null || state.installing) return
        if (batchDecision?.complete(PluginBatchDecision.CONFIRM) == true) {
            recordUnofficialConfirmation(state)
            _importState.value = state.copy(installing = true, error = null)
        }
    }

    /** 跳过当前项；安装事务中不打断当前项。 */
    fun skipBatchCurrent() {
        val state = _importState.value as? PluginImportState.Preview
        if (state?.batchPosition != null && !state.installing) {
            if (batchDecision?.complete(PluginBatchDecision.SKIP) == true) {
                _importState.value = PluginImportState.Idle
                return
            }
        }
        val queue = batchQueue ?: return
        if (queue.step == PluginBatchStep.PREVIEW && queue.skipCurrent()) {
            publishBatch(queue, phaseFor(queue), queue.currentItem, null, installing = false)
        }
    }

    /** 停止后续；安装事务中只记下停止请求，等当前项结束后再停止。 */
    fun stopBatch() {
        val queue = batchQueue ?: return
        if (queue.isFinished) return
        if (batchDecision?.complete(PluginBatchDecision.STOP) == true) {
            _importState.value = PluginImportState.Idle
        }
        if (queue.requestStop()) {
            publishBatch(
                queue,
                phaseFor(queue),
                queue.currentItem,
                null,
                installing = queue.step == PluginBatchStep.INSTALL
            )
        }
    }

    fun dismissBatch() {
        if (isBatchActive()) return
        _batchState.value = null
        batchQueue = null
    }

    fun confirmInstall(scope: CoroutineScope) {
        val state = _importState.value as? PluginImportState.Preview ?: return
        if (state.batchPosition != null) {
            confirmBatchInstall()
            return
        }
        if (state.installing) return
        if (!state.installImmediately) recordUnofficialConfirmation(state)
        _importState.value = state.copy(installing = true, error = null)
        scope.launch(Dispatchers.IO) {
            when (val result = manager.install(state.preview.token, state.origin)) {
                is PluginInstallResult.Installed -> {
                    completePluginInstall(result.pluginId, state.preview, state.origin, state.sourceDirName, scope)
                    _importState.value = PluginImportState.Idle
                }
                is PluginInstallResult.Failed -> _importState.update { current ->
                    (current as? PluginImportState.Preview)?.copy(installing = false, error = result.error) ?: current
                }
            }
        }
    }

    private suspend fun completePluginInstall(
        pluginId: String,
        preview: PluginPreview,
        origin: PluginInstallOrigin,
        sourceDirName: String?,
        scope: CoroutineScope
    ) {
        pluginRuntimeManager.closePlugin(pluginId)
        grants.revokeChatDisplayIfGranted(pluginId)
        if (installSourceChanged(preview, origin)) {
            grants.revokeHighRisk(pluginId)
        }
        syncProviders(pluginId)
        pluginHookDispatcher.dispatchPluginInstalled(
            pluginId,
            preview.installedVersion
        )
        sourceDirName?.let { dirName ->
            devProjects.onInstalled(pluginId, dirName, scope)
        }
    }

    /** 在线商店已完成下载与包校验后，把暂存包交给统一预览/安装弹层。 */
    fun showPreview(storePreview: PluginStorePreview, scope: CoroutineScope) {
        if (isBatchActive()) return
        if (!acceptsImport()) {
            scope.launch { manager.discard(storePreview.preview.token) }
            return
        }

        showPreview(
            preview = storePreview.preview,
            origin = storePreview.origin,
            expectedRepository = storePreview.expectedRepository,
            sourceLabel = storePreview.sourceLabel,
            officialSource = storePreview.officialSource,
            installImmediately = storePreview.installImmediately
        )
        if (storePreview.installImmediately) confirmInstall(scope)
    }

    fun showPreview(
        preview: PluginPreview,
        origin: PluginInstallOrigin,
        expectedRepository: String?,
        sourceLabel: String?,
        officialSource: Boolean,
        installImmediately: Boolean = false
    ) {
        if (isBatchActive()) return
        if (!acceptsImport()) return
        _importState.value = PluginImportState.Preview(
            preview = preview,
            origin = origin,
            expectedRepository = expectedRepository,
            sourceLabel = sourceLabel,
            officialSource = officialSource,
            installImmediately = installImmediately
        )
    }

    /** 按仓库地址查找 Release 里的插件包，交给安装弹层选择并确认后再下载。 */
    fun resolveRepository(input: String, scope: CoroutineScope) {
        if (!acceptsImport()) return
        val request = repositoryResolveGeneration.next()
        val repository = normalizeRepositoryInput(input)
        if (parseGitHubRepository(repository) == null) {
            repositoryResolveGeneration.runIfCurrent(request) {
                _repositoryResolve.value = PluginRepositoryResolveState.Failed(
                    PluginError(PluginErrorCode.REPOSITORY_INVALID)
                )
            }
            return
        }
        repositoryResolveGeneration.runIfCurrent(request) {
            _repositoryResolve.value = PluginRepositoryResolveState.Resolving
        }
        scope.launch(Dispatchers.IO) {
            val state = try {
                val assets = try {
                    client.resolveRepositoryReleases(repository)
                } catch (_: NoMatchingReleaseException) {
                    emptyList()
                }
                if (assets.isEmpty()) {
                    PluginRepositoryResolveState.Failed(PluginError(PluginErrorCode.RELEASE_NOT_FOUND))
                } else {
                    PluginRepositoryResolveState.Choose(repository, assets)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                FileLogger.w(TAG, "读取插件仓库 Release 失败: $repository", e)
                val apiError = e as? PluginRepositoryApiException
                val error = when {
                    apiError?.rateLimited == true -> PluginError(PluginErrorCode.REPOSITORY_RATE_LIMITED)
                    apiError?.statusCode == 404 -> PluginError(PluginErrorCode.REPOSITORY_NOT_FOUND)
                    apiError?.statusCode != null -> PluginError(
                        PluginErrorCode.REPOSITORY_REQUEST_FAILED,
                        apiError.statusCode.toString()
                    )
                    else -> PluginError(PluginErrorCode.REPOSITORY_UNREACHABLE)
                }
                PluginRepositoryResolveState.Failed(error)
            }
            repositoryResolveGeneration.runIfCurrent(request) {
                _repositoryResolve.value = state
            }
        }
    }

    /** 下载仓库里选定的插件包并进入统一预览；来源只记仓库地址，官方标记按仓库归属判定。 */
    fun installFromRepository(repository: String, asset: PluginReleaseAsset, scope: CoroutineScope) {
        if (!acceptsImport()) return
        repositoryResolveGeneration.next()
        _repositoryResolve.value = PluginRepositoryResolveState.Idle
        _importState.value = PluginImportState.Reading
        val normalizedRepository = normalizeRepositoryInput(repository)
        val official = PluginOfficialRepositories.isOfficial(normalizedRepository)
        scope.launch(Dispatchers.IO) {
            var stagedToken: String? = null
            var terminalState: PluginImportState? = null
            try {
                val operationContext = currentCoroutineContext()
                val packageFile = client.download(asset)
                val result = try {
                    withContext(NonCancellable) {
                        operationContext.ensureActive()
                        packageFile.file.inputStream().use { input ->
                            manager.preview(input).also { previewResult ->
                                if (previewResult is PluginPreviewResult.Ready) {
                                    stagedToken = previewResult.preview.token
                                }
                            }
                        }
                    }
                } finally {
                    if (!packageFile.file.delete() && packageFile.file.exists()) {
                        FileLogger.w(TAG, "删除已读取的插件包失败: ${packageFile.file.name}")
                    }
                }
                operationContext.ensureActive()
                when (result) {
                    is PluginPreviewResult.Ready -> {
                        if (!repositoryAssetIdentityMatches(result.preview.manifest, asset, normalizedRepository)) {
                            terminalState = PluginImportState.Failed(
                                listOf(PluginError(PluginErrorCode.CONTENT_INVALID, asset.name))
                            )
                        } else {
                            terminalState = PluginImportState.Preview(
                                preview = result.preview,
                                origin = PluginInstallOrigin(
                                    kind = PluginInstallOrigin.KIND_REPOSITORY,
                                    repository = normalizedRepository,
                                    official = official
                                ),
                                sourceLabel = repositoryDisplayName(normalizedRepository),
                                officialSource = official
                            )
                            stagedToken = null
                        }
                    }
                    is PluginPreviewResult.Failed -> terminalState = PluginImportState.Failed(result.errors)
                }
            } catch (e: CancellationException) {
                if (_importState.value is PluginImportState.Reading) {
                    _importState.value = PluginImportState.Idle
                }
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                FileLogger.w(TAG, "下载或预览插件包失败: ${asset.name}", e)
                terminalState = PluginImportState.Failed(
                    listOf(PluginError(PluginErrorCode.DOWNLOAD_FAILED))
                )
            } finally {
                stagedToken?.let { token ->
                    withContext(NonCancellable) {
                        try {
                            if (!manager.discard(token)) {
                                FileLogger.w(TAG, "丢弃插件暂存包失败: ${asset.name}")
                            }
                        } catch (e: Exception) {
                            FileLogger.w(TAG, "丢弃插件暂存包失败: ${asset.name}", e)
                        }
                    }
                }
            }
            // 终态在清理完成后再发布：调用方看到 Failed/Preview 时安装包与暂存预览已处理完。
            terminalState?.let { _importState.value = it }
        }
    }

    fun resetRepositoryResolve() {
        repositoryResolveGeneration.next()
        _repositoryResolve.value = PluginRepositoryResolveState.Idle
    }

    /** 关闭预览 / 错误提示；预览中的暂存包同时丢弃。 */
    fun dismissImport(scope: CoroutineScope) {
        val state = _importState.value
        if (state is PluginImportState.Preview && state.batchPosition != null) {
            stopBatch()
            return
        }
        if (state is PluginImportState.Preview && state.installing) return
        _importState.value = PluginImportState.Idle
        if (state is PluginImportState.Preview) {
            scope.launch { manager.discard(state.preview.token) }
        }
    }

    /** 从开发目录打 zip 后走现有预览流程，安装仍需使用者在预览里确认。 */
    fun installDevProject(project: PluginDevProject, scope: CoroutineScope) {
        if (isBatchActive()) return
        if (!acceptsImport()) return
        if (project.error != null) {
            _importState.value = PluginImportState.Failed(listOf(PluginError(project.error)))
            return
        }
        val id = project.pluginId
        if (!beginToggle(id, true)) return
        _importState.value = PluginImportState.Reading
        scope.launch(Dispatchers.IO) {
            try {
                val zip = File(context.cacheDir, "plugin-dev-${project.dirName}.zip")
                val result = try {
                    PluginDevPackageBuilder.zip(File(manager.devDir, project.dirName), zip)
                    zip.inputStream().use { manager.preview(it, development = true) }
                } catch (e: Exception) {
                    FileLogger.w(TAG, "打包开发插件失败: ${project.dirName}", e)
                    PluginPreviewResult.Failed(listOf(PluginError(PluginErrorCode.ARCHIVE_UNREADABLE)))
                } finally {
                    zip.delete()
                }
                _importState.value = when (result) {
                    is PluginPreviewResult.Ready -> PluginImportState.Preview(
                        preview = result.preview,
                        sourceDirName = project.dirName
                    )
                    is PluginPreviewResult.Failed -> PluginImportState.Failed(result.errors)
                }
            } finally {
                endToggle(id)
            }
        }
    }

    fun setEnabled(id: String, enabled: Boolean, scope: CoroutineScope) {
        if (!beginToggle(id, enabled)) return
        scope.launch(Dispatchers.IO) {
            try {
                applyEnabled(id, enabled)
            } finally {
                endToggle(id)
            }
        }
    }

    private suspend fun applyEnabled(id: String, enabled: Boolean) {
        if (!enabled) pluginHookDispatcher.dispatchPluginDisabled(id)
        if (manager.setEnabled(id, enabled)) {
            if (enabled) {
                syncProviders(id)
                pluginHookDispatcher.dispatchPluginEnabled(id)
            } else {
                removeProviders(id)
            }
        }
        if (!enabled) {
            pluginTerminalRunner.closePlugin(id)
            tipManager.dismissPlugin(id)
            overlayManager.closePlugin(id)
        }
    }

    fun uninstall(id: String, scope: CoroutineScope) {
        scope.launch(Dispatchers.IO) {
            pluginHookDispatcher.dispatchPluginUninstalled(id)
            manager.uninstall(id)
            if (manager.plugins.value.none { it.id == id }) {
                removeProviders(id)
                grants.revokeAll(id)
            } else {
                overlayManager.closePlugin(id)
            }
            pluginTerminalRunner.closePlugin(id)
            tipManager.dismissPlugin(id)
        }
    }

    private fun recordUnofficialConfirmation(state: PluginImportState.Preview) {
        if (state.officialSource || state.expectedRepository == null) return
        SelfDevPluginConfirmTracker.shared.recordConfirmed(
            SelfDevPluginConfirmTracker.key(
                state.preview.manifest.id,
                state.preview.manifest.version.toString(),
                state.preview.manifest.repository
            )
        )
    }

    /** 静态兼容 Provider 同步失败不能阻断插件安装或启停。 */
    private suspend fun syncProviders(pluginId: String) = pluginProviderSync.sync(pluginId)

    /** 插件停用或卸载时移除它运行时的提供商。 */
    private suspend fun removeProviders(pluginId: String) = pluginProviderSync.removeAll(pluginId)

    /** 只有空闲或上次失败时才接受新的导入 / 预览。 */
    private fun acceptsImport(): Boolean =
        _importState.value is PluginImportState.Idle || _importState.value is PluginImportState.Failed

    private companion object {
        const val TAG = "PluginInstallCoordinator"
    }
}
