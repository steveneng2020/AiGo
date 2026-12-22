package com.aicode.feature.agent.di

import com.aicode.feature.agent.domain.session.ScheduledTaskAgentPort
import com.aicode.feature.agent.presentation.run.ScheduledTaskAgentAdapter
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** 把 schedule 的 agent 运行端口绑定到 presentation 适配器。 */
@Module
@InstallIn(SingletonComponent::class)
abstract class ScheduledTaskPortsModule {

    @Binds
    abstract fun bindScheduledTaskAgentPort(impl: ScheduledTaskAgentAdapter): ScheduledTaskAgentPort
}