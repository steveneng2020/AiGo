package com.aicode.feature.settings.data.repository

import com.aicode.core.security.SecretCipher
import com.aicode.feature.agent.domain.repository.ProviderSecretField

/** 密文列（`AICODEENC1:` 前缀）解不出来时才算失败；旧明文与空值按正常情况处理。 */
internal fun isSecretDecryptFailure(stored: String?, cipher: SecretCipher): Boolean =
    stored != null && cipher.isEncryptedString(stored) && cipher.decryptStringOrNull(stored) == null

internal fun failedSecretFields(
    apiKey: String?,
    apiKeys: String?,
    proxyPassword: String?,
    customHeaders: String?,
    scriptParams: String?,
    cipher: SecretCipher
): Set<ProviderSecretField> = buildSet {
    if (isSecretDecryptFailure(apiKey, cipher)) add(ProviderSecretField.API_KEY)
    if (isSecretDecryptFailure(apiKeys, cipher)) add(ProviderSecretField.API_KEYS)
    if (isSecretDecryptFailure(proxyPassword, cipher)) add(ProviderSecretField.PROXY_PASSWORD)
    if (isSecretDecryptFailure(customHeaders, cipher)) add(ProviderSecretField.CUSTOM_HEADERS)
    if (isSecretDecryptFailure(scriptParams, cipher)) add(ProviderSecretField.SCRIPT_PARAMS)
}

/**
 * 生成待落库的密文列：
 * - 原列是密文且解不出来、新值为空 → 保留原列，避免设置页以空值整行回写时静默清掉旧密文；
 * - 其余情况按新值加密（空值 `encryptString("")` 仍是空串）。
 */
internal fun resolveSecretColumn(stored: String?, incomingPlain: String, cipher: SecretCipher): String {
    if (incomingPlain.isEmpty() && isSecretDecryptFailure(stored, cipher)) return stored!!
    return cipher.encryptString(incomingPlain)
}
