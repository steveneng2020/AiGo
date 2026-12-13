package com.aicode.feature.credentials.data

import com.aicode.feature.credentials.domain.model.GitCredential
import com.aicode.feature.credentials.domain.repository.CredentialRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class SavedCredentialReplyTest {
    private val host = "example.invalid"

    private fun repository(lookup: (String) -> GitCredential?) = object : CredentialRepository {
        override suspend fun findForHost(host: String) = lookup(host)
        override fun getAll(): Flow<List<GitCredential>> = error("unexpected enumeration")
        override suspend fun save(credential: GitCredential): Unit = error("unexpected save")
        override suspend fun delete(id: String): Unit = error("unexpected delete")
    }

    @Test
    fun hitReturnsHelperPayloadForRequestedHostOnly() = runBlocking {
        val repo = repository { requested ->
            assertEquals(host, requested)
            GitCredential(host, host, "sample", " test fixture ")
        }
        assertEquals("username=sample\npassword= test fixture \n", SavedCredentialReply.forHost(repo, host))
    }

    @Test
    fun missAndLookupFailureFallBackToPrompt() = runBlocking {
        assertNull(SavedCredentialReply.forHost(repository { null }, host))
        assertNull(SavedCredentialReply.forHost(repository { error("unavailable") }, host))
    }

    @Test
    fun cancellationDoesNotBecomeAMiss() {
        assertThrows(CancellationException::class.java) {
            runBlocking { SavedCredentialReply.forHost(repository { throw CancellationException() }, host) }
        }
    }
}
