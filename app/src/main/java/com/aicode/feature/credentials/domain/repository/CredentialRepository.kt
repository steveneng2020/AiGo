package com.aicode.feature.credentials.domain.repository

import com.aicode.feature.credentials.domain.model.GitCredential
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** 凭据文件整体状态；区分「密文解不出来」与其它读取失败。 */
enum class CredentialStoreState {
    READABLE, DECRYPT_FAILED, UNREADABLE
}

class CredentialStoreUnreadableException(val state: CredentialStoreState) :
    IllegalStateException(
        when (state) {
            CredentialStoreState.DECRYPT_FAILED -> "凭据文件无法解密"
            CredentialStoreState.UNREADABLE -> "凭据文件无法读取"
            CredentialStoreState.READABLE -> "凭据文件可读"
        }
    )

/**
 * Git 凭据仓储。凭据按 [GitCredential.host] 匹配注入：push/pull 前解析当前 remote 的 host，
 * 调 [findForHost] 取对应账号的 token。
 */
interface CredentialRepository {
    /** 凭据文件是否可读写；旧密文不可解时为 [CredentialStoreState.DECRYPT_FAILED]。 */
    val storeState: StateFlow<CredentialStoreState>
        get() = MutableStateFlow(CredentialStoreState.READABLE)

    fun getAll(): Flow<List<GitCredential>>

    /** 优先默认凭据，无默认回退该 host 任意一条。供注入链路调用。 */
    suspend fun findForHost(host: String): GitCredential?

    suspend fun save(credential: GitCredential)

    suspend fun delete(id: String)

    /** 显式重置不可读的凭据文件（保留原文件备份），允许用户重新添加凭据。 */
    suspend fun resetUnreadableStore() {}
}
