package com.aicode.feature.handoff.presentation

import com.aicode.core.util.FileLogger
import com.aicode.feature.agent.data.local.entity.AgentMessageEntity
import com.aicode.feature.agent.presentation.HandoffNotice
import com.aicode.feature.handoff.domain.HandoffDocument
import com.aicode.feature.handoff.domain.HandoffSeedBuilder
import com.aicode.feature.workspace.domain.model.WorkspaceRef
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/** 只管理从生成预览到确认/取消的 UI 操作；会话生命周期和运行侧交接标记仍由宿主管理。 */
internal class HandoffUiCoordinator(
    private val scope: CoroutineScope,
    private val workspace: () -> Workspace,
    private val loadMessages: suspend (String) -> List<AgentMessageEntity>,
    private val generateDocument: suspend (workspacePath: String, transcript: String, summary: String, sessionId: String) -> HandoffDocument,
    private val createSession: suspend (WorkspaceRef, String) -> String,
    private val inheritConfig: suspend (targetId: String, sourceId: String) -> Unit,
    private val nextTimestamp: () -> Long,
    private val insertMessage: suspend (AgentMessageEntity) -> Unit,
    private val markHandedOff: (String) -> Unit,
    private val selectSession: (String) -> Unit
) {
    data class Workspace(val ref: WorkspaceRef?, val path: String)

    private val busy = MutableStateFlow(false)
    val inProgress = busy.asStateFlow()
    private val preview = MutableStateFlow<PendingHandoff?>(null)
    val pendingHandoff = preview.asStateFlow()
    private val banner = MutableStateFlow<HandoffNotice?>(null)
    val notice = banner.asStateFlow()

    fun performHandoff(sessionId: String, onResult: (Boolean, String?) -> Unit) {
        if (!busy.compareAndSet(false, true)) {
            onResult(false, "正在生成交接文档，请稍候")
            return
        }
        launchClaimed {
            val result = try {
                generatePreview(sessionId)
            } catch (e: TimeoutCancellationException) {
                FileLogger.w(TAG, "生成交接文档超时: $sessionId")
                false to "生成交接文档超时（180 秒），请检查摘要模型或稍后重试"
            } catch (e: Exception) {
                FileLogger.e(TAG, "交接失败", e)
                false to e.message
            }
            onResult(result.first, result.second)
        }
    }

    private suspend fun generatePreview(sessionId: String): Pair<Boolean, String> {
        val source = workspace()
        val entities = loadMessages(sessionId)
        val transcript = HandoffSeedBuilder.transcript(entities)
        val summary = entities.filter { it.isContextSummary }.joinToString("\n\n") { it.content.trim() }
        val doc = withTimeout(180_000) {
            generateDocument(source.path, transcript, summary.ifBlank { "" }, sessionId)
        }
        if (source.ref == null) {
            return false to "交接文档已生成：${doc.file.absolutePath}；当前工作区未绑定执行后端，无法自动创建新会话"
        }
        preview.value = PendingHandoff(sessionId, doc, doc.file.readText())
        return true to doc.relativePath
    }

    fun confirmHandoff(editedText: String) {
        val pending = preview.value ?: return
        if (!busy.compareAndSet(false, true)) return
        // 占用之前读到的预览可能已被另一个调用消费。接受后，关闭预览不撤销已开始的写入。
        if (preview.value !== pending) {
            busy.value = false
            return
        }
        launchClaimed {
            try {
                val doc = pending.document
                doc.file.writeText(editedText)
                // 与生成不同，接受时使用此刻的工作区；历史与配置始终来自预览绑定的源会话。
                val target = workspace()
                val newId = createSession(checkNotNull(target.ref), target.path)
                inheritConfig(newId, pending.sourceSessionId)
                val entities = loadMessages(pending.sourceSessionId)
                insertMessage(AgentMessageEntity(
                    id = UUID.randomUUID().toString(), sessionId = newId, role = "USER",
                    content = HandoffSeedBuilder.build(doc.relativePath, editedText, entities),
                    timestamp = nextTimestamp()
                ))
                markHandedOff(pending.sourceSessionId)
                preview.value = null
                selectSession(newId)
                banner.value = HandoffNotice(newId, doc.relativePath, doc.file.absolutePath)
            } catch (e: Exception) {
                FileLogger.e(TAG, "确认交接失败", e)
            }
        }
    }

    /** 先占用再派发；即使作用域在协程开始前取消也会释放。 */
    private fun launchClaimed(block: suspend () -> Unit) {
        scope.launch { block() }.invokeOnCompletion { busy.value = false }
    }

    fun cancelPendingHandoff() { preview.value = null }
    fun dismissNotice() { banner.value = null }

    private companion object { const val TAG = "AIAgentViewModel" }
}
