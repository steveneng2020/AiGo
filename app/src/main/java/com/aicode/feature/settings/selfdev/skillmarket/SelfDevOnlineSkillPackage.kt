package com.aicode.feature.settings.selfdev.skillmarket

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** 在线技能包的纯数据工具：子目录过滤/重打包与条目构造，便于单测。 */
internal object SelfDevOnlineSkillPackage {
    private const val MAX_TOTAL_BYTES = 32L * 1024 * 1024
    private const val MAX_FILES = 500

    fun filterZipToSubdir(
        sourceBytes: ByteArray,
        skillPath: String,
        fallbackFolder: String
    ): ByteArray {
        val normalizedPath = skillPath.replace('\\', '/').trim('/')
        if (normalizedPath.isBlank()) error("缺少技能子目录")
        val folder = normalizedPath.substringAfterLast('/').ifBlank { fallbackFolder }
        val output = ByteArrayOutputStream()
        var total = 0L
        var count = 0
        var found = false
        ZipInputStream(ByteArrayInputStream(sourceBytes)).use { zip ->
            ZipOutputStream(output).use { out ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.isDirectory) {
                        zip.closeEntry()
                        continue
                    }
                    val name = entry.name.replace('\\', '/').trimStart('/')
                    if (name.split('/').any { it == ".." } || name.contains('\u0000')) {
                        error("ZIP 包含不安全路径")
                    }
                    val parts = name.split('/').filter { it.isNotBlank() }
                    if (parts.size < 2) {
                        zip.closeEntry()
                        continue
                    }
                    val relativeToRoot = parts.drop(1).joinToString("/")
                    if (relativeToRoot != normalizedPath && !relativeToRoot.startsWith("$normalizedPath/")) {
                        zip.closeEntry()
                        continue
                    }
                    val relativeInSkill = relativeToRoot.removePrefix(normalizedPath).trimStart('/')
                    if (relativeInSkill.isBlank()) {
                        zip.closeEntry()
                        continue
                    }
                    found = true
                    count += 1
                    if (count > MAX_FILES) error("技能目录文件过多")
                    if (relativeInSkill.split('/').any { it == ".." }) error("ZIP 包含不安全路径")
                    val bytes = zip.readBytes()
                    total += bytes.size
                    if (total > MAX_TOTAL_BYTES) error("技能目录解压后超过上限")
                    writeEntry(out, "$folder/$relativeInSkill", bytes)
                    zip.closeEntry()
                }
            }
        }
        if (!found) error("仓库中未找到指定技能目录")
        return output.toByteArray()
    }

    fun buildZipFromFiles(
        files: List<Pair<String, ByteArray>>,
        skillPath: String,
        fallbackFolder: String
    ): ByteArray {
        if (files.isEmpty()) error("技能目录为空")
        if (files.size > MAX_FILES) error("技能目录文件过多")
        val folder = skillPath.replace('\\', '/').trim('/').substringAfterLast('/').ifBlank { fallbackFolder }
        val output = ByteArrayOutputStream()
        var total = 0L
        ZipOutputStream(output).use { out ->
            files.forEach { (path, bytes) ->
                val clean = path.replace('\\', '/').trimStart('/')
                if (clean.isBlank() || clean.split('/').any { it == ".." || it.isBlank() }) {
                    error("技能目录包含不安全路径")
                }
                total += bytes.size
                if (total > MAX_TOTAL_BYTES) error("技能目录解压后超过上限")
                writeEntry(out, "$folder/$clean", bytes)
            }
        }
        return output.toByteArray()
    }

    private fun writeEntry(out: ZipOutputStream, name: String, bytes: ByteArray) {
        val safe = name.replace('\\', '/').trimStart('/')
        if (safe.isBlank() || safe.split('/').any { it == ".." || it.isBlank() } || safe.contains('\u0000')) {
            error("ZIP 条目路径不安全")
        }
        out.putNextEntry(ZipEntry(safe))
        out.write(bytes)
        out.closeEntry()
    }

    fun buildEntry(
        candidate: SelfDevOnlineSkillResult,
        bytes: ByteArray,
        inspected: SelfDevInspectedSkillZip,
        sha256: String
    ): SelfDevSkillMarketEntry {
        val safeId = "online-${candidate.owner}-${candidate.repo}-${sha256.take(10)}"
            .lowercase()
            .replace(Regex("[^a-z0-9-]"), "-")
        val skills = inspected.skills.distinct()
        return SelfDevSkillMarketEntry(
            id = safeId,
            name = inspected.name.ifBlank { candidate.name.ifBlank { candidate.repo } },
            description = inspected.description.ifBlank { candidate.description },
            author = candidate.author.ifBlank { candidate.owner },
            license = candidate.license.ifBlank { "未标注" },
            sourceRepo = candidate.repoUrl,
            commit = "",
            downloadUrl = "",
            sha256 = sha256,
            sizeBytes = bytes.size.toLong(),
            stars = candidate.stars,
            updatedAt = candidate.updatedAt,
            version = "online",
            tags = listOf("在线搜索"),
            skills = skills,
            skillCount = skills.size,
            icon = "book",
            online = true
        )
    }
}
