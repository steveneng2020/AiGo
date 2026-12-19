package com.aicode.feature.team.selfdev

import com.aicode.feature.agent.domain.model.AgentContext
import com.aicode.feature.agent.domain.tool.AbstractContextualTool
import com.aicode.feature.agent.domain.tool.ParameterType
import com.aicode.feature.agent.domain.tool.ToolCapability
import com.aicode.feature.agent.domain.tool.ToolParameter
import com.aicode.feature.agent.domain.tool.ToolPermissionPolicy
import com.aicode.feature.agent.domain.tool.ToolResult
import com.aicode.feature.agent.domain.tool.subagent.TaskTool
import java.util.UUID
import javax.inject.Inject
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * 多代理协作团队工具（自研）：建队、查看、向团队成员派发任务。
 * 派发复用现有 task 子代理机制（可选 agent 指定子代理定义），派发记录持久化到本地团队档案。
 */
class SelfDevTeamTool @Inject constructor(
    private val repository: SelfDevTeamRepository,
    private val taskTool: dagger.Lazy<TaskTool>
) : AbstractContextualTool() {

    override val name = "team"
    override val description =
        "多代理协作团队：create 建队（members 每行 名称|代理|角色，代理可空）/ list 查看 / dispatch 向成员派发任务（复用 task 子代理）。适合 EXPERT 专家模式下分派与汇总。"
    override val permissionPolicy = ToolPermissionPolicy.ASK
    override val capabilities = setOf(ToolCapability.MODIFY_SESSION_STATE)

    override fun effectiveCapabilities(args: Map<String, JsonElement>): Set<ToolCapability> {
        val action = (args["action"] as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase() ?: "list"
        return if (action == "list") emptySet() else setOf(ToolCapability.MODIFY_SESSION_STATE)
    }

    override val parameters: Map<String, ToolParameter> = mapOf(
        "action" to ToolParameter(
            name = "action",
            type = ParameterType.STRING,
            description = "操作：create / list / dispatch（默认 list）",
            required = false,
            enum = listOf("create", "list", "dispatch")
        ),
        "name" to ToolParameter(
            name = "name",
            type = ParameterType.STRING,
            description = "团队名称（create 必填）",
            required = false
        ),
        "goal" to ToolParameter(
            name = "goal",
            type = ParameterType.STRING,
            description = "团队目标（create 必填）",
            required = false
        ),
        "members" to ToolParameter(
            name = "members",
            type = ParameterType.STRING,
            description = "成员规格，每行一个：名称|代理|角色（代理为子代理定义名，可空；角色可空）",
            required = false
        ),
        "teamId" to ToolParameter(
            name = "teamId",
            type = ParameterType.STRING,
            description = "团队 id（dispatch 必填）",
            required = false
        ),
        "memberId" to ToolParameter(
            name = "memberId",
            type = ParameterType.STRING,
            description = "成员 id 或名称（dispatch 必填）",
            required = false
        ),
        "prompt" to ToolParameter(
            name = "prompt",
            type = ParameterType.STRING,
            description = "派发给该成员的任务指令（dispatch 必填）",
            required = false
        )
    )

    override suspend fun executeWithContext(args: Map<String, JsonElement>, context: AgentContext): ToolResult {
        val action = (args["action"] as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase() ?: "list"
        return when (action) {
            "create" -> create(args)
            "list" -> list()
            "dispatch" -> dispatch(args, context)
            else -> ToolResult.Error("未知 action：$action，支持 create / list / dispatch", "INVALID_ARGS")
        }
    }

    private suspend fun create(args: Map<String, JsonElement>): ToolResult {
        val name = (args["name"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val goal = (args["goal"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (name.isBlank() || goal.isBlank()) {
            return ToolResult.Error("参数无效：name 与 goal 必填", "INVALID_ARGS")
        }
        val members = SelfDevTeamSpec.parseMembers((args["members"] as? JsonPrimitive)?.contentOrNull.orEmpty())
        if (members.isEmpty()) {
            return ToolResult.Error("参数无效：members 至少一个成员，每行 名称|代理|角色", "INVALID_ARGS")
        }
        val team = SelfDevTeam(
            id = UUID.randomUUID().toString(),
            name = name.take(60),
            goal = goal.take(500),
            members = members,
            createdAt = System.currentTimeMillis()
        )
        repository.save(team)
        return ToolResult.Success(
            buildJsonObject {
                put("id", team.id)
                put("name", team.name)
                put("goal", team.goal)
                put("members", buildJsonArray {
                    members.forEach { member ->
                        addJsonObject {
                            put("id", member.id)
                            put("name", member.name)
                            put("agent", member.agent)
                            put("role", member.role)
                        }
                    }
                })
            }
        )
    }

    private suspend fun list(): ToolResult {
        val teams = repository.load()
        return ToolResult.Success(
            buildJsonObject {
                put("count", teams.size)
                put("teams", buildJsonArray {
                    teams.forEach { team ->
                        addJsonObject {
                            put("id", team.id)
                            put("name", team.name)
                            put("goal", team.goal)
                            put("memberCount", team.members.size)
                            put("assignmentCount", team.assignments.size)
                            put("members", buildJsonArray {
                                team.members.forEach { member ->
                                    addJsonObject {
                                        put("id", member.id)
                                        put("name", member.name)
                                        put("agent", member.agent)
                                        put("role", member.role)
                                    }
                                }
                            })
                        }
                    }
                })
            }
        )
    }

    private suspend fun dispatch(args: Map<String, JsonElement>, context: AgentContext): ToolResult {
        val teamId = (args["teamId"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val memberKey = (args["memberId"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val task = (args["prompt"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (teamId.isBlank() || memberKey.isBlank() || task.isBlank()) {
            return ToolResult.Error("参数无效：teamId / memberId / prompt 必填", "INVALID_ARGS")
        }
        val team = repository.get(teamId)
            ?: return ToolResult.Error("团队不存在：$teamId", "TEAM_NOT_FOUND")
        val member = team.members.firstOrNull { it.id == memberKey || it.name == memberKey }
            ?: return ToolResult.Error("团队成员不存在：$memberKey", "MEMBER_NOT_FOUND")
        val dispatchArgs = buildMap<String, JsonElement> {
            put("action", JsonPrimitive("create"))
            put("description", JsonPrimitive("${team.name} · ${member.name}"))
            put("prompt", JsonPrimitive(SelfDevTeamSpec.dispatchPrompt(team, member, task)))
            if (member.agent.isNotBlank()) put("agent", JsonPrimitive(member.agent))
        }
        val result = taskTool.get().executeWithContext(dispatchArgs, context)
        return when (result) {
            is ToolResult.Success -> {
                val assignment = SelfDevTeamAssignment(
                    id = UUID.randomUUID().toString(),
                    memberId = member.id,
                    prompt = task.take(500),
                    createdAt = System.currentTimeMillis(),
                    resultExcerpt = result.data.toString().take(300)
                )
                repository.save(team.copy(assignments = team.assignments + assignment))
                ToolResult.Success(
                    buildJsonObject {
                        put("teamId", team.id)
                        put("memberId", member.id)
                        put("assignmentId", assignment.id)
                        put("result", result.data)
                    }
                )
            }
            is ToolResult.Error -> ToolResult.Error("派发失败：${result.message}", result.code)
            is ToolResult.Partial -> ToolResult.Error("派发结果不完整：${result.message}", "PARTIAL")
        }
    }
}
