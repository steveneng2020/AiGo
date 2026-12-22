package com.aicode.feature.schedule.di

import com.aicode.feature.agent.domain.session.ScheduledSessionHoldPort
import com.aicode.feature.schedule.selfdev.SelfDevScheduledSessionHold
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** 把 schedule 的会话保持实现按 agent 定义的端口暴露。 */
@Module
@InstallIn(SingletonComponent::class)
abstract class SchedulePortsModule {

    @Binds
    abstract fun bindScheduledSessionHold(impl: SelfDevScheduledSessionHold): ScheduledSessionHoldPort
}