package com.aicode.feature.credentials.data.repository

import android.app.Application
import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.aicode.core.security.SecretCipher
import com.aicode.core.security.KeystoreCipher
import com.aicode.core.testenv.RobolectricEnvGuard
import com.aicode.feature.credentials.domain.model.GitCredential
import com.aicode.feature.credentials.domain.repository.CredentialStoreState
import com.aicode.feature.credentials.domain.repository.CredentialStoreUnreadableException
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * git-credentials 文件的读取容错与写回保护。
 *
 * 回归点：以前任一行解析失败会让整文件归空，之后一次保存就把磁盘上的凭据覆盖成空文件。
 * 现在坏行只丢自己；整文件读不出来或一条都解不出时，拒绝一切写回。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
class FileCredentialRepositoryTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val file: File get() = File(File(context.filesDir, "aicode"), "git-credentials")

    private fun writePlain(text: String) {
        file.parentFile?.mkdirs()
        file.writeText(text)
    }

    @Test
    fun `坏行只丢自己，其他凭据保留且可继续保存`() = runTest {
        writePlain(
            """
            https://alice:secret@good.example.com
            https://bob:%zz@bad.example.com
            not-a-credential-line
            https://carol:tok@other.example.com
            """.trimIndent()
        )
        val repo = FileCredentialRepository(context, TestCipher)

        val loaded = repo.getAll().first()
        assertEquals(listOf("good.example.com", "other.example.com"), loaded.map { it.host })
        assertEquals("carol", loaded.last().username)

        repo.save(GitCredential("new.example.com", "new.example.com", "dave", "pw"))

        val reloaded = FileCredentialRepository(context, TestCipher).getAll().first()
        assertEquals(setOf("good.example.com", "other.example.com", "new.example.com"), reloaded.map { it.host }.toSet())
        assertEquals("carol", reloaded.first { it.host == "other.example.com" }.username)
    }

    @Test
    fun `非空却解不出任何凭据的文件拒绝被覆盖`() = runTest {
        val garbage = "definitely not a credential store"
        writePlain(garbage)
        val repo = FileCredentialRepository(context, TestCipher)

        assertEquals(CredentialStoreState.UNREADABLE, repo.storeState.value)
        assertTrue(repo.getAll().first().isEmpty())

        val saveFailure = expectUnreadable { repo.save(GitCredential("x.example.com", "x.example.com", "u", "t")) }
        assertEquals(CredentialStoreState.UNREADABLE, saveFailure.state)
        val deleteFailure = expectUnreadable { repo.delete("whatever") }
        assertEquals(CredentialStoreState.UNREADABLE, deleteFailure.state)
        repo.migrateToEncoded()

        assertEquals(garbage, file.readText())
    }

    @Test
    fun `旧密文无法解密时标记失败、不覆盖且重置后保留备份可重新添加`() = runTest {
        val brokenCipher = "AICODEENC1:"
        writePlain(brokenCipher)
        val repo = FileCredentialRepository(context, TestCipher)

        assertEquals(CredentialStoreState.DECRYPT_FAILED, repo.storeState.value)
        assertTrue(repo.getAll().first().isEmpty())

        val saveFailure = expectUnreadable { repo.save(GitCredential("x.example.com", "x.example.com", "u", "t")) }
        assertEquals(CredentialStoreState.DECRYPT_FAILED, saveFailure.state)
        val deleteFailure = expectUnreadable { repo.delete("x.example.com") }
        assertEquals(CredentialStoreState.DECRYPT_FAILED, deleteFailure.state)
        assertEquals(brokenCipher, file.readText())

        repo.resetUnreadableStore()

        assertEquals(CredentialStoreState.READABLE, repo.storeState.value)
        assertFalse(file.exists())
        val backup = file.parentFile!!.listFiles { f -> f.name.startsWith("${file.name}.unreadable-") }.orEmpty()
        assertEquals(1, backup.size)
        assertEquals(brokenCipher, backup.single().readText())

        repo.save(GitCredential("x.example.com", "x.example.com", "u", "t"))
        assertTrue(KeystoreCipher.isEncryptedString(file.readText()))
        assertEquals("t", repo.findForHost("x.example.com")?.token)
    }

    private suspend fun expectUnreadable(block: suspend () -> Unit): CredentialStoreUnreadableException {
        try {
            block()
        } catch (e: CredentialStoreUnreadableException) {
            return e
        }
        throw AssertionError("expected CredentialStoreUnreadableException")
    }

    @Test
    fun `编码格式往返一致，新实例读到全部凭据`() = runTest {
        val repo = FileCredentialRepository(context, TestCipher)
        repo.save(GitCredential("a.example.com", "a.example.com", "alice", "pw:a@b"))
        repo.save(GitCredential("b.example.com", "b.example.com", "bob", "tok"))

        val reloaded = FileCredentialRepository(context, TestCipher).getAll().first()
        assertEquals(listOf("a.example.com", "b.example.com"), reloaded.map { it.host })
        assertEquals("pw:a@b", reloaded.first { it.host == "a.example.com" }.token)
    }

    private companion object {
        @JvmStatic
        @BeforeClass
        fun guardEnvironment() = RobolectricEnvGuard.skipOnAndroidContainer()
    }
}

private object TestCipher : SecretCipher {
    private const val PREFIX = "AICODEENC1:"

    override fun isEncryptedString(value: String?): Boolean =
        value != null && value.startsWith(PREFIX)

    override fun encryptString(plain: String): String =
        if (plain.isEmpty()) plain
        else PREFIX + Base64.encodeToString(plain.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)

    override fun decryptString(value: String): String = decryptStringOrNull(value) ?: ""

    override fun decryptStringOrNull(value: String): String? {
        if (!isEncryptedString(value)) return value
        return runCatching {
            String(Base64.decode(value.removePrefix(PREFIX), Base64.DEFAULT), Charsets.UTF_8)
                .ifEmpty { null }
        }.getOrNull()
    }
}
