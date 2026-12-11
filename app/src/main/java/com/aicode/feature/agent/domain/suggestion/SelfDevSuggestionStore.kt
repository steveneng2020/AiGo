package com.aicode.feature.agent.domain.suggestion

import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map

/** 每轮结束后由模型生成的追问建议，按会话保存。 */
@Singleton
class SelfDevSuggestionStore @Inject constructor() {
    private val map = MutableStateFlow<Map<String, List<String>>>(emptyMap())

    fun suggestionsFlow(sessionId: String): Flow<List<String>> =
        map.map { it[sessionId].orEmpty() }

    fun current(sessionId: String): List<String> = map.value[sessionId].orEmpty()

    val all: StateFlow<Map<String, List<String>>> = map.asStateFlow()

    fun update(sessionId: String, suggestions: List<String>) {
        map.value = map.value + (sessionId to suggestions)
    }

    fun clear(sessionId: String) {
        map.value = map.value - sessionId
    }
}
