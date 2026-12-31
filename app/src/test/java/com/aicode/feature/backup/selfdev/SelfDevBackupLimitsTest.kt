package com.aicode.feature.backup.selfdev

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class SelfDevBackupLimitsTest {
    @Test
    fun readBoundedAcceptsExactLimitAndRejectsOverflow() {
        val accepted = SelfDevBackupLimits.readBounded(
            ByteArrayInputStream("12345".toByteArray()),
            limit = 5,
            what = "test.json"
        )
        assertEquals("12345", String(accepted))
        val error = runCatching {
            SelfDevBackupLimits.readBounded(
                ByteArrayInputStream("123456".toByteArray()),
                limit = 5,
                what = "test.json"
            )
        }.exceptionOrNull()
        assertTrue(error is IllegalStateException)
        assertTrue(error?.message?.contains("test.json") == true)
    }

    @Test
    fun jsonlLinesSplitsUtf8AndSkipsBlankLines() {
        val input = "\n\n{\"a\":1}\n\n{\"b\":\"中文\"}\nlast".toByteArray(Charsets.UTF_8)
        val lines = SelfDevBackupLimits.jsonlLines(ByteArrayInputStream(input), limit = 64, what = "x.jsonl").toList()
        assertEquals(listOf("{\"a\":1}", "{\"b\":\"中文\"}", "last"), lines)
    }

    @Test
    fun jsonlLinesRejectsLineOverLimit() {
        val withNewline = runCatching {
            SelfDevBackupLimits.jsonlLines(
                ByteArrayInputStream("123456\n".toByteArray()),
                limit = 5,
                what = "x.jsonl"
            ).toList()
        }.exceptionOrNull()
        val withoutNewline = runCatching {
            SelfDevBackupLimits.jsonlLines(
                ByteArrayInputStream("123456".toByteArray()),
                limit = 5,
                what = "x.jsonl"
            ).toList()
        }.exceptionOrNull()
        assertTrue(withNewline is IllegalStateException)
        assertTrue(withoutNewline is IllegalStateException)
    }

    @Test
    fun jsonlLinesAcceptsLineExactlyAtLimit() {
        val lines = SelfDevBackupLimits.jsonlLines(
            ByteArrayInputStream("12345\n12345".toByteArray()),
            limit = 5,
            what = "x.jsonl"
        ).toList()
        assertEquals(listOf("12345", "12345"), lines)
    }
}
