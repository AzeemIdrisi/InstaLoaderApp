package com.alphacorp.instaloader.downloadservice

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.annotation.RequiresApi
import androidx.core.app.ServiceCompat
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** Keeps the process alive while the queue runs on Android 13 and below. */
@AndroidEntryPoint
class QueueForegroundService : Service() {

    @Inject lateinit var worker: QueueWorker
    @Inject lateinit var runner: QueueRunner
    @Inject lateinit var gate: WorkerGate
    @Inject lateinit var reporter: ProgressReporter
    @Inject lateinit var notifications: DownloadNotifications
    @Inject lateinit var log: DownloadLog

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null
    private var observing: Job? = null
    private var lastStartId = 0

    override fun onCreate() {
        super.onCreate()
        wakeLock = getSystemService(PowerManager::class.java)
            ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG)
            ?.apply { setReferenceCounted(false) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        if (!enterForeground()) {
            if (!worker.isRunning) {
                gate.hostStopped()
                stopSelfResult(startId)
            }
            return START_NOT_STICKY
        }
        observe()
        // Held for as long as the queue runs, including between jobs and while one is prepared.
        acquireWakeLock()
        worker.start(this) { stopIfIdle() }
        return START_NOT_STICKY
    }

    /** Android 15 stops data sync services after six hours; the running job becomes resumable. */
    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    override fun onTimeout(startId: Int, fgsType: Int) {
        log.warn("The download service reached Android's time limit")
        worker.stop(this, StopMode.FINAL)
        stopIfIdle()
    }

    override fun onDestroy() {
        worker.stop(this, StopMode.REQUEUE)
        scope.cancel()
        releaseWakeLock()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun enterForeground(): Boolean = try {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(this, DownloadNotifications.PROGRESS_ID, notifications.progress(null, 0), type)
        true
    } catch (e: RuntimeException) {
        log.warn("Android refused to run the download service in the foreground", e)
        false
    }

    private fun observe() {
        if (observing?.isActive == true) return
        observing = scope.launch {
            launch { reporter.report() }
            // Waiting for a connection can take hours; the phone may sleep meanwhile.
            combine(runner.active, runner.waitingForNetwork) { _, waiting -> waiting }.collect { waiting ->
                if (waiting) releaseWakeLock() else acquireWakeLock()
            }
        }
    }

    /** Called on the main thread. A newer start command keeps the service alive. */
    private fun stopIfIdle() {
        if (worker.isRunning) return
        // First, or a last update would bring the notification back after it was removed.
        observing?.cancel()
        releaseWakeLock()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelfResult(lastStartId)
    }

    private fun acquireWakeLock() {
        try {
            wakeLock?.acquire(WAKE_LOCK_TIMEOUT_MS)
        } catch (e: RuntimeException) {
            log.warn("Could not keep the device awake", e)
        }
    }

    private fun releaseWakeLock() {
        try {
            wakeLock?.takeIf { it.isHeld }?.release()
        } catch (e: RuntimeException) {
            log.warn("Could not release the wake lock", e)
        }
    }

    private companion object {
        const val WAKE_LOCK_TAG = "InstaLoader:download"

        // Per job, renewed when the next one starts. A safety net if release is ever missed.
        const val WAKE_LOCK_TIMEOUT_MS = 6L * 60 * 60 * 1000
    }
}
