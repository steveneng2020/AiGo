package com.aicode.navigation.selfdev

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SelfDevChatNavigationTest {
    @Test
    fun homeStateKeyIsStableForSameEntryAndDistinctAcrossEntries() {
        assertEquals(
            selfDevHomeStateKey("entry-1", "chat"),
            selfDevHomeStateKey("entry-1", "chat")
        )
        assertNotEquals(
            selfDevHomeStateKey("entry-1", "chat"),
            selfDevHomeStateKey("entry-2", "chat")
        )
        assertNotEquals(
            selfDevHomeStateKey("entry-1", "chat"),
            selfDevHomeStateKey("entry-1", "editor")
        )
    }

    @Test
    fun productionSourcesDoNotPopChatAndPushAnotherChat() {
        val forbidden = Regex("""navigate\(\"chat\"\)\s*\{\s*popUpTo\(\"chat\"\)""")
        val offenders = File("src/main/java").walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filter { forbidden.containsMatchIn(it.readText()) }
            .map { it.path }
            .toList()
        assertTrue(offenders.toString(), offenders.isEmpty())
    }
}
