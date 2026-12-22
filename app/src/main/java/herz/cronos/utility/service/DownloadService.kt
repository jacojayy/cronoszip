package herz.cronos.utility.service

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import herz.cronos.utility.download.CronosDownloadManager
import herz.cronos.utility.download.DownloadState
import herz.cronos.utility.download.DownloadStatus
import herz.cronos.utility.download.DownloadTask
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** Keeps the process alive and shows progress while downloads are running. */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collectJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        DownloadNotifications.ensureChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        DownloadNotifications.ensureChannel(this)
        val initial = pickActive(CronosDownloadManager.state.value)
        val notification = DownloadNotifications.ongoing(this, initial)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                DownloadNotifications.PROGRESS_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            startForeground(DownloadNotifications.PROGRESS_ID, notification)
        }

        if (collectJob == null) {
            collectJob = scope.launch {
                CronosDownloadManager.state.collectLatest { state ->
                    val active = pickActive(state)
                    if (active == null && state.tasks.none { it.isActive }) {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    } else {
                        DownloadNotifications.update(applicationContext, active ?: return@collectLatest)
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        CronosDownloadManager.pauseAll()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(startId)
    }

    override fun onDestroy() {
        collectJob?.cancel()
        scope.cancel()
        CronosDownloadManager.onServiceDestroyed()
        super.onDestroy()
    }

    private fun pickActive(state: DownloadState): DownloadTask? =
        state.tasks.firstOrNull { it.status == DownloadStatus.Downloading }
            ?: state.tasks.firstOrNull { it.status == DownloadStatus.Queued }
}
