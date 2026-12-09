package com.aicode.feature.editor.domain.lsp

import com.aicode.core.lsp.LspServerSpec
import com.aicode.feature.agent.domain.container.ContainerProfile
import com.aicode.feature.editor.data.EditorSettings
import com.aicode.feature.workspace.domain.model.WorkspaceRef
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * LSP 会话对「本地运行时」的最小需求。
 *
 * 为什么需要这层接口（2026-12-08 审计 B 的问题 1.1）：
 * `LspSessionContext` 原先直接持有 `LspLocalRuntime` 这个具体类——它同时做
 * 进程管理、资产解包、容器准备，是 data 层的重实现。domain 直接依赖它意味着
 * 分层失效，也让单测只能靠 `mockk<LspLocalRuntime>(relaxed = true)` 绕开
 * （mock 具体类比 mock 接口脆弱：类一旦加 final 方法或改构造器，mock 就要跟着改）。
 *
 * 接口只覆盖 `LspSessionContext` 实际用到的成员，不是整个 `LspLocalRuntime`。
 * 这样实现类加新方法不会波及 domain。内置 ty 服务已由上游移除，server 选择只走插件声明。
 */
interface LspRuntimePort {
    interface InstallResult {
        val success: Boolean
        val message: String?
    }

    fun supports(profile: ContainerProfile): Boolean
    fun canPrepare(profile: ContainerProfile): Boolean
    fun isReady(profile: ContainerProfile): Boolean
    val maintenanceGeneration: StateFlow<Long>
    suspend fun prepareContainer(profile: ContainerProfile)
    suspend fun installServer(profile: ContainerProfile, spec: LspServerSpec): InstallResult

    /**
     * 启动一个 LSP server 进程。
     *
     * 返回 `java.lang.Process`——这是 JDK 类型，不是本项目的实现类，
     * 所以放进接口不破坏分层。调用方（`LspCoordinator`）需要它来读写
     * 子进程的 stdin/stdout。
     */
    suspend fun start(
        profile: ContainerProfile,
        projectPath: String,
        spec: LspServerSpec
    ): Process
}

/**
 * LSP 会话对「用户手动选择第三方 server」的持久化需求。
 *
 * 只暴露 3 个方法，实现仍是 `LspChoiceRepository`（data 层）。
 */
interface LspChoiceStore {
    suspend fun choiceFor(ref: WorkspaceRef, languageId: String): LspServerChoice?
    suspend fun saveChoice(ref: WorkspaceRef, languageId: String, spec: LspServerSpec)
    suspend fun clearChoice(ref: WorkspaceRef, languageId: String)
}

/**
 * LSP 会话对「编辑器设置」的读取需求。
 *
 * 注意：`EditorSettings` 这个数据类目前仍定义在 `editor/data/EditorSettingsRepository.kt`，
 * 所以本接口仍间接引用 data 层。彻底解耦需要把它移到 domain/model，
 * 但那会波及 9 个引用文件，与本轮（只抽实现类接口）的目标无关，留作后续。
 */
interface EditorSettingsPort {
    val settingsFlow: Flow<EditorSettings>
}

/**
 * LSP 会话对「容器配置」的读取需求。
 *
 * 实现是 `feature/settings/data/ContainerSettingsRepository`——跨 feature 依赖，
 * 但只依赖一个 Flow，影响面已收敛到最小。
 */
interface ContainerSettingsPort {
    val activeProfileFlow: Flow<ContainerProfile>
}