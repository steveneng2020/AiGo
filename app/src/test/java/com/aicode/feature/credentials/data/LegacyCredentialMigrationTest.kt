package com.aicode.feature.credentials.data

import com.aicode.feature.credentials.data.repository.LegacyCredentialMigration
import com.aicode.feature.credentials.domain.model.GitCredential
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Base64

class LegacyCredentialMigrationTest {
    @Test
    fun mergeKeepsExistingAndFirstLegacyPerNormalizedHost() {
        val current = GitCredential("b.invalid", "b.invalid", "current", "")
        val first = GitCredential("row1", " A.invalid ", " first ", " fixture ")
        val rows = listOf(first, first.copy(host = "a.invalid", username = "second"),
            first.copy(host = " B.invalid"), first.copy(host = " "))

        val merged = LegacyCredentialMigration.merge(listOf(current), rows)
        assertEquals(listOf("a.invalid", "b.invalid"), merged.map { it.host })
        assertEquals(first.copy(id = "a.invalid", host = "a.invalid", username = "first"), merged.first())
        assertEquals(current, merged.last())
    }

    @Test
    fun plaintextAndCanonicalReversedBase64RetainDecodedFields() {
        val plain = "https://name%40test:" + "fixture%2B+@EXAMPLE.INVALID\n"
        val encoded = Base64.getEncoder().encodeToString(plain.toByteArray()).reversed()
        for (input in listOf(plain, " $encoded\n")) {
            val item = LegacyCredentialMigration.parseLegacy(input)!!.single()
            assertEquals("example.invalid", item.host)
            assertEquals("name@test", item.username)
            assertEquals("fixture+ ", item.token)
        }
        assertNull(LegacyCredentialMigration.parseLegacy(encoded + "!"))
        assertNull(LegacyCredentialMigration.parseLegacy("unrecognized input"))
        assertEquals(emptyList<GitCredential>(), LegacyCredentialMigration.parseLegacy(" \n"))
    }
}
