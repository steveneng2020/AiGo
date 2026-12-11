package com.aicode.feature.agent.domain.root

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RootPolicyEngineTest {

    private fun denyCode(argv: List<String>, allowed: Boolean = false): String? =
        (RootPolicyEngine.evaluate(argv, allowed) as? RootPolicyEngine.Decision.Deny)?.code

    @Test
    fun `私有数据关闭时拒绝直接访问`() {
        assertEquals("ROOT_PRIVATE_DATA_BLOCKED", denyCode(listOf("ls", "/data/data/com.foo")))
    }

    @Test
    fun `规范化后拦住宿主路径绕法`() {
        assertEquals(
            "ROOT_PRIVATE_DATA_BLOCKED",
            denyCode(listOf("cat", "/data/data/../data/data/com.foo/files/x"))
        )
    }

    @Test
    fun `父目录参数不能用来拆分绕过`() {
        assertEquals("ROOT_PRIVATE_DATA_BLOCKED", denyCode(listOf("tar", "-C", "/data", "-cf", "-", "data/com.foo")))
    }

    @Test
    fun `公共目录不受影响`() {
        assertTrue(RootPolicyEngine.evaluate(listOf("ls", "/data/local/tmp"), false) is RootPolicyEngine.Decision.Allow)
        assertTrue(RootPolicyEngine.evaluate(listOf("ls", "/storage/emulated/0"), false) is RootPolicyEngine.Decision.Allow)
    }

    @Test
    fun `私有数据开启后仍拒绝块设备`() {
        assertEquals(
            "ROOT_PARTITION_WRITE_BLOCKED",
            denyCode(listOf("dd", "if=/dev/zero", "of=/dev/block/by-name/boot"), allowed = true)
        )
    }

    @Test
    fun `dd 与 fastboot 永远拒绝`() {
        assertEquals("ROOT_PARTITION_WRITE_BLOCKED", denyCode(listOf("dd", "if=/dev/zero")))
        assertEquals("ROOT_PARTITION_WRITE_BLOCKED", denyCode(listOf("fastboot", "flash", "boot")))
    }

    @Test
    fun `setenforce 0 永远拒绝`() {
        assertEquals("ROOT_SELINUX_BLOCKED", denyCode(listOf("setenforce", "0")))
    }
}
