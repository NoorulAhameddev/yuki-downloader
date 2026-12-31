package com.yuki.downloader.data

enum class DownloadFormat(val label: String, val shortDesc: String) {
    MP4("MP4", "Video + Audio"),
    MP3("MP3", "Audio Extract"),
    ORIGINAL("Original", "Source Container")
}

enum class DownloadStatus {
    QUEUED,
    RUNNING,
    COMPLETED,
    FAILED,
    CANCELED
}

data class QualityOption(
    val id: String,
    val label: String,
    val detail: String,
    val formatSelector: String,
    val estimatedBytes: Long? = null,
    val height: Int? = null
)

data class PlaylistEntry(
    val id: String,
    val title: String,
    val url: String,
    val durationSeconds: Long? = null,
    val uploader: String? = null,
    val thumbnailUrl: String? = null
)

data class ProbedMedia(
    val sourceUrl: String,
    val isPlaylist: Boolean,
    val title: String,
    val uploader: String?,
    val durationSeconds: Long?,
    val thumbnailUrl: String?,
    val extractorName: String?,
    val mp4Options: List<QualityOption>,
    val mp3Options: List<QualityOption>,
    val originalOptions: List<QualityOption>,
    val playlistEntries: List<PlaylistEntry>
)

data class YukiSettings(
    val defaultFormat: DownloadFormat = DownloadFormat.MP4,
    val sponsorBlockEnabled: Boolean = false,
    val embedMetadata: Boolean = true,
    val customArgs: String = "",
    val ytDlpNightly: Boolean = false
)
