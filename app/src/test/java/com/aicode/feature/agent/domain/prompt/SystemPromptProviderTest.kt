package com.aicode.feature.agent.domain.prompt

import com.aicode.feature.execution.domain.ContainerInstaller
import com.aicode.feature.execution.domain.ExecutionBackend
import com.aicode.feature.execution.domain.ExecutionBackendRegistry
import com.aicode.feature.agent.domain.memory.MemoryRepository
import com.aicode.feature.agent.domain.memory.StandardsRepository
import com.aicode.feature.agent.domain.model.AgentContext
import com.aicode.feature.agent.domain.skill.SkillRepository
import com.aicode.feature.agent.domain.subagent.AgentDefinition
import com.aicode.feature.agent.domain.subagent.InjectPart
import com.aicode.feature.execution.domain.ExecutionModeHolder
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SystemPromptProviderTest {
    @get:Rule val folder = TemporaryFolder()
    private val standards = mockk<StandardsRepository>()
    private val catalog = mockk<PromptFragmentCatalog>()

    private fun build(definition: String, runtime: String, inject: Set<InjectPart> = emptySet()): String {
        val dir = folder.root
        val workspace = folder.newFolder("project").path
        File(dir, "prompts.custom/agent/subagent-context.md").apply { parentFile!!.mkdirs(); writeText(runtime) }
        val backend = mockk<ExecutionBackend>()
        every { backend.id } returns ExecutionBackendRegistry.BUILTIN_REMOTE_SSH_ID
        every { backend.environmentCacheKey() } returns "remote-key"
        every { backend.environmentDescription() } returns "ENV"
        every { standards.renderForPrompt() } returns "RULE {{INSTRUCTION}}"
        val provider = SystemPromptProvider(
            context = mockk(),
            skillRepository = mockk<SkillRepository> { every { listSkills() } returns emptyList() },
            memoryRepository = mockk<MemoryRepository> { every { listMemories(any()) } returns emptyList() },
            standardsRepository = standards,
            promptFragmentCatalog = catalog,
            containerInstaller = mockk<ContainerInstaller> { every { aicodeDir } returns dir },
            agentDefinitionRepository = mockk(),
            executionModeHolder = mockk<ExecutionModeHolder> { every { currentBackend() } returns backend },
            fileAccess = mockk(relaxed = true),
            todoReminderStore = mockk(relaxed = true)
        )
        val ctx = AgentContext(null, null, workspace, null, agentDefinition = AgentDefinition(
            name = "child", description = "", prompt = definition, inject = inject
        ))
        return provider.build(ctx).also { verify(exactly = 1) { standards.renderForPrompt() } }
    }

    @Test
    fun runtimeSlotsAreNotShiftedAndMissingStandardsSlotGetsFallback() {
        val result = build("D{{AICODE_SUBAGENTS}}", "{{AICODE_PROJECT_RULES_PROJECT}}|{{AICODE_WORKSPACE}}|" +
            "{{AICODE_ENVIRONMENT}}|{{AICODE_DATE}}|{{AICODE_SUBAGENT_NAME}}|{{INSTRUCTION}}")
        assertEquals("D\n\n|${File(folder.root, "project").path}|ENV|DATE|child|{{INSTRUCTION}}\n\nRULE {{INSTRUCTION}}",
            result.replace(Regex("\\d{4}-\\d{2}-\\d{2}"), "DATE"))
    }

    @Test
    fun explicitStandardsInBothTemplatesExpandExactlyOnce() {
        assertEquals("D:RULE {{INSTRUCTION}}:\n\nR:", build("D:{{AICODE_STANDARDS}}:{{AICODE_STANDARDS}}", "R:{{AICODE_STANDARDS}}"))
    }

    @Test
    fun runtimeOnlyStandardsSlotIsHonored() {
        assertEquals("D\n\nR:RULE {{INSTRUCTION}}:end", build("D", "R:{{AICODE_STANDARDS}}:end"))
    }

    @Test
    fun mainRulesStandardsSlotDoesNotExpandOtherRawBaselineVariables() {
        every { catalog.renderStatic(any()) } returns "M:{{AICODE_STANDARDS}}:{{AICODE_SKILLS}}"
        assertEquals("M:RULE {{INSTRUCTION}}:{{AICODE_SKILLS}}\n\nD:\n\nR:",
            build("D:{{AICODE_STANDARDS}}", "R:{{AICODE_STANDARDS}}", setOf(InjectPart.MAIN_RULES)))
    }
}
