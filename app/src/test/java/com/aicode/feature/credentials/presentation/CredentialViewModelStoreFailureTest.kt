package com.aicode.feature.credentials.presentation

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.aicode.R
import com.aicode.core.testenv.RobolectricEnvGuard
import com.aicode.feature.credentials.data.CredentialInjectSettingsRepository
import com.aicode.feature.credentials.data.remote.GitHubDeviceFlowClient
import com.aicode.feature.credentials.domain.model.GitCredential
import com.aicode.feature.credentials.domain.repository.CredentialRepository
import com.aicode.feature.credentials.domain.repository.CredentialStoreState
import com.aicode.feature.credentials.domain.repository.CredentialStoreUnreadableException
import com.aicode.feature.execution.domain.RemoteSshConnection
import com.aicode.feature.git.domain.GitRepository
import com.aicode.feature.workspace.domain.repository.WorkspaceRepository
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 凭据文件解密失败时，保存/删除不能弹成功提示，并给出明确状态与重置入口。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class CredentialViewModelStoreFailureTest {

    private fun createViewModel(repository: CredentialRepository): CredentialViewModel {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val git = mockk<GitRepository>(relaxed = true) {
            coEvery { getUserName() } returns ""
            coEvery { getUserEmail() } returns ""
            coEvery { getRepoUrl() } returns ""
        }
        val injectSettings = mockk<CredentialInjectSettingsRepository>(relaxed = true)
        val remote = mockk<RemoteSshConnection>(relaxed = true) {
            every { config } returns null
        }
        val workspace = mockk<WorkspaceRepository>(relaxed = true)
        val gitHub = mockk<GitHubDeviceFlowClient>(relaxed = true)
        return CredentialViewModel(
            credentialRepository = repository,
            gitRepository = git,
            injectSettings = injectSettings,
            remoteSshConnection = remote,
            workspaceRepository = workspace,
            gitHubDeviceFlow = gitHub,
            context = context
        )
    }

    private fun runMainTest(block: suspend kotlinx.coroutines.test.TestScope.() -> Unit) {
        val dispatcher = StandardTestDispatcher(TestCoroutineScheduler())
        Dispatchers.setMain(dispatcher)
        try {
            runTest(dispatcher) { block() }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun saveAndDeleteFailure_showFailureToastInsteadOfSuccess() = runMainTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = MutableStateFlow(CredentialStoreState.DECRYPT_FAILED)
        val repo = mockk<CredentialRepository>(relaxed = true)
        every { repo.getAll() } returns MutableStateFlow(emptyList())
        every { repo.storeState } returns store
        coEvery { repo.save(any()) } throws CredentialStoreUnreadableException(CredentialStoreState.DECRYPT_FAILED)
        coEvery { repo.delete(any()) } throws CredentialStoreUnreadableException(CredentialStoreState.DECRYPT_FAILED)
        val vm = createViewModel(repo)
        backgroundScope.launch { vm.state.collect {} }
        runCurrent()

        assertEquals(CredentialStoreState.DECRYPT_FAILED, vm.state.value.storeState)

        vm.saveCredential(GitCredential("x.example.com", "x.example.com", "u", "t"))
        runCurrent()
        assertEquals(context.getString(R.string.credential_toast_save_decrypt_failed), vm.state.value.toast)
        vm.consumeToast()
        runCurrent()

        vm.deleteCredential("x.example.com")
        runCurrent()
        assertEquals(
            context.getString(R.string.credential_toast_delete_failed, "凭据文件无法解密"),
            vm.state.value.toast
        )
    }

    @Test
    fun resetUnreadableStore_returnsToReadableAndShowsConfirmToast() = runMainTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = MutableStateFlow(CredentialStoreState.DECRYPT_FAILED)
        val repo = mockk<CredentialRepository>(relaxed = true)
        every { repo.getAll() } returns MutableStateFlow(emptyList())
        every { repo.storeState } returns store
        coEvery { repo.resetUnreadableStore() } answers { store.value = CredentialStoreState.READABLE }
        val vm = createViewModel(repo)
        backgroundScope.launch { vm.state.collect {} }
        runCurrent()

        vm.resetUnreadableCredentialStore()
        runCurrent()

        assertEquals(CredentialStoreState.READABLE, vm.state.value.storeState)
        assertEquals(context.getString(R.string.credential_store_reset_done), vm.state.value.toast)
    }

    private companion object {
        @JvmStatic
        @BeforeClass
        fun guardEnvironment() = RobolectricEnvGuard.skipOnAndroidContainer()
    }
}
