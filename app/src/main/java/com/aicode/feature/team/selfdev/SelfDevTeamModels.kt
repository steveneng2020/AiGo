package com.aicode.feature.team.selfdev

import kotlinx.serialization.Serializable

@Serializable
data class SelfDevTeamMember(
    val id: String,
    val name: String,
    val role: String = "",
    val agent: String = "",
    val prompt: String = ""
)

@Serializable
data class SelfDevTeamAssignment(
    val id: String,
    val memberId: String,
    val prompt: String,
    val createdAt: Long,
    val resultExcerpt: String = ""
)

@Serializable
data class SelfDevTeam(
    val id: String,
    val name: String,
    val goal: String,
    val members: List<SelfDevTeamMember> = emptyList(),
    val assignments: List<SelfDevTeamAssignment> = emptyList(),
    val createdAt: Long = 0L
)

/** Team 成员规格解析与派发提示词（自研纯逻辑，便于单测）。 */
internal object SelfDevTeamSpec {
    /**
     * 每行一个成员：`名称|代理|角色`，也可只写名称。
     * 名称必填；代理为空表示继承父会话模型；最多 [MAX_MEMBERS] 个。
     */
    fun parseMembers(spec: String): List<SelfDevTeamMember> {
        val members = mutableListOf<SelfDevTeamMember>()
        spec.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return@forEach
            if (members.size >= MAX_MEMBERS) return@forEach
            val parts = trimmed.split('|').map { it.trim() }
            val name = parts.getOrNull(0).orEmpty()
            if (name.isBlank()) return@forEach
            members += SelfDevTeamMember(
                id = "m${members.size + 1}",
                name = name.take(40),
                agent = parts.getOrNull(1).orEmpty().take(40),
                role = parts.getOrNull(2).orEmpty().take(80)
            )
        }
        return members
    }

    fun dispatchPrompt(team: SelfDevTeam, member: SelfDevTeamMember, task: String): String {
        val role = member.role.takeIf { it.isNotBlank() }?.let { "（$it）" }.orEmpty()
        return "你是团队「${team.name}」的成员 ${member.name}$role。\n" +
            "团队目标：${team.goal}\n" +
            "你的任务：${task.trim()}\n" +
            "完成后请回报结论、依据与需要其他成员接手的部分；如可用请在最终回复附带结构化结果 JSON（verdict: success/failed/partial/blocked）。"
    }

    private const val MAX_MEMBERS = 16
}
