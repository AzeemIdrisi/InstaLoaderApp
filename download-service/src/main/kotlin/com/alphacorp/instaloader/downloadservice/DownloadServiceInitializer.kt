package com.alphacorp.instaloader.downloadservice

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.alphacorp.instaloader.core.common.ApplicationScope
import com.alphacorp.instaloader.core.data.SessionRepository
import com.alphacorp.instaloader.core.model.LoginState
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Call [initialize] once, on the main thread, from `Application.onCreate`. */
@Singleton
class DownloadServiceInitializer @Inject constructor(
    private val runner: QueueRunner,
    private val controller: DownloadController,
    private val sessions: SessionRepository,
    private val notifications: DownloadNotifications,
    @param:ApplicationScope private val scope: CoroutineScope,
    private val log: DownloadLog,
) {
    /**
     * Creates the notification channels, puts jobs a dead process left running back in the queue,
     * and starts waiting jobs whenever the app comes to the front. Android only lets the queue
     * start from there, so jobs it refused to start earlier get their next chance then.
     */
    fun initialize() {
        notifications.ensureChannels()
        scope.launch {
            try {
                runner.recoverOrphans()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn("Could not recover jobs from the last run", e)
            }
        }
        scope.launch {
            // A queue that was paused for an expired login goes on once there is a new one.
            sessions.loginState.collect { if (it is LoginState.LoggedIn) controller.kick() }
        }
        ProcessLifecycleOwner.get().lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) = controller.kick()
            },
        )
    }
}
