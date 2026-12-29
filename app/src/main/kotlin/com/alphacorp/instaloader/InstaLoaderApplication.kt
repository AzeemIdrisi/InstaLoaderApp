package com.alphacorp.instaloader

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.video.VideoFrameDecoder
import com.alphacorp.instaloader.core.common.ApplicationScope
import com.alphacorp.instaloader.core.data.session.V2LoginCleanup
import com.alphacorp.instaloader.downloadservice.DownloadServiceInitializer
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@HiltAndroidApp
class InstaLoaderApplication : Application(), SingletonImageLoader.Factory {

    @Inject lateinit var downloads: DownloadServiceInitializer
    @Inject lateinit var v2Login: V2LoginCleanup
    @Inject @ApplicationScope lateinit var scope: CoroutineScope

    override fun onCreate() {
        super.onCreate()
        downloads.initialize()
        scope.launch { v2Login.run() }
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components { add(VideoFrameDecoder.Factory()) }
            .build()
}
