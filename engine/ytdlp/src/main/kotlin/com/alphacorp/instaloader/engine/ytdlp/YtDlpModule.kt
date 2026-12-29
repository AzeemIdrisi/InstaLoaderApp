package com.alphacorp.instaloader.engine.ytdlp

import com.alphacorp.instaloader.engine.api.DownloadEngine
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet

@Module
@InstallIn(SingletonComponent::class)
internal interface YtDlpModule {
    @Binds
    @IntoSet
    fun bindEngine(engine: YtDlpEngine): DownloadEngine
}
