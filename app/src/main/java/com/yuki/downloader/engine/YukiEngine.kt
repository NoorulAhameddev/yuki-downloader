package com.yuki.downloader.engine

import android.content.Context
import android.util.Log
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yuki.downloader.data.DownloadEntity
import com.yuki.downloader.data.DownloadFormat
import com.yuki.downloader.data.ProbedMedia
import com.yuki.downloader.data.YukiSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

sealed interface EngineInitState {
    data object Initializing : EngineInitState
    data class Ready(val ytDlpVersion: String) : EngineInitState
    data class Error(val message: String) : EngineInitState
}

/**
 * Coordinates concurrent engine operations (downloads/probes) against exclusive yt-dlp updates.
 * JVM-testable without Android runtime dependencies.
 */
class EngineCoordinator {
    private val stateMutex = Mutex()

    private val _activeOperations = MutableStateFlow(0)
    val activeOperations: StateFlow<Int> = _activeOperations.asStateFlow()

    private val _isUpdating = MutableStateFlow(false)
    val isUpdating: StateFlow<Boolean> = _isUpdating.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    fun canUpdateNow(): Boolean = !_isUpdating.value && _activeOperations.value == 0

    suspend fun <T> withOperation(block: suspend () -> T): T {
        stateMutex.withLock {
            if (_isUpdating.value) {
                throw IllegalStateException("Cannot start download or probe while yt-dlp is updating.")
            }
            _activeOperations.value += 1
            _isBusy.value = true
        }
        return try {
            block()
        } finally {
            withContext(NonCancellable) {
                stateMutex.withLock {
                    val next = (_activeOperations.value - 1).coerceAtLeast(0)
                    _activeOperations.value = next
                    _isBusy.value = next > 0 || _isUpdating.value
                }
            }
        }
    }

    suspend fun <T> withExclusiveUpdate(block: suspend () -> T): T {
        stateMutex.withLock {
            if (_isUpdating.value) {
                throw IllegalStateException("yt-dlp update is already in progress.")
            }
            if (_activeOperations.value > 0) {
                throw IllegalStateException("Cannot update yt-dlp while a download or probe is active.")
            }
            _isUpdating.value = true
            _isBusy.value = true
        }
        return try {
            block()
        } finally {
            withContext(NonCancellable) {
                stateMutex.withLock {
                    _isUpdating.value = false
                    _isBusy.value = _activeOperations.value > 0
                }
            }
        }
    }
}

object YukiEngine {
    private const val TAG = "YukiEngine"
    private const val DOWNLOAD_SOCKET_TIMEOUT_SECONDS = "30"

    private val initMutex = Mutex()
    private val coordinator = EngineCoordinator()

    @Volatile
    private var initialized = false

    val activeOperations: StateFlow<Int> = coordinator.activeOperations
    val isUpdating: StateFlow<Boolean> = coordinator.isUpdating
    val isBusy: StateFlow<Boolean> = coordinator.isBusy

    fun canUpdateNow(): Boolean = coordinator.canUpdateNow()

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
        try {
            ensureInitialized(context)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to read installed yt-dlp version", t)
            "unavailable"
        }
    }

    suspend fun updateYtDlp(context: Context, nightly: Boolean): YoutubeDL.UpdateStatus =
        withContext(Dispatchers.IO) {
            coordinator.withExclusiveUpdate {
                ensureInitialized(context)
                val channel = if (nightly) {
                    YoutubeDL.UpdateChannel.NIGHTLY
                } else {
                    YoutubeDL.UpdateChannel.STABLE
                }
                YoutubeDL.getInstance().updateYoutubeDL(context.applicationContext, channel)
                    ?: YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE
            }
        }

    suspend fun probeUrl(
        context: Context,
        url: String,
        processId: String
    ): ProbedMedia = withContext(Dispatchers.IO) {
        coordinator.withOperation {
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
        coordinator.withOperation {
            ensureInitialized(context)
            if (shouldCancel()) {
                throw CancellationException("Download canceled before engine execution")
            }
            workDir.mkdirs()

            val outputPathFile = File(workDir, ".yuki_output_path_$processId.txt")
            if (outputPathFile.exists() && !outputPathFile.delete()) {
                Log.w(TAG, "Unable to delete pre-existing output sentinel file for process $processId")
            }

            try {
                val request = YoutubeDLRequest(item.url).apply {
                    for ((option, value) in buildDownloadArgs(item, settings, workDir, outputPathFile)) {
                        if (value != null) {
                            addOption(option, value)
                        } else {
                            addOption(option)
                        }
                    }
                }

                if (shouldCancel()) {
                    throw CancellationException("Download canceled before engine execution")
                }

                YoutubeDL.getInstance().execute(request, processId) { progress, etaInSeconds, line ->
                    onProgress(progress.coerceIn(0f, 100f), etaInSeconds, line ?: "")
                }

                resolveOutputFile(outputPathFile, item.format, workDir)
            } finally {
                if (outputPathFile.exists() && !outputPathFile.delete()) {
                    Log.w(TAG, "Unable to remove output sentinel file for process $processId")
                }
            }
        }
    }

    fun cancelProcess(processId: String) {
        try {
            YoutubeDL.getInstance().destroyProcessById(processId)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to destroy yt-dlp process $processId", t)
        }
    }

    internal fun resolveMp3QualityFlag(audioBitrateKbps: Int?): String = when (audioBitrateKbps) {
        320 -> "320K"
        192 -> "192K"
        128 -> "128K"
        else -> "192K"
    }

    fun buildDownloadArgs(
        item: DownloadEntity,
        settings: YukiSettings,
        workDir: File,
        outputPathFile: File
    ): List<Pair<String, String?>> {
        val safeTitle = FormatParser.sanitizeFileName(item.title)
        val escapedTitle = safeTitle.replace("%", "%%")
        val outputTemplate = File(workDir, "$escapedTitle.%(ext)s").absolutePath
        val args = mutableListOf<Pair<String, String?>>()

        args += "-o" to outputTemplate
        args += "--no-playlist" to null
        args += "--continue" to null
        args += "--no-mtime" to null
        args += "--newline" to null
        args += "--socket-timeout" to DOWNLOAD_SOCKET_TIMEOUT_SECONDS
        args += "--retries" to "5"
        args += "--fragment-retries" to "5"
        args += "--concurrent-fragments" to "3"
        args += "--print-to-file" to "after_move:filepath"
        args += outputPathFile.absolutePath to null

        if (settings.embedMetadata) {
            args += "--embed-metadata" to null
        }
        if (settings.sponsorBlockEnabled) {
            args += "--sponsorblock-remove" to "sponsor,selfpromo"
        }

        when (item.format) {
            DownloadFormat.MP4 -> {
                args += "-f" to item.formatSelector
                args += "--merge-output-format" to "mp4"
                args += "--remux-video" to "mp4"
                if (settings.embedMetadata) {
                    args += "--embed-thumbnail" to null
                }
            }
            DownloadFormat.MP3 -> {
                args += "-f" to item.formatSelector
                args += "-x" to null
                args += "--audio-format" to "mp3"
                args += "--audio-quality" to resolveMp3QualityFlag(item.audioBitrateKbps)
                if (settings.embedMetadata) {
                    args += "--embed-thumbnail" to null
                }
            }
            DownloadFormat.ORIGINAL -> {
                args += "-f" to item.formatSelector
            }
        }

        val safeExtraArgs = sanitizeExtraArgs(parseExtraArgs(settings.customArgs))
        safeExtraArgs.forEach { token ->
            args += token to null
        }

        return args
    }

    internal val DENYLISTED_EXTRA_FLAGS = setOf(
        "--exec",
        "--exec-before-download",
        "--config-location",
        "--config-locations",
        "--batch-file",
        "-a",
        "--output",
        "-o",
        "--paths",
        "-P",
        "--print-to-file",
        "--plugin-dirs",
        "--cache-dir",
        "--cookies",
        "--cookies-from-browser",
        "--load-info-json",
        "--use-postprocessor",
        "--postprocessor-args",
        "--ppa",
        "--ffmpeg-location",
        "--downloader",
        "--external-downloader",
        "--downloader-args",
        "--external-downloader-args",
        "--netrc-cmd"
    )

    internal fun sanitizeExtraArgs(tokens: List<String>): List<String> {
        for (token in tokens) {
            val flagName = token.substringBefore('=')
            val lower = flagName.lowercase()
            if (lower in DENYLISTED_EXTRA_FLAGS) {
                throw IllegalArgumentException(
                    "Blocked unsafe custom yt-dlp option: $flagName"
                )
            }
        }
        return tokens
    }

    fun resolveOutputFile(
        outputPathFile: File,
        expectedFormat: DownloadFormat,
        workDir: File? = null
    ): File {
        if (!outputPathFile.exists() || !outputPathFile.isFile) {
            throw IllegalStateException("Download finished but yt-dlp did not report an output file path.")
        }

        val lastReportedPath = outputPathFile.useLines { lines ->
            lines.map { it.trim() }.filter { it.isNotBlank() }.lastOrNull()
        } ?: throw IllegalStateException("Download finished but reported output file path was empty.")

        val outputFile = File(lastReportedPath)
        if (!outputFile.exists() || !outputFile.isFile) {
            throw IllegalStateException(
                "Download finished but reported output file does not exist: ${outputFile.name}"
            )
        }

        if (workDir != null) {
            val workDirCanonical = workDir.canonicalPath
            val workDirPrefix = if (workDirCanonical.endsWith(File.separator)) {
                workDirCanonical
            } else {
                "$workDirCanonical${File.separator}"
            }
            val outputCanonical = outputFile.canonicalPath
            if (outputCanonical != workDirCanonical && !outputCanonical.startsWith(workDirPrefix)) {
                throw IllegalStateException(
                    "Download finished but reported output file is outside the download directory: ${outputFile.name}"
                )
            }
        }

        val actualExt = outputFile.extension.lowercase()
        when (expectedFormat) {
            DownloadFormat.MP4 -> {
                if (actualExt != "mp4") {
                    throw IllegalStateException(
                        "MP4 conversion failed: yt-dlp produced a .${actualExt.ifBlank { "unknown" }} file (${outputFile.name}) instead of .mp4."
                    )
                }
            }
            DownloadFormat.MP3 -> {
                if (actualExt != "mp3") {
                    throw IllegalStateException(
                        "MP3 conversion failed: yt-dlp produced a .${actualExt.ifBlank { "unknown" }} file (${outputFile.name}) instead of .mp3."
                    )
                }
            }
            DownloadFormat.ORIGINAL -> Unit
        }

        return outputFile
    }

    internal fun parseExtraArgs(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        val tokens = mutableListOf<String>()
        val current = StringBuilder()
        var inSingleQuotes = false
        var inDoubleQuotes = false
        var escaping = false

        for (ch in raw.trim()) {
            when {
                escaping -> {
                    current.append(ch)
                    escaping = false
                }
                ch == '\\' && !inSingleQuotes -> {
                    escaping = true
                }
                ch == '\'' && !inDoubleQuotes -> {
                    inSingleQuotes = !inSingleQuotes
                }
                ch == '"' && !inSingleQuotes -> {
                    inDoubleQuotes = !inDoubleQuotes
                }
                ch.isWhitespace() && !inSingleQuotes && !inDoubleQuotes -> {
                    if (current.isNotEmpty()) {
                        tokens += current.toString()
                        current.clear()
                    }
                }
                else -> current.append(ch)
            }
        }
        if (escaping) {
            current.append('\\')
        }
        if (current.isNotEmpty()) {
            tokens += current.toString()
        }
        return tokens
    }
}
