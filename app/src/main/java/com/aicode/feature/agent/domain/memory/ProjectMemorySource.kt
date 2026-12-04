package com.aicode.feature.agent.domain.memory

import com.aicode.core.util.FileLogger
import java.io.File

/**
 * 项目级记忆数据源。由 Repository 按当前会话的 projectRoot 动态创建。
 */
class ProjectMemorySource(
    private val projectRoot: String
) : MemorySource {

    /**
     * 项目级记忆固定放在项目目录下的 `.aicode/memory`。
     *
     * 本项目只有本地容器一种执行方式，没有远端/本地两套路径需要分支。
     * 放在项目目录内而不是应用数据目录：记忆是项目的一部分，跟着项目一起被
     * git 忽略、一起被备份、一起被复制走；放在应用数据目录里换台设备就丢了。
     */
    private val memoryRoot: File by lazy { File(projectRoot, ".aicode/memory") }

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
