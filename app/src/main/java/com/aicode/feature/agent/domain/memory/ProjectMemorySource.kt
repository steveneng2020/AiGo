package com.aicode.feature.agent.domain.memory

import com.aicode.core.util.FileLogger
import com.aicode.feature.agent.domain.container.ContainerInstaller
import com.aicode.feature.workspace.domain.ProjectAicodeRoot
import java.io.File

/**
 * 项目级记忆数据源。由 Repository 按当前会话的 projectRoot 动态创建。
 */
class ProjectMemorySource(
    private val projectRoot: String,
    private val containerInstaller: ContainerInstaller,
    private val projectAicodeRoot: ProjectAicodeRoot
) : MemorySource {

    private companion object {
        const val TAG = "ProjectMemorySource"
    }

    /**
     * 项目级记忆的落盘位置，按执行模式分流：
     *
     * - 本地容器：`<项目>/.aicode/memory`，跟随工作区。记忆是项目的一部分，
     *   跟项目一起被 git 忽略、一起被备份、被复制走；放应用数据目录换台设备就丢了。
     * - 远程 SSH：projectRoot 是**远端**的绝对路径，`java.io.File` 在本地建不出这个
     *   目录（保存必然失败），所以改存到应用私有目录
     *   `filesDir/aicode/memory/projects/<项目名>-<标识哈希>/`。
     *   哈希基于「host:port:path」计算，两台服务器上同名的 `/home/u/workspace/default`
     *   会落到不同目录，不会互相覆盖。
     */
    private val memoryRoot: File by lazy {
        if (projectAicodeRoot.usesAppPrivateStorage()) {
            val base = File(containerInstaller.aicodeDir, "memory/projects")
            val target = File(base, projectAicodeRoot.projectKey(projectRoot))
            LegacyProjectMemoryMigration.migrate(base, target, projectRoot)
            target
        } else {
            File(projectRoot, ".aicode/memory")
        }
    }

    override fun listMemories(): List<Memory> {
        if (projectRoot.isBlank() || !memoryRoot.exists()) return emptyList()
        val files = memoryRoot.listFiles { file -> file.isFile && file.extension == "md" } ?: return emptyList()
        
        return files.mapNotNull { file -> MemoryParser.parse(file, MemoryScope.PROJECT) }
            .sortedBy { it.name.lowercase() }
    }

    override fun loadContent(name: String): String? {
        if (projectRoot.isBlank()) return null
        return listMemories()
            .firstOrNull { it.name.equals(name, ignoreCase = true) }
            ?.content
    }

    override fun saveMemory(name: String, description: String, content: String): Boolean {
        if (projectRoot.isBlank()) return false
        return try {
            if (!memoryRoot.exists()) memoryRoot.mkdirs()
            val file = MemorySource.resolveMemoryFile(memoryRoot, name)
            file.writeText(MemoryParser.format(MemorySource.sanitizeName(name), description, content))
            true
        } catch (e: Exception) {
            FileLogger.e("ProjectMemorySource", "Failed to save memory: $name", e)
            false
        }
    }

    override fun deleteMemory(name: String): Boolean {
        if (projectRoot.isBlank()) return false
        val file = MemorySource.resolveMemoryFile(memoryRoot, name)
        return if (file.exists()) file.delete() else false
    }
}
