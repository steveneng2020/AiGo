package com.aicode.feature.handoff.domain

import com.aicode.core.util.FileLogger
import com.aicode.feature.agent.domain.container.ContainerInstaller
import com.aicode.feature.agent.domain.provider.ProviderInstanceFactory
import com.aicode.feature.settings.domain.repository.AIProviderRepository
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/** 交接产物：写好的文件与它的相对路径（用于在消息里显示与注入新会话）。 */
data class HandoffDocument(
    val file: File,
    /** 相对工作区根的路径，如 `handoff/20261204-222958.md`；无工作区时为空串。 */
    val relativePath: String,
    /** 生成失败时的原因；成功为 null。 */
    val fallbackReason: String? = null,
)

/**
 * 生成交接文档。
 *
 * ## 为什么需要它
 *
 * 长会话累积到几十 M tokens 后，每轮请求都要重发整段历史，
 * 既慢又贵，还容易撞到上游的体积上限（本项目踩过 413）。
 * 交接的本质是「把已经确认的结论压缩成一份可执行的文档，换一个新会话继续」，
 * 而不是「把聊天记录搬过去」——后者不省任何东西。
 *
 * ## 文档写什么
 *
 * 照截图里那份真实交接的结构，固定五段：
 * 结论、门禁（验证过的命令与结果）、待办、备份与回滚、需要你注意。
 *
 * 这个结构不是随意定的：新会话里的 AI 拿到它之后，需要的恰好是这五类信息——
 * 已经做完什么（别重复做）、怎么验证的（能不能信）、还剩什么（从哪继续）、
 * 出事怎么退（敢不敢动）、有什么坑（别踩）。
 *
 * ## 模型失败怎么办
 *
 * 摘要模型可能额度耗尽、地址错误、被限流。此时**不静默失败**：
 * 退化为「抽取式摘要」——取最近若干轮的原文摘录拼成文档，并明确标注
 * 「由本地摘要生成，未经过模型整理」。用户至少还能继续干活，
 * 且知道这份文档质量不如平时。
 */
@Singleton
class HandoffDocumentGenerator @Inject constructor(
    private val providerInstanceFactory: ProviderInstanceFactory,
    private val providerRepository: AIProviderRepository,
    private val settings: HandoffSettingsRepository,
    private val containerInstaller: ContainerInstaller,
    private val llmCallRecordDao: com.aicode.feature.agent.data.local.dao.LlmCallRecordDao
) {

    private companion object {
        const val TAG = "HandoffDocumentGenerator"
        const val DIR = "handoff"

        /** 喂给摘要模型的最大字符数：太长会超模型上下文，太短丢信息。8 万字符约 4 万 token。 */
        const val MAX_TRANSCRIPT_CHARS = 80_000

        /** 本地兜底摘要保留的轮数。 */
        const val FALLBACK_TURNS = 6

        /** 保留最近多少份交接文档，避免目录无限增长。 */
        const val KEEP_DOCUMENTS = 20

        val SYSTEM_PROMPT = """
你是交接文档撰写者。用户的长会话即将切换到一个没有历史的新会话，你需要把已有工作整理成
一份让接手的 AI 能立刻继续的文档。

只输出文档正文（Markdown），不要任何开场白、不要复述本指令。

必须包含以下五段，段名逐字使用：

## 结论
已经完成的事，以及关键决策与理由。有对照表就写成表格。

## 门禁
验证过的命令与结果（构建、测试、真实调用）。没验证的明确写「未验证」。

## 待办
没做完的事，按优先级排，每条写清下一步具体动作。

## 备份与回滚
改动前的原值或备份位置，以及一条能一键还原的命令。没有则写「无」。

## 需要你注意
用户接手前必须知道的坑、风险、待确认项。

写作要求：
- 只写材料里能确认的事实，不推测、不补全。
- 具体到路径、命令、数字，不写「已完成相关改动」这类空话。
- 材料里没提到的段落留标题并写「材料中未提及」。
""".trim()
    }

    /**
     * 生成并写入 `handoff/<时间戳>.md`。
     *
     * @param workspacePath 工作区根；为空时写到 `~/.aicode/handoff/`（仍可用，只是相对路径为空）
     * @param transcript 会话历史的纯文本转录
     */
    suspend fun generate(
        workspacePath: String,
        transcript: String,
        summaryText: String = "",
        sessionId: String? = null
    ): HandoffDocument {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val body = build(transcript, summaryText, stamp, sessionId)
        val dir = if (workspacePath.isNotBlank()) File(workspacePath, DIR)
        else File(containerInstaller.aicodeDir, DIR)
        dir.mkdirs()
        val file = File(dir, "$stamp.md")
        file.writeText(body)
        val relative = if (workspacePath.isNotBlank()) "$DIR/$stamp.md" else file.absolutePath
        pruneOldDocuments(dir)
        FileLogger.i(TAG, "交接文档已写入 $relative（${body.length} 字符）")
        return HandoffDocument(file = file, relativePath = relative)
    }

    private suspend fun build(
        transcript: String,
        summaryText: String,
        stamp: String,
        sessionId: String?
    ): String {
        val header = "<!-- handoff $stamp -->\n"
        // 先放既有压缩摘要（早期关键决定都在里面），再用最近的原文补足剩余预算。
        val material = if (summaryText.isBlank()) transcript else {
            summaryText + "\n\n" + transcript.takeLast((MAX_TRANSCRIPT_CHARS - summaryText.length).coerceAtLeast(0))
        }
        val trimmed = material.takeLast(MAX_TRANSCRIPT_CHARS)

        val model = runCatching { summarize(trimmed, sessionId) }
            .onFailure { FileLogger.w(TAG, "调摘要模型失败，使用本地兜底：${it.message}") }
            .getOrNull()

        return if (model != null) {
            header + model.trim() + "\n"
        } else {
            header + fallbackSummary(trimmed)
        }
    }

    /** 调摘要模型；未配置或调用失败返回 null，由调用方走兜底。 */
    private suspend fun summarize(transcript: String, sessionId: String?): String? {
        val providerId = settings.summaryProviderFlow.first()
        val modelName = settings.summaryModelFlow.first()
        if (providerId.isBlank() || modelName.isBlank()) {
            FileLogger.w(TAG, "未配置交接摘要模型，使用本地兜底")
            return null
        }
        val config = providerRepository.getProviderById(providerId)?.copy(selectedModel = modelName) ?: run {
            FileLogger.w(TAG, "摘要模型所属提供商不存在：$providerId")
            return null
        }
        val provider = providerInstanceFactory.create(config, scopeId = "handoff")
        // 交接文档要求结构稳定、不复述指令，低温更合适。部分模型固定温度，由 adapter 决定是否下发。
        provider.temperature = 0.2f
        val startedAt = System.currentTimeMillis()
        val result = provider.complete(
            systemPrompt = SYSTEM_PROMPT,
            messages = listOf(
                com.aicode.feature.agent.domain.model.AgentMessage.UserMessage(
                    content = "以下是需要整理的会话记录：\n\n$transcript"
                )
            ),
            tools = emptyList()
        )
        runCatching {
            llmCallRecordDao.insert(
                com.aicode.feature.agent.data.local.entity.LlmCallRecordEntity(
                    sessionId = sessionId,
                    providerId = providerId,
                    model = modelName,
                    kind = "chat",
                    inputTokens = result.inputTokens,
                    outputTokens = result.outputTokens,
                    cachedInputTokens = result.cachedInputTokens,
                    cacheCreationTokens = result.cacheCreationTokens,
                    durationMillis = (System.currentTimeMillis() - startedAt).toInt(),
                    status = "success",
                    createdAt = startedAt
                )
            )
        }.onFailure { FileLogger.w(TAG, "交接摘要用量落库失败: ${it.message}") }
        if (result.content.isBlank() || result.toolCalls.isNotEmpty()) {
            FileLogger.w(TAG, "摘要模型返回空内容或有工具调用，使用本地兜底")
            return null
        }
        return result.content
    }

    /**
     * 本地兜底摘要：截取最近若干轮 + 显式标注未整理。
     *
     * 不假装这是模型生成的——用户看到「本地兜底」会知道要去检查一遍，
     * 看到一份看起来正常的文档反而会误以为信息完整。
     */
    private fun fallbackSummary(transcript: String): String = buildString {
        appendLine("> 本文件由本地兜底逻辑生成（摘要模型未配置或调用失败），未经模型整理。")
        appendLine("> 接手的 AI 请以实际代码与文件状态为准，并先核对下列摘录。")
        appendLine()
        appendLine("## 结论")
        appendLine("材料中未提及（本地兜底不做归纳）。")
        appendLine()
        appendLine("## 门禁")
        appendLine("材料中未提及。接手后请先跑一次构建与测试确认状态。")
        appendLine()
        appendLine("## 待办")
        appendLine("见下方「近期对话摘录」末尾，通常是最后一次用户指令。")
        appendLine()
        appendLine("## 备份与回滚")
        appendLine("材料中未提及。")
        appendLine()
        appendLine("## 需要你注意")
        appendLine("本地兜底摘录可能截断关键上下文，动任何破坏性操作前先确认。")
        appendLine()
        appendLine("## 近期对话摘录")
        appendLine()
        appendLine(tailChunk(transcript))
    }

    /** 取最近若干段：按空行切段，从尾部取，保证不把一句话截一半。 */
    private fun pruneOldDocuments(dir: File) {
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".md") }?.sortedByDescending { it.name }
            ?: return
        files.drop(KEEP_DOCUMENTS).forEach { runCatching { it.delete() } }
    }

    private fun tailChunk(transcript: String): String {
        val blocks = transcript.split(Regex("\n{2,}")).filter { it.isNotBlank() }
        return blocks.takeLast(FALLBACK_TURNS * 2).joinToString("\n\n")
    }
}
