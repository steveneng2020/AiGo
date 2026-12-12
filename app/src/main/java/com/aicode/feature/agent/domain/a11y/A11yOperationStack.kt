package com.aicode.feature.agent.domain.a11y

import android.content.Context
import com.aicode.core.util.FileLogger
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONObject

/**
 * 无障碍操作栈：记录语义动作、支持撤销，并把每次操作写入 JSONL 审计。
 *
 * 为什么不用 Room：数据库 schema 与迁移是门禁项（`check_migrations.py`），
 * 操作审计属于高频追加日志，放 `filesDir/vd_ops/` 的 JSONL 更合适，也方便导出。
 * 栈本身是进程内的；跨进程重启的续跑语义由工具层根据 [lastStable] 决定。
 */
class A11yOperationStack(private val context: Context) {

    private val entries = ArrayDeque<Entry>()

    data class Entry(
        val action: A11ySemanticAction,
        val success: Boolean,
        val error: String? = null,
    )

    val size: Int get() = entries.size

    fun push(action: A11ySemanticAction, success: Boolean, error: String? = null) {
        entries.addLast(Entry(action, success, error))
        while (entries.size > MAX_ENTRIES) entries.removeFirst()
        appendAudit(entries.last())
    }

    /** 最近一次成功的动作；用于「从栈顶续跑」。 */
    fun lastStable(): A11ySemanticAction? =
        entries.lastOrNull { it.success }?.action

    /** 弹出最近一次可撤销的动作（SET_TEXT 且记录了原文）。 */
    fun popUndoable(): A11ySemanticAction? {
        while (entries.isNotEmpty()) {
            val entry = entries.removeLast()
            if (entry.success && entry.action.reversible) return entry.action
        }
        return null
    }

    fun snapshot(): List<String> = entries.map {
        val mark = if (it.success) "OK" else "FAIL(${it.error.orEmpty()})"
        "${it.action.describe()} -> $mark"
    }

    private fun appendAudit(entry: Entry) {
        runCatching {
            val dir = File(context.filesDir, AUDIT_DIR).apply { mkdirs() }
            val day = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
            val file = File(dir, "ops-$day.jsonl")
            val json = JSONObject()
                .put("ts", entry.action.timestamp)
                .put("kind", entry.action.kind.name)
                .put("locator", entry.action.locator?.describe().orEmpty())
                .put("text", entry.action.text.orEmpty())
                .put("previous", entry.action.previousText.orEmpty())
                .put("display", entry.action.displayId)
                .put("success", entry.success)
                .put("error", entry.error.orEmpty())
            file.appendText(json.toString() + "\n")
        }.onFailure { FileLogger.w(TAG, "写无障碍审计失败：${it.message}") }
    }

    private companion object {
        const val TAG = "A11yOperationStack"
        const val AUDIT_DIR = "vd_ops"
        const val MAX_ENTRIES = 200
    }
}
