package com.alphacorp.instaloader.downloadservice

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
internal abstract class DownloadServiceModule {
    @Binds abstract fun controller(impl: DefaultDownloadController): DownloadController
    @Binds abstract fun workStarter(impl: AndroidWorkStarter): WorkStarter
    @Binds abstract fun jobListener(impl: DownloadNotifications): JobListener
    @Binds abstract fun log(impl: LogcatDownloadLog): DownloadLog
}
