package com.aicode.testutil

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail

/**
 * 接线存活测试的公共工具。
 *
 * 【为什么需要这类测试】
 *
 * 2026-12-08 合并 46 个上游提交后发现 5 个功能静默失效，全部是「接线断了」：
 *
 * - `LocalChatBubbleStyle` 有定义，但没人 `provide` 它 → 气泡样式全部失效
 * - `ChatInputBar` 的 9 个用量面板参数，`AIChatPanel` 一个都没传
 *   （Kotlin 参数有默认值 → 编译不报错 → 面板打开全是 0）
 * - `onOpenFile` 没传给 `AIChatPanel` → 交接横幅「查看」点了没反应
 * - 413 字节预检被整段删除 → `HistoricalImageStripper` 成死代码
 *
 * 这些问题的共同点：**编译通过、门禁通过、单测通过，但功能死了。**
 *
 * 【为什么不写运行时测试】
 *
 * 运行时测试要启动 Compose、构造 ViewModel、mock 一堆依赖，成本高且脆弱。
 * 而这类问题本质是「源码里 XX 不存在了」，静态分析源码文本就能判定。
 *
 * 本工具定位：**不测行为，只测「接线是否存在」**。
 * 与运行时测试互补——它挡住「改坏的接线」，运行时测试挡「逻辑错误」。
 */
object WiringAssertions {

    /** 定位源码根目录（单测的 working dir 通常是模块根目录）。 */
    private fun sourceRoot(): File {
        val candidates = listOf(
            File("src/main/java"),
            File("app/src/main/java"),
            File("../app/src/main/java"),
        )
        val found = candidates.firstOrNull { it.isDirectory }
        if (found == null) {
            fail(
                "找不到源码根目录。已尝试：\n" +
                    candidates.joinToString("\n") { "  ${it.absolutePath}（存在=${it.isDirectory}）" }
            )
            error("unreachable")
        }
        return found
    }

    /** 读取源码文件；不存在则失败并列出可用文件，方便排查路径问题。 */
    fun readSource(relativePath: String): String {
        val f = File(sourceRoot(), relativePath)
        if (!f.isFile) {
            fail("源码文件不存在：${f.absolutePath}\n相对路径：$relativePath")
        }
        return f.readText()
    }

    /** 断言源码中包含某片段（可以是多行）。 */
    fun assertContains(relativePath: String, snippet: String, why: String) {
        val src = readSource(relativePath)
        if (!src.contains(snippet)) {
            fail(
                "接线断了：$why\n" +
                    "文件：$relativePath\n" +
                    "期望包含：\n${snippet.trimIndent()}\n" +
                    "实际未找到。"
            )
        }
    }

    /** 断言源码中不包含某片段（用于「旧结构已删除」的检查）。 */
    fun assertNotContains(relativePath: String, snippet: String, why: String) {
        val src = readSource(relativePath)
        if (src.contains(snippet)) {
            fail(
                "结构过时：$why\n" +
                    "文件：$relativePath\n" +
                    "不应包含：\n${snippet.trimIndent()}\n" +
                    "实际存在，可能是合并时被旧版覆盖。"
            )
        }
    }

    /** 统计某片段出现次数。 */
    fun countOccurrences(relativePath: String, snippet: String): Int {
        val src = readSource(relativePath)
        var count = 0
        var idx = src.indexOf(snippet)
        while (idx >= 0) {
            count++
            idx = src.indexOf(snippet, idx + snippet.length)
        }
        return count
    }

    /** 断言出现次数恰好等于 n。 */
    fun assertCount(relativePath: String, snippet: String, expected: Int, why: String) {
        val actual = countOccurrences(relativePath, snippet)
        assertEquals("接线数量不符：$why\n文件：$relativePath\n片段：$snippet", expected, actual)
    }

    /** 断言出现次数 >= n（用于「至少存在一处」的检查）。 */
    fun assertAtLeast(relativePath: String, snippet: String, min: Int, why: String) {
        val actual = countOccurrences(relativePath, snippet)
        assertTrue("接线不足：$why\n文件：$relativePath\n期望 >= $min，实际 $actual", actual >= min)
    }

    /**
     * 抽取 Kotlin 函数/Composable 的参数名列表。
     *
     * 用于「调用点是否传了某参数」的检查。
     * 只做括号配平 + 顶层逗号切分，不解析类型表达式。
     */
    fun paramNames(relativePath: String, functionName: String): List<String> {
        val src = readSource(relativePath)
        val declRegex = Regex(
            """(?:internal\s+|private\s+|public\s+|override\s+|suspend\s+)*fun\s+""" +
                Regex.escape(functionName) + """\s*\("""
        )
        val m = declRegex.find(src)
        if (m == null) {
            fail("在 $relativePath 里找不到函数 $functionName")
            error("unreachable")
        }
        val open = src.indexOf('(', m.range.first)
        var depth = 0
        var i = open
        while (i < src.length) {
            when (src[i]) {
                '(' -> depth++
                ')' -> {
                    depth--
                    if (depth == 0) break
                }
            }
            i++
        }
        val params = src.substring(open + 1, i)

        // 顶层逗号切分（跳过泛型、注解、lambda 里的逗号）
        val parts = mutableListOf<String>()
        var d = 0
        var cur = StringBuilder()
        for (ch in params) {
            when (ch) {
                '(', '[', '{', '<' -> d++
                ')', ']', '}', '>' -> d--
            }
            if (ch == ',' && d == 0) {
                parts += cur.toString()
                cur = StringBuilder()
            } else {
                cur.append(ch)
            }
        }
        if (cur.isNotBlank()) parts += cur.toString()

        val nameRegex = Regex("""(?:@\w+(?:\([^)]*\))?\s*)*(?:vararg\s+|crossinline\s+|noinline\s+)*(\w+)\s*:""")
        return parts.mapNotNull { nameRegex.find(it.trim())?.groupValues?.get(1) }
    }

    /**
     * 断言某个函数的调用点显式传了指定参数。
     *
     * 抓「参数有默认值导致漏传不报错」这一类问题。
     */
    fun assertCallPasses(
        callerPath: String,
        calleeName: String,
        requiredParams: List<String>,
        why: String,
    ) {
        val src = readSource(callerPath)
        val callRegex = Regex("""(?<![\w.])""" + Regex.escape(calleeName) + """\s*\(""")
        val calls = callRegex.findAll(src).toList()
        if (calls.isEmpty()) {
            fail("在 $callerPath 里找不到 $calleeName 的调用点")
        }

        for (m in calls) {
            // 跳过函数定义本身
            val lineStart = src.lastIndexOf('\n', m.range.first).let { if (it < 0) 0 else it + 1 }
            val prefix = src.substring(lineStart, m.range.first)
            if (Regex("""fun\s+$""").containsMatchIn(prefix.trimEnd() + " ")) continue

            val open = src.indexOf('(', m.range.first)
            var depth = 0
            var i = open
            while (i < src.length) {
                when (src[i]) {
                    '(' -> depth++
                    ')' -> {
                        depth--
                        if (depth == 0) break
                    }
                }
                i++
            }
            val args = src.substring(open + 1, i)
            val passed = Regex("""(\w+)\s*=(?!=)""").findAll(args)
                .map { it.groupValues[1] }.toSet()

            val missing = requiredParams.filter { it !in passed }
            if (missing.isNotEmpty()) {
                val line = src.substring(0, m.range.first).count { it == '\n' } + 1
                fail(
                    "调用点漏传参数：$why\n" +
                        "文件：$callerPath 第 $line 行\n" +
                        "调用：$calleeName(...)\n" +
                        "漏传：${missing.joinToString(", ")}\n" +
                        "（这些参数有默认值，编译不会报错，但功能会静默失效）"
                )
            }
        }
    }
}
