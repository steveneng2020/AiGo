package com.aicode.feature.credentials.data

import com.aicode.feature.credentials.domain.repository.CredentialRepository
import kotlinx.coroutines.CancellationException

/** A miss or lookup failure falls back to the prompt. Never log the helper payload. */
internal object SavedCredentialReply {
    suspend fun forHost(repository: CredentialRepository, host: String): String? {
        val saved = try {
            repository.findForHost(host)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: return null
        return "username=${saved.username}\npassword=${saved.token}\n"
    }
}
