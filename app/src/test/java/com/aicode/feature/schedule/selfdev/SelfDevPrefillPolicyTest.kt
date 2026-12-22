package com.aicode.feature.schedule.selfdev

import com.aicode.feature.agent.domain.tool.AgentTool
import com.aicode.feature.agent.domain.tool.ToolCapability
import com.aicode.feature.agent.domain.tool.ToolParameter
import com.aicode.feature.agent.domain.tool.ToolResult
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevPrefillPolicyTest {

    private class FakeTool(
        override val name: String = "fake",
        override val capabilities: Set<ToolCapability>
    ) : AgentTool() {
        override val description = "fake"
        override val parameters: Map<String, ToolParameter> = emptyMap()
        override suspend fun execute(args: Map<String, JsonElement>): ToolResult =
            ToolResult.Success(JsonPrimitive("ok"))
    }

    @Test
    fun `只读能力允许预填`() {
        assertTrue(SelfDevPrefillPolicy.isReadOnly(FakeTool(capabilities = setOf(ToolCapability.READ_WORKSPACE)), emptyMap()))
        assertTrue(SelfDevPrefillPolicy.isReadOnly(FakeTool(capabilities = setOf(ToolCapability.READ_AGENT_CONFIG)), emptyMap()))
        assertTrue(SelfDevPrefillPolicy.isReadOnly(FakeTool(capabilities = setOf(ToolCapability.NETWORK_READ)), emptyMap()))
    }

    @Test
    fun `写能力或未知能力拒绝预填`() {
        assertFalse(SelfDevPrefillPolicy.isReadOnly(FakeTool(capabilities = setOf(ToolCapability.WRITE_WORKSPACE)), emptyMap()))
        assertFalse(SelfDevPrefillPolicy.isReadOnly(FakeTool(capabilities = setOf(ToolCapability.EXECUTE_COMMANDS)), emptyMap()))
        assertFalse(SelfDevPrefillPolicy.isReadOnly(FakeTool(capabilities = emptySet()), emptyMap()))
    }

    @Test
    fun `混合能力即使包含只读也拒绝`() {
        assertFalse(
            SelfDevPrefillPolicy.isReadOnly(
                FakeTool(capabilities = setOf(ToolCapability.READ_WORKSPACE, ToolCapability.WRITE_WORKSPACE)),
                emptyMap()
            )
        )
    }
}