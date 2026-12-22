package com.aicode.feature.credentials.data.repository

import com.aicode.feature.credentials.domain.model.GitCredential
import java.net.URLDecoder
import java.util.Base64

/** Compatibility with the old Room rows and plaintext or reversed-Base64 store files. No IO. */
internal object LegacyCredentialMigration {
    fun merge(existing: List<GitCredential>, credentials: List<GitCredential>): List<GitCredential> {
        val merged = existing.associateBy { it.host }.toMutableMap()
        credentials.forEach { credential ->
            val host = credential.host.trim().lowercase()
            if (host.isNotEmpty() && merged[host] == null) {
                merged[host] = GitCredential(
                    id = host,
                    host = host,
                    username = credential.username.trim(),
                    token = credential.token
                )
            }
        }
        return merged.values.sortedBy { it.host }
    }

    /** Null means unrecognized nonblank input: the caller must not replace the file. */
    fun parseLegacy(raw: String): List<GitCredential>? {
        val content = decodeLegacy(raw) ?: raw
        return parseStore(content).takeIf { content.isBlank() || it.isNotEmpty() }
    }

    fun parseStore(content: String): List<GitCredential> = content.lineSequence().mapNotNull { line ->
        runCatching {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return@runCatching null
            val at = trimmed.lastIndexOf('@')
            if (at < 0) return@runCatching null
            val host = trimmed.substring(at + 1).trim().lowercase()
            val rest = trimmed.substring(0, at).substringAfter("://", "")
            val sep = rest.indexOf(':')
            if (sep < 0) return@runCatching null
            val username = URLDecoder.decode(rest.substring(0, sep), "UTF-8")
            val token = URLDecoder.decode(rest.substring(sep + 1), "UTF-8")
            if (host.isEmpty() || username.isEmpty()) null
            else GitCredential(id = host, host = host, username = username, token = token)
        }.getOrNull()
    }.toList()

    private fun decodeLegacy(text: String): String? = runCatching {
        val raw = text.trim()
        if (raw.isEmpty()) return@runCatching null
        val decoded = String(Base64.getDecoder().decode(raw.reversed()), Charsets.UTF_8)
        val roundTrip = Base64.getEncoder().encodeToString(decoded.toByteArray(Charsets.UTF_8)).reversed()
        decoded.takeIf { roundTrip == raw }
    }.getOrNull()
}
