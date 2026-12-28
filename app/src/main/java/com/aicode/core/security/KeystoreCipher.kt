package com.aicode.core.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.aicode.core.util.FileLogger
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 敏感数据的对称加密：密钥存放在 Android Keystore（不可导出，有 TEE 时受硬件保护），
 * 数据用 AES-256-GCM 加密。用于私钥文件与数据库里的密码/API Key 等字段。
 *
 * 密钥与设备绑定：清除应用数据、换机直拷数据目录后密文不可解，属预期代价；
 * 跨设备迁移走备份（备份导出为明文、导入时按新设备密钥重新加密）。
 *
 * 明文兼容：解密入口对非密文输入原样返回，便于旧明文数据的平滑迁移。
 */
object KeystoreCipher : SecretCipher {
    private const val TAG = "KeystoreCipher"
    private const val PROVIDER = "AndroidKeyStore"
    private const val ALIAS = "aicode_secret_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val IV_LEN = 12
    private const val DECRYPT_FAILURE_LOG_INTERVAL_MS = 5 * 60 * 1000L

    /** 字符串密文前缀；不含此前缀的值按旧明文处理。 */
    private const val STRING_PREFIX = "AICODEENC1:"

    /** 字节密文文件头；用于区分加密文件与旧明文文件。 */
    private val BYTE_MAGIC = "AICODEENC1\u0000".toByteArray(Charsets.US_ASCII)

    private val lock = Any()

    private fun secretKey(): SecretKey = synchronized(lock) {
        val keyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (keyStore.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey ?: run {
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
            generator.init(
                KeyGenParameterSpec.Builder(
                    ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            generator.generateKey()
        }
    }

    fun encryptBytes(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plain)
        return BYTE_MAGIC + iv + ciphertext
    }

    fun isEncryptedBytes(bytes: ByteArray): Boolean =
        bytes.size >= BYTE_MAGIC.size + IV_LEN && BYTE_MAGIC.indices.all { bytes[it] == BYTE_MAGIC[it] }

    /** 解密失败汇总节流：同一密钥不匹配会随每次读取重复出现，避免把日志刷满（2026-12-28）。 */
    private var lastDecryptFailureLogAt = 0L
    private var suppressedDecryptFailures = 0

    private fun logDecryptFailure(e: GeneralSecurityException) {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            if (now - lastDecryptFailureLogAt < DECRYPT_FAILURE_LOG_INTERVAL_MS) {
                suppressedDecryptFailures++
                return
            }
            val suppressed = suppressedDecryptFailures
            suppressedDecryptFailures = 0
            lastDecryptFailureLogAt = now
            FileLogger.w(
                TAG,
                "解密失败：密文与当前 Keystore 密钥不匹配或已损坏" +
                    if (suppressed > 0) "（此前 $suppressed 次同类失败已省略）" else "",
                e
            )
        }
    }

    fun decryptBytes(encrypted: ByteArray): ByteArray {
        require(isEncryptedBytes(encrypted)) { "不是加密数据" }
        val iv = encrypted.copyOfRange(BYTE_MAGIC.size, BYTE_MAGIC.size + IV_LEN)
        val ciphertext = encrypted.copyOfRange(BYTE_MAGIC.size + IV_LEN, encrypted.size)
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.doFinal(ciphertext)
        } catch (e: GeneralSecurityException) {
            // 密文与当前 Keystore 密钥不匹配（密钥丢失后按新密钥重建）或数据损坏。
            // 返回空值而非抛出，避免单个坏字段把整条读取 Flow 带崩。
            logDecryptFailure(e)
            ByteArray(0)
        }
    }

    override fun isEncryptedString(value: String?): Boolean = value != null && value.startsWith(STRING_PREFIX)

    /** 加密字符串；空串原样返回，避免把「未填写」变成非空密文。 */
    override fun encryptString(plain: String): String {
        if (plain.isEmpty()) return plain
        return STRING_PREFIX + Base64.getEncoder().encodeToString(encryptBytes(plain.toByteArray(Charsets.UTF_8)))
    }

    /** 解密字符串；非密文（旧明文）原样返回。 */
    override fun decryptString(value: String): String = decryptStringOrNull(value) ?: ""

    /**
     * 解密字符串并保留失败语义：非密文（旧明文）原样返回，空串返回空串；
     * AICODEENC1 密文解密失败或格式非法返回 null。
     */
    override fun decryptStringOrNull(value: String): String? {
        if (!isEncryptedString(value)) return value
        return try {
            val body = Base64.getDecoder().decode(value.removePrefix(STRING_PREFIX))
            val plain = String(decryptBytes(body), Charsets.UTF_8)
            // decryptBytes 失败返回空数组；空明文不会生成密文（encryptString 对空串原样返回）。
            plain.ifEmpty { null }
        } catch (e: IllegalArgumentException) {
            FileLogger.w(TAG, "解密失败：密文格式非法", e)
            null
        }
    }
}
