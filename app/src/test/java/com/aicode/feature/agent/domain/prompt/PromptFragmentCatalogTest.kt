package com.aicode.feature.agent.domain.prompt

import android.content.Context
import android.content.res.AssetManager
import com.aicode.feature.agent.domain.container.ContainerInstaller
import com.aicode.feature.agent.domain.role.Role
import com.aicode.feature.agent.domain.role.RoleRepository
import com.aicode.feature.workspace.domain.ProjectAicodeRoot
import io.mockk.every
import io.mockk.mockk
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * 四级来源片段的解析/保存/删除/重排：编号身份、优先级、落盘层。
 *
 * 注意：本地层（`prompts/`）只在**内置存在对应编号**时才会被解析（见 [PromptFragmentCatalog.resolve]），
 * 故这里让 assets 暴露一个内置文件名 `10-builtin.md`，本地同名文件才会生效。
 */
class PromptFragmentCatalogTest {

    private lateinit var root: File
    private lateinit var aicodeDir: File
    private lateinit var workspaceDir: File
    private lateinit var catalog: PromptFragmentCatalog

    private val globalDir get() = File(aicodeDir, "prompts.custom")
    private val localDir get() = File(aicodeDir, "prompts")
    private val projectDir get() = File(File(workspaceDir, ".aicode"), "prompts.custom")

    @Before
    fun setUp() {
        root = Files.createTempDirectory("prompt-catalog-test").toFile()
        aicodeDir = File(root, "aicode").apply { mkdirs() }
        workspaceDir = File(root, "workspace").apply { mkdirs() }
        globalDir.mkdirs()
        localDir.mkdirs()

        val context = mockk<Context>()
        val assets = mockk<AssetManager>()
        every { context.assets } returns assets
        every { assets.list(any()) } returns arrayOf(BUILTIN_NAME)
        val installer = mockk<ContainerInstaller>()
        every { installer.aicodeDir } returns aicodeDir
        val projectRoot = mockk<ProjectAicodeRoot>()
        every { projectRoot.forPath(any()) } returns File(workspaceDir, ".aicode")

        val roles = mockk<RoleRepository>()
        every { roles.current() } returns Role(id = "test", name = "Test", identity = "")
        catalog = PromptFragmentCatalog(context, installer, projectRoot, roles)
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun write(dir: File, name: String, content: String): File {
        dir.mkdirs()
        return File(dir, name).apply { writeText(content) }
    }

    @Test
    fun list_同编号_取优先级最高的项目层() {
        write(globalDir, "10-g.md", "G")
        write(localDir, BUILTIN_NAME, "L")
        write(projectDir, "10-p.md", "P")

        val fragment = catalog.list(workspaceDir.path).first { it.number == 10 }

        assertEquals(PromptFragmentSource.PROJECT, fragment.source)
        assertEquals("P", fragment.content)
    }

    @Test
    fun list_无项目层_回退全局再回退本地() {
        write(localDir, BUILTIN_NAME, "L")
        write(globalDir, "10-g.md", "G")
        assertEquals(PromptFragmentSource.GLOBAL, catalog.list(workspaceDir.path).first { it.number == 10 }.source)

        globalDir.listFiles()!!.forEach { it.delete() }
        assertEquals(PromptFragmentSource.LOCAL, catalog.list(workspaceDir.path).first { it.number == 10 }.source)
    }

    @Test
    fun renderStatic_按编号升序拼接正文() {
        write(globalDir, "30-b.md", "BBB")
        write(globalDir, "10-a.md", "AAA")

        assertEquals("AAA\n\nBBB", catalog.renderStatic(workspaceDir.path))
    }

    @Test
    fun renderStatic_角色身份覆盖00编号() {
        write(globalDir, "00-identity.md", "DEFAULT")
        write(globalDir, "10-a.md", "AAA")

        assertEquals("ROLE\n\nAAA", catalog.renderStatic(workspaceDir.path, "ROLE"))
    }

    @Test
    fun renderCustomOnly_无00片段时前置角色身份() {
        write(globalDir, "10-a.md", "AAA")

        assertEquals("ROLE\n\nAAA", catalog.renderCustomOnly(workspaceDir.path, "ROLE"))
    }

    @Test
    fun saveOverride_写到指定层并清掉旧编号() {
        catalog.saveOverride(12, "x", "X", workspaceDir.path, target = PromptFragmentSource.GLOBAL)
        assertTrue(File(globalDir, "12-x.md").isFile)

        catalog.saveOverride(
            20, "x", "X", workspaceDir.path,
            target = PromptFragmentSource.GLOBAL, previousNumber = 12
        )
        assertFalse("旧编号应被清掉", File(globalDir, "12-x.md").exists())
        assertTrue(File(globalDir, "20-x.md").isFile)
    }

    @Test
    fun deleteOverride_删除可写覆盖() {
        write(globalDir, "12-x.md", "X")
        assertTrue(catalog.deleteOverride(12, workspaceDir.path))
        assertFalse(File(globalDir, "12-x.md").exists())
    }

    @Test
    fun reorder_按新顺序重新编号并写入可写层() {
        write(globalDir, "10-a.md", "A")
        write(globalDir, "30-b.md", "B")

        val original = catalog.list(workspaceDir.path)
        val reversed = original.reversed()
        assertTrue(catalog.reorder(reversed, workspaceDir.path))

        val after = catalog.list(workspaceDir.path)
        assertEquals("B", after.first { it.number == 10 }.content)
        assertEquals("A", after.first { it.number == 30 }.content)
    }

    @Test
    fun disabledEditMovesStateAndReuseOfOldPathIsEnabled() {
        write(globalDir, "11-old.md", "old")
        val path = workspaceDir.path
        assertTrue(catalog.setFragmentEnabled(catalog.fragment(11, path)!!, false))
        assertTrue(catalog.saveOverride(20, "new", "new", path, PromptFragmentSource.PROJECT, previousNumber = 11))
        assertFalse(File(globalDir, "11-old.md.disabled").exists())
        assertFalse(catalog.fragment(20, path)!!.enabled)
        assertTrue(catalog.list(path).isEmpty())
        assertTrue(catalog.saveOverride(11, "old", "fresh", path, PromptFragmentSource.GLOBAL))
        assertEquals(listOf(11), catalog.list(path).map { it.number })
        assertTrue(catalog.deleteOverride(20, path))
        assertFalse(File(projectDir, "20-new.md.disabled").exists())
    }

    @Test
    fun reorderMovesDisabledStateWithContentAndClearsStaleDestination() {
        write(projectDir, "11-a.md", "A")
        write(globalDir, "22-b.md", "B")
        write(projectDir, "11-a.md.disabled", "")
        write(projectDir, "11-b.md.disabled", "")
        val path = workspaceDir.path
        assertTrue(catalog.reorder(catalog.list(path, includeDisabled = true).reversed(), path))
        assertEquals("B", catalog.renderStatic(path))
        assertFalse(File(projectDir, "11-a.md.disabled").exists())
        assertTrue(catalog.setFragmentEnabled(catalog.fragment(22, path)!!, true))
        assertEquals("B\n\nA", catalog.renderStatic(path))
    }

    @Test
    fun resetRemovesOnlyNumberedSidecarsAndPreservesGlobalSwitch() {
        write(projectDir, "11-a.md", "A")
        write(projectDir, "11-a.md.disabled", "")
        write(globalDir, "22-orphan.md.disabled", "")
        write(globalDir, "notes.disabled", "unrelated")
        assertTrue(catalog.setBuiltinDisabled(true))
        assertEquals(1, catalog.deleteAllCustom(workspaceDir.path))
        assertTrue(projectDir.listFiles()!!.isEmpty())
        assertEquals(setOf("notes.disabled", ".no-builtin"), globalDir.list()!!.toSet())
    }

    @Test
    fun invalidMarkerPathsNeverReportSuccessfulEnable() {
        val file = write(projectDir, "11-a.md", "A")
        File(projectDir, "11-a.md.disabled").mkdir()
        assertFalse(catalog.setFragmentEnabled(catalog.fragment(11, workspaceDir.path)!!, true))
        File(globalDir, ".no-builtin").mkdir()
        assertFalse(catalog.setBuiltinDisabled(false))
        assertTrue(file.isFile)
    }

    @Test
    fun roleRenderingPreservesBlankOverrideAndMissingSlotSemantics() {
        write(localDir, BUILTIN_NAME, "local")
        write(globalDir, "00-role.md", "<!-- summary --> Default")
        assertEquals("Default\n\nlocal", catalog.renderStatic(null, "  "))
        assertEquals("Role", catalog.renderCustomOnly(null, "<!-- summary --> Role"))
        assertTrue(catalog.setFragmentEnabled(catalog.fragment(0, null)!!, false))
        assertEquals("local", catalog.renderStatic(null, "Role"))
        assertEquals("Role", catalog.renderCustomOnly(null, "Role"))
    }

    private companion object {
        /** 让本地层可解析的内置文件名（编号 10）。 */
        const val BUILTIN_NAME = "10-builtin.md"
    }
}
