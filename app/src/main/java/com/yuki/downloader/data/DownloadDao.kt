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

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<DownloadEntity>): List<Long>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: DownloadEntity): Long

    @Query("UPDATE downloads SET status = :status, statusLine = :statusLine WHERE id = :id")
    suspend fun updateStatus(id: Long, status: DownloadStatus, statusLine: String)

    @Query("UPDATE downloads SET progress = :progress, etaSeconds = :etaSeconds, statusLine = :statusLine, logTail = :logTail WHERE id = :id")
    suspend fun updateProgress(
        id: Long,
        progress: Float,
        etaSeconds: Long,
        statusLine: String,
        logTail: String
    )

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
        WHERE id = :id
        """
    )
    suspend fun markCompleted(
        id: Long,
        outputUri: String,
        displayPath: String,
        mimeType: String,
        fileSizeBytes: Long,
        completedAt: Long = System.currentTimeMillis()
    )

    @Query("UPDATE downloads SET status = 'FAILED', statusLine = 'Failed', errorMessage = :error, logTail = :logTail WHERE id = :id")
    suspend fun markFailed(id: Long, error: String, logTail: String)

    @Query("UPDATE downloads SET status = 'CANCELED', statusLine = 'Canceled' WHERE id = :id")
    suspend fun markCanceled(id: Long)

    @Query("UPDATE downloads SET status = 'QUEUED', progress = 0.0, etaSeconds = -1, statusLine = 'Queued', errorMessage = NULL WHERE id = :id")
    suspend fun requeue(id: Long)

    @Query("UPDATE downloads SET status = 'QUEUED', statusLine = 'Resuming after restart' WHERE status = 'RUNNING'")
    suspend fun resetInterruptedRunning()

    @Query("DELETE FROM downloads WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM downloads WHERE status IN ('COMPLETED', 'FAILED', 'CANCELED')")
    suspend fun clearFinished()
}
