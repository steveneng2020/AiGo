package com.aicode.feature.agent.domain.mcp.selfdev

/** MCP 连接失败的稳定分类。 */
enum class McpFailureKind {
    /** 启动命令、可执行文件或依赖包不存在。 */
    COMMAND_NOT_FOUND,

    /** 需要登录、OAuth 授权或凭据无效。 */
    AUTH_REQUIRED,

    /** 网络不通、超时或连接中断。 */
    CONNECTION_FAILED,

    /** 服务进程已退出或 stdio 管道关闭。 */
    PROCESS_EXITED,

    /** 无法归类。 */
    UNKNOWN
}

/** 安全诊断结果：只含分类与固定文案，不携带原始异常文本。 */
data class McpFailureDiagnosticResult(
    val kind: McpFailureKind,
    val summary: String
)

/**
 * 把 MCP 连接异常文本归类为稳定枚举并生成简短安全文案。
 * 返回值只输出固定文案，不回显异常原文，避免其中的 token / Authorization 等凭据经状态或日志外泄。
 */
object SelfDevMcpFailureDiagnostic {

    private val COMMAND_NOT_FOUND = Regex(
        """command not found|no such file or directory|\benoent\b|\be404\b|\b404\b|cannot find (?:module|package)|未找到命令|命令不存在|找不到命令|(?<!method )not found""",
        RegexOption.IGNORE_CASE
    )

    private val AUTH_REQUIRED = Regex(
        """\b401\b|unauthorized|unauthenticated|authentication|authorization|\boauth\b|\bauth\b|www-authenticate|invalid_token|invalid token|access denied|需要授权|未授权|认证失败|需要登录""",
        RegexOption.IGNORE_CASE
    )

    private val CONNECTION_FAILED = Regex(
        """timeout|timed out|超时|connection refused|connection reset|connection closed|connect failed|failed to connect|unable to connect|could not connect|network|unknown host|\bunresolved\b|no route to host|econnrefused|etimedout|sse disconnected|disconnected|断线|网络|连接被拒绝|连接失败|无法连接""",
        RegexOption.IGNORE_CASE
    )

    private val PROCESS_EXITED = Regex(
        """exit code|exitcode|exit status|exit_code|exited with|process exited|process has exited|unexpectedly exited|stdout closed|stdout close|stdout 已关闭|stdout 已结束|进程已退出|进程退出|子进程退出|退出码|broken pipe|写入 stdin 失败""",
        RegexOption.IGNORE_CASE
    )

    fun classify(message: String?): McpFailureKind {
        val text = message?.trim().orEmpty()
        if (text.isEmpty()) return McpFailureKind.UNKNOWN
        return when {
            COMMAND_NOT_FOUND.containsMatchIn(text) -> McpFailureKind.COMMAND_NOT_FOUND
            AUTH_REQUIRED.containsMatchIn(text) -> McpFailureKind.AUTH_REQUIRED
            CONNECTION_FAILED.containsMatchIn(text) -> McpFailureKind.CONNECTION_FAILED
            PROCESS_EXITED.containsMatchIn(text) -> McpFailureKind.PROCESS_EXITED
            else -> McpFailureKind.UNKNOWN
        }
    }

    fun diagnose(message: String?): McpFailureDiagnosticResult {
        val kind = classify(message)
        return McpFailureDiagnosticResult(kind, summaryFor(kind))
    }

    fun summary(message: String?): String = diagnose(message).summary

    private fun summaryFor(kind: McpFailureKind): String = when (kind) {
        McpFailureKind.COMMAND_NOT_FOUND -> "命令或依赖包不存在，请检查 MCP 启动命令与安装状态"
        McpFailureKind.AUTH_REQUIRED -> "需要登录或认证，请检查鉴权配置或重新授权"
        McpFailureKind.CONNECTION_FAILED -> "无法连接服务器，请检查网络与地址配置"
        McpFailureKind.PROCESS_EXITED -> "服务进程已退出，请查看 MCP 运行日志"
        McpFailureKind.UNKNOWN -> "连接失败，请查看 MCP 运行日志"
    }
}
