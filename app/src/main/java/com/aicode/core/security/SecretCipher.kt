package com.aicode.core.security

/**
 * 字符串加密接口；生产实现是 [KeystoreCipher]。
 *
 * JVM 单测没有 AndroidKeyStore，凭据文件的读写逻辑通过注入本接口在测试里替换实现。
 */
interface SecretCipher {
    fun isEncryptedString(value: String?): Boolean
    fun encryptString(plain: String): String
    fun decryptString(value: String): String

    /**
     * 解密字符串并保留失败语义：非密文原样返回、空串返回空串、
     * 密文解密失败或格式非法返回 null。
     */
    fun decryptStringOrNull(value: String): String?
}
