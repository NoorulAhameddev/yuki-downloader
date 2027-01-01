package com.yuki.downloader.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadDao {
    @Query("SELECT * FROM downloads ORDER BY CASE WHEN status = 'RUNNING' THEN 0 WHEN status = 'QUEUED' THEN 1 ELSE 2 END, createdAt DESC")
    fun observeAll(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE status = 'QUEUED' ORDER BY createdAt ASC LIMIT 1")
    suspend fun getNextQueued(): DownloadEntity?

    @Query("SELECT * FROM downloads WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): DownloadEntity?

    @Query("SELECT COUNT(*) FROM downloads WHERE status IN ('QUEUED', 'RUNNING')")
    fun observePendingCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM downloads WHERE status IN ('QUEUED', 'RUNNING')")
    suspend fun countPending(): Int

    @Query("SELECT id FROM downloads WHERE status IN ('QUEUED', 'RUNNING')")
    suspend fun getActiveIds(): List<Long>

    @Query("SELECT id FROM downloads")
    suspend fun getAllIds(): List<Long>

    @Query(
        """
        SELECT EXISTS(
            SELECT 1 FROM downloads
            WHERE url = :url
              AND format = :format
              AND formatSelector = :formatSelector
              AND status IN ('QUEUED', 'RUNNING')
        )
        """
    )
    suspend fun existsActiveDuplicate(
        url: String,
        format: DownloadFormat,
        formatSelector: String
    ): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<DownloadEntity>): List<Long>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: DownloadEntity): Long

    @Query("UPDATE downloads SET status = 'RUNNING', statusLine = :statusLine WHERE id = :id AND status = 'QUEUED'")
    suspend fun claimForRun(id: Long, statusLine: String): Int

    @Query("UPDATE downloads SET status = :status, statusLine = :statusLine WHERE id = :id AND status IN ('QUEUED', 'RUNNING')")
    suspend fun updateStatusIfActive(id: Long, status: DownloadStatus, statusLine: String): Int

    @Query(
        """
        UPDATE downloads
        SET progress = :progress,
            etaSeconds = :etaSeconds,
            statusLine = :statusLine,
            logTail = :logTail
        WHERE id = :id AND status = 'RUNNING'
        """
    )
    suspend fun updateProgressIfRunning(
        id: Long,
        progress: Float,
        etaSeconds: Long,
        statusLine: String,
        logTail: String
    ): Int

    @Query(
        """
        UPDATE downloads
        SET status = 'COMPLETED',
            progress = 100.0,
            etaSeconds = 0,
            statusLine = 'Saved to Downloads/Yuki Downloader',
            outputUri = :outputUri,
            displayPath = :displayPath,
            mimeType = :mimeType,
            fileSizeBytes = :fileSizeBytes,
            completedAt = :completedAt,
            errorMessage = NULL
        WHERE id = :id AND status = 'RUNNING'
        """
    )
    suspend fun markCompletedIfRunning(
        id: Long,
        outputUri: String,
        displayPath: String,
        mimeType: String,
        fileSizeBytes: Long,
        completedAt: Long = System.currentTimeMillis()
    ): Int

    @Query(
        """
        UPDATE downloads
        SET status = 'FAILED',
            statusLine = 'Failed',
            errorMessage = :error,
            logTail = :logTail
        WHERE id = :id AND status = 'RUNNING'
        """
    )
    suspend fun markFailedIfRunning(id: Long, error: String, logTail: String): Int

    @Query(
        """
        UPDATE downloads
        SET status = 'CANCELED',
            statusLine = 'Canceled'
        WHERE id = :id AND status IN ('QUEUED', 'RUNNING')
        """
    )
    suspend fun markCanceledIfActive(id: Long): Int

    @Query(
        """
        UPDATE downloads
        SET status = 'QUEUED',
            progress = 0.0,
            etaSeconds = -1,
            statusLine = 'Queued',
            errorMessage = NULL,
            outputUri = NULL,
            displayPath = NULL,
            mimeType = NULL,
            fileSizeBytes = NULL,
            completedAt = NULL,
            logTail = ''
        WHERE id = :id AND status IN ('FAILED', 'CANCELED')
        """
    )
    suspend fun requeueIfRetryable(id: Long): Int

    @Query("UPDATE downloads SET status = 'QUEUED', statusLine = 'Resuming after restart' WHERE status = 'RUNNING'")
    suspend fun resetInterruptedRunning(): Int

    @Query("DELETE FROM downloads WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM downloads WHERE status IN ('COMPLETED', 'FAILED', 'CANCELED')")
    suspend fun clearFinished()
}
