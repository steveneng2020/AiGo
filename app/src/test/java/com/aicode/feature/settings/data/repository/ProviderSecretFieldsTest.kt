package com.aicode.feature.settings.data.repository

import com.aicode.core.security.SecretCipher
import com.aicode.feature.agent.domain.repository.ProviderSecretField
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 供应商密文列的解密失败识别与旧密文保留规则（纯函数，不依赖 Room/AndroidKeyStore）。 */
class ProviderSecretFieldsTest {

    private object TestCipher : SecretCipher {
        private const val PREFIX = "AICODEENC1:"

        override fun isEncryptedString(value: String?): Boolean =
            value != null && value.startsWith(PREFIX)

        override fun encryptString(plain: String): String =
            if (plain.isEmpty()) plain
            else PREFIX + Base64.getEncoder().encodeToString(plain.toByteArray(Charsets.UTF_8))

        override fun decryptString(value: String): String = decryptStringOrNull(value) ?: ""

        override fun decryptStringOrNull(value: String): String? {
            if (!isEncryptedString(value)) return value
            return runCatching {
                Base64.getDecoder().decode(value.removePrefix(PREFIX))
                    .takeIf { it.isNotEmpty() }
                    ?.let { String(it, Charsets.UTF_8) }
            }.getOrNull()
        }
    }

    private val brokenCiphertext = "AICODEENC1:"
    private val validCiphertext = TestCipher.encryptString("real-secret")

    @Test
    fun failedSecretFields_detectsEachUnreadableCiphertextColumn() {
        val failures = failedSecretFields(
            apiKey = brokenCiphertext,
            apiKeys = brokenCiphertext,
            proxyPassword = brokenCiphertext,
            customHeaders = brokenCiphertext,
            scriptParams = brokenCiphertext,
            cipher = TestCipher
        )

        assertEquals(
            setOf(
                ProviderSecretField.API_KEY,
                ProviderSecretField.API_KEYS,
                ProviderSecretField.PROXY_PASSWORD,
                ProviderSecretField.CUSTOM_HEADERS,
                ProviderSecretField.SCRIPT_PARAMS
            ),
            failures
        )
    }

    @Test
    fun failedSecretFields_ignoresPlaintextEmptyAndDecryptableColumns() {
        assertEquals(
            emptySet<ProviderSecretField>(),
            failedSecretFields(
                apiKey = "",
                apiKeys = validCiphertext,
                proxyPassword = "legacy-plaintext",
                customHeaders = null,
                scriptParams = validCiphertext,
                cipher = TestCipher
            )
        )
    }

    @Test
    fun resolveSecretColumn_preservesOldCiphertextWhenIncomingEmpty() {
        assertEquals(
            brokenCiphertext,
            resolveSecretColumn(brokenCiphertext, incomingPlain = "", cipher = TestCipher)
        )
    }

    @Test
    fun resolveSecretColumn_replacesWithNewValueWhenReentered() {
        val resolved = resolveSecretColumn(brokenCiphertext, incomingPlain = "new-key", cipher = TestCipher)

        assertEquals(TestCipher.encryptString("new-key"), resolved)
        assertNull(TestCipher.decryptStringOrNull(brokenCiphertext))
        assertEquals("new-key", TestCipher.decryptStringOrNull(resolved))
    }

    @Test
    fun resolveSecretColumn_doesNotPreserveReadableOrPlaintextOldValueOnEmpty() {
        assertEquals("", resolveSecretColumn(validCiphertext, incomingPlain = "", cipher = TestCipher))
        assertEquals("", resolveSecretColumn("legacy-plaintext", incomingPlain = "", cipher = TestCipher))
        assertEquals("", resolveSecretColumn(null, incomingPlain = "", cipher = TestCipher))
    }
}
