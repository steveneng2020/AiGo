package com.aicode.feature.settings.data.repository

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import com.aicode.core.testenv.RobolectricEnvGuard
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
class UpdateCheckSettingsRepositoryTest {
    private companion object {
        @JvmStatic
        @BeforeClass
        fun guardEnvironment() = RobolectricEnvGuard.skipOnAndroidContainer()
    }

    private val appContext: Context = ApplicationProvider.getApplicationContext()

    private fun repositoryFor(packageName: String): UpdateCheckSettingsRepository {
        val context = object : ContextWrapper(appContext) {
            override fun getPackageName(): String = packageName
        }
        return UpdateCheckSettingsRepository(context)
    }

    @Test
    fun autoCheckEnabled_defaultsToTrueOnlyForOfficialRelease() {
        assertTrue(repositoryFor("com.aigo").autoCheckEnabled)
        assertFalse(repositoryFor("com.aigo.beta").autoCheckEnabled)
        assertFalse(repositoryFor("com.aigo.debug").autoCheckEnabled)
    }

    @Test
    fun autoCheckEnabled_explicitFalsePersistsInOfficialRelease() {
        repositoryFor("com.aigo").autoCheckEnabled = false
        assertFalse(repositoryFor("com.aigo").autoCheckEnabled)
    }

    @Test
    fun autoCheckEnabled_explicitTruePersistsInBeta() {
        repositoryFor("com.aigo.beta").autoCheckEnabled = true
        assertTrue(repositoryFor("com.aigo.beta").autoCheckEnabled)
    }
}
