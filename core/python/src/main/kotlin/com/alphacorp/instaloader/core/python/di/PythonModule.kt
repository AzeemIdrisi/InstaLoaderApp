package com.alphacorp.instaloader.core.python.di

import android.content.Context
import com.alphacorp.instaloader.core.python.ChaquopyEngineRunner
import com.alphacorp.instaloader.core.python.EngineUpdater
import com.alphacorp.instaloader.core.python.PythonEngineRunner
import com.alphacorp.instaloader.core.python.update.AndroidNetworkStatus
import com.alphacorp.instaloader.core.python.update.EngineHttpClient
import com.alphacorp.instaloader.core.python.update.EngineOverlayStore
import com.alphacorp.instaloader.core.python.update.NetworkStatus
import com.alphacorp.instaloader.core.python.update.PyPiEngineUpdater
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Singleton
import okhttp3.OkHttpClient

@Module
@InstallIn(SingletonComponent::class)
internal abstract class PythonModule {

    @Binds
    abstract fun engineRunner(implementation: ChaquopyEngineRunner): PythonEngineRunner

    @Binds
    abstract fun engineUpdater(implementation: PyPiEngineUpdater): EngineUpdater

    @Binds
    abstract fun networkStatus(implementation: AndroidNetworkStatus): NetworkStatus

    companion object {
        @Provides
        @Singleton
        fun overlayStore(@ApplicationContext context: Context): EngineOverlayStore =
            EngineOverlayStore(File(context.filesDir, "engines"))

        @Provides
        @Singleton
        @EngineHttpClient
        fun httpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            // A redirect must not lead from https to http.
            .followSslRedirects(false)
            .build()
    }
}
