package com.aicode.feature.credentials.data.repository

import android.content.Context
import com.aicode.core.security.KeystoreCipher
import com.aicode.core.security.SecretCipher
import com.aicode.core.util.FileLogger
import com.aicode.feature.credentials.domain.model.GitCredential
import com.aicode.feature.credentials.domain.repository.CredentialRepository
import com.aicode.feature.credentials.domain.repository.CredentialStoreState
import com.aicode.feature.credentials.domain.repository.CredentialStoreUnreadableException
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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

    constructor(context: Context) : this(context, KeystoreCipher)

    private companion object {
        const val TAG = "FileCredentialRepo"
        const val AICODE_DIR = "aicode"
        const val CREDENTIALS_NAME = "git-credentials"
    }

    private val credentialsFile: File get() = File(File(context.filesDir, AICODE_DIR), CREDENTIALS_NAME)
    private val mutex = Mutex()

    /** 启动时整文件读不出来；此后拒绝一切写回，否则会把磁盘上的凭据覆盖成空文件。 */
    private var readable: Boolean
    private val _credentials = MutableStateFlow<List<GitCredential>>(emptyList())
    private val _storeState = MutableStateFlow(CredentialStoreState.READABLE)
    override val storeState: StateFlow<CredentialStoreState> = _storeState.asStateFlow()

    init {
        val parsed = parse(credentialsFile)
        readable = parsed.credentials != null
        _credentials.value = parsed.credentials ?: emptyList()
        _storeState.value = when {
            parsed.credentials != null -> CredentialStoreState.READABLE
            parsed.decryptFailed -> CredentialStoreState.DECRYPT_FAILED
            else -> CredentialStoreState.UNREADABLE
        }
    }

    override fun getAll(): Flow<List<GitCredential>> = _credentials

    override suspend fun findForHost(host: String): GitCredential? {
        val normalized = host.trim().lowercase()
        if (normalized.isEmpty()) return null
        return _credentials.value.firstOrNull { it.host == normalized }
    }

    override suspend fun save(credential: GitCredential) = mutex.withLock {
        val host = credential.host.trim().lowercase()
        if (host.isEmpty()) return@withLock
        if (!readable) {
            FileLogger.w(TAG, "git-credentials 启动时无法读取，已拒绝保存以免覆盖磁盘内容")
            throw CredentialStoreUnreadableException(_storeState.value)
        }
        val updated = _credentials.value
            .filterNot { it.host == host } +
            GitCredential(id = host, host = host, username = credential.username.trim(), token = credential.token)
        writeFile(updated)
        _credentials.value = updated
        FileLogger.i(TAG, "保存凭据 host=$host")
    }

    override suspend fun delete(id: String) = mutex.withLock {
        if (!readable) {
            FileLogger.w(TAG, "git-credentials 启动时无法读取，已拒绝删除以免覆盖磁盘内容")
            throw CredentialStoreUnreadableException(_storeState.value)
        }
        val updated = _credentials.value.filterNot { it.id == id }
        writeFile(updated)
        _credentials.value = updated
        FileLogger.i(TAG, "删除凭据 id=$id")
    }

    suspend fun mergeLegacy(credentials: List<GitCredential>): Boolean = mutex.withLock {
        if (!readable) {
            FileLogger.w(TAG, "git-credentials 启动时无法读取，已拒绝迁移以免覆盖磁盘内容")
            return@withLock false
        }
        val updated = LegacyCredentialMigration.merge(_credentials.value, credentials)
        writeFile(updated)
        _credentials.value = updated
        true
    }

    private data class ParseResult(
        val credentials: List<GitCredential>?,
        val decryptFailed: Boolean = false
    )

    /**
     * 解析 git-credentials 文件；格式异常的行跳过，不影响其他凭据。
     * 整文件读不出来，或非空文件一条都解不出（不是本程序的格式）时 credentials 为 null，
     * 调用方必须据此拒绝写回；旧密文解不出来时另标记 decryptFailed。
     */
    private fun parse(file: File): ParseResult {
        if (!file.isFile) return ParseResult(emptyList())
        val raw = runCatching { file.readText() }.getOrElse {
            FileLogger.w(TAG, "读取 git-credentials 失败: ${it.message}")
            return ParseResult(null)
        }
        return runCatching {
            if (cipher.isEncryptedString(raw)) {
                val plain = cipher.decryptStringOrNull(raw)
                if (plain == null || plain.isBlank()) return@runCatching ParseResult(null, decryptFailed = true)
                ParseResult(LegacyCredentialMigration.parseStore(plain).takeIf { it.isNotEmpty() })
            } else {
                ParseResult(LegacyCredentialMigration.parseLegacy(raw))
            }
        }.getOrElse {
            FileLogger.w(TAG, "解析 git-credentials 失败: ${it.message}")
            ParseResult(null)
        }
    }

    override suspend fun resetUnreadableStore() = mutex.withLock {
        if (readable) return@withLock
        val file = credentialsFile
        if (file.isFile) {
            val backup = File(file.parentFile, "${file.name}.unreadable-${System.currentTimeMillis()}")
            if (!file.renameTo(backup)) {
                throw IllegalStateException("无法备份不可读的凭据文件")
            }
            FileLogger.w(TAG, "凭据文件无法读取，已保留备份 ${backup.name}")
        }
        readable = true
        _credentials.value = emptyList()
        _storeState.value = CredentialStoreState.READABLE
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
        if (!readable) {
            FileLogger.w(TAG, "git-credentials 启动时无法读取，跳过明文迁移")
            return@withLock
        }
        val raw = runCatching { credentialsFile.readText() }.getOrNull() ?: return@withLock
        if (cipher.isEncryptedString(raw)) return@withLock
        val parsed = LegacyCredentialMigration.parseLegacy(raw) ?: return@withLock
        writeFile(parsed)
        _credentials.value = parsed
        FileLogger.i(TAG, "已将旧版 git 凭据文件迁移为 Keystore 密文")
    }

    /** 兼容上游启动迁移步骤的方法名；本地实现统一走 Keystore 密文迁移。 */
    suspend fun migrateToEncoded() = migrateToEncrypted()
}
