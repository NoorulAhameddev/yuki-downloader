package com.yuki.downloader.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "downloads",
    indices = [Index(value = ["status"])]
)
data class DownloadEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val url: String,
    val title: String,
    val uploader: String? = null,
    val thumbnailUrl: String? = null,
    val format: DownloadFormat,
    val qualityLabel: String,
    val formatSelector: String,
    val audioBitrateKbps: Int? = null,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val progress: Float = 0f,
    val etaSeconds: Long = -1L,
    val statusLine: String = "Queued",
    val logTail: String = "",
    val outputUri: String? = null,
    val displayPath: String? = null,
    val mimeType: String? = null,
    val fileSizeBytes: Long? = null,
    val errorMessage: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val completedAt: Long? = null
)
