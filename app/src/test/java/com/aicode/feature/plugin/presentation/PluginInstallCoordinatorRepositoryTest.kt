package com.aicode.feature.plugin.presentation

import android.content.Context
import com.aicode.core.net.GitHubRateLimitException
import com.aicode.core.net.isGitHubRateLimited
import com.aicode.feature.plugin.PluginFixtures
import com.aicode.feature.plugin.data.index.DownloadedPluginPackage
import com.aicode.feature.plugin.data.index.PluginIndexClient
import com.aicode.feature.plugin.data.index.PluginReleaseAsset
import com.aicode.feature.plugin.data.index.PluginRepositoryApiException
import com.aicode.feature.plugin.data.index.toPluginRepositoryApiException
import com.aicode.feature.plugin.domain.ManifestParseResult
import com.aicode.feature.plugin.domain.PluginApi
import com.aicode.feature.plugin.domain.PluginContent
import com.aicode.feature.plugin.domain.PluginErrorCode
import com.aicode.feature.plugin.domain.PluginManager
import com.aicode.feature.plugin.domain.PluginManifestParser
import com.aicode.feature.plugin.domain.PluginPreview
import com.aicode.feature.plugin.domain.PluginPreviewResult
import com.aicode.feature.plugin.overlay.PluginOverlayManager
import com.aicode.feature.plugin.runtime.PluginHookDispatcher
import com.aicode.feature.plugin.runtime.PluginProviderRegistrar
import com.aicode.feature.plugin.runtime.PluginRuntimeManager
import com.aicode.feature.plugin.runtime.PluginTerminalRunner
import com.aicode.feature.plugin.runtime.PluginTipManager
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PluginInstallCoordinatorRepositoryTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun malformedDownloadUrlFailureLeavesReadingStateAndBecomesVisibleFailure() = runTest {
        val asset = asset()
        val client = mockk<PluginIndexClient>()
        coEvery { client.download(asset) } throws IllegalArgumentException("invalid URL")
        val coordinator = coordinator(client = client)

        coordinator.installFromRepository("jieapi/plugins", asset, this)

        val failed = awaitFailed(coordinator)
        assertEquals(PluginErrorCode.DOWNLOAD_FAILED, failed.errors.single().code)
    }

    @Test
    fun githubRateLimitIsClassifiedSeparatelyFromRepositoryNotFound() = runTest {
        assertEquals(true, isGitHubRateLimited(403, "0"))
        assertEquals(false, isGitHubRateLimited(403, "1"))

        val rateLimit = GitHubRateLimitException(1_800_000_000L)
            .toPluginRepositoryApiException() as PluginRepositoryApiException
        val notFound = IOException("HTTP 404")
            .toPluginRepositoryApiException() as PluginRepositoryApiException

        assertEquals(PluginErrorCode.REPOSITORY_RATE_LIMITED, resolveRepositoryError(rateLimit, this))
        assertEquals(PluginErrorCode.REPOSITORY_NOT_FOUND, resolveRepositoryError(notFound, this))
    }

    @Test
    fun unauthorizedForbiddenAndOtherHttpErrorsAreNotClassifiedAsMissingRepository() = runTest {
        val unauthorized = IOException("HTTP 401")
            .toPluginRepositoryApiException() as PluginRepositoryApiException
        val forbidden = IOException("HTTP 403")
            .toPluginRepositoryApiException() as PluginRepositoryApiException
        val serverError = IOException("HTTP 500")
            .toPluginRepositoryApiException() as PluginRepositoryApiException

        assertEquals(PluginErrorCode.REPOSITORY_REQUEST_FAILED, resolveRepositoryError(unauthorized, this))
        assertEquals(PluginErrorCode.REPOSITORY_REQUEST_FAILED, resolveRepositoryError(forbidden, this))
        assertEquals(PluginErrorCode.REPOSITORY_REQUEST_FAILED, resolveRepositoryError(serverError, this))
    }

    @Test
    fun networkFailureIsClassifiedAsUnreachable() = runTest {
        assertEquals(
            PluginErrorCode.REPOSITORY_UNREACHABLE,
            resolveRepositoryError(IOException("connection reset"), this)
        )
    }

    @Test
    fun previewFailureDeletesDownloadedPackageAndBecomesVisibleFailure() = runTest {
        val asset = asset()
        val packageFile = File(temporaryFolder.root, "download.zip").apply { writeText("package") }
        val client = mockk<PluginIndexClient>()
        val manager = mockk<PluginManager>()
        coEvery { client.download(asset) } returns DownloadedPluginPackage(packageFile, asset)
        coEvery { manager.preview(any()) } throws IOException("preview failed")
        val coordinator = coordinator(client = client, manager = manager)

        coordinator.installFromRepository("jieapi/plugins", asset, this)

        val failed = awaitFailed(coordinator)
        assertEquals(PluginErrorCode.DOWNLOAD_FAILED, failed.errors.single().code)
        assertFalse(packageFile.exists())
    }

    @Test
    fun repositoryIdentityMismatchDiscardsStagedPreviewAndFails() = runTest {
        val asset = asset()
        val packageFile = File(temporaryFolder.root, "download-mismatch.zip").apply { writeText("package") }
        val client = mockk<PluginIndexClient>()
        val manager = mockk<PluginManager>()
        val manifest = (PluginManifestParser.parse(PluginFixtures.manifest(), PluginApi.VERSION)
            as ManifestParseResult.Success).manifest.copy(repository = "https://github.com/other/repository")
        val preview = PluginPreview("staged-token", manifest, PluginContent(), installedVersion = null)
        coEvery { client.download(asset) } returns DownloadedPluginPackage(packageFile, asset)
        coEvery { manager.preview(any()) } returns PluginPreviewResult.Ready(preview)
        coEvery { manager.discard("staged-token") } returns true
        val coordinator = coordinator(client = client, manager = manager)

        coordinator.installFromRepository("jieapi/plugins", asset, this)

        val failed = awaitFailed(coordinator)
        assertEquals(PluginErrorCode.CONTENT_INVALID, failed.errors.single().code)
        coVerify(exactly = 1) { manager.discard("staged-token") }
        assertFalse(packageFile.exists())
    }

    private suspend fun resolveRepositoryError(
        failure: IOException,
        scope: CoroutineScope
    ): PluginErrorCode {
        val client = mockk<PluginIndexClient>()
        coEvery { client.resolveRepositoryReleases(any()) } throws failure
        val coordinator = coordinator(client = client)

        coordinator.resolveRepository("jieapi/plugins", scope)

        val failed = coordinator.repositoryResolve.first {
            it is PluginRepositoryResolveState.Failed
        } as PluginRepositoryResolveState.Failed
        return failed.error.code
    }

    private suspend fun awaitFailed(coordinator: PluginInstallCoordinator): PluginImportState.Failed =
        coordinator.importState.first { it is PluginImportState.Failed } as PluginImportState.Failed

    private fun coordinator(
        client: PluginIndexClient,
        manager: PluginManager = mockk(relaxed = true)
    ) = PluginInstallCoordinator(
        context = mockk<Context>(relaxed = true),
        manager = manager,
        client = client,
        pluginRuntimeManager = mockk<PluginRuntimeManager>(relaxed = true),
        pluginHookDispatcher = mockk<PluginHookDispatcher>(relaxed = true),
        overlayManager = mockk<PluginOverlayManager>(relaxed = true),
        pluginTerminalRunner = mockk<PluginTerminalRunner>(relaxed = true),
        pluginProviderRegistrar = mockk<PluginProviderRegistrar>(relaxed = true),
        tipManager = mockk<PluginTipManager>(relaxed = true),
        grants = mockk<PluginGrantsState>(relaxed = true),
        devProjects = mockk<PluginDevProjectsCoordinator>(relaxed = true)
    )

    private fun asset() = PluginReleaseAsset(
        pluginId = "community.demo-kit",
        version = "1.0.0",
        name = "community.demo-kit_1.0.0.zip",
        url = "https://github.com/jieapi/plugins/releases/download/v1.0.0/community.demo-kit_1.0.0.zip",
        size = 1L
    )
}
