package com.yuki.downloader.engine

import com.yuki.downloader.data.PlaylistEntry
import com.yuki.downloader.data.ProbedMedia
import com.yuki.downloader.data.QualityOption
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

object FormatParser {
    private val json = Json { ignoreUnknownKeys = true }
    private val urlRegex = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)

    private val youtubeIdRegex = Regex("""^[A-Za-z0-9_-]{11}$""")
    private val safeYouTubeIdFallbackRegex = Regex("""^[A-Za-z0-9_-]+$""")
    private val controlCharRegex = Regex("""[\u0000-\u001F\u007F]""")

    fun extractFirstUrl(rawText: String?): String? {
        if (rawText.isNullOrBlank()) return null
        return urlRegex.find(rawText.trim())?.value?.trimEnd('.', ',', ')', ']')
    }

    fun normalizePlaylistEntryUrl(rawUrl: String?, id: String?, extractor: String?): String? {
        val isYouTube = extractor?.contains("youtube", ignoreCase = true) == true
        val trimmedUrl = rawUrl?.trim()?.takeIf { it.isNotBlank() }
        val trimmedId = id?.trim()?.takeIf { it.isNotBlank() }

        if (trimmedUrl != null) {
            if (trimmedUrl.startsWith("http://", ignoreCase = true) ||
                trimmedUrl.startsWith("https://", ignoreCase = true)
            ) {
                return trimmedUrl
            }
            if (isYouTube && (trimmedUrl.startsWith("/watch?") || trimmedUrl.startsWith("/shorts/"))) {
                return "https://www.youtube.com$trimmedUrl"
            }
            if (isYouTube && youtubeIdRegex.matches(trimmedUrl)) {
                return "https://www.youtube.com/watch?v=$trimmedUrl"
            }
        }

        if (isYouTube && trimmedId != null && safeYouTubeIdFallbackRegex.matches(trimmedId)) {
            return "https://www.youtube.com/watch?v=$trimmedId"
        }

        return null
    }

    fun parseSingleJson(rawJson: String, fallbackUrl: String): ProbedMedia {
        val root = json.parseToJsonElement(rawJson).jsonObject
        val type = root.str("_type")
        val entriesArray = root["entries"] as? JsonArray
        val isPlaylist = type == "playlist" || (entriesArray != null && entriesArray.isNotEmpty() && root["formats"] == null)

        val title = root.str("title") ?: if (isPlaylist) "Untitled Playlist" else "Untitled Media"
        val uploader = root.str("uploader") ?: root.str("channel") ?: root.str("uploader_id")
        val duration = root.long("duration")
        val extractor = root.str("extractor_key") ?: root.str("extractor")
        val thumbnail = extractBestThumbnail(root)

        if (isPlaylist) {
            val entries = entriesArray?.mapIndexedNotNull { idx, elem ->
                val obj = elem as? JsonObject ?: return@mapIndexedNotNull null
                val entryUrl = normalizePlaylistEntryUrl(obj.str("webpage_url"), null, extractor)
                    ?: normalizePlaylistEntryUrl(obj.str("url"), obj.str("id"), extractor)
                    ?: return@mapIndexedNotNull null
                val entryId = obj.str("id") ?: "entry_$idx"
                PlaylistEntry(
                    id = entryId,
                    title = obj.str("title") ?: "Video ${idx + 1}",
                    url = entryUrl,
                    durationSeconds = obj.long("duration"),
                    uploader = obj.str("uploader") ?: obj.str("channel") ?: uploader,
                    thumbnailUrl = extractBestThumbnail(obj) ?: thumbnail
                )
            }.orEmpty()

            return ProbedMedia(
                sourceUrl = root.str("webpage_url") ?: fallbackUrl,
                isPlaylist = true,
                title = title,
                uploader = uploader,
                durationSeconds = duration,
                thumbnailUrl = thumbnail ?: entries.firstOrNull()?.thumbnailUrl,
                extractorName = extractor,
                mp4Options = defaultPlaylistMp4Options(),
                mp3Options = defaultMp3Options(),
                originalOptions = defaultOriginalOptions(),
                playlistEntries = entries
            )
        }

        val formats = (root["formats"] as? JsonArray)
            ?.mapNotNull { it as? JsonObject }
            .orEmpty()

        return ProbedMedia(
            sourceUrl = root.str("webpage_url") ?: fallbackUrl,
            isPlaylist = false,
            title = title,
            uploader = uploader,
            durationSeconds = duration,
            thumbnailUrl = thumbnail,
            extractorName = extractor,
            mp4Options = buildMp4Options(formats, duration),
            mp3Options = defaultMp3Options(formats, duration),
            originalOptions = buildOriginalOptions(formats, duration),
            playlistEntries = emptyList()
        )
    }

    fun buildMp4Options(formats: List<JsonObject>, durationSeconds: Long? = null): List<QualityOption> {
        val audioStreams = formats.filter { f ->
            val vcodec = f.str("vcodec")
            val acodec = f.str("acodec")
            (vcodec == null || vcodec == "none") && acodec != null && acodec != "none"
        }
        val bestM4aAudioBytes = audioStreams
            .filter { it.str("ext").equals("m4a", ignoreCase = true) }
            .maxOfOrNull { it.approxBytes(durationSeconds) ?: 0L }
            ?.takeIf { it > 0L }
        val bestAudioBytes = bestM4aAudioBytes ?: audioStreams
            .maxOfOrNull { it.approxBytes(durationSeconds) ?: 0L }
            ?.takeIf { it > 0L }

        val videoStreams = formats.filter { f ->
            val vcodec = f.str("vcodec")
            val height = f.int("height") ?: 0
            vcodec != null && vcodec != "none" && height > 0
        }

        if (videoStreams.isEmpty()) {
            return defaultPlaylistMp4Options()
        }

        val heights = videoStreams
            .mapNotNull { it.int("height") }
            .distinct()
            .sortedDescending()

        val options = mutableListOf<QualityOption>()
        for (h in heights) {
            val candidates = videoStreams.filter { it.int("height") == h }
            val bestAtHeight = candidates
                .sortedWith(
                    compareByDescending<JsonObject> { it.str("ext") == "mp4" }
                        .thenByDescending { it.int("fps") ?: 0 }
                        .thenByDescending { it.double("tbr") ?: 0.0 }
                )
                .firstOrNull()

            val fps = bestAtHeight?.int("fps")?.takeIf { it > 30 }
            val vSize = bestAtHeight?.approxBytes(durationSeconds)
            val hasMuxedAudio = bestAtHeight?.str("acodec").let { it != null && it != "none" }
            val estSize = when {
                vSize == null -> null
                hasMuxedAudio -> vSize
                bestAudioBytes != null -> vSize + bestAudioBytes
                else -> vSize
            }

            val badge = when {
                h >= 2160 -> "4K"
                h >= 1440 -> "2K"
                h >= 1080 -> "Full HD"
                h >= 720 -> "HD"
                else -> "SD"
            }
            val fpsText = if (fps != null) " ${fps}fps" else ""
            val selector = "bestvideo[height<=$h][ext=mp4]+bestaudio[ext=m4a]/bestvideo[height<=$h]+bestaudio/best[height<=$h]/best"

            options += QualityOption(
                id = "mp4_$h",
                label = "${h}p$fpsText",
                detail = "$badge MP4",
                formatSelector = selector,
                estimatedBytes = estSize,
                height = h
            )
        }

        if (options.isEmpty()) {
            return defaultPlaylistMp4Options()
        }
        return options
    }

    fun buildOriginalOptions(formats: List<JsonObject>, durationSeconds: Long? = null): List<QualityOption> {
        val bestVideo = formats
            .filter { f ->
                val v = f.str("vcodec")
                v != null && v != "none"
            }
            .sortedWith(
                compareByDescending<JsonObject> { it.int("height") ?: 0 }
                    .thenByDescending { it.int("fps") ?: 0 }
                    .thenByDescending { it.double("tbr") ?: 0.0 }
            )
            .firstOrNull()

        val bestAudioBytes = formats
            .filter { f ->
                val v = f.str("vcodec")
                val a = f.str("acodec")
                (v == null || v == "none") && a != null && a != "none"
            }
            .maxOfOrNull { it.approxBytes(durationSeconds) ?: 0L }
            ?.takeIf { it > 0L }

        val bestVideoBytes = bestVideo?.approxBytes(durationSeconds)
        val bestVideoHasMuxedAudio = bestVideo?.str("acodec").let { it != null && it != "none" }
        val origBestEstimate = when {
            bestVideoBytes == null -> null
            bestVideoHasMuxedAudio -> bestVideoBytes
            bestAudioBytes != null -> bestVideoBytes + bestAudioBytes
            else -> bestVideoBytes
        }

        val options = mutableListOf(
            QualityOption(
                id = "orig_best",
                label = "Best Original",
                detail = "Highest video + audio (SponsorBlock may re-encode)",
                formatSelector = "bestvideo+bestaudio/best",
                estimatedBytes = origBestEstimate
            )
        )

        val directMuxed = formats
            .filter { f ->
                val v = f.str("vcodec")
                val a = f.str("acodec")
                v != null && v != "none" && a != null && a != "none"
            }
            .sortedByDescending { it.int("height") ?: 0 }
            .take(3)

        for (f in directMuxed) {
            val fid = f.str("format_id") ?: continue
            val ext = (f.str("ext") ?: "raw").uppercase()
            val height = f.int("height")
            val label = if (height != null) "${height}p $ext" else ext
            options += QualityOption(
                id = "orig_$fid",
                label = label,
                detail = "Direct stream ($fid)",
                formatSelector = fid,
                estimatedBytes = f.approxBytes(durationSeconds),
                height = height
            )
        }
        return options
    }

    fun defaultPlaylistMp4Options(): List<QualityOption> = listOf(
        QualityOption("mp4_best", "Best Available", "Highest MP4 quality", "bestvideo[ext=mp4]+bestaudio[ext=m4a]/bestvideo+bestaudio/best"),
        QualityOption("mp4_1080", "1080p", "Full HD MP4", "bestvideo[height<=1080][ext=mp4]+bestaudio[ext=m4a]/bestvideo[height<=1080]+bestaudio/best[height<=1080]/best", height = 1080),
        QualityOption("mp4_720", "720p", "HD MP4", "bestvideo[height<=720][ext=mp4]+bestaudio[ext=m4a]/bestvideo[height<=720]+bestaudio/best[height<=720]/best", height = 720),
        QualityOption("mp4_480", "480p", "SD MP4", "bestvideo[height<=480][ext=mp4]+bestaudio[ext=m4a]/bestvideo[height<=480]+bestaudio/best[height<=480]/best", height = 480)
    )

    fun defaultMp3Options(
        formats: List<JsonObject> = emptyList(),
        durationSeconds: Long? = null
    ): List<QualityOption> {
        val fallbackAudioSize = formats
            .filter { f ->
                val v = f.str("vcodec")
                val a = f.str("acodec")
                (v == null || v == "none") && a != null && a != "none"
            }
            .maxOfOrNull { it.approxBytes(durationSeconds) ?: 0L }
            ?.takeIf { it > 0L }

        fun estimateMp3Bytes(bitrateKbps: Int): Long? =
            if (durationSeconds != null && durationSeconds > 0L) {
                (bitrateKbps * 1000L / 8L) * durationSeconds
            } else {
                fallbackAudioSize
            }

        return listOf(
            QualityOption("mp3_320", "320 kbps", "High Quality MP3", "bestaudio/best", estimatedBytes = estimateMp3Bytes(320)),
            QualityOption("mp3_192", "192 kbps", "Balanced MP3", "bestaudio/best", estimatedBytes = estimateMp3Bytes(192)),
            QualityOption("mp3_128", "128 kbps", "Compact MP3", "bestaudio/best", estimatedBytes = estimateMp3Bytes(128))
        )
    }

    fun defaultOriginalOptions(): List<QualityOption> = listOf(
        QualityOption("orig_best", "Best Original", "Native container (WEBM/MP4/MKV)", "bestvideo+bestaudio/best"),
        QualityOption("orig_audio", "Original Audio", "Native M4A/Opus without transcode", "bestaudio/best")
    )

    fun sanitizeFileName(raw: String, maxLen: Int = 80): String {
        val cleaned = raw
            .replace(controlCharRegex, "")
            .replace(Regex("""[\\/:*?"<>|]"""), "_")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .trimEnd('.')
            .trim()
        val truncated = cleaned.take(maxLen).trim().trimEnd('.')
        val stemCheck = truncated.trimStart('.').trim()
        return if (truncated.isBlank() || stemCheck.isBlank()) "yuki_media" else truncated
    }

    fun formatBytes(bytes: Long?): String? {
        if (bytes == null || bytes <= 0L) return null
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes >= gb -> String.format("%.2f GB", bytes / gb)
            bytes >= mb -> String.format("%.1f MB", bytes / mb)
            else -> String.format("%.0f KB", bytes / kb)
        }
    }

    fun formatDuration(seconds: Long?): String? {
        if (seconds == null || seconds <= 0L) return null
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%d:%02d", m, s)
    }

    private fun extractBestThumbnail(obj: JsonObject): String? {
        obj.str("thumbnail")?.let { return it }
        val thumbs = obj["thumbnails"] as? JsonArray ?: return null
        return thumbs
            .mapNotNull { it as? JsonObject }
            .lastOrNull()
            ?.str("url")
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonElement)?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() && it != "null" }

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonElement)?.jsonPrimitive?.intOrNull
            ?: (this[key] as? JsonElement)?.jsonPrimitive?.doubleOrNull?.toInt()

    private fun JsonObject.long(key: String): Long? =
        (this[key] as? JsonElement)?.jsonPrimitive?.longOrNull
            ?: (this[key] as? JsonElement)?.jsonPrimitive?.doubleOrNull?.toLong()

    private fun JsonObject.double(key: String): Double? =
        (this[key] as? JsonElement)?.jsonPrimitive?.doubleOrNull

    private fun JsonObject.approxBytes(durationSeconds: Long? = null): Long? {
        long("filesize")?.takeIf { it > 0L }?.let { return it }
        long("filesize_approx")?.takeIf { it > 0L }?.let { return it }
        if (durationSeconds != null && durationSeconds > 0L) {
            val tbr = double("tbr")
            if (tbr != null && tbr > 0.0) {
                return (tbr * 1000.0 / 8.0 * durationSeconds).toLong().takeIf { it > 0L }
            }
        }
        return null
    }
}
