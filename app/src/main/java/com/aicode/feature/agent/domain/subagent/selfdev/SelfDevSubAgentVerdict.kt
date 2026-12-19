package com.aicode.feature.agent.domain.subagent.selfdev

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/** 子代理结构化结果裁定（自研）。 */
data class SelfDevSubAgentVerdict(
    val verdict: String,
    val reason: String? = null
)

/**
 * 从子代理最终回复的 JSON 块里提取裁定。支持 ```aigo-verdict / ```json / 裸 JSON，
 * 识别失败返回 null（旧行为不变，不把普通文本误判为结构化结果）。
 */
object SelfDevSubAgentVerdictParser {
    private val ALLOWED = setOf("success", "failed", "partial", "blocked")
    private val FENCED = Regex("```(?:json|aigo-verdict)?\\s*(\\{[\\s\\S]*?})\\s*```")
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parse(text: String?): SelfDevSubAgentVerdict? {
        if (text.isNullOrBlank()) return null
        val candidates = buildList {
            addAll(FENCED.findAll(text).map { it.groupValues[1] }.toList())
            if (text.trimStart().startsWith("{")) add(text)
            val lastOpen = text.lastIndexOf('{')
            val lastClose = text.lastIndexOf('}')
            if (lastOpen >= 0 && lastClose > lastOpen) add(text.substring(lastOpen, lastClose + 1))
        }
        for (candidate in candidates.asReversed()) {
            val obj = runCatching { json.parseToJsonElement(candidate).jsonObject }.getOrNull() ?: continue
            val raw = (obj["verdict"] as? JsonPrimitive)?.content?.trim()?.lowercase()
                ?: (obj["status"] as? JsonPrimitive)?.content?.trim()?.lowercase()
                ?: continue
            if (raw in ALLOWED) {
                val reason = (obj["reason"] as? JsonPrimitive)?.content?.trim()
                    ?: (obj["summary"] as? JsonPrimitive)?.content?.trim()
                return SelfDevSubAgentVerdict(raw, reason?.take(300))
            }
        }
        return null
    }
}
