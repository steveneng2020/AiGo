package com.aicode.di

import com.aicode.feature.editor.data.EditorSettingsRepository
import com.aicode.feature.editor.data.lsp.LspChoiceRepository
import com.aicode.feature.editor.data.lsp.LspLocalRuntime
import com.aicode.feature.editor.domain.lsp.ContainerSettingsPort
import com.aicode.feature.editor.domain.lsp.EditorSettingsPort
import com.aicode.feature.editor.domain.lsp.LspChoiceStore
import com.aicode.feature.editor.domain.lsp.LspRuntimePort
import com.aicode.feature.settings.data.repository.ContainerSettingsRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * LSP 会话的端口绑定。
 *
 * 为什么单独一个模块（2026-12-08 审计 B 的问题 1.1）：
 * `LspSessionContext` 是 domain 层对象，原先直接持有 4 个 data 层具体类
 * （`LspLocalRuntime` / `LspChoiceRepository` / `EditorSettingsRepository` /
 * `ContainerSettingsRepository`）。抽成接口后由这里做绑定，domain 只认接口。
 *
 * 注意 `ContainerSettingsPort` 的实现跨 feature（settings/data）——
 * 这是本轮改动里唯一保留的跨 feature 依赖，但只依赖一个 `Flow`,
 * 比原先直接持有整个 Repository 已收敛很多。
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class LspPortsModule {

    @Binds
    @Singleton
    abstract fun bindLspRuntimePort(impl: LspLocalRuntime): LspRuntimePort

    @Binds
    @Singleton
    abstract fun bindLspChoiceStore(impl: LspChoiceRepository): LspChoiceStore

    @Binds
    @Singleton
    abstract fun bindEditorSettingsPort(impl: EditorSettingsRepository): EditorSettingsPort

    @Binds
    @Singleton
    abstract fun bindContainerSettingsPort(impl: ContainerSettingsRepository): ContainerSettingsPort
}