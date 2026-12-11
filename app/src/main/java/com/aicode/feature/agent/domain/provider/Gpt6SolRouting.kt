package com.aicode.feature.agent.domain.provider

private val GPT_6_SOL_MODEL = Regex("""gpt-6(?:\.\d+)?-sol""", RegexOption.IGNORE_CASE)

fun isXingchiSolResponsesModel(baseUrl: String, model: String): Boolean {
    if (!GPT_6_SOL_MODEL.matches(model.substringAfterLast('/'))) return false
    val host = runCatching { java.net.URI(baseUrl).host }.getOrNull()
    if (host.equals("api.xingchiapi.com", ignoreCase = true)) return true
    // 经 magpie 网关时 baseUrl 不是星驰域名，但模型名会带 provider 前缀（xingchi/…）。
    val prefix = model.substringBeforeLast('/', "")
    return prefix.equals("xingchi", ignoreCase = true) ||
        prefix.equals("xingchiapi", ignoreCase = true)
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
