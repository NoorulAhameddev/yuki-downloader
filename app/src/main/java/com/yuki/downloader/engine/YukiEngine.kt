package com.yuki.downloader.engine

import android.content.Context
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yuki.downloader.data.DownloadEntity
import com.yuki.downloader.data.DownloadFormat
import com.yuki.downloader.data.ProbedMedia
import com.yuki.downloader.data.YukiSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

sealed interface EngineInitState {
    data object Initializing : EngineInitState
    data class Ready(val ytDlpVersion: String) : EngineInitState
    data class Error(val message: String) : EngineInitState
}

object YukiEngine {
    private val initMutex = Mutex()
    @Volatile
    private var initialized = false

    suspend fun ensureInitialized(context: Context): String = withContext(Dispatchers.IO) {
        initMutex.withLock {
            if (!initialized) {
                val appCtx = context.applicationContext
                YoutubeDL.getInstance().init(appCtx)
                FFmpeg.getInstance().init(appCtx)
                initialized = true
            }
            YoutubeDL.getInstance().version(context.applicationContext) ?: "bundled"
        }
    }

    suspend fun getInstalledVersion(context: Context): String = withContext(Dispatchers.IO) {
        runCatching {
            ensureInitialized(context)
        }.getOrElse { "unavailable" }
    }

    suspend fun updateYtDlp(context: Context, nightly: Boolean): YoutubeDL.UpdateStatus =
        withContext(Dispatchers.IO) {
            ensureInitialized(context)
            val channel = if (nightly) {
                YoutubeDL.UpdateChannel.NIGHTLY
            } else {
                YoutubeDL.UpdateChannel.STABLE
            }
            YoutubeDL.getInstance().updateYoutubeDL(context.applicationContext, channel)
                ?: YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE
        }

    suspend fun probeUrl(
        context: Context,
        url: String,
        processId: String
    ): ProbedMedia = withContext(Dispatchers.IO) {
        ensureInitialized(context)
        val request = YoutubeDLRequest(url).apply {
            addOption("--flat-playlist")
            addOption("--dump-single-json")
            addOption("--no-warnings")
            addOption("--ignore-errors")
            addOption("--socket-timeout", "15")
        }
        val response = YoutubeDL.getInstance().execute(request, processId, null)
        val rawJson = response.out.trim()
        require(rawJson.startsWith("{")) {
            response.err.ifBlank { "No metadata returned for this URL" }
        }
        FormatParser.parseSingleJson(rawJson, url)
    }

    suspend fun downloadToTempDir(
        context: Context,
        item: DownloadEntity,
        settings: YukiSettings,
        workDir: File,
        processId: String,
        shouldCancel: () -> Boolean = { false },
        onProgress: (progress: Float, etaSeconds: Long, line: String) -> Unit
    ): File = withContext(Dispatchers.IO) {
        ensureInitialized(context)
        if (shouldCancel()) {
            throw CancellationException("Download canceled before engine execution")
        }
        workDir.mkdirs()

        val safeTitle = FormatParser.sanitizeFileName(item.title)
        val outputTemplate = File(workDir, "$safeTitle.%(ext)s").absolutePath

        val request = YoutubeDLRequest(item.url).apply {
            addOption("-o", outputTemplate)
            addOption("--no-playlist")
            addOption("--continue")
            addOption("--no-mtime")
            addOption("--newline")
            addOption("--retries", "5")
            addOption("--fragment-retries", "5")
            addOption("--concurrent-fragments", "3")

            if (settings.embedMetadata) {
                addOption("--embed-metadata")
            }
            if (settings.sponsorBlockEnabled) {
                addOption("--sponsorblock-remove", "sponsor,selfpromo")
            }

            when (item.format) {
                DownloadFormat.MP4 -> {
                    addOption("-f", item.formatSelector)
                    addOption("--merge-output-format", "mp4")
                }
                DownloadFormat.MP3 -> {
                    addOption("-f", item.formatSelector)
                    addOption("-x")
                    addOption("--audio-format", "mp3")
                    val qualityFlag = when (item.audioBitrateKbps) {
                        320 -> "0"
                        192 -> "2"
                        128 -> "5"
                        else -> "0"
                    }
                    addOption("--audio-quality", qualityFlag)
                    if (settings.embedMetadata) {
                        addOption("--embed-thumbnail")
                    }
                }
                DownloadFormat.ORIGINAL -> {
                    addOption("-f", item.formatSelector)
                }
            }

            parseExtraArgs(settings.customArgs).forEach { token ->
                addOption(token)
            }
        }

        if (shouldCancel()) {
            throw CancellationException("Download canceled before engine execution")
        }

        YoutubeDL.getInstance().execute(request, processId) { progress, etaInSeconds, line ->
            onProgress(progress.coerceIn(0f, 100f), etaInSeconds, line ?: "")
        }

        val candidates = workDir.listFiles()
            ?.filter { file ->
                file.isFile &&
                    !file.name.endsWith(".part", ignoreCase = true) &&
                    !file.name.endsWith(".ytdl", ignoreCase = true) &&
                    !file.name.endsWith(".temp", ignoreCase = true)
            }
            ?.sortedByDescending { it.length() }
            .orEmpty()

        candidates.firstOrNull()
            ?: error("Download finished but no output file was produced in ${workDir.name}")
    }

    fun cancelProcess(processId: String) {
        runCatching {
            YoutubeDL.getInstance().destroyProcessById(processId)
        }
    }

    private fun parseExtraArgs(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        val tokens = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        for (ch in raw.trim()) {
            when {
                ch == '"' -> inQuotes = !inQuotes
                ch.isWhitespace() && !inQuotes -> {
                    if (current.isNotEmpty()) {
                        tokens += current.toString()
                        current.clear()
                    }
                }
                else -> current.append(ch)
            }
        }
        if (current.isNotEmpty()) tokens += current.toString()
        return tokens
    }
}
