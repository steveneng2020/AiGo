package com.aicode.feature.schedule.selfdev

import com.aicode.feature.agent.domain.tool.AgentTool
import com.aicode.feature.agent.domain.tool.ToolCapability
import kotlinx.serialization.json.JsonElement

/**
 * 定时任务预填工具的能力约束。
 *
 * 任务字段文案承诺“只读工具”，但工具注册表里同时存在写文件、执行命令和插件工具；
 * 触发前直接执行任意工具会绕过聊天里的权限确认，因此这里用能力集合做硬白名单，
 * 只放行不会改变工作区、配置、容器或会话状态的工具。
 */
internal object SelfDevPrefillPolicy {

    private val READ_ONLY_CAPABILITIES = setOf(
        ToolCapability.READ_WORKSPACE,
        ToolCapability.READ_AGENT_CONFIG,
        ToolCapability.NETWORK_READ
    )

    fun isReadOnly(tool: AgentTool, args: Map<String, JsonElement>): Boolean {
        val capabilities = tool.effectiveCapabilities(args)
        return capabilities.isNotEmpty() && capabilities.all { it in READ_ONLY_CAPABILITIES }
    }
}