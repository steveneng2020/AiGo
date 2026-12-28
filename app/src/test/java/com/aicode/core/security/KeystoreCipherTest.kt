package com.aicode.core.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 纯 JVM 可测的字符串解密语义（不触碰 AndroidKeyStore）。 */
class KeystoreCipherTest {

    private val prefix = "AICODEENC1:"

    @Test
    fun decryptStringOrNull_plaintextAndEmptyPassThrough() {
        assertEquals("plain-value", KeystoreCipher.decryptStringOrNull("plain-value"))
        assertEquals("", KeystoreCipher.decryptStringOrNull(""))
        assertEquals("", KeystoreCipher.decryptString(""))
        assertEquals("plain-value", KeystoreCipher.decryptString("plain-value"))
    }

    @Test
    fun decryptStringOrNull_invalidBase64ReturnsNullWhileLegacyDecryptReturnsEmpty() {
        val broken = prefix + "not-valid-base64%%%"

        assertTrue(KeystoreCipher.isEncryptedString(broken))
        assertNull(KeystoreCipher.decryptStringOrNull(broken))
        assertEquals("", KeystoreCipher.decryptString(broken))
    }

    @Test
    fun encryptString_emptyStaysEmpty() {
        assertEquals("", KeystoreCipher.encryptString(""))
    }

    @Test
    fun isEncryptedString_distinguishesPrefix() {
        assertFalse(KeystoreCipher.isEncryptedString(null))
        assertFalse(KeystoreCipher.isEncryptedString("plain-value"))
        assertTrue(KeystoreCipher.isEncryptedString(prefix + "AAAA"))
    }
}
