package com.aicode.feature.settings.selfdev.skillmarket

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.URI
import java.util.zip.ZipInputStream

/** GitHub 仓库地址解析结果（自研技能市场自定义来源）。 */
internal data class SelfDevGitHubArchive(val owner: String, val repo: String, val branch: String? = null) {
    val archiveUrl: String
        get() = if (branch != null) {
            "https://github.com/$owner/$repo/archive/refs/heads/$branch.zip"
        } else {
            "https://github.com/$owner/$repo/archive/HEAD.zip"
        }
    val repoUrl: String get() = "https://github.com/$owner/$repo"
}

/** 从 ZIP 中解析出的 SKILL.md 信息。 */
internal data class SelfDevInspectedSkillZip(
    val skills: List<String>,
    val name: String,
    val description: String
) {
    fun toEntry(
        id: String,
        fallbackName: String,
        author: String,
        sourceRepo: String,
        downloadUrl: String,
        sha256: String
    ): SelfDevSkillMarketEntry = SelfDevSkillMarketEntry(
        id = id,
        name = name.ifBlank { fallbackName },
        description = description,
        author = author,
        license = "见 SKILL.md",
        sourceRepo = sourceRepo,
        commit = "",
        downloadUrl = downloadUrl,
        sha256 = sha256,
        sizeBytes = 0L,
        stars = 0,
        updatedAt = "",
        version = "custom",
        tags = listOf("自定义"),
        skills = skills,
        skillCount = skills.size
    )
}

/**
 * 自定义来源解析（自研）：只接受 GitHub 仓库链接，ZIP 解析前做路径/条目数/解压体积上限检查，
 * 拒绝 Zip Slip 与 ZIP 炸弹；不修改技能市场注册表。
 */
internal object SelfDevSkillCustomSource {
    const val MAX_ARCHIVE_BYTES = 32L * 1024 * 1024
    private const val MAX_ENTRIES = 2000
    private const val MAX_TOTAL_UNCOMPRESSED = 64L * 1024 * 1024
    private const val MAX_SKILL_MD_BYTES = 512 * 1024
    private const val MAX_DESCRIPTION_CHARS = 200

    fun parseGitHubRepoUrl(raw: String): SelfDevGitHubArchive? {
        val text = raw.trim().trimEnd('/')
        if (text.isEmpty()) return null
        val withScheme = if (text.startsWith("http://") || text.startsWith("https://")) text else "https://$text"
        val uri = runCatching { URI(withScheme) }.getOrNull() ?: return null
        if (!uri.host.equals("github.com", ignoreCase = true)) return null
        val parts = uri.path?.trim('/')?.split('/')?.filter { it.isNotBlank() } ?: return null
        if (parts.size < 2) return null
        val owner = parts[0]
        val repo = parts[1].removeSuffix(".git")
        if (owner.isBlank() || repo.isBlank()) return null
        if (parts.size > 2) {
            if (parts.size != 4 || parts[2] != "tree") return null
            val branch = parts[3].takeIf { it.isNotBlank() } ?: return null
            return SelfDevGitHubArchive(owner, repo, branch)
        }
        return SelfDevGitHubArchive(owner, repo)
    }

    fun inspectZip(bytes: ByteArray, fallbackName: String): SelfDevInspectedSkillZip {
        if (bytes.isEmpty()) error("ZIP 为空")
        if (bytes.size > MAX_ARCHIVE_BYTES) error("ZIP 超过上限（32MB）")
        val skills = mutableListOf<String>()
        var parsedName: String? = null
        var parsedDescription: String? = null
        var entries = 0
        var total = 0L
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    entries++
                    if (entries > MAX_ENTRIES) error("ZIP 条目过多")
                    val normalized = entry.name.replace('\\', '/')
                    if (normalized.startsWith("/") || normalized.split('/').any { it == ".." }) {
                        error("ZIP 包含不安全路径，已拒绝")
                    }
                    if (normalized.contains('\u0000')) error("ZIP 包含非法文件名")
                    val isSkillDoc = !entry.isDirectory && normalized.endsWith("SKILL.md", ignoreCase = true)
                    val doc = if (isSkillDoc) ByteArrayOutputStream() else null
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = zip.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > MAX_TOTAL_UNCOMPRESSED) error("ZIP 解压后体积超过上限")
                        if (doc != null && doc.size() < MAX_SKILL_MD_BYTES) {
                            doc.write(buffer, 0, minOf(read, MAX_SKILL_MD_BYTES - doc.size()))
                        }
                    }
                    if (isSkillDoc) {
                        val segments = normalized.split('/').filter { it.isNotBlank() }
                        val folder = segments.getOrNull(segments.size - 2)?.takeIf { it.isNotBlank() } ?: fallbackName
                        if (skills.none { it.equals(folder, ignoreCase = true) }) skills += folder
                        if (parsedName == null) {
                            val parsed = parseSkillDoc(String(doc!!.toByteArray(), Charsets.UTF_8))
                            parsedName = parsed.first
                            parsedDescription = parsed.second
                        }
                    }
                    zip.closeEntry()
                }
            }
        } catch (e: java.util.zip.ZipException) {
            error("不是有效的 ZIP 文件：${e.message ?: "解析失败"}")
        }
        if (skills.isEmpty()) error("ZIP 中没有找到 SKILL.md")
        return SelfDevInspectedSkillZip(
            skills = skills,
            name = parsedName ?: skills.first(),
            description = parsedDescription.orEmpty()
        )
    }

    private fun parseSkillDoc(text: String): Pair<String?, String?> {
        val lines = text.lineSequence().toList()
        var name: String? = null
        var description: String? = null
        val frontMatterEnd: Int
        if (lines.firstOrNull()?.trim() == "---") {
            var end = 1
            while (end < lines.size && lines[end].trim() != "---") {
                val line = lines[end]
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val key = line.substring(0, colon).trim().lowercase()
                    val value = line.substring(colon + 1).trim().trim('"').trim('\'')
                    if (value.isNotBlank()) {
                        if (key == "name") name = value
                        if (key == "description") description = value
                    }
                }
                end++
            }
            frontMatterEnd = if (end < lines.size) end + 1 else lines.size
        } else {
            frontMatterEnd = 0
        }
        val body = lines.drop(frontMatterEnd)
        if (name.isNullOrBlank()) {
            name = body.firstOrNull { it.trimStart().startsWith("# ") }?.trimStart()?.removePrefix("# ")?.trim()
        }
        if (description.isNullOrBlank()) {
            description = body.firstOrNull { line ->
                val trimmed = line.trim()
                trimmed.isNotEmpty() && !trimmed.startsWith("#") && !trimmed.startsWith("-") &&
                    !trimmed.startsWith("```") && !trimmed.startsWith(">")
            }?.trim()
        }
        return name?.take(80) to description?.take(MAX_DESCRIPTION_CHARS)
    }
}
