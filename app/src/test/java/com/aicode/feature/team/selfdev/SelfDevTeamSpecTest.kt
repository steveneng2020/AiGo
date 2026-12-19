package com.aicode.feature.team.selfdev

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevTeamSpecTest {

    @Test
    fun `parse members lines with optional agent and role`() {
        val members = SelfDevTeamSpec.parseMembers("探索专家|Explore|调研\n实现专家\n校验||验收")
        assertEquals(3, members.size)
        assertEquals("探索专家", members[0].name)
        assertEquals("Explore", members[0].agent)
        assertEquals("调研", members[0].role)
        assertEquals("实现专家", members[1].name)
        assertEquals("", members[1].agent)
        assertEquals("校验", members[2].name)
    }

    @Test
    fun `dispatch prompt includes team goal member role and verdict hint`() {
        val team = SelfDevTeam(id = "t", name = "发布攻坚", goal = "稳定上线")
        val member = SelfDevTeamMember(id = "m1", name = "审查员", role = "静态检查")
        val prompt = SelfDevTeamSpec.dispatchPrompt(team, member, "检查本次改动")
        assertTrue(prompt.contains("发布攻坚"))
        assertTrue(prompt.contains("稳定上线"))
        assertTrue(prompt.contains("审查员"))
        assertTrue(prompt.contains("静态检查"))
        assertTrue(prompt.contains("检查本次改动"))
        assertTrue(prompt.contains("verdict"))
    }
}
