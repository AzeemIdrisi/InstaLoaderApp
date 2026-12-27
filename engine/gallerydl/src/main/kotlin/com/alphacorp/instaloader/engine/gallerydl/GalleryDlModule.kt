package com.alphacorp.instaloader.engine.gallerydl

import com.alphacorp.instaloader.engine.api.DownloadEngine
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet

@Module
@InstallIn(SingletonComponent::class)
internal abstract class GalleryDlModule {
    @Binds
    @IntoSet
    abstract fun bindEngine(engine: GalleryDlEngine): DownloadEngine
}
