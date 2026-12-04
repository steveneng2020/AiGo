package com.aicode.feature.standards.presentation

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.aicode.core.util.FileLogger
import com.aicode.feature.agent.domain.memory.Standard
import com.aicode.feature.agent.domain.memory.StandardsRepository

/**
 * 「AI 规范手册」页面状态。
 *
 * 全部条目常驻 system prompt，所以这里没有「启用/停用」开关——
 * 加开关会让人以为不启用的条目不占 token，但它其实还在文件里，
 * 反而更难理解。要停用就删掉或注释正文。
 */
@HiltViewModel
class StandardsViewModel @Inject constructor(
    private val repository: StandardsRepository
) : ViewModel() {

    private companion object {
        const val TAG = "StandardsViewModel"
    }

    private val _items = MutableStateFlow<List<Standard>>(emptyList())
    val items: StateFlow<List<Standard>> = _items.asStateFlow()

    /** 正在编辑的条目；null 表示未打开编辑器。 */
    private val _editing = MutableStateFlow<Standard?>(null)
    val editing: StateFlow<Standard?> = _editing.asStateFlow()

    /** 是否有未落盘的编辑（用于返回时提示）。 */
    private val _dirty = MutableStateFlow(false)
    val dirty: StateFlow<Boolean> = _dirty.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        _items.value = runCatching { repository.list() }
            .onFailure { FileLogger.w(TAG, "读取规范列表失败：${it.message}") }
            .getOrDefault(emptyList())
    }

    fun startCreate() {
        _editing.value = Standard(name = "", summary = "", body = "")
        _dirty.value = false
    }

    fun startEdit(item: Standard) {
        _editing.value = item
        _dirty.value = false
    }

    fun markDirty() {
        _dirty.value = true
    }

    fun cancelEdit() {
        _editing.value = null
        _dirty.value = false
    }

    /**
     * 保存。
     *
     * 改名时删掉旧文件：条目以文件名为身份，不删旧的会留下两份。
     * 用户可能只是改了名称的大小写或空格，此时 oldName 与 newName 指向同一文件，
     * 删旧文件会把刚写的新文件删掉——所以只在文件名真的不同时才删。
     */
    fun save(originalName: String?, name: String, summary: String, body: String): Boolean {
        val trimmedName = name.trim()
        if (trimmedName.isBlank()) return false
        val ok = repository.save(trimmedName, summary.trim(), body.trim())
        if (!ok) return false
        if (!originalName.isNullOrBlank() &&
            originalName.trim().lowercase() != trimmedName.lowercase()
        ) {
            repository.delete(originalName)
        }
        _editing.value = null
        _dirty.value = false
        refresh()
        return true
    }

    fun delete(item: Standard) {
        repository.delete(item.name)
        refresh()
    }
}
