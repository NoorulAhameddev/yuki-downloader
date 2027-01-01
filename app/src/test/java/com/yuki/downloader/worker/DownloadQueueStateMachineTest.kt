package com.yuki.downloader.worker

import androidx.work.ExistingWorkPolicy
import com.yuki.downloader.data.DownloadEntity
import com.yuki.downloader.data.DownloadFormat
import com.yuki.downloader.data.DownloadStatus
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean

class DownloadQueueStateMachineTest {

    // -------------------------------------------------------------------------
    // Real QueueDrainCoordinator tests (Q1)
    // -------------------------------------------------------------------------

    @Test
    fun drainCoordinator_returnsAppendOrReplaceWhenIdle() {
        val coordinator = QueueDrainCoordinator()
        assertEquals(ExistingWorkPolicy.APPEND_OR_REPLACE, coordinator.onWorkEnqueued())
        assertFalse(coordinator.isDraining())
    }

    @Test
    fun drainCoordinator_concurrentEnqueueDuringDrainSignalsRecheckInsteadOfDropping() {
        val coordinator = QueueDrainCoordinator()
        assertTrue(coordinator.beginDrain())
        assertTrue(coordinator.isDraining())

        // Item arrives after getNextQueued() returned null, before worker exits.
        assertEquals(ExistingWorkPolicy.KEEP, coordinator.onWorkEnqueued())

        // First empty check MUST continue draining to pick up the new item.
        assertTrue(coordinator.shouldContinueAfterEmpty())
        assertTrue(coordinator.isDraining())

        // Second empty check with no new arrivals cleanly stops draining.
        assertFalse(coordinator.shouldContinueAfterEmpty())
        assertFalse(coordinator.isDraining())

        // Subsequent enqueue after drain ends uses APPEND_OR_REPLACE.
        assertEquals(ExistingWorkPolicy.APPEND_OR_REPLACE, coordinator.onWorkEnqueued())
    }

    @Test
    fun drainCoordinator_secondBeginDrainWhileActiveSetsReschedule() {
        val coordinator = QueueDrainCoordinator()
        assertTrue(coordinator.beginDrain())
        assertFalse(coordinator.beginDrain())
        assertTrue(coordinator.shouldContinueAfterEmpty())
        assertFalse(coordinator.shouldContinueAfterEmpty())
    }

    // -------------------------------------------------------------------------
    // Real DownloadQueueHelpers tests (Q2, C6, Q6)
    // -------------------------------------------------------------------------

    @Test
    fun selectOrphanWorkDirs_deletesOnlyInactiveNumericDirectories() {
        val root = Files.createTempDirectory("yuki_work_test").toFile()
        try {
            val activeRunning = File(root, "1").apply { mkdirs() }
            val activeQueued = File(root, "2").apply { mkdirs() }
            val orphanDone = File(root, "3").apply { mkdirs() }
            val orphanDeleted = File(root, "42").apply { mkdirs() }
            val nonNumeric = File(root, "tmp_cache").apply { mkdirs() }

            val orphans = DownloadQueueHelpers.selectOrphanWorkDirs(root, activeIds = setOf(1L, 2L))
            val orphanNames = orphans.map { it.name }.toSet()

            assertEquals(setOf("3", "42"), orphanNames)
            assertFalse(orphanNames.contains(activeRunning.name))
            assertFalse(orphanNames.contains(activeQueued.name))
            assertFalse(orphanNames.contains(nonNumeric.name))
            assertTrue(orphanDone.exists())
            assertTrue(orphanDeleted.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun isTransientNetworkError_classifiesRetryableVsPermanentErrors() {
        assertTrue(DownloadQueueHelpers.isTransientNetworkError(UnknownHostException("no host")))
        assertTrue(DownloadQueueHelpers.isTransientNetworkError(SocketTimeoutException("timeout")))
        assertTrue(DownloadQueueHelpers.isTransientNetworkError(ConnectException("refused")))
        assertTrue(DownloadQueueHelpers.isTransientNetworkError(IOException("Connection reset by peer")))
        assertTrue(DownloadQueueHelpers.isTransientNetworkError(IllegalStateException("HTTP Error 503: Service Unavailable")))
        assertTrue(DownloadQueueHelpers.isTransientNetworkError(IllegalStateException("HTTP Error 429: Too Many Requests")))

        assertFalse(DownloadQueueHelpers.isTransientNetworkError(IllegalArgumentException("Video unavailable")))
        assertFalse(DownloadQueueHelpers.isTransientNetworkError(IllegalStateException("Private video")))
        assertFalse(DownloadQueueHelpers.isTransientNetworkError(IllegalStateException("HTTP Error 404: Not Found")))
    }

    // -------------------------------------------------------------------------
    // Real BoundedLogBuffer concurrency tests (C5)
    // -------------------------------------------------------------------------

    @Test
    fun boundedLogBuffer_keepsOnlyLatestMaxLinesAndIgnoresBlanks() {
        val buffer = BoundedLogBuffer(maxLines = 3)
        buffer.append("")
        buffer.append("   ")
        buffer.append("line 1")
        buffer.append("line 2")
        buffer.append("line 3")
        buffer.append("line 4")

        assertEquals("line 2\nline 3\nline 4", buffer.snapshot())
    }

    @Test
    fun boundedLogBuffer_isSafeUnderConcurrentAppends() = runTest {
        val buffer = BoundedLogBuffer(maxLines = 20)
        val jobs = (1..8).map { worker ->
            async(Dispatchers.Default) {
                repeat(100) { i ->
                    buffer.append("w$worker-line$i")
                    buffer.snapshot()
                }
            }
        }
        jobs.awaitAll()
        val lines = buffer.snapshot().lines()
        assertEquals(20, lines.size)
        assertTrue(lines.all { it.startsWith("w") })
    }

    // -------------------------------------------------------------------------
    // Real DownloadNotificationIds tests (E9)
    // -------------------------------------------------------------------------

    @Test
    fun notificationIds_doNotCollideAcrossActionsOrLargeIds() {
        val id = 123L
        val openProgress = DownloadNotificationIds.openProgressRequestCode(id)
        val cancel = DownloadNotificationIds.cancelRequestCode(id)
        val openComplete = DownloadNotificationIds.openCompleteRequestCode(id)

        assertNotEquals(openProgress, cancel)
        assertNotEquals(openProgress, openComplete)
        assertNotEquals(cancel, openComplete)

        assertTrue(openProgress >= 0)
        assertTrue(cancel >= 0)
        assertTrue(openComplete >= 0)
        assertTrue(DownloadNotificationIds.completionNotificationId(id) >= 5000)

        val largeId = Long.MAX_VALUE
        assertTrue(DownloadNotificationIds.cancelRequestCode(largeId) >= 0)
        assertTrue(DownloadNotificationIds.completionNotificationId(largeId) >= 5000)
    }

    // -------------------------------------------------------------------------
    // Conditional DAO state-machine contract tests (C1, C2, C3, C4, Q5, Q7, Q8)
    // -------------------------------------------------------------------------

    private class FakeDownloadStore {
        private val rows = linkedMapOf<Long, DownloadEntity>()
        private var nextId = 1L

        @Synchronized
        fun insert(entity: DownloadEntity): Long {
            val id = nextId++
            rows[id] = entity.copy(id = id)
            return id
        }

        @Synchronized
        fun getById(id: Long): DownloadEntity? = rows[id]

        @Synchronized
        fun existsActiveDuplicate(url: String, format: DownloadFormat, selector: String): Boolean =
            rows.values.any {
                it.url == url &&
                    it.format == format &&
                    it.formatSelector == selector &&
                    (it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.RUNNING)
            }

        @Synchronized
        fun claimForRun(id: Long, statusLine: String): Int {
            val current = rows[id] ?: return 0
            if (current.status != DownloadStatus.QUEUED) return 0
            rows[id] = current.copy(status = DownloadStatus.RUNNING, statusLine = statusLine)
            return 1
        }

        @Synchronized
        fun updateStatusIfActive(id: Long, status: DownloadStatus, statusLine: String): Int {
            val current = rows[id] ?: return 0
            if (current.status != DownloadStatus.QUEUED && current.status != DownloadStatus.RUNNING) return 0
            rows[id] = current.copy(status = status, statusLine = statusLine)
            return 1
        }

        @Synchronized
        fun markCompletedIfRunning(
            id: Long,
            outputUri: String,
            displayPath: String,
            mimeType: String,
            fileSizeBytes: Long
        ): Int {
            val current = rows[id] ?: return 0
            if (current.status != DownloadStatus.RUNNING) return 0
            rows[id] = current.copy(
                status = DownloadStatus.COMPLETED,
                progress = 100f,
                etaSeconds = 0L,
                statusLine = "Saved to Downloads/Yuki Downloader",
                outputUri = outputUri,
                displayPath = displayPath,
                mimeType = mimeType,
                fileSizeBytes = fileSizeBytes,
                completedAt = 123456L,
                errorMessage = null
            )
            return 1
        }

        @Synchronized
        fun markCanceledIfActive(id: Long): Int {
            val current = rows[id] ?: return 0
            if (current.status != DownloadStatus.QUEUED && current.status != DownloadStatus.RUNNING) return 0
            rows[id] = current.copy(status = DownloadStatus.CANCELED, statusLine = "Canceled")
            return 1
        }

        @Synchronized
        fun requeueIfRetryable(id: Long): Int {
            val current = rows[id] ?: return 0
            if (current.status != DownloadStatus.FAILED && current.status != DownloadStatus.CANCELED) return 0
            rows[id] = current.copy(
                status = DownloadStatus.QUEUED,
                progress = 0f,
                etaSeconds = -1L,
                statusLine = "Queued",
                errorMessage = null,
                outputUri = null,
                displayPath = null,
                mimeType = null,
                fileSizeBytes = null,
                completedAt = null,
                logTail = ""
            )
            return 1
        }

        @Synchronized
        fun resetInterruptedRunning(): Int {
            var count = 0
            for ((id, entity) in rows) {
                if (entity.status == DownloadStatus.RUNNING) {
                    rows[id] = entity.copy(
                        status = DownloadStatus.QUEUED,
                        statusLine = "Resuming after restart"
                    )
                    count++
                }
            }
            return count
        }

        @Synchronized
        fun activeIds(): Set<Long> = rows.values
            .filter { it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.RUNNING }
            .map { it.id }
            .toSet()
    }

    private fun sampleEntity(
        url: String = "https://youtube.com/watch?v=abc123",
        format: DownloadFormat = DownloadFormat.MP4,
        selector: String = "bestvideo+bestaudio/best",
        status: DownloadStatus = DownloadStatus.QUEUED
    ) = DownloadEntity(
        url = url,
        title = "Sample Video",
        format = format,
        qualityLabel = "1080p",
        formatSelector = selector,
        status = status
    )

    @Test
    fun conditionalTransitions_rejectInvalidStateChanges() {
        val store = FakeDownloadStore()
        val id = store.insert(sampleEntity())

        assertEquals(1, store.markCanceledIfActive(id))
        assertEquals(DownloadStatus.CANCELED, store.getById(id)?.status)

        // CANCELED -> RUNNING rejected (Q5, C1)
        assertEquals(0, store.claimForRun(id, "Starting..."))
        assertEquals(DownloadStatus.CANCELED, store.getById(id)?.status)

        // CANCELED -> COMPLETED rejected (C1, C3)
        assertEquals(0, store.markCompletedIfRunning(id, "content://1", "path", "video/mp4", 1024L))
        assertEquals(DownloadStatus.CANCELED, store.getById(id)?.status)

        // COMPLETED -> CANCELED rejected (C1)
        val id2 = store.insert(sampleEntity(url = "https://youtube.com/watch?v=xyz789"))
        assertEquals(1, store.claimForRun(id2, "Starting..."))
        assertEquals(1, store.markCompletedIfRunning(id2, "content://2", "path2", "video/mp4", 2048L))
        assertEquals(0, store.markCanceledIfActive(id2))
        assertEquals(DownloadStatus.COMPLETED, store.getById(id2)?.status)
    }

    @Test
    fun cancelBeforeExecute_preventsEngineLaunch() {
        val store = FakeDownloadStore()
        val id = store.insert(sampleEntity())
        val cancelFlag = AtomicBoolean(false)
        var engineExecuted = false

        assertEquals(1, store.claimForRun(id, "Starting..."))
        // User cancels during setForeground()/ensureInitialized() gap.
        cancelFlag.set(true)
        store.markCanceledIfActive(id)

        val shouldCancel = { cancelFlag.get() || store.getById(id)?.status != DownloadStatus.RUNNING }
        if (!shouldCancel()) {
            engineExecuted = true
        }

        assertFalse(engineExecuted)
        assertEquals(DownloadStatus.CANCELED, store.getById(id)?.status)
    }

    @Test
    fun cancelDuringExport_rollsBackExportedUriAndDoesNotMarkCompleted() {
        val store = FakeDownloadStore()
        val id = store.insert(sampleEntity())
        assertEquals(1, store.claimForRun(id, "Starting..."))

        // Export succeeds, but user canceled while copy was running.
        val exportedUri = "content://media/external/downloads/99"
        var rolledBackUri: String? = null
        var completionNotificationPosted = false

        assertEquals(1, store.markCanceledIfActive(id))

        val completedRows = store.markCompletedIfRunning(id, exportedUri, "Downloads/Yuki Downloader/v.mp4", "video/mp4", 4096L)
        if (completedRows == 0) {
            rolledBackUri = exportedUri
        } else {
            completionNotificationPosted = true
        }

        assertEquals(0, completedRows)
        assertEquals(exportedUri, rolledBackUri)
        assertFalse(completionNotificationPosted)
        assertEquals(DownloadStatus.CANCELED, store.getById(id)?.status)
    }

    @Test
    fun osPreemption_requeuesItemAndPreservesWorkDir() {
        val workRoot = Files.createTempDirectory("yuki_preempt_test").toFile()
        try {
            val store = FakeDownloadStore()
            val id = store.insert(sampleEntity())
            val workDir = File(workRoot, id.toString()).apply { mkdirs() }
            val partialFile = File(workDir, "video.part").apply { writeText("partial") }

            assertEquals(1, store.claimForRun(id, "Starting..."))
            val isStopped = true
            val current = store.getById(id)

            // Preemption: isStopped == true while DB status is NOT CANCELED.
            val outcome = if (current?.status == DownloadStatus.CANCELED) {
                workDir.deleteRecursively()
                DownloadOutcome.CANCELED
            } else if (isStopped) {
                store.updateStatusIfActive(id, DownloadStatus.QUEUED, "Paused • Will resume")
                DownloadOutcome.PREEMPTED
            } else {
                DownloadOutcome.COMPLETED
            }

            assertEquals(DownloadOutcome.PREEMPTED, outcome)
            assertEquals(DownloadStatus.QUEUED, store.getById(id)?.status)
            assertTrue(workDir.exists())
            assertTrue(partialFile.exists())
        } finally {
            workRoot.deleteRecursively()
        }
    }

    @Test
    fun startupRecovery_resetsRunningAndDeletesOnlyInactiveWorkDirs() {
        val workRoot = Files.createTempDirectory("yuki_recovery_test").toFile()
        try {
            val store = FakeDownloadStore()
            val runningId = store.insert(sampleEntity(url = "https://youtube.com/watch?v=r1"))
            val queuedId = store.insert(sampleEntity(url = "https://youtube.com/watch?v=q1"))
            val failedId = store.insert(sampleEntity(url = "https://youtube.com/watch?v=f1", status = DownloadStatus.FAILED))

            assertEquals(1, store.claimForRun(runningId, "Downloading..."))

            val runningDir = File(workRoot, "$runningId").apply { mkdirs() }
            val queuedDir = File(workRoot, "$queuedId").apply { mkdirs() }
            val failedDir = File(workRoot, "$failedId").apply { mkdirs() }

            val resetCount = store.resetInterruptedRunning()
            assertEquals(1, resetCount)
            assertEquals(DownloadStatus.QUEUED, store.getById(runningId)?.status)

            val orphans = DownloadQueueHelpers.selectOrphanWorkDirs(workRoot, store.activeIds())
            orphans.forEach { it.deleteRecursively() }

            assertTrue(runningDir.exists())
            assertTrue(queuedDir.exists())
            assertFalse(failedDir.exists())
        } finally {
            workRoot.deleteRecursively()
        }
    }

    @Test
    fun requeueIfRetryable_clearsStaleFieldsAndRejectsCompletedOrRunning() {
        val store = FakeDownloadStore()
        val failedId = store.insert(
            sampleEntity().copy(
                status = DownloadStatus.FAILED,
                progress = 42f,
                etaSeconds = 120L,
                errorMessage = "Network error",
                logTail = "old logs",
                outputUri = "content://stale",
                displayPath = "stale/path",
                mimeType = "video/mp4",
                fileSizeBytes = 999L,
                completedAt = 111L
            )
        )
        assertEquals(1, store.requeueIfRetryable(failedId))
        val requeued = store.getById(failedId)!!
        assertEquals(DownloadStatus.QUEUED, requeued.status)
        assertEquals(0f, requeued.progress, 0.001f)
        assertEquals(-1L, requeued.etaSeconds)
        assertEquals("", requeued.logTail)
        assertNull(requeued.errorMessage)
        assertNull(requeued.outputUri)
        assertNull(requeued.displayPath)
        assertNull(requeued.mimeType)
        assertNull(requeued.fileSizeBytes)
        assertNull(requeued.completedAt)

        val completedId = store.insert(sampleEntity(status = DownloadStatus.COMPLETED))
        assertEquals(0, store.requeueIfRetryable(completedId))
        assertEquals(DownloadStatus.COMPLETED, store.getById(completedId)?.status)
    }

    @Test
    fun existsActiveDuplicate_blocksDuplicateQueuedOrRunningOnly() {
        val store = FakeDownloadStore()
        val url = "https://youtube.com/watch?v=dup1"
        val selector = "bestvideo+bestaudio/best"

        assertFalse(store.existsActiveDuplicate(url, DownloadFormat.MP4, selector))
        val id = store.insert(sampleEntity(url = url, selector = selector))
        assertTrue(store.existsActiveDuplicate(url, DownloadFormat.MP4, selector))
        assertFalse(store.existsActiveDuplicate(url, DownloadFormat.MP3, selector))

        assertEquals(1, store.markCanceledIfActive(id))
        assertFalse(store.existsActiveDuplicate(url, DownloadFormat.MP4, selector))
    }

    @Test
    fun reconcileGuard_skipsResetWhenExecutionMutexHeldOrDraining() = runTest {
        val store = FakeDownloadStore()
        val runningId = store.insert(sampleEntity(url = "https://youtube.com/watch?v=active1"))
        assertEquals(1, store.claimForRun(runningId, "Downloading..."))

        val executionMutex = Mutex()
        val drainCoordinator = QueueDrainCoordinator()

        fun tryReconcile(): Boolean {
            if (!executionMutex.tryLock()) return false
            return try {
                if (drainCoordinator.isDraining()) {
                    false
                } else {
                    store.resetInterruptedRunning()
                    true
                }
            } finally {
                executionMutex.unlock()
            }
        }

        // Case 1: Worker holds executionMutex -> reconcile must skip reset.
        executionMutex.lock()
        try {
            assertFalse(tryReconcile())
            assertEquals(DownloadStatus.RUNNING, store.getById(runningId)?.status)
        } finally {
            executionMutex.unlock()
        }

        // Case 2: Drain coordinator reports active drain -> reconcile must skip reset.
        assertTrue(drainCoordinator.beginDrain())
        assertFalse(tryReconcile())
        assertEquals(DownloadStatus.RUNNING, store.getById(runningId)?.status)
        drainCoordinator.endDrain()

        // Case 3: Idle worker -> reconcile resets interrupted RUNNING row to QUEUED.
        assertTrue(tryReconcile())
        assertEquals(DownloadStatus.QUEUED, store.getById(runningId)?.status)
    }

    @Test
    fun enqueueSerialization_concurrentCallsInsertOnlyOneDuplicate() = runTest {
        val store = FakeDownloadStore()
        val enqueueMutex = Mutex()
        val url = "https://youtube.com/watch?v=concurrent1"
        val selector = "bestvideo+bestaudio/best"

        suspend fun enqueueSingleAtomic(): Boolean = enqueueMutex.withLock {
            if (store.existsActiveDuplicate(url, DownloadFormat.MP4, selector)) {
                return@withLock false
            }
            yield()
            store.insert(sampleEntity(url = url, selector = selector))
            true
        }

        val results = (1..8).map {
            async(Dispatchers.Default) { enqueueSingleAtomic() }
        }.awaitAll()

        assertEquals(1, results.count { it })
        assertEquals(7, results.count { !it })
        assertEquals(1, store.activeIds().size)
    }
}
