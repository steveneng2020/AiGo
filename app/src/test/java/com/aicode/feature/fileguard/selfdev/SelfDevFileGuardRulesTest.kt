package com.aicode.feature.fileguard.selfdev

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevFileGuardRulesTest {
    @Test
    fun `global and project aicode directories are protected`() {
        assertTrue(SelfDevFileGuardRules.isProtected("~/.aicode/memory/global.md"))
        assertTrue(SelfDevFileGuardRules.isProtected("~/.aicode/skills/foo/SKILL.md"))
        assertTrue(SelfDevFileGuardRules.isProtected("/root/.aicode/agents/a.md"))
        assertTrue(SelfDevFileGuardRules.isProtected("~/workspace/.aicode/permissions.json"))
        assertTrue(SelfDevFileGuardRules.isProtected("~/.aicode"))
    }

    @Test
    fun `ordinary project files are not protected`() {
        assertFalse(SelfDevFileGuardRules.isProtected("~/workspace/README.md"))
        assertFalse(SelfDevFileGuardRules.isProtected("~/workspace/app/src/Main.kt"))
        assertFalse(SelfDevFileGuardRules.isProtected("/tmp/a.txt"))
    }

    @Test
    fun `mcp config and workspace agent config have protection notice`() {
        assertTrue(SelfDevFileGuardRules.isProtected("~/.aicode/mcp.json"))
        assertEquals("MCP 配置", SelfDevFileGuardRules.category("~/.aicode/mcp.json"))
        val notice = SelfDevFileGuardRules.protectedNotice("~/.aicode/mcp.json", "删除")
        assertTrue(notice != null && notice.contains("废纸篓") && notice.contains("删除"))
        assertNull(SelfDevFileGuardRules.protectedNotice("~/workspace/README.md", "删除"))
    }
}
