package com.aicode.feature.credentials.data

import android.app.Application
import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.aicode.core.security.KeystoreCipher
import com.aicode.core.security.SecretCipher
import com.aicode.core.testenv.RobolectricEnvGuard
import com.aicode.feature.credentials.data.repository.FileCredentialRepository
import com.aicode.feature.credentials.domain.model.GitCredential
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.URLEncoder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
class FileCredentialRepositoryTest {

    private lateinit var context: Context
    private lateinit var directory: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        directory = File(context.filesDir, "aicode")
        directory.deleteRecursively()
        directory.mkdirs()
    }

    @After
    fun tearDown() {
        directory.deleteRecursively()
    }

    @Test
    fun save_encryptsFileAndCanReadCredentialBack() = runBlocking {
        val repository = FileCredentialRepository(context, TestCipher)
        repository.save(GitCredential("github.com", "github.com", "user", "secret"))

        val raw = File(directory, "git-credentials").readText()
        assertTrue(KeystoreCipher.isEncryptedString(raw))
        assertFalse(raw.contains("secret"))
        assertEquals("secret", repository.findForHost("github.com")?.token)
    }

    @Test
    fun mergeLegacy_keepsExistingFileCredentialForSameHost() = runBlocking {
        val repository = FileCredentialRepository(context, TestCipher)
        repository.save(GitCredential("github.com", "github.com", "existing-user", "existing-token"))

        repository.mergeLegacy(listOf(GitCredential("github.com", "github.com", "legacy-user", "legacy-token")))

        assertEquals("existing-token", repository.findForHost("github.com")?.token)
    }

    @Test
    fun migrateToEncrypted_convertsLegacyPlaintextAndKeepsCredential() = runBlocking {
        val encodedUsername = URLEncoder.encode("user", "UTF-8")
        val encodedToken = URLEncoder.encode("legacy-secret", "UTF-8")
        File(directory, "git-credentials").writeText("https://$encodedUsername:$encodedToken@github.com\n")
        val repository = FileCredentialRepository(context, TestCipher)

        repository.migrateToEncrypted()

        val raw = File(directory, "git-credentials").readText()
        assertTrue(KeystoreCipher.isEncryptedString(raw))
        assertFalse(raw.contains("legacy-secret"))
        assertEquals("legacy-secret", repository.findForHost("github.com")?.token)
    }

    @Test
    fun migrateToEncrypted_convertsBase64ReverseLegacyFile() = runBlocking {
        val legacyToken = listOf("reverse", "secret").joinToString("-")
        val plain = "https://user:$legacyToken@github.com\n"
        val encoded = android.util.Base64.encodeToString(
            plain.toByteArray(Charsets.UTF_8),
            android.util.Base64.NO_WRAP
        ).reversed()
        File(directory, "git-credentials").writeText(encoded)
        val repository = FileCredentialRepository(context, TestCipher)

        repository.migrateToEncrypted()

        assertTrue(KeystoreCipher.isEncryptedString(File(directory, "git-credentials").readText()))
        assertEquals(legacyToken, repository.findForHost("github.com")?.token)
    }

    private companion object {
        @JvmStatic
        @BeforeClass
        fun guardEnvironment() = RobolectricEnvGuard.skipOnAndroidContainer()
    }
}

/** JVM 没有 AndroidKeyStore，用同前缀的确定性编码覆盖仓库的读写逻辑。 */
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
