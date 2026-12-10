package com.aicode.di

import com.aicode.core.security.KeystoreCipher
import com.aicode.core.security.SecretCipher
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/** 字符串加密的生产绑定；JVM 单测直接构造测试用实现。 */
@Module
@InstallIn(SingletonComponent::class)
object SecretCipherModule {
    @Provides
    @Singleton
    fun provideSecretCipher(): SecretCipher = KeystoreCipher
}
