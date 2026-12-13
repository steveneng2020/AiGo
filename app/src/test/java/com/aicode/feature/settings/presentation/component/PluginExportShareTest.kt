package com.aicode.feature.settings.presentation.component

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.net.Uri
import com.aicode.core.testenv.RobolectricEnvGuard
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
class PluginExportShareTest {
    @Test
    fun noExportedUriDoesNotOpenChooser() = runBlocking {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        exportAndSharePlugin(activity) { null }
        assertNull(shadowOf(activity).nextStartedActivity)
    }

    @Test
    fun sharesExportedZipWithTemporaryReadAccess() = runBlocking {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val uri = Uri.parse("content://example.files/export/plugin.zip")
        exportAndSharePlugin(activity) { uri }

        val chooser = shadowOf(activity).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val send = requireNotNull(chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals("application/zip", send.type)
        assertEquals(uri, send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
        val uriGrants = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, send.flags and uriGrants)
    }

    companion object {
        @JvmStatic
        @BeforeClass
        fun guardEnvironment() = RobolectricEnvGuard.skipOnAndroidContainer()
    }
}
