package com.alphacorp.instaloader

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.video.VideoFrameDecoder
import com.alphacorp.instaloader.downloadservice.DownloadServiceInitializer
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class InstaLoaderApplication : Application(), SingletonImageLoader.Factory {

    @Inject lateinit var downloads: DownloadServiceInitializer

    override fun onCreate() {
        super.onCreate()
        downloads.initialize()
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components { add(VideoFrameDecoder.Factory()) }
            .build()
}
