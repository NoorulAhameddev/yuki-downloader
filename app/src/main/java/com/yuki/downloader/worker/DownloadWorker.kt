package com.yuki.downloader.worker

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

object DownloadNotificationIds {
    private const val OFFSET_OPEN_PROGRESS = 0x1000_0000
    private const val OFFSET_CANCEL_PROGRESS = 0x2000_0000
    private const val OFFSET_OPEN_COMPLETE = 0x3000_0000
    private const val OFFSET_COMPLETE_NOTIFY = 5000
    private const val ID_MASK = 0x0FFF_FFFFL

    fun openProgressRequestCode(downloadId: Long): Int =
        OFFSET_OPEN_PROGRESS or (downloadId and ID_MASK).toInt()

    fun cancelRequestCode(downloadId: Long): Int =
        OFFSET_CANCEL_PROGRESS or (downloadId and ID_MASK).toInt()

    fun openCompleteRequestCode(downloadId: Long): Int =
        OFFSET_OPEN_COMPLETE or (downloadId and ID_MASK).toInt()

    fun completionNotificationId(downloadId: Long): Int =
        OFFSET_COMPLETE_NOTIFY + (downloadId and 0x00FF_FFFFL).toInt()
}

class BoundedLogBuffer(private val maxLines: Int = 20) {
    private val lock = Any()
    private val lines = ArrayDeque<String>(maxLines + 1)

    fun append(line: String) {
        if (line.isBlank()) return
        synchronized(lock) {
            if (lines.size >= maxLines) {
                lines.removeFirst()
            }
            lines.addLast(line)
        }
    }

    fun snapshot(): String = synchronized(lock) {
        lines.joinToString("\n")
    }
}

class QueueDrainCoordinator {
    private val lock = Any()
    private var draining = false
    private var rescheduleRequested = false

    /**
     * Marks a worker as actively draining the queue.
     * Returns false if another drain session is already flagged in-process.
     */
    fun beginDrain(): Boolean = synchronized(lock) {
        if (draining) {
            rescheduleRequested = true
            false
        } else {
            draining = true
            rescheduleRequested = false
            true
        }
    }

    /**
     * Called when new work is inserted into Room.
     * Returns ExistingWorkPolicy.KEEP if an active drain loop will re-check the queue,
     * or ExistingWorkPolicy.APPEND_OR_REPLACE so WorkManager will never drop the request.
     */
    fun onWorkEnqueued(): ExistingWorkPolicy = synchronized(lock) {
        if (draining) {
            rescheduleRequested = true
            ExistingWorkPolicy.KEEP
        } else {
            ExistingWorkPolicy.APPEND_OR_REPLACE
        }
    }

    /**
     * Called when getNextQueued() returns null.
     * Returns true if new work arrived while draining and the loop should re-check Room.
     */
    fun shouldContinueAfterEmpty(): Boolean = synchronized(lock) {
        if (rescheduleRequested) {
            rescheduleRequested = false
            true
        } else {
            draining = false
            false
        }
    }

    fun endDrain() = synchronized(lock) {
        draining = false
    }

    fun isDraining(): Boolean = synchronized(lock) { draining }
}

data class ReconcileResult(
    val hasActiveWorker: Boolean,
    val resetRunningCount: Int,
    val deletedOrphanDirs: Int,
    val enqueued: Boolean
)

enum class DownloadOutcome {
    COMPLETED,
    CANCELED,
    PREEMPTED,
    FAILED_RETRYABLE,
    FAILED_PERMANENT
}

object DownloadQueueHelpers {
    fun selectOrphanWorkDirs(workRoot: File, activeIds: Set<Long>): List<File> {
        val children = workRoot.listFiles() ?: return emptyList()
        return children.filter { dir ->
            val id = dir.name.toLongOrNull() ?: return@filter false
            id !in activeIds
        }
    }

    fun isTransientNetworkError(error: Throwable): Boolean {
        if (error is UnknownHostException ||
            error is SocketTimeoutException ||
            error is ConnectException
        ) {
            return true
        }
        val msg = error.message?.lowercase().orEmpty()
        return error is IOException && (
            msg.contains("timeout") ||
                msg.contains("timed out") ||
                msg.contains("connection reset") ||
                msg.contains("connection aborted") ||
                msg.contains("network is unreachable") ||
                msg.contains("temporary failure")
            ) ||
            msg.contains("unable to resolve host") ||
            msg.contains("temporary failure in name resolution") ||
            msg.contains("connection reset by peer") ||
            msg.contains("failed to connect") ||
            msg.contains("socket timeout") ||
            msg.contains("network is unreachable") ||
            msg.contains("http error 503") ||
            msg.contains("http error 502") ||
            msg.contains("http error 429")
    }
}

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
        DownloadWorker.markCancelRequested(downloadId)
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val updated = YukiDatabase.getInstance(appContext)
                    .downloadDao()
                    .markCanceledIfActive(downloadId)
                if (updated > 0) {
                    YukiEngine.cancelProcess(DownloadWorker.processIdFor(downloadId))
                    DownloadWorker.workDirFor(appContext, downloadId).deleteRecursively()
                }
            } catch (t: Throwable) {
                Log.w("CancelDownloadReceiver", "Failed to cancel download $downloadId", t)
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
    private val settingsStore = YukiSettingsStore.getInstance(appContext)
    private val notificationManager =
        appContext.getSystemService(NotificationManager::class.java)

    private data class ProgressSnapshot(
        val progress: Float,
        val etaSeconds: Long,
        val statusLine: String,
        val logTail: String
    )

    override suspend fun doWork(): Result {
        DownloadNotifications.ensureChannels(applicationContext)

        return executionMutex.withLock {
            drainCoordinator.beginDrain()
            var shouldRetry = false
            try {
                dao.resetInterruptedRunning()

                while (!isStopped) {
                    val next = dao.getNextQueued()
                    if (next == null) {
                        if (drainCoordinator.shouldContinueAfterEmpty()) {
                            continue
                        }
                        break
                    }

                    val claimed = dao.claimForRun(next.id, "Starting download...")
                    if (claimed == 0) {
                        continue
                    }

                    when (processSingleDownload(next)) {
                        DownloadOutcome.PREEMPTED,
                        DownloadOutcome.FAILED_RETRYABLE -> {
                            shouldRetry = true
                            break
                        }
                        DownloadOutcome.COMPLETED,
                        DownloadOutcome.CANCELED,
                        DownloadOutcome.FAILED_PERMANENT -> Unit
                    }
                }

                if (shouldRetry || (isStopped && dao.countPending() > 0)) {
                    Result.retry()
                } else {
                    Result.success()
                }
            } catch (ce: CancellationException) {
                val hasPending = withContext(NonCancellable) {
                    runCatching { dao.countPending() > 0 }.getOrDefault(false)
                }
                if (hasPending) {
                    Result.retry()
                } else {
                    throw ce
                }
            } finally {
                drainCoordinator.endDrain()
            }
        }
    }

    private suspend fun processSingleDownload(item: DownloadEntity): DownloadOutcome {
        val processId = processIdFor(item.id)
        activeProcessIds[item.id] = processId
        val workDir = workDirFor(applicationContext, item.id)
        val logBuffer = BoundedLogBuffer(maxLines = 20)
        val cancelFlag = cancelFlags.computeIfAbsent(item.id) { AtomicBoolean(false) }

        fun shouldCancel(): Boolean = isStopped || cancelFlag.get()

        try {
            // If canceled between claimForRun and foreground promotion, exit immediately.
            val currentBeforeFg = dao.getById(item.id)
            if (currentBeforeFg?.status == DownloadStatus.CANCELED || cancelFlag.get()) {
                dao.markCanceledIfActive(item.id)
                workDir.deleteRecursively()
                return DownloadOutcome.CANCELED
            }
            if (isStopped) {
                dao.updateStatusIfActive(item.id, DownloadStatus.QUEUED, "Paused • Will resume")
                return DownloadOutcome.PREEMPTED
            }

            try {
                setForeground(buildForegroundInfo(item.id, item.title, 0f, "Starting..."))
            } catch (e: Exception) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    e is ForegroundServiceStartNotAllowedException
                ) {
                    Log.w(TAG, "Foreground service start not allowed for download ${item.id}", e)
                } else if (e is IllegalStateException) {
                    Log.w(TAG, "Could not promote worker to foreground for download ${item.id}", e)
                } else {
                    throw e
                }
            }

            // Re-check status after suspending setForeground() call (C2).
            val currentAfterFg = dao.getById(item.id)
            if (currentAfterFg?.status == DownloadStatus.CANCELED || cancelFlag.get()) {
                dao.markCanceledIfActive(item.id)
                workDir.deleteRecursively()
                return DownloadOutcome.CANCELED
            }
            if (isStopped || currentAfterFg?.status != DownloadStatus.RUNNING) {
                if (isStopped) {
                    dao.updateStatusIfActive(item.id, DownloadStatus.QUEUED, "Paused • Will resume")
                    return DownloadOutcome.PREEMPTED
                }
                return DownloadOutcome.CANCELED
            }

            val downloadedFile = coroutineScope {
                val progressChannel = Channel<ProgressSnapshot>(capacity = Channel.CONFLATED)
                var lastDbUpdateMs = 0L

                val progressJob = launch(Dispatchers.IO) {
                    for (snapshot in progressChannel) {
                        if (shouldCancel()) break
                        val updated = dao.updateProgressIfRunning(
                            id = item.id,
                            progress = snapshot.progress,
                            etaSeconds = snapshot.etaSeconds,
                            statusLine = snapshot.statusLine,
                            logTail = snapshot.logTail
                        )
                        if (updated > 0 && !shouldCancel()) {
                            notificationManager?.notify(
                                DownloadNotifications.FOREGROUND_NOTIFICATION_ID,
                                buildProgressNotification(
                                    item.id,
                                    item.title,
                                    snapshot.progress,
                                    snapshot.statusLine
                                )
                            )
                        }
                    }
                }

                try {
                    YukiEngine.downloadToTempDir(
                        context = applicationContext,
                        item = item,
                        settings = settingsStore.settings.value,
                        workDir = workDir,
                        processId = processId,
                        shouldCancel = ::shouldCancel
                    ) { progress, eta, line ->
                        logBuffer.append(line)
                        val now = System.currentTimeMillis()
                        if (now - lastDbUpdateMs >= 450L || progress >= 99.9f) {
                            lastDbUpdateMs = now
                            if (!shouldCancel()) {
                                val etaText = if (eta > 0) {
                                    " • ETA ${FormatParser.formatDuration(eta) ?: "${eta}s"}"
                                } else {
                                    ""
                                }
                                val statusLine = "${progress.toInt()}%$etaText"
                                progressChannel.trySend(
                                    ProgressSnapshot(
                                        progress = progress,
                                        etaSeconds = eta,
                                        statusLine = statusLine,
                                        logTail = logBuffer.snapshot()
                                    )
                                )
                            }
                        }
                    }
                } finally {
                    progressChannel.close()
                    progressJob.cancel()
                }
            }

            val currentAfterRun = dao.getById(item.id)
            if (currentAfterRun?.status == DownloadStatus.CANCELED || cancelFlag.get()) {
                dao.markCanceledIfActive(item.id)
                workDir.deleteRecursively()
                return DownloadOutcome.CANCELED
            }
            if (isStopped) {
                dao.updateStatusIfActive(item.id, DownloadStatus.QUEUED, "Paused • Will resume")
                return DownloadOutcome.PREEMPTED
            }

            notificationManager?.notify(
                DownloadNotifications.FOREGROUND_NOTIFICATION_ID,
                buildProgressNotification(
                    item.id,
                    item.title,
                    100f,
                    "Saving to Downloads/Yuki Downloader..."
                )
            )

            val exported = MediaStoreExporter.exportToDownloads(applicationContext, downloadedFile)

            // Conditional completion guard with rollback if canceled during export (C3).
            val completedRows = dao.markCompletedIfRunning(
                id = item.id,
                outputUri = exported.uri.toString(),
                displayPath = exported.displayPath,
                mimeType = exported.mimeType,
                fileSizeBytes = exported.sizeBytes
            )
            if (completedRows == 0) {
                runCatching {
                    applicationContext.contentResolver.delete(exported.uri, null, null)
                }.onFailure { err ->
                    Log.w(TAG, "Failed to roll back exported file for canceled download ${item.id}", err)
                }
                workDir.deleteRecursively()
                return DownloadOutcome.CANCELED
            }

            workDir.deleteRecursively()
            postCompletionNotification(item.id, item.title, exported.displayPath, failed = false)
            return DownloadOutcome.COMPLETED
        } catch (ce: CancellationException) {
            YukiEngine.cancelProcess(processId)
            return withContext(NonCancellable) {
                val current = dao.getById(item.id)
                if (current?.status == DownloadStatus.CANCELED || cancelFlag.get()) {
                    dao.markCanceledIfActive(item.id)
                    workDir.deleteRecursively()
                    DownloadOutcome.CANCELED
                } else {
                    dao.updateStatusIfActive(item.id, DownloadStatus.QUEUED, "Paused • Will resume")
                    DownloadOutcome.PREEMPTED
                }
            }
        } catch (t: Throwable) {
            val current = dao.getById(item.id)
            if (current?.status == DownloadStatus.CANCELED || cancelFlag.get()) {
                dao.markCanceledIfActive(item.id)
                workDir.deleteRecursively()
                return DownloadOutcome.CANCELED
            }
            if (isStopped) {
                dao.updateStatusIfActive(item.id, DownloadStatus.QUEUED, "Paused • Will resume")
                return DownloadOutcome.PREEMPTED
            }
            if (runAttemptCount < MAX_TRANSIENT_RETRIES &&
                DownloadQueueHelpers.isTransientNetworkError(t)
            ) {
                Log.w(TAG, "Transient error on download ${item.id}, scheduling retry (attempt $runAttemptCount)")
                dao.updateStatusIfActive(item.id, DownloadStatus.QUEUED, "Network issue • Retrying")
                return DownloadOutcome.FAILED_RETRYABLE
            }
            val msg = t.message?.take(300) ?: "Download failed"
            val logs = logBuffer.snapshot().ifBlank { msg }
            val failedRows = dao.markFailedIfRunning(item.id, msg, logs)
            if (failedRows > 0) {
                postCompletionNotification(item.id, item.title, msg, failed = true)
            }
            return DownloadOutcome.FAILED_PERMANENT
        } finally {
            activeProcessIds.remove(item.id)
            cancelFlags.remove(item.id)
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
            DownloadNotificationIds.openProgressRequestCode(downloadId),
            Intent(applicationContext, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val cancelIntent = PendingIntent.getBroadcast(
            applicationContext,
            DownloadNotificationIds.cancelRequestCode(downloadId),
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
            DownloadNotificationIds.openCompleteRequestCode(downloadId),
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
        notificationManager?.notify(
            DownloadNotificationIds.completionNotificationId(downloadId),
            notification
        )
    }

    companion object {
        private const val TAG = "DownloadWorker"
        private const val UNIQUE_WORK_NAME = "yuki_sequential_download_queue"
        private const val MAX_TRANSIENT_RETRIES = 3

        private val executionMutex = Mutex()
        internal val drainCoordinator = QueueDrainCoordinator()
        val activeProcessIds = ConcurrentHashMap<Long, String>()
        private val cancelFlags = ConcurrentHashMap<Long, AtomicBoolean>()

        fun processIdFor(downloadId: Long): String = "yuki_dl_$downloadId"

        fun workDirFor(context: Context, downloadId: Long): File =
            File(context.applicationContext.filesDir, "work/$downloadId")

        fun markCancelRequested(downloadId: Long) {
            cancelFlags.computeIfAbsent(downloadId) { AtomicBoolean(false) }.set(true)
        }

        fun clearCancelRequested(downloadId: Long) {
            cancelFlags.remove(downloadId)
        }

        fun enqueueQueueWorker(context: Context) {
            val policy = drainCoordinator.onWorkEnqueued()
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = OneTimeWorkRequestBuilder<DownloadWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                UNIQUE_WORK_NAME,
                policy,
                request
            )
        }

        suspend fun reconcileQueue(context: Context): ReconcileResult {
            if (!executionMutex.tryLock()) {
                return ReconcileResult(
                    hasActiveWorker = true,
                    resetRunningCount = 0,
                    deletedOrphanDirs = 0,
                    enqueued = false
                )
            }
            try {
                if (drainCoordinator.isDraining()) {
                    return ReconcileResult(
                        hasActiveWorker = true,
                        resetRunningCount = 0,
                        deletedOrphanDirs = 0,
                        enqueued = false
                    )
                }

                val appContext = context.applicationContext
                val dao = YukiDatabase.getInstance(appContext).downloadDao()
                val workManager = WorkManager.getInstance(appContext)
                val workInfos = runCatching {
                    workManager.getWorkInfosForUniqueWork(UNIQUE_WORK_NAME).get()
                }.getOrElse { err ->
                    Log.w(TAG, "Unable to query WorkManager state during reconciliation", err)
                    emptyList()
                }

                val hasActiveWorker = workInfos.any {
                    it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED
                }
                if (hasActiveWorker) {
                    return ReconcileResult(
                        hasActiveWorker = true,
                        resetRunningCount = 0,
                        deletedOrphanDirs = 0,
                        enqueued = false
                    )
                }

                val resetCount = dao.resetInterruptedRunning()
                val activeIds = dao.getActiveIds().toSet()
                val workRoot = File(appContext.filesDir, "work")
                var deletedCount = 0
                for (orphan in DownloadQueueHelpers.selectOrphanWorkDirs(workRoot, activeIds)) {
                    if (orphan.deleteRecursively()) {
                        deletedCount++
                    }
                }

                val shouldEnqueue = dao.countPending() > 0
                if (shouldEnqueue) {
                    enqueueQueueWorker(appContext)
                }

                return ReconcileResult(
                    hasActiveWorker = false,
                    resetRunningCount = resetCount,
                    deletedOrphanDirs = deletedCount,
                    enqueued = shouldEnqueue
                )
            } finally {
                executionMutex.unlock()
            }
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
    ): Boolean {
        val inserted = enqueueMutex.withLock {
            if (dao.existsActiveDuplicate(url, format, formatSelector)) {
                return@withLock false
            }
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
            true
        }
        if (inserted) {
            DownloadWorker.enqueueQueueWorker(context)
        }
        return inserted
    }

    suspend fun enqueueBatch(items: List<DownloadEntity>): Int {
        if (items.isEmpty()) return 0
        val insertedCount = enqueueMutex.withLock {
            val seenKeys = mutableSetOf<Triple<String, DownloadFormat, String>>()
            val uniqueItems = items.filter { item ->
                val key = Triple(item.url, item.format, item.formatSelector)
                seenKeys.add(key) && !dao.existsActiveDuplicate(item.url, item.format, item.formatSelector)
            }
            if (uniqueItems.isEmpty()) {
                return@withLock 0
            }
            dao.insertAll(uniqueItems)
            uniqueItems.size
        }
        if (insertedCount > 0) {
            DownloadWorker.enqueueQueueWorker(context)
        }
        return insertedCount
    }

    suspend fun cancelOrRemove(item: DownloadEntity) {
        when (item.status) {
            DownloadStatus.RUNNING,
            DownloadStatus.QUEUED -> {
                DownloadWorker.markCancelRequested(item.id)
                val updated = dao.markCanceledIfActive(item.id)
                if (updated > 0) {
                    YukiEngine.cancelProcess(DownloadWorker.processIdFor(item.id))
                    DownloadWorker.workDirFor(context, item.id).deleteRecursively()
                }
            }
            else -> {
                dao.deleteById(item.id)
                DownloadWorker.workDirFor(context, item.id).deleteRecursively()
            }
        }
    }

    suspend fun retry(item: DownloadEntity): Boolean {
        DownloadWorker.clearCancelRequested(item.id)
        val requeued = dao.requeueIfRetryable(item.id)
        if (requeued > 0) {
            DownloadWorker.enqueueQueueWorker(context)
            return true
        }
        return false
    }

    companion object {
        private val enqueueMutex = Mutex()
    }
}
