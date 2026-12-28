package com.aicode.feature.credentials.data

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.aicode.core.security.SecretCipher
import com.aicode.core.testenv.RobolectricEnvGuard
import com.aicode.feature.agent.data.local.database.AgentDatabase
import com.aicode.feature.credentials.data.repository.FileCredentialRepository
import com.aicode.feature.credentials.domain.repository.CredentialStoreState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
class LegacyCredentialMigratorTest {
    private lateinit var context: Context
    private lateinit var repositoryContext: Context
    private lateinit var database: AgentDatabase
    private lateinit var credentialDirectory: File
    private lateinit var credentialFile: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        credentialDirectory = File(context.cacheDir, "legacy-credential-migrator-test")
        credentialDirectory.deleteRecursively()
        credentialDirectory.mkdirs()
        repositoryContext = object : ContextWrapper(context) {
            override fun getFilesDir(): File = credentialDirectory
        }
        credentialFile = File(File(credentialDirectory, "aicode"), "git-credentials")
        database = Room.inMemoryDatabaseBuilder(context, AgentDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        database.openHelper.writableDatabase.execSQL(
            "CREATE TABLE git_credentials (host TEXT, username TEXT, token TEXT, isDefault INTEGER)"
        )
        database.openHelper.writableDatabase.execSQL(
            "INSERT INTO git_credentials VALUES ('github.com', 'legacy-user', 'legacy-token', 1)"
        )
    }

    @After
    fun tearDown() {
        database.close()
        credentialDirectory.deleteRecursively()
    }

    @Test
    fun migrateIfNeeded_keepsLegacyTableWhenCredentialFileIsUnreadable() = runTest {
        credentialFile.parentFile?.mkdirs()
        credentialFile.writeText("not a credential store")
        val repository = FileCredentialRepository(repositoryContext, LegacyTestCipher)

        assertEquals(CredentialStoreState.UNREADABLE, repository.storeState.value)
        assertFalse(repository.mergeLegacy(emptyList()))
        LegacyCredentialMigrator(database, repository).migrateIfNeeded()

        assertTrue(legacyTableExists())
        assertTrue(repository.getAll().first().isEmpty())
        assertEquals("not a credential store", credentialFile.readText())
    }

    @Test
    fun migrateIfNeeded_dropsLegacyTableAfterCredentialFileIsPersisted() = runTest {
        val repository = FileCredentialRepository(repositoryContext, LegacyTestCipher)

        LegacyCredentialMigrator(database, repository).migrateIfNeeded()

        assertFalse(legacyTableExists())
        val reloadedRepository = FileCredentialRepository(repositoryContext, LegacyTestCipher)
        assertEquals("legacy-user", reloadedRepository.findForHost("github.com")?.username)
    }

    private fun legacyTableExists(): Boolean {
        val cursor = database.openHelper.writableDatabase.query(
            "SELECT name FROM sqlite_master WHERE type='table' AND name='git_credentials'",
            emptyArray()
        )
        return try {
            cursor.moveToFirst()
        } finally {
            cursor.close()
        }
    }

    private companion object {
        @JvmStatic
        @BeforeClass
        fun guardEnvironment() = RobolectricEnvGuard.skipOnAndroidContainer()
    }
}

private object LegacyTestCipher : SecretCipher {
    override fun isEncryptedString(value: String?): Boolean = value?.startsWith("test:") == true

    override fun encryptString(plain: String): String = "test:$plain"

    override fun decryptString(value: String): String = value.removePrefix("test:")

    override fun decryptStringOrNull(value: String): String? = decryptString(value)
}
