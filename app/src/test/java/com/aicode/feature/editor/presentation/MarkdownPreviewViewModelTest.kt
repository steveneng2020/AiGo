package com.aicode.feature.editor.presentation

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.aicode.core.testenv.RobolectricEnvGuard
import com.aicode.feature.workspace.domain.FileAccessProvider
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
class MarkdownPreviewViewModelTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun viewModel(): MarkdownPreviewViewModel {
        val fileAccess = mockk<FileAccessProvider>()
        every { fileAccess.parentPath("~/workspace/dir/README.md") } returns "~/workspace/dir"
        return MarkdownPreviewViewModel(context, fileAccess)
    }

    @Test
    fun containerPathOf_preservesLiteralPlusInFileName() {
        assertEquals("~/workspace/dir/a+b.png", viewModel().containerPathOf("dir/a+b.png"))
    }

    @Test
    fun containerPathOf_decodesEscapedCharactersBeforeNormalization() {
        assertEquals("~/workspace/dir/a b.png", viewModel().containerPathOf("dir/a%20b.png"))
    }

    @Test
    fun containerPathOf_keepsTraversalWithinWorkspaceRoot() {
        assertEquals("~/workspace/b.png", viewModel().containerPathOf("../b.png"))
    }

    @Test
    fun containerPathForUrl_preservesLiteralPlusInEncodedPath() {
        val url = Uri.parse("https://${MarkdownPreviewViewModel.ASSET_HOST}/local/dir/a+b.png")
        assertEquals("~/workspace/dir/a+b.png", viewModel().containerPathForUrl(url))
    }

    @Test
    fun containerPathOf_rejectsAbsolutePath() {
        assertNull(viewModel().containerPathOf("/etc/passwd"))
    }

    @Test
    fun containerPathForUrl_rejectsOtherHosts() {
        assertNull(viewModel().containerPathForUrl(Uri.parse("https://example.com/local/dir/a.png")))
    }

    private companion object {
        @JvmStatic
        @BeforeClass
        fun guardEnvironment() = RobolectricEnvGuard.skipOnAndroidContainer()
    }
}
