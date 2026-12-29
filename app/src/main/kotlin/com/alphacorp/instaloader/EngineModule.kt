package com.alphacorp.instaloader

import com.alphacorp.instaloader.engine.api.DownloadEngine
import com.alphacorp.instaloader.engine.api.EngineRegistry
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object EngineModule {
    @Provides @Singleton
    fun registry(engines: Set<@JvmSuppressWildcards DownloadEngine>): EngineRegistry = EngineRegistry(engines)
}
