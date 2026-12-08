package com.aicode.feature.editor.domain.lsp

import kotlinx.serialization.json.JsonObject

data class LspPosition(val line: Int, val character: Int)

data class LspRange(val start: LspPosition, val end: LspPosition)

data class LspTextEdit(val range: LspRange, val newText: String)

data class LspCompletion(
    val label: String,
    val detail: String?,
    val insertText: String?,
    val textEdit: LspTextEdit?,
    val additionalTextEdits: List<LspTextEdit>,
    val sortText: String?
)

data class LspLocation(val uri: String, val range: LspRange)

data class LspDiagnostic(
    val range: LspRange,
    val severity: Int?,
    val message: String,
    val source: String? = null,
    val code: String? = null
)

data class LspDiagnostics(
    val uri: String,
    val version: Int?,
    val items: List<LspDiagnostic>
)

data class LspCapabilities(
    val completion: Boolean,
    val hover: Boolean,
    val definition: Boolean,
    val pullDiagnostics: Boolean,
    val completionTriggers: Set<String>
)

class LspException(message: String, cause: Throwable? = null) : Exception(message, cause)