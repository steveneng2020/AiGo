package com.aicode.feature.editor.presentation

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MarkdownLocalAssetPrefetchPolicyTest {
    private val root = "~/workspace"
    private fun reads(text: String, pages: Map<String, String> = emptyMap()): List<String> = runBlocking {
        val requested = mutableListOf<String>()
        MarkdownLocalAssetPrefetchPolicy.prefetch(text, "$root/guide/index.md", root,
            directoryOf = { it.substringBeforeLast('/').removePrefix("$root/") },
            readAndCache = { requested += it; pages[it]?.toByteArray() }
        )
        requested
    }

    @Test fun decodesEachReferenceOnceAndPreservesLiteralDirectoryNames() {
        val text = "![x](pic%2520a+b.png?raw#top) <img src='sub%20dir/readme.md'> [duplicate](pic%2520a+b.png)"
        assertEquals(listOf("$root/guide/pic%20a+b.png", "$root/guide/sub dir/readme.md"), reads(text))
        assertEquals("$root/d%20/f", MarkdownLocalAssetPrefetchPolicy.containerPathOf("d%2520/f", root))
        assertEquals("$root/d%20/f", MarkdownLocalAssetPrefetchPolicy.containerPathFromDecoded("d%20/f", root))
    }

    @Test fun filtersNonLocalLinksAndKeepsRelativePathsInsideWorkspace() {
        assertEquals(listOf("$root/img.png"), reads("[a](https://example.com) [b](/a) [c](//server/b) [d](#h) [e](?q) [f](../../img.png)"))
        assertNull(MarkdownLocalAssetPrefetchPolicy.containerPathOf("/outside", root))
    }

    @Test fun sixteenSlotsAreSharedAcrossDocumentsWithoutChargingDuplicates() {
        val first = (1..14).joinToString(" ") { "[x]($it.png)" }
        val actual = reads("$first [dup](1.png) [next](more.md)", mapOf("$root/guide/more.md" to "[dup](1.png) [x](15.png) [y](16.png)"))
        assertEquals((1..14).map { "$root/guide/$it.png" } + listOf("$root/guide/more.md", "$root/guide/15.png"), actual)
        assertEquals(16, reads((1..20).joinToString(" ") { "[x]($it.png)" }).size)
    }

    @Test fun doesNotRecurseBeyondDepthOrThroughOversizeText() {
        val a = "$root/guide/a.md"; val b = "$root/guide/b.MARKDOWN"; val c = "$root/guide/c.md"
        assertEquals(listOf(a,b,c), reads("[a](a.md)", mapOf(a to "[b](b.MARKDOWN)", b to "[c](c.md)", c to "[d](d.md)")))
        assertEquals(listOf(a), reads("[a](a.md)", mapOf(a to "[x](b.md)" + "x".repeat(512 * 1024))))
    }
}
