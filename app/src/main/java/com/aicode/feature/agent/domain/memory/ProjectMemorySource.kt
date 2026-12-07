package com.aicode.feature.agent.domain.memory

import com.aicode.core.util.FileLogger
import com.aicode.feature.agent.domain.container.ContainerInstaller
import com.aicode.feature.workspace.domain.ProjectAicodeRoot
import java.io.File
import java.math.BigInteger
import java.security.MessageDigest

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
            migrateLegacyMemoryDir(base, target)
            target
        } else {
            File(projectRoot, ".aicode/memory")
        }
    }

    /**
     * 把旧算法算出的记忆目录搬到新目录（`bb119b84` 之前的版本用）。
     *
     * 背景：远端项目的记忆目录标识原来是 `hash(path)`，后来统一成后端的
     * `hash("host:port:path")`（与项目级 `.aicode` 配置目录同一套）。两个哈希
     * 必然不同，于是升级后新目录为空、旧目录里用户写的记忆没人再读。
     *
     * 这里做一次性搬家：仅当**新目录不存在而旧目录存在**时执行，避免覆盖新数据；
     * 搬家失败不阻止读取（宁可能读到旧目录，也不能让记忆看起来凭空消失），
     * 只记一条 warning。旧目录路径用 [legacyProjectKey] 计算，不依赖后端。
     */
    private fun migrateLegacyMemoryDir(base: File, target: File) {
        if (target.exists()) return
        val legacy = File(base, legacyProjectKey(projectRoot))
        if (!legacy.exists() || legacy == target) return
        if (legacy.renameTo(target)) {
            FileLogger.i(TAG, "项目记忆目录已迁移：${legacy.name} -> ${target.name}")
        } else {
            FileLogger.w(
                TAG,
                "项目记忆目录迁移失败，旧记忆仍在 ${legacy.absolutePath}，请手动改名到 ${target.name}"
            )
        }
    }

    /**
     * 旧版（v1.0.0-rc2 及之前）的记忆目录标识：项目名 + 纯路径 MD5 前 8 位。
     *
     * **只用于迁移旧目录**，新写入一律走 [ProjectAicodeRoot.projectKey]（含后端身份）。
     * 两者对远端项目必然算出不同名字，这正是需要迁移的原因。
     */
    private fun legacyProjectKey(workspacePath: String): String {
        val name = workspacePath.trimEnd('/').substringAfterLast('/').ifBlank { "default" }
        val digest = MessageDigest.getInstance("MD5")
            .digest(workspacePath.toByteArray(Charsets.UTF_8))
        val hash = BigInteger(1, digest).toString(16).padStart(32, '0').take(8)
        return "$name-$hash"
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
