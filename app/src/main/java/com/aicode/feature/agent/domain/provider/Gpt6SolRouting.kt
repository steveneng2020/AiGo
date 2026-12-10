package com.aicode.feature.agent.domain.provider

private val GPT_6_SOL_MODEL = Regex("""gpt-6(?:\.\d+)?-sol""", RegexOption.IGNORE_CASE)

fun isXingchiSolResponsesModel(baseUrl: String, model: String): Boolean {
    val host = runCatching { java.net.URI(baseUrl).host }.getOrNull()
    return host.equals("api.xingchiapi.com", ignoreCase = true) &&
        GPT_6_SOL_MODEL.matches(model.substringAfterLast('/'))
}

fun withXingchiSolRoutingHeaders(
    baseUrl: String,
    model: String,
    headers: Map<String, String>
): Map<String, String> {
    if (!isXingchiSolResponsesModel(baseUrl, model)) return headers
    return headers.filterKeys {
        !it.equals("originator", ignoreCase = true) && !it.equals("User-Agent", ignoreCase = true)
    } + mapOf(
        "originator" to "codex_cli_rs",
        "User-Agent" to "codex_cli_rs/0.20.0"
    )
}
