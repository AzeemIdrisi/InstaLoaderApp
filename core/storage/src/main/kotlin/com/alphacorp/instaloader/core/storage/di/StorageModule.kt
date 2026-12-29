package com.alphacorp.instaloader.core.storage.di

import com.alphacorp.instaloader.core.storage.DownloadStorage
import com.alphacorp.instaloader.core.storage.MediaStoreDownloadStorage
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class StorageModule {
    @Binds
    @Singleton
    abstract fun downloadStorage(impl: MediaStoreDownloadStorage): DownloadStorage
}
