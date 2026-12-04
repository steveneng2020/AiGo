package com.aicode.feature.agent.domain.root

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [RootTokenizer] 的行为测试。
 *
 * 这是安全边界，用例必须覆盖「本该被拒的构造」而不是只测正常路径：
 * tokenizer 漏掉一个元字符，等于 `su -c` 会多执行一条命令。
 */
class RootTokenizerTest {

    private fun ok(command: String): List<String> {
        val result = RootTokenizer.tokenize(command)
        assertTrue("期望拆分成功但被拒绝：$command -> $result", result is RootTokenizer.Result.Ok)
        return (result as RootTokenizer.Result.Ok).argv
    }

    private fun rejected(command: String): String {
        val result = RootTokenizer.tokenize(command)
        assertTrue("期望被拒绝但成功了：$command -> $result", result is RootTokenizer.Result.Rejected)
        return (result as RootTokenizer.Result.Rejected).reason
    }

    @Test
    fun `普通命令拆成 argv`() {
        assertEquals(listOf("ls", "-la", "/data/local/tmp"), ok("ls -la /data/local/tmp"))
    }

    @Test
    fun `多个连续空格不产生空 token`() {
        assertEquals(listOf("pm", "list", "packages"), ok("pm   list    packages"))
    }

    @Test
    fun `单引号内的空格保留为一个参数`() {
        assertEquals(
            listOf("settings", "put", "global", "device name", "My Phone"),
            ok("settings put global 'device name' 'My Phone'")
        )
    }

    @Test
    fun `双引号内的空格保留为一个参数`() {
        assertEquals(
            listOf("sh", "-c", "echo hello"),
            // sh -c 本身会被 RootTool 的可见性策略拦，这里是 tokenizer 层单独的验证
            ok("""sh -c "echo hello"""")
        )
    }

    @Test
    fun `分号被拒绝`() {
        val reason = rejected("rm -rf /data/local/tmp/x; reboot")
        assertTrue("原因应提到元字符：$reason", reason.contains("'"))
    }

    @Test
    fun `管道被拒绝`() {
        rejected("ls /data | grep foo")
    }

    @Test
    fun `逻辑与被拒绝`() {
        rejected("cd /data && ls")
    }

    @Test
    fun `命令替换被拒绝`() {
        rejected("echo \$(id)")
    }

    @Test
    fun `反引号被拒绝`() {
        rejected("echo `id`")
    }

    @Test
    fun `重定向被拒绝`() {
        rejected("echo x > /system/build.prop")
    }

    @Test
    fun `反斜杠被拒绝`() {
        // 反斜杠能拼出上面任何元字符，所以也必须拒
        rejected("""echo \;""")
    }

    @Test
    fun `引号未闭合被拒绝`() {
        assertTrue(rejected("echo 'unclosed").contains("引号"))
    }

    @Test
    fun `空命令被拒绝`() {
        rejected("   ")
    }

    @Test
    fun `join 对特殊字符逐字引用`() {
        // 含空格的参数引号包裹；不含特殊字符的保持原样
        assertEquals("ls '/data/tmp a'", RootTokenizer.join(listOf("ls", "/data/tmp a")))
    }

    @Test
    fun `join 处理单引号本身`() {
        // 参数里带单引号时必须转义，否则拼出来的字符串会破坏引用
        assertEquals("""echo 'it'\''s'""", RootTokenizer.join(listOf("echo", "it's")))
    }
}
