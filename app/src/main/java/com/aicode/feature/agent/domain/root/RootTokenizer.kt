package com.aicode.feature.agent.domain.root

/**
 * 把模型给的命令行拆成 argv，并在拆开之前拒绝一切 shell 语法。
 *
 * ## 为什么必须有这一层
 *
 * root 命令最终交给 `su -c <string>`，而 **su 会再用 shell 解释一遍**。
 * 也就是说模型写的命令会经历两次解析：我们拼一次字符串，shell 再解一次。
 * 只要字符串里出现 `;`、`&&`、`$()`、反引号，第二遍解析就会把它们当语法执行。
 *
 * 典型绕过：模型写 `rm -rf /data/local/tmp/x; reboot`，
 * 若只在字符串层做路径检查，检查看到的是「删除一个 tmp 子目录」，很安全；
 * 但 su 实际会执行两条命令。
 *
 * 与其在拼接后做转义（容易漏），不如在入口直接拒绝这些构造。
 * 这也是 [RootTool] 只接受单条命令、不支持管道与重定向的原因——
 * 需要串联操作就让模型拆成多次调用，每次都是可审计的单条命令。
 */
object RootTokenizer {

    /**
     * 需要拒绝的 shell 元字符。
     *
     * 反斜杠也在其中：`\` 在 shell 里是转义符，允许它等于允许构造出上面任何一个元字符。
     */
    private val SHELL_METACHARACTERS = setOf(
        ';', '|', '&', '>', '<', '$', '`', '(', ')', '{', '}', '\n', '\r', '\\'
    )

    sealed interface Result {
        /** 拆分成功；argv[0] 是命令名，其余是参数。 */
        data class Ok(val argv: List<String>) : Result

        /** 含被拒绝的构造；reason 直接回给模型，说明该怎么改。 */
        data class Rejected(val reason: String) : Result
    }

    /**
     * 拆成 argv。
     *
     * 引号内的内容原样保留（单双引号等价，不做转义处理——反正反斜杠已经在入口被拒了），
     * 引号外遇到元字符立即拒绝。
     */
    fun tokenize(command: String): Result {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) return Result.Rejected("命令为空")

        val tokens = mutableListOf<String>()
        val current = StringBuilder()
        var quote: Char? = null
        var started = false

        for (ch in trimmed) {
            when {
                quote != null -> {
                    if (ch == quote) quote = null else current.append(ch)
                }
                ch == '\'' || ch == '"' -> {
                    quote = ch
                    started = true
                }
                ch.isWhitespace() -> {
                    if (started) {
                        tokens.add(current.toString())
                        current.setLength(0)
                        started = false
                    }
                }
                ch in SHELL_METACHARACTERS -> {
                    return Result.Rejected(
                        "命令包含 shell 元字符 '$ch'：Root 通道只接受单条命令，" +
                            "不支持管道、重定向、命令替换或串联，请拆成多次调用"
                    )
                }
                else -> {
                    current.append(ch)
                    started = true
                }
            }
        }

        if (quote != null) return Result.Rejected("引号未闭合")
        if (started) tokens.add(current.toString())
        if (tokens.isEmpty()) return Result.Rejected("命令为空")
        return Result.Ok(tokens)
    }

    /** 逐字引用单个 token，拼回 `su -c` 需要的字符串时使用。 */
    fun quote(token: String): String {
        if (token.isEmpty()) return "''"
        val safe = token.all { it.isLetterOrDigit() || it in "._-/@%+=:,^" }
        if (safe) return token
        return "'" + token.replace("'", "'\\''") + "'"
    }

    /** 把 argv 拼回可安全交给 `su -c` 的字符串。 */
    fun join(argv: List<String>): String = argv.joinToString(" ") { quote(it) }
}
