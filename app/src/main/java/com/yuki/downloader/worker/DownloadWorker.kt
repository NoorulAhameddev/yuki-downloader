package com.yuki.downloader.worker

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.yuki.downloader.MainActivity
import com.yuki.downloader.data.DownloadEntity
import com.yuki.downloader.data.DownloadFormat
import com.yuki.downloader.data.DownloadStatus
import com.yuki.downloader.data.YukiDatabase
import com.yuki.downloader.data.YukiSettingsStore
import com.yuki.downloader.engine.FormatParser
import com.yuki.downloader.engine.MediaStoreExporter
import com.yuki.downloader.engine.YukiEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap

object DownloadNotifications {
    const val CHANNEL_PROGRESS = "yuki_downloads_progress"
    const val CHANNEL_COMPLETE = "yuki_downloads_complete"
    const val FOREGROUND_NOTIFICATION_ID = 4100

    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_PROGRESS) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_PROGRESS,
                    "Active Downloads",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Ongoing Yuki Downloader progress notifications"
                    setShowBadge(false)
                }
            )
        }
        if (manager.getNotificationChannel(CHANNEL_COMPLETE) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_COMPLETE,
                    "Completed Downloads",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Notifications when downloads finish or fail"
                }
            )
        }
    }
}

class CancelDownloadReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val downloadId = intent.getLongExtra(EXTRA_DOWNLOAD_ID, -1L)
        if (downloadId <= 0L) return

        val pendingResult = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                YukiDatabase.getInstance(appContext).downloadDao().markCanceled(downloadId)
                YukiEngine.cancelProcess(DownloadWorker.processIdFor(downloadId))
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val EXTRA_DOWNLOAD_ID = "extra_download_id"
    }
}

class DownloadWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    private val dao = YukiDatabase.getInstance(appContext).downloadDao()
    private val settingsStore = YukiSettingsStore(appContext)
    private val notificationManager =
        appContext.getSystemService(NotificationManager::class.java)

    override suspend fun doWork(): Result {
        DownloadNotifications.ensureChannels(applicationContext)
        dao.resetInterruptedRunning()

        while (!isStopped) {
            val next = dao.getNextQueued() ?: break
            processSingleDownload(next)
        }

        return Result.success()
    }

    private suspend fun processSingleDownload(item: DownloadEntity) {
        val processId = processIdFor(item.id)
        activeProcessIds[item.id] = processId
        val workDir = File(applicationContext.filesDir, "work/${item.id}")
        val logBuffer = ArrayDeque<String>(25)
        var lastDbUpdateMs = 0L

        try {
            dao.updateStatus(item.id, DownloadStatus.RUNNING, "Starting download...")
            setForeground(buildForegroundInfo(item.id, item.title, 0f, "Starting..."))

            val downloadedFile = YukiEngine.downloadToTempDir(
                context = applicationContext,
                item = item,
                settings = settingsStore.settings.value,
                workDir = workDir,
                processId = processId
            ) { progress, eta, line ->
                if (line.isNotBlank()) {
                    if (logBuffer.size >= 20) logBuffer.removeFirst()
                    logBuffer.addLast(line)
                }
                val now = System.currentTimeMillis()
                if (now - lastDbUpdateMs >= 450L || progress >= 99.9f) {
                    lastDbUpdateMs = now
                    val etaText = if (eta > 0) " • ETA ${FormatParser.formatDuration(eta) ?: "${eta}s"}" else ""
                    val statusLine = "${progress.toInt()}%$etaText"
                    val logTail = logBuffer.joinToString("\n")
                    CoroutineScope(Dispatchers.IO).launch {
                        val current = dao.getById(item.id)
                        if (current?.status == DownloadStatus.RUNNING) {
                            dao.updateProgress(item.id, progress, eta, statusLine, logTail)
                        }
                    }
                    notificationManager?.notify(
                        DownloadNotifications.FOREGROUND_NOTIFICATION_ID,
                        buildProgressNotification(item.id, item.title, progress, statusLine)
                    )
                }
            }

            val currentAfterRun = dao.getById(item.id)
            if (currentAfterRun?.status == DownloadStatus.CANCELED || isStopped) {
                workDir.deleteRecursively()
                return
            }

            notificationManager?.notify(
                DownloadNotifications.FOREGROUND_NOTIFICATION_ID,
                buildProgressNotification(item.id, item.title, 100f, "Saving to Downloads/Yuki Downloader...")
            )

            val exported = MediaStoreExporter.exportToDownloads(applicationContext, downloadedFile)
            workDir.deleteRecursively()

            dao.markCompleted(
                id = item.id,
                outputUri = exported.uri.toString(),
                displayPath = exported.displayPath,
                mimeType = exported.mimeType,
                fileSizeBytes = exported.sizeBytes
            )
            postCompletionNotification(item.id, item.title, exported.displayPath, failed = false)
        } catch (ce: CancellationException) {
            YukiEngine.cancelProcess(processId)
            val current = dao.getById(item.id)
            if (current?.status == DownloadStatus.CANCELED) {
                workDir.deleteRecursively()
            } else {
                dao.updateStatus(item.id, DownloadStatus.QUEUED, "Paused • Will resume")
            }
            throw ce
        } catch (t: Throwable) {
            val current = dao.getById(item.id)
            if (current?.status == DownloadStatus.CANCELED || isStopped) {
                dao.markCanceled(item.id)
                workDir.deleteRecursively()
            } else {
                val msg = t.message?.take(300) ?: "Download failed"
                val logs = logBuffer.joinToString("\n").ifBlank { msg }
                dao.markFailed(item.id, msg, logs)
                postCompletionNotification(item.id, item.title, msg, failed = true)
            }
        } finally {
            activeProcessIds.remove(item.id)
        }
    }

    private fun buildForegroundInfo(
        downloadId: Long,
        title: String,
        progress: Float,
        subtitle: String
    ): ForegroundInfo {
        val notification = buildProgressNotification(downloadId, title, progress, subtitle)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                DownloadNotifications.FOREGROUND_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(DownloadNotifications.FOREGROUND_NOTIFICATION_ID, notification)
        }
    }

    private fun buildProgressNotification(
        downloadId: Long,
        title: String,
        progress: Float,
        subtitle: String
    ): Notification {
        val openIntent = PendingIntent.getActivity(
            applicationContext,
            0,
            Intent(applicationContext, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val cancelIntent = PendingIntent.getBroadcast(
            applicationContext,
            downloadId.toInt(),
            Intent(applicationContext, CancelDownloadReceiver::class.java).apply {
                putExtra(CancelDownloadReceiver.EXTRA_DOWNLOAD_ID, downloadId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(applicationContext, DownloadNotifications.CHANNEL_PROGRESS)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, progress.toInt().coerceIn(0, 100), progress <= 0f)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", cancelIntent)
            .build()
    }

    private fun postCompletionNotification(
        downloadId: Long,
        title: String,
        message: String,
        failed: Boolean
    ) {
        val openIntent = PendingIntent.getActivity(
            applicationContext,
            downloadId.toInt(),
            Intent(applicationContext, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(applicationContext, DownloadNotifications.CHANNEL_COMPLETE)
            .setSmallIcon(
                if (failed) android.R.drawable.stat_notify_error else android.R.drawable.stat_sys_download_done
            )
            .setContentTitle(if (failed) "Failed: $title" else "Saved: $title")
            .setContentText(message)
            .setAutoCancel(true)
            .setContentIntent(openIntent)
            .build()
        notificationManager?.notify(5000 + downloadId.toInt(), notification)
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "yuki_sequential_download_queue"
        val activeProcessIds = ConcurrentHashMap<Long, String>()

        fun processIdFor(downloadId: Long): String = "yuki_dl_$downloadId"

        fun enqueueQueueWorker(context: Context) {
            val request = OneTimeWorkRequestBuilder<DownloadWorker>().build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                UNIQUE_WORK_NAME,
                ExistingWorkPolicy.KEEP,
                request
            )
        }
    }
}

class DownloadQueueManager(private val context: Context) {
    private val dao = YukiDatabase.getInstance(context).downloadDao()

    suspend fun enqueueSingle(
        url: String,
        title: String,
        uploader: String?,
        thumbnailUrl: String?,
        format: DownloadFormat,
        qualityLabel: String,
        formatSelector: String,
        audioBitrateKbps: Int?
    ) {
        dao.insert(
            DownloadEntity(
                url = url,
                title = title,
                uploader = uploader,
                thumbnailUrl = thumbnailUrl,
                format = format,
                qualityLabel = qualityLabel,
                formatSelector = formatSelector,
                audioBitrateKbps = audioBitrateKbps
            )
        )
        DownloadWorker.enqueueQueueWorker(context)
    }

    suspend fun enqueueBatch(items: List<DownloadEntity>) {
        if (items.isEmpty()) return
        dao.insertAll(items)
        DownloadWorker.enqueueQueueWorker(context)
    }

    suspend fun cancelOrRemove(item: DownloadEntity) {
        when (item.status) {
            DownloadStatus.RUNNING -> {
                dao.markCanceled(item.id)
                YukiEngine.cancelProcess(DownloadWorker.processIdFor(item.id))
            }
            DownloadStatus.QUEUED -> {
                dao.markCanceled(item.id)
            }
            else -> {
                dao.deleteById(item.id)
            }
        }
    }

    suspend fun retry(item: DownloadEntity) {
        dao.requeue(item.id)
        DownloadWorker.enqueueQueueWorker(context)
    }
}
