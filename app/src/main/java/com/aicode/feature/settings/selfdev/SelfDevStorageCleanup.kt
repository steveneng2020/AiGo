package com.aicode.feature.settings.selfdev

import java.io.File

/**
 * 识别并清理可安全删除的未引用文件：
 * - rootfs_images 下没有被任何本地容器 profile 或下载记录引用的镜像；
 * - checkpoints/<sessionId>/ 下没有对应 DB checkpoint 记录的目录/文件。
 *
 * 只返回或删除候选路径，不自行判断引用关系；调用方负责从当前配置/数据库取引用集合。
 * 会话引用集合缺失（例如查询失败）时跳过该会话，避免把未知状态误删。
 */
object SelfDevStorageCleanup {
    fun findUnreferencedImages(imagesDir: File, referencedCanonicalPaths: Set<String>): List<File> {
        if (!imagesDir.isDirectory) return emptyList()
        return imagesDir.listFiles()
            ?.filter { it.isFile && !isReferenced(it, referencedCanonicalPaths) }
            ?.sortedBy { it.name }
            .orEmpty()
    }

    fun findUnreferencedCheckpoints(
        checkpointsDir: File,
        checkpointIdsBySession: Map<String, Set<String>>
    ): List<File> {
        if (!checkpointsDir.isDirectory) return emptyList()
        val targets = mutableListOf<File>()
        checkpointsDir.listFiles()
            ?.filter { it.isDirectory }
            ?.sortedBy { it.name }
            ?.forEach { sessionDir ->
                val knownIds = checkpointIdsBySession[sessionDir.name] ?: return@forEach
                sessionDir.listFiles()?.forEach { child ->
                    if (child.name !in knownIds) targets += child
                }
            }
        return targets
    }

    /** 仅删除 root 目录内的候选路径，返回实际删除的文件/目录数。绝不跟随符号链接到 root 外。 */
    fun deleteWithin(root: File, targets: List<File>): Int {
        if (!root.exists()) return 0
        val rootPath = runCatching { root.canonicalFile }.getOrNull() ?: return 0
        val prefix = rootPath.path + File.separator
        var deleted = 0
        targets.forEach { target ->
            val canonical = runCatching { target.canonicalFile }.getOrNull() ?: return@forEach
            if (!canonical.path.startsWith(prefix)) return@forEach
            val ok = runCatching { canonical.deleteRecursively() }.getOrDefault(false)
            if (ok) deleted++
        }
        return deleted
    }

    private fun isReferenced(file: File, referencedCanonicalPaths: Set<String>): Boolean {
        val canonical = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
        return canonical in referencedCanonicalPaths
    }
}
