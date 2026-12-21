package com.aicode.feature.settings.selfdev.skillmarket

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import com.aicode.core.theme.Radius
import com.aicode.core.theme.Spacing
import com.aicode.core.theme.semanticColors
import com.aicode.feature.settings.presentation.component.SettingsDivider
import com.aicode.feature.settings.presentation.component.SettingsGroup
import com.aicode.feature.settings.presentation.component.openUrl
import com.aicode.feature.settings.selfdev.SelfDevSkillVersionPolicy
import compose.icons.FeatherIcons
import compose.icons.feathericons.BookOpen
import compose.icons.feathericons.CheckCircle
import compose.icons.feathericons.Code
import compose.icons.feathericons.Edit2
import compose.icons.feathericons.Edit3
import compose.icons.feathericons.Eye
import compose.icons.feathericons.FileText
import compose.icons.feathericons.Globe
import compose.icons.feathericons.Image
import compose.icons.feathericons.Layers
import compose.icons.feathericons.MessageSquare
import compose.icons.feathericons.Package
import compose.icons.feathericons.Search
import compose.icons.feathericons.Shield
import compose.icons.feathericons.Sliders
import compose.icons.feathericons.Smartphone
import compose.icons.feathericons.Star
import compose.icons.feathericons.Terminal
import compose.icons.feathericons.Zap

private enum class MarketSortMode(val label: String) {
    STARS("按星数"),
    UPDATED("按更新"),
    NAME("按名称");

    fun next(): MarketSortMode = when (this) {
        STARS -> UPDATED
        UPDATED -> NAME
        NAME -> STARS
    }
}

/** 技能市场（自研）：搜索、分类筛选、场景包、排序、卡片展开详情/预览、已安装与更新/卸载。 */
@Composable
internal fun SelfDevSkillMarketScreen(
    viewModel: SelfDevSkillMarketViewModel,
    onTrialSkill: (String) -> Unit = {}
) {
    val entries by viewModel.entries.collectAsStateWithLifecycle()
    val projectKind by viewModel.projectKind.collectAsStateWithLifecycle()
    val recommendedIds = remember(projectKind) {
        SelfDevSkillMarketRecommendation.recommendedEntryIds(projectKind)
    }
    val customImporting by viewModel.customImporting.collectAsStateWithLifecycle()
    val customImportError by viewModel.customImportError.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showCustomImport by remember { mutableStateOf(false) }
    var customUrl by remember { mutableStateOf("") }
    var customLocalError by remember { mutableStateOf<String?>(null) }
    val zipPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val result = runCatching {
                    withContext(Dispatchers.IO) {
                        val name = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "custom-skill.zip"
                        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                            val out = ByteArrayOutputStream()
                            val buffer = ByteArray(16 * 1024)
                            var total = 0
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                total += read
                                if (total > SelfDevSkillCustomSource.MAX_ARCHIVE_BYTES) {
                                    error("ZIP 超过上限（32MB）")
                                }
                                out.write(buffer, 0, read)
                            }
                            out.toByteArray()
                        } ?: error("无法读取所选文件")
                        name to bytes
                    }
                }
                result.onSuccess { (name, bytes) ->
                    viewModel.importCustomLocalZip(name, bytes) { showCustomImport = false }
                }.onFailure { error ->
                    customLocalError = error.message ?: "读取本地 ZIP 失败"
                }
            }
        }
    }
    val installed by viewModel.installed.collectAsStateWithLifecycle()
    val records by viewModel.records.collectAsStateWithLifecycle()
    val feedback by viewModel.feedback.collectAsStateWithLifecycle()
    val availableUpdateIds by viewModel.availableUpdateIds.collectAsStateWithLifecycle()
    val unseenUpdateIds by viewModel.unseenUpdateIds.collectAsStateWithLifecycle()
    val previews by viewModel.previews.collectAsStateWithLifecycle()
    val previewLoadingId by viewModel.previewLoadingId.collectAsStateWithLifecycle()
    val query by viewModel.query.collectAsStateWithLifecycle()
    val loading by viewModel.loading.collectAsStateWithLifecycle()
    val installingId by viewModel.installingId.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val onlineState by viewModel.onlineSearch.collectAsStateWithLifecycle()
    var sortMode by rememberSaveable { mutableStateOf(MarketSortMode.STARS) }
    var activeFilter by rememberSaveable { mutableStateOf("全部") }
    var expandedId by rememberSaveable { mutableStateOf<String?>(null) }
    var expandedOnlineKey by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingOnlineInstall by remember { mutableStateOf<SelfDevOnlineSkillResult?>(null) }
    var pendingUninstall by remember { mutableStateOf<SelfDevSkillMarketEntry?>(null) }
    var pendingBundle by remember { mutableStateOf<SelfDevSkillMarketBundle?>(null) }

    val visible = remember(entries, query, sortMode, activeFilter, installed, records, recommendedIds) {
        val q = query.trim().lowercase()
        val filtered = entries.filter { entry ->
            val queryMatch = q.isEmpty() ||
                entry.name.lowercase().contains(q) ||
                entry.description.lowercase().contains(q) ||
                entry.author.lowercase().contains(q) ||
                entry.tags.any { it.lowercase().contains(q) } ||
                entry.skills.any { it.lowercase().contains(q) }
            if (!queryMatch) return@filter false
            val installedCount = entry.skills.count { it.lowercase() in installed }
            val record = records[entry.id]
            val hasUpdate = record != null && !record.sha256.equals(entry.sha256, ignoreCase = true)
            SelfDevSkillMarketFilters.matches(
                entry = entry,
                filter = activeFilter,
                installedCount = installedCount,
                hasUpdate = hasUpdate,
                recommended = entry.id in recommendedIds
            )
        }
        if (q.isNotEmpty()) {
            SelfDevOnlineSearchRanking.rankLocal(filtered, q)
        } else {
            when (sortMode) {
                MarketSortMode.STARS -> filtered.sortedWith(
                    compareByDescending<SelfDevSkillMarketEntry> { it.stars }.thenBy { it.name.lowercase() }
                )
                MarketSortMode.UPDATED -> filtered.sortedWith(
                    compareByDescending<SelfDevSkillMarketEntry> { it.updatedAt }.thenByDescending { it.stars }
                )
                MarketSortMode.NAME -> filtered.sortedBy { it.name.lowercase() }
            }
        }
    }
    val onlineResults = remember(onlineState.results, entries, query) {
        SelfDevOnlineSearchRanking.visibleOnline(onlineState.results, entries, query)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = Spacing.lg)
            .padding(bottom = 112.dp)
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = viewModel::setQuery,
            placeholder = { Text("搜索精选；输入 2 字以上可搜索在线技能") },
            leadingIcon = { Icon(FeatherIcons.Search, contentDescription = null) },
            trailingIcon = {
                if (query.isNotBlank()) {
                    IconButton(onClick = viewModel::searchOnlineNow) {
                        Icon(FeatherIcons.Globe, contentDescription = "搜索在线技能")
                    }
                }
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(top = Spacing.sm)
        )
        Spacer(Modifier.height(Spacing.sm))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val curatedEntries = entries.filter { !it.online }
            Text(
                text = buildString {
                    append("共 ${curatedEntries.size} 个精选技能包 · 覆盖 ${curatedEntries.sumOf { it.effectiveSkillCount }} 个技能")
                    if (availableUpdateIds.isNotEmpty()) append(" · ${availableUpdateIds.size} 个可更新")
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.semanticColors.subtleText,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "刷新",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clickable { viewModel.refresh() }
                    .padding(horizontal = Spacing.xs, vertical = Spacing.xs)
            )
            Text(
                text = "自定义来源",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clickable {
                        viewModel.clearCustomImportError()
                        customLocalError = null
                        showCustomImport = true
                    }
                    .padding(horizontal = Spacing.xs, vertical = Spacing.xs)
            )
            Text(
                text = sortMode.label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clickable { sortMode = sortMode.next() }
                    .padding(horizontal = Spacing.xs, vertical = Spacing.xs)
            )
        }
        if (unseenUpdateIds.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = Spacing.xs)
                    .background(
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                        RoundedCornerShape(Radius.lg)
                    )
                    .clickable {
                        activeFilter = SelfDevSkillMarketFilters.UPDATES
                        viewModel.acknowledgeUpdates()
                    }
                    .padding(horizontal = Spacing.sm, vertical = Spacing.xs),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "发现 ${unseenUpdateIds.size} 个技能包有更新",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "查看",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
        val filterChips = remember(entries, recommendedIds) {
            SelfDevSkillMarketFilters.chips(entries, recommendedIds)
        }
        if (recommendedIds.isNotEmpty()) {
            Text(
                text = "根据当前项目（${projectKind.label}）为你推荐",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = Spacing.xs)
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            filterChips.forEach { chip ->
                val selected = activeFilter == chip
                Box(
                    modifier = Modifier
                        .background(
                            if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                            else MaterialTheme.colorScheme.surfaceVariant,
                            RoundedCornerShape(Radius.lg)
                        )
                        .clickable { activeFilter = chip }
                        .padding(horizontal = Spacing.sm, vertical = Spacing.xs)
                ) {
                    Text(
                        text = chip,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        Spacer(Modifier.height(Spacing.xs))
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            Text(
                text = "场景包",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.semanticColors.subtleText
            )
            SelfDevSkillMarketBundles.all.forEach { bundle ->
                Box(
                    modifier = Modifier
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.10f), RoundedCornerShape(Radius.lg))
                        .clickable { pendingBundle = bundle }
                        .padding(horizontal = Spacing.sm, vertical = Spacing.xs)
                ) {
                    Text(
                        text = bundle.name,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
        message?.let { text ->
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.semanticColors.subtleText,
                modifier = Modifier.padding(vertical = Spacing.xs)
            )
        }
        val hasOnlineBlock = query.trim().length >= 2
        if (loading && entries.isEmpty() && !hasOnlineBlock) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.lg),
                horizontalArrangement = Arrangement.Center
            ) { CircularProgressIndicator() }
        } else if (visible.isEmpty() && !hasOnlineBlock) {
            Text(
                text = if (entries.isEmpty()) "暂无可用的市场条目" else "没有匹配的技能",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.semanticColors.subtleText,
                modifier = Modifier.padding(vertical = Spacing.lg)
            )
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm)
            ) {
                items(visible, key = { it.id }) { entry ->
                    val installedCount = entry.skills.count { it.lowercase() in installed }
                    val total = entry.effectiveSkillCount.coerceAtLeast(installedCount)
                    val record = records[entry.id]
                    val hasUpdate = record != null && !record.sha256.equals(entry.sha256, ignoreCase = true)
                    SkillEntryCard(
                        entry = entry,
                        installedCount = installedCount,
                        totalSkills = total,
                        hasUpdate = hasUpdate,
                        recommended = entry.id in recommendedIds,
                        installing = installingId == entry.id,
                        expanded = expandedId == entry.id,
                        preview = previews[entry.id],
                        previewLoading = previewLoadingId == entry.id,
                        feedback = feedback[entry.id],
                        onToggleExpand = {
                            expandedId = if (expandedId == entry.id) null else entry.id
                        },
                        onInstall = { viewModel.install(entry) },
                        onUninstall = { pendingUninstall = entry },
                        onTrialInChat = { onTrialSkill(SelfDevSkillTrial.prompt(entry)) },
                        onLoadPreview = { viewModel.loadPreview(entry) },
                        onSaveFeedback = { rating, comment -> viewModel.saveFeedback(entry.id, rating, comment) },
                        onClearFeedback = { viewModel.clearFeedback(entry.id) }
                    )
                }
                if (hasOnlineBlock) {
                    item(key = "online-status") {
                        OnlineSearchStatusRow(
                            state = onlineState,
                            query = query,
                            onRetry = viewModel::retryOnlineSearch
                        )
                    }
                    items(onlineResults, key = { "online:${it.key}" }) { candidate ->
                        val previewKey = viewModel.onlinePreviewKey(candidate)
                        val expanded = expandedOnlineKey == candidate.key
                        OnlineSkillCard(
                            candidate = candidate,
                            installed = viewModel.onlineInstalled(candidate),
                            installing = installingId == previewKey,
                            expanded = expanded,
                            preview = previews[previewKey],
                            previewLoading = previewLoadingId == previewKey,
                            onToggleExpand = {
                                expandedOnlineKey = if (expanded) null else candidate.key
                            },
                            onPreview = { viewModel.loadOnlinePreview(candidate) },
                            onInstall = { pendingOnlineInstall = candidate },
                            onOpenRepository = { openUrl(context, candidate.repoUrl) }
                        )
                    }
                    if (onlineState.hasMore && onlineResults.isNotEmpty()) {
                        item(key = "online-more") {
                            TextButton(
                                onClick = viewModel::loadMoreOnline,
                                enabled = !onlineState.loadingMore,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(if (onlineState.loadingMore) "正在加载更多…" else "加载更多在线结果")
                            }
                        }
                    } else if (!onlineState.loading && onlineState.error == null &&
                        onlineResults.isEmpty() && onlineState.provider.isNotBlank()
                    ) {
                        item(key = "online-empty") {
                            Text(
                                text = "在线搜索没有找到更多技能",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.semanticColors.subtleText,
                                modifier = Modifier.padding(vertical = Spacing.xs)
                            )
                        }
                    }
                }
            }
        }
    }

    pendingOnlineInstall?.let { candidate ->
        AlertDialog(
            onDismissRequest = { pendingOnlineInstall = null },
            title = { Text("安装在线技能") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    Text("「${candidate.name}」来自外部在线搜索，未经过自动精选校验。")
                    Text(
                        text = candidate.repoUrl,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.semanticColors.subtleText
                    )
                    Text(
                        text = "安装会导入该技能并覆盖同名技能；建议先展开预览 SKILL.md 并确认来源可信。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.semanticColors.subtleText
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.installOnline(candidate)
                    pendingOnlineInstall = null
                }) { Text("确认安装") }
            },
            dismissButton = { TextButton(onClick = { pendingOnlineInstall = null }) { Text("取消") } }
        )
    }
    pendingUninstall?.let { entry ->
        AlertDialog(
            onDismissRequest = { pendingUninstall = null },
            title = { Text("卸载技能包") },
            text = { Text("将删除「${entry.name}」安装到全局技能目录的同名技能，确定卸载？") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.uninstall(entry)
                    pendingUninstall = null
                }) { Text("卸载") }
            },
            dismissButton = { TextButton(onClick = { pendingUninstall = null }) { Text("取消") } }
        )
    }
    pendingBundle?.let { bundle ->
        val names = entries.filter { it.id in bundle.entryIds }.map { it.name }
        AlertDialog(
            onDismissRequest = { pendingBundle = null },
            title = { Text(bundle.name) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    Text(bundle.description, style = MaterialTheme.typography.bodyMedium)
                    Text("包含 ${names.size} 个技能包：${names.joinToString("、")}", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.installBundle(bundle)
                    pendingBundle = null
                }) { Text("安装全部") }
            },
            dismissButton = { TextButton(onClick = { pendingBundle = null }) { Text("取消") } }
        )
    }
    if (showCustomImport) {
        AlertDialog(
            onDismissRequest = { if (!customImporting) showCustomImport = false },
            title = { Text("自定义来源导入") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    Text(
                        "粘贴 GitHub 仓库链接（owner/repo 或 /tree/分支），或选择本地 ZIP。仅解析 SKILL.md 并计算 SHA-256，临时加入当前列表，不修改市场注册表。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.semanticColors.subtleText
                    )
                    OutlinedTextField(
                        value = customUrl,
                        onValueChange = { customUrl = it },
                        placeholder = { Text("https://github.com/owner/repo") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    val errorText = customLocalError ?: customImportError
                    if (errorText != null) {
                        Text(errorText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    if (customImporting) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(Spacing.xs))
                            Text("正在解析…", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !customImporting && customUrl.isNotBlank(),
                    onClick = {
                        customLocalError = null
                        viewModel.importCustomGitHub(customUrl.trim()) {
                            showCustomImport = false
                            customUrl = ""
                        }
                    }
                ) { Text("从 GitHub 添加") }
            },
            dismissButton = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        enabled = !customImporting,
                        onClick = {
                            customLocalError = null
                            zipPicker.launch(
                                arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream", "*/*")
                            )
                        }
                    ) { Text("选择本地 ZIP") }
                    TextButton(enabled = !customImporting, onClick = { showCustomImport = false }) { Text("关闭") }
                }
            }
        )
    }
}

@Composable
private fun SkillEntryCard(
    entry: SelfDevSkillMarketEntry,
    installedCount: Int,
    totalSkills: Int,
    hasUpdate: Boolean,
    recommended: Boolean,
    installing: Boolean,
    expanded: Boolean,
    preview: String?,
    previewLoading: Boolean,
    feedback: SelfDevSkillMarketFeedback?,
    onToggleExpand: () -> Unit,
    onInstall: () -> Unit,
    onUninstall: () -> Unit,
    onTrialInChat: () -> Unit,
    onLoadPreview: () -> Unit,
    onSaveFeedback: (Int, String) -> Unit,
    onClearFeedback: () -> Unit
) {
    val allInstalled = installedCount > 0 && installedCount >= totalSkills
    SettingsGroup {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onToggleExpand() }
                .padding(horizontal = Spacing.lg, vertical = Spacing.md)
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Box(
                    modifier = Modifier
                        .width(40.dp)
                        .padding(top = 2.dp),
                    contentAlignment = Alignment.TopStart
                ) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = iconFor(entry),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = entry.name,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (installedCount > 0) {
                            Text(
                                text = "已安装",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                                maxLines = 1,
                                modifier = Modifier.padding(start = Spacing.xs)
                            )
                        }
                    }
                    Spacer(Modifier.height(Spacing.xs))
                    Text(
                        text = entry.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(Spacing.xs))
                    val displayVersion = SelfDevSkillVersionPolicy.display(entry.version)
                    val status = buildString {
                        append("${entry.author} · ★ ${entry.stars}")
                        if (displayVersion != null) append(" · v$displayVersion")
                        append(" · skill")
                        if (entry.updatedAt.isNotBlank()) append(" · ${entry.updatedAt}")
                        if (entry.hot) append(" · 热门")
                        if (entry.online) append(" · 在线来源")
                        if (installedCount > 0) append(" · 已安装 $installedCount/$totalSkills")
                        if (hasUpdate) append(" · 有更新")
                        if (recommended) append(" · 推荐")
                    }
                    Text(
                        text = status,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.semanticColors.subtleText,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (!entry.online) {
                    TextButton(onClick = onInstall, enabled = !installing) {
                        Text(
                            when {
                                installing -> "安装中…"
                                hasUpdate -> "更新"
                                allInstalled -> "重新安装"
                                else -> "安装"
                            }
                        )
                    }
                }
            }
            Spacer(Modifier.height(Spacing.xs))
            Text(
                text = if (expanded) "收起详情" else "点击展开详情",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.semanticColors.subtleText
            )
            if (expanded) {
                Spacer(Modifier.height(Spacing.xs))
                SettingsDivider()
                Spacer(Modifier.height(Spacing.xs))
                DetailLine("许可证", entry.license.ifBlank { "未知" })
                DetailLine("来源", entry.sourceRepo)
                if (entry.updatedAt.isNotBlank()) DetailLine("更新", entry.updatedAt)
                SelfDevSkillMarketDisplay.formatSize(entry.sizeBytes)?.let { DetailLine("大小", it) }
                DetailLine("SHA-256", "${entry.sha256.take(16)}…")
                if (entry.online) {
                    Spacer(Modifier.height(Spacing.xs))
                    Text(
                        text = "在线来源未随包发布版本号；不参与技能市场自动更新提醒，仓库有新版本时可重新搜索安装覆盖。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.semanticColors.subtleText
                    )
                }
                if (entry.skills.isNotEmpty()) {
                    Spacer(Modifier.height(Spacing.xs))
                    Text(
                        text = "包含技能（${entry.effectiveSkillCount}）：${entry.skills.joinToString("、")}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.semanticColors.subtleText
                    )
                }
                if (installedCount > 0) {
                    Spacer(Modifier.height(Spacing.xs))
                    Text(
                        text = "已安装 $installedCount/$totalSkills 个同名技能；安装会覆盖同名目录。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.semanticColors.subtleText
                    )
                }
                Spacer(Modifier.height(Spacing.xs))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!entry.online) {
                        TextButton(onClick = onLoadPreview, enabled = !previewLoading) {
                            Text(if (previewLoading) "正在读取 SKILL.md…" else "预览 SKILL.md")
                        }
                    }
                    if (installedCount > 0) {
                        TextButton(onClick = onTrialInChat, enabled = !installing) { Text("在聊天中试用") }
                        TextButton(onClick = onUninstall, enabled = !installing) { Text("卸载") }
                    }
                }
                preview?.let { text ->
                    Spacer(Modifier.height(Spacing.xs))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(Radius.md))
                            .padding(Spacing.sm)
                    ) {
                        Text(
                            text = text,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 20,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                SkillMarketFeedbackEditor(
                    entryId = entry.id,
                    feedback = feedback,
                    onSave = onSaveFeedback,
                    onClear = onClearFeedback
                )
            }
        }
    }
}

@Composable
private fun DetailLine(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp)) {
        Text(
            text = "$label：",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.semanticColors.subtleText
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

private fun iconFor(entry: SelfDevSkillMarketEntry): ImageVector = when (entry.icon) {
    "code" -> FeatherIcons.Code
    "zap" -> FeatherIcons.Zap
    "smartphone" -> FeatherIcons.Smartphone
    "message" -> FeatherIcons.MessageSquare
    "globe" -> FeatherIcons.Globe
    "prompt" -> FeatherIcons.Edit2
    "sliders" -> FeatherIcons.Sliders
    "doc" -> FeatherIcons.FileText
    "writing" -> FeatherIcons.Edit3
    "shield" -> FeatherIcons.Shield
    "image" -> FeatherIcons.Image
    "browser" -> FeatherIcons.Eye
    "check" -> FeatherIcons.CheckCircle
    "package" -> FeatherIcons.Package
    "book" -> FeatherIcons.BookOpen
    "award" -> FeatherIcons.Star
    "layers" -> FeatherIcons.Layers
    "terminal" -> FeatherIcons.Terminal
    else -> when {
        entry.tags.any { it.contains("Android") } -> FeatherIcons.Smartphone
        entry.tags.any { it.contains("代码") || it.contains("工程") } -> FeatherIcons.Code
        entry.tags.any { it.contains("写作") || it.contains("编辑") } -> FeatherIcons.Edit3
        entry.tags.any { it.contains("质量") || it.contains("审查") } -> FeatherIcons.Shield
        else -> FeatherIcons.BookOpen
    }
}
