package com.aicode.feature.credentials.data.repository

import android.content.Context
import android.util.Base64
import com.aicode.core.security.KeystoreCipher
import com.aicode.core.util.FileLogger
import com.aicode.feature.credentials.domain.model.GitCredential
import com.aicode.feature.credentials.domain.repository.CredentialRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

/**
 * git 凭据的文件实现（真源 = `filesDir/aicode/git-credentials`，容器内 `/root/.aicode/git-credentials`）。
 *
 * 文件中保存 Keystore 加密的 git-credential-store 内容；容器侧通过 credential helper 文件 IPC 请求凭据，
 * App 解密后回传已保存凭据或弹窗供用户填写。用户显式启用远程注入时，另行向 SSH 主机写入凭据副本。
 * 内存以 StateFlow 缓存，写操作（save/delete）落盘后刷新。
 */
@Singleton
class FileCredentialRepository @Inject constructor(
    @param:ApplicationContext private val context: Context
) : CredentialRepository {

    private companion object {
        const val TAG = "FileCredentialRepo"
        const val AICODE_DIR = "aicode"
        const val CREDENTIALS_NAME = "git-credentials"
    }

    private val credentialsFile: File get() = File(File(context.filesDir, AICODE_DIR), CREDENTIALS_NAME)
    private val mutex = Mutex()
    private val _credentials = MutableStateFlow(parse(credentialsFile))

    override fun getAll(): Flow<List<GitCredential>> = _credentials

    override suspend fun findForHost(host: String): GitCredential? {
        val normalized = host.trim().lowercase()
        if (normalized.isEmpty()) return null
        return _credentials.value.firstOrNull { it.host == normalized }
    }

    override suspend fun save(credential: GitCredential) = mutex.withLock {
        val host = credential.host.trim().lowercase()
        if (host.isEmpty()) return@withLock
        val updated = _credentials.value
            .filterNot { it.host == host } +
            GitCredential(id = host, host = host, username = credential.username.trim(), token = credential.token)
        writeFile(updated)
        _credentials.value = updated
        FileLogger.i(TAG, "保存凭据 host=$host user=${credential.username}")
    }

    override suspend fun delete(id: String) = mutex.withLock {
        val updated = _credentials.value.filterNot { it.id == id }
        writeFile(updated)
        _credentials.value = updated
        FileLogger.i(TAG, "删除凭据 id=$id")
    }

    suspend fun mergeLegacy(credentials: List<GitCredential>) = mutex.withLock {
        val merged = _credentials.value.associateBy { it.host }.toMutableMap()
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
        val updated = merged.values.sortedBy { it.host }
        writeFile(updated)
        _credentials.value = updated
    }

    private fun parse(file: File): List<GitCredential> {
        if (!file.isFile) return emptyList()
        return runCatching {
            val raw = file.readText()
            val content = if (KeystoreCipher.isEncryptedString(raw)) {
                KeystoreCipher.decryptString(raw)
            } else {
                decodeLegacy(raw) ?: raw
            }
            if (KeystoreCipher.isEncryptedString(raw) && content.isEmpty()) return emptyList()
            parseContent(content)
        }.getOrElse {
            FileLogger.w(TAG, "解析 git-credentials 失败: ${it.message}")
            emptyList()
        }
    }

    private fun parseContent(content: String): List<GitCredential> = content.lineSequence().mapNotNull { line ->
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return@mapNotNull null
        val at = trimmed.lastIndexOf('@')
        if (at < 0) return@mapNotNull null
        val host = trimmed.substring(at + 1).trim().lowercase()
        val rest = trimmed.substring(0, at).substringAfter("://", "")
        val sep = rest.indexOf(':')
        if (sep < 0) return@mapNotNull null
        val username = URLDecoder.decode(rest.substring(0, sep), "UTF-8")
        val token = URLDecoder.decode(rest.substring(sep + 1), "UTF-8")
        if (host.isEmpty() || username.isEmpty()) null
        else GitCredential(id = host, host = host, username = username, token = token)
    }.toList()

    private fun writeFile(list: List<GitCredential>) {
        val content = buildString {
            list.sortedBy { it.host }.forEach { credential ->
                append("https://")
                    .append(URLEncoder.encode(credential.username, "UTF-8"))
                    .append(':')
                    .append(URLEncoder.encode(credential.token, "UTF-8"))
                    .append('@')
                    .append(credential.host)
                    .append('\n')
            }
        }
        val parent = File(context.filesDir, AICODE_DIR).apply { mkdirs() }
        val temporary = File(parent, "$CREDENTIALS_NAME.tmp")
        temporary.writeText(KeystoreCipher.encryptString(content))
        if (!temporary.renameTo(credentialsFile)) {
            temporary.delete()
            throw IllegalStateException("Unable to replace encrypted Git credential file")
        }
    }

    private fun decodeLegacy(text: String): String? = runCatching {
        val raw = text.trim()
        if (raw.isEmpty()) return@runCatching null
        val decoded = String(Base64.decode(raw.reversed(), Base64.DEFAULT), Charsets.UTF_8)
        val roundTrip = Base64.encodeToString(decoded.toByteArray(Charsets.UTF_8), Base64.NO_WRAP).reversed()
        decoded.takeIf { roundTrip == raw }
    }.getOrNull()

    suspend fun migrateToEncrypted() = mutex.withLock {
        if (!credentialsFile.isFile) return@withLock
        val raw = runCatching { credentialsFile.readText() }.getOrNull() ?: return@withLock
        if (KeystoreCipher.isEncryptedString(raw)) return@withLock
        val legacy = decodeLegacy(raw) ?: raw
        val parsed = parseContent(legacy)
        if (legacy.isNotBlank() && parsed.isEmpty()) return@withLock
        writeFile(parsed)
        _credentials.value = parsed
        FileLogger.i(TAG, "已将旧版 git 凭据文件迁移为 Keystore 密文")
    }
}
