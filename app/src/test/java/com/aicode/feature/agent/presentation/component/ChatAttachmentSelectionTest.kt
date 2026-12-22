package com.aicode.feature.agent.presentation.component

import android.net.Uri
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatAttachmentSelectionTest {

    private val uris = List(5) { mockk<Uri>(relaxed = true) }

    @Test
    fun `selection uses target count instead of draft count`() {
        assertEquals(5, selectedAttachments(uris, currentCount = 0).size)
        assertEquals(2, selectedAttachments(uris, currentCount = 13).size)
        assertEquals(0, selectedAttachments(uris, currentCount = 15).size)
    }
}