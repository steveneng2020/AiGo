package com.aicode.feature.agent.presentation.component

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipboardImageReaderTest {
    private val manager = mockk<ClipboardManager>()
    private val resolver = mockk<ContentResolver>()
    private val context = mockk<Context> {
        every { getSystemService(Context.CLIPBOARD_SERVICE) } returns manager
        every { contentResolver } returns resolver
    }

    private fun clip(declaresImage: Boolean, vararg uris: Uri?) {
        val metadata = mockk<ClipDescription> {
            every { hasMimeType("image/*") } returns declaresImage
            every { timestamp } returns 37L
        }
        val items = uris.map { value -> mockk<ClipData.Item> { every { uri } returns value } }
        val data = mockk<ClipData> {
            every { description } returns metadata
            every { itemCount } returns items.size
            every { getItemAt(any()) } answers { items[firstArg<Int>()] }
        }
        every { manager.primaryClip } returns data
    }

    @Test
    fun imageDescriptionCanShowHintEvenWithoutAnInsertableUri() {
        clip(true, null)
        assertTrue(clipboardHasImage(context))
        assertNull(clipboardImageUri(context))
        assertNull(clipboardImageSignature(context))
    }

    @Test
    fun unknownTypeDoesNotShowHintButIsEligibleForPasteAndSignature() {
        val text = mockk<Uri>()
        val unknown = mockk<Uri>()
        every { resolver.getType(text) } returns "text/plain"
        every { resolver.getType(unknown) } returns null
        every { unknown.toString() } returns "content://shots/unknown"
        clip(false, null, text, unknown)
        assertFalse(clipboardHasImage(context))
        assertSame(unknown, clipboardImageUri(context))
        assertEquals("37@content://shots/unknown", clipboardImageSignature(context))
    }

    @Test
    fun uriListFallbackFindsAnImageBeyondTheFirstItem() {
        val text = mockk<Uri>()
        val image = mockk<Uri>()
        every { resolver.getType(text) } returns "text/plain"
        every { resolver.getType(image) } returns "image/png"
        clip(false, text, image)
        assertTrue(clipboardHasImage(context))
        assertSame(image, clipboardImageUri(context))
    }
}
