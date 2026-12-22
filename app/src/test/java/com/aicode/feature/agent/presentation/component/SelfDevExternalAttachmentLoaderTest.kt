package com.aicode.feature.agent.presentation.component

import com.aicode.feature.agent.domain.model.AgentAttachment
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SelfDevExternalAttachmentLoaderTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val attachment = AgentAttachment(
        fileName = "history.png",
        containerPath = "",
        localPath = "",
        mimeType = "image/png",
        sizeBytes = 4L,
        isImage = true,
        externalSourceKey = "source",
        externalPluginId = "plugin",
        externalSessionId = "session",
        externalMessageId = "message",
        externalAttachmentId = "attachment",
        externalSelectionToken = "choice-1"
    )

    @Test
    fun acceptsOnlyCurrentNonEmptyRegularFile() = runTest {
        val expected = temporaryFolder.newFile("current.png").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        var received: AgentAttachment? = null
        val opener = opener(
            current = { true },
            load = { received = it; expected }
        )

        val loaded = loadCurrentExternalAttachmentFile(attachment, opener)

        assertSame(expected, loaded)
        assertEquals(attachment, received)
    }

    @Test
    fun rejectsEmptyOrMissingFileAndReportsLoaderFailureAsNull() = runTest {
        val empty = temporaryFolder.newFile("empty.png")
        val missing = File(temporaryFolder.root, "missing.png")

        assertNull(loadCurrentExternalAttachmentFile(attachment, opener({ true }) { empty }))
        assertNull(loadCurrentExternalAttachmentFile(attachment, opener({ true }) { missing }))
        assertNull(
            loadCurrentExternalAttachmentFile(
                attachment,
                opener({ true }) { throw IOException("read failed") }
            )
        )
    }

    @Test
    fun staleAttachmentIsRejectedBeforeReading() = runTest {
        var invoked = false
        val result = loadCurrentExternalAttachmentFile(
            attachment,
            opener(current = { false }, load = { invoked = true; temporaryFolder.newFile("unused") })
        )

        assertNull(result)
        assertFalse(invoked)
    }

    @Test
    fun sessionSwitchWhileReadIsSuspendedDiscardsFile() = runTest {
        val file = temporaryFolder.newFile("switched.png").apply { writeText("image") }
        val current = AtomicBoolean(true)
        var currentChecks = 0
        val enteredRead = CompletableDeferred<Unit>()
        val finishRead = CompletableDeferred<File?>()
        val opener = opener(
            current = { currentChecks++; current.get() },
            load = { enteredRead.complete(Unit); finishRead.await() }
        )
        val loading = async { loadCurrentExternalAttachmentFile(attachment, opener) }

        enteredRead.await()
        current.set(false)
        finishRead.complete(file)

        assertNull(loading.await())
        assertEquals(2, currentChecks)
    }

    @Test
    fun cancellationIsRethrownRatherThanShownAsLoadFailure() = runTest {
        var cancelled = false
        try {
            loadCurrentExternalAttachmentFile(
                attachment,
                opener({ true }) { throw CancellationException("replaced attachment") }
            )
        } catch (_: CancellationException) {
            cancelled = true
        }

        assertTrue(cancelled)
    }

    private fun opener(
        current: () -> Boolean,
        load: suspend (AgentAttachment) -> File?
    ): AttachmentOpener = object : AttachmentOpener {
        override fun open(attachment: AgentAttachment) = Unit

        override fun isExternalCurrent(attachment: AgentAttachment): Boolean = current()

        override suspend fun loadExternal(attachment: AgentAttachment): File? = load(attachment)
    }
}
