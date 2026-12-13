package com.aicode.feature.credentials.data.repository

import android.content.Context
import com.aicode.core.security.SecretCipher
import com.aicode.core.util.FileLogger
import com.aicode.feature.credentials.domain.model.GitCredential
import com.aicode.feature.credentials.domain.repository.CredentialRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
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
    @param:ApplicationContext private val context: Context,
    private val cipher: SecretCipher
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
        FileLogger.i(TAG, "保存凭据 host=$host")
    }

    override suspend fun delete(id: String) = mutex.withLock {
        val updated = _credentials.value.filterNot { it.id == id }
        writeFile(updated)
        _credentials.value = updated
        FileLogger.i(TAG, "删除凭据 id=$id")
    }

    suspend fun mergeLegacy(credentials: List<GitCredential>) = mutex.withLock {
        val updated = LegacyCredentialMigration.merge(_credentials.value, credentials)
        writeFile(updated)
        _credentials.value = updated
    }

    private fun parse(file: File): List<GitCredential> {
        if (!file.isFile) return emptyList()
        return runCatching {
            val raw = file.readText()
            if (cipher.isEncryptedString(raw)) {
                LegacyCredentialMigration.parseStore(cipher.decryptString(raw))
            } else {
                LegacyCredentialMigration.parseLegacy(raw).orEmpty()
            }
        }.getOrElse {
            FileLogger.w(TAG, "解析 git-credentials 失败")
            emptyList()
        }
    }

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
        temporary.writeText(cipher.encryptString(content))
        if (!temporary.renameTo(credentialsFile)) {
            temporary.delete()
            throw IllegalStateException("Unable to replace encrypted Git credential file")
        }
    }

    suspend fun migrateToEncrypted() = mutex.withLock {
        if (!credentialsFile.isFile) return@withLock
        val raw = runCatching { credentialsFile.readText() }.getOrNull() ?: return@withLock
        if (cipher.isEncryptedString(raw)) return@withLock
        val parsed = LegacyCredentialMigration.parseLegacy(raw) ?: return@withLock
        writeFile(parsed)
        _credentials.value = parsed
        FileLogger.i(TAG, "已将旧版 git 凭据文件迁移为 Keystore 密文")
    }
}
