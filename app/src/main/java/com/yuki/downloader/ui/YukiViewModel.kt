package com.yuki.downloader.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.yausername.youtubedl_android.YoutubeDL
import com.yuki.downloader.data.DownloadEntity
import com.yuki.downloader.data.DownloadFormat
import com.yuki.downloader.data.ProbedMedia
import com.yuki.downloader.data.QualityOption
import com.yuki.downloader.data.YukiDatabase
import com.yuki.downloader.data.YukiSettings
import com.yuki.downloader.data.YukiSettingsStore
import com.yuki.downloader.engine.FormatParser
import com.yuki.downloader.engine.YukiEngine
import com.yuki.downloader.worker.DownloadQueueManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

sealed interface ProbeUiState {
    data object Idle : ProbeUiState
    data class Loading(val url: String) : ProbeUiState
    data class Ready(val media: ProbedMedia) : ProbeUiState
    data class Error(val message: String, val url: String) : ProbeUiState
}

enum class PlaylistMode {
    ALL,
    SELECTIVE
}

class YukiViewModel(application: Application) : AndroidViewModel(application) {
    private val dao = YukiDatabase.getInstance(application).downloadDao()
    private val queueManager = DownloadQueueManager(application)
    private val settingsStore = YukiSettingsStore.getInstance(application)

    val settings: StateFlow<YukiSettings> = settingsStore.settings

    val downloads: StateFlow<List<DownloadEntity>> = dao.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val pendingCount: StateFlow<Int> = dao.observePendingCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val isEngineBusy: StateFlow<Boolean> = YukiEngine.isBusy

    private val _urlInput = MutableStateFlow("")
    val urlInput: StateFlow<String> = _urlInput.asStateFlow()

    private val _probeState = MutableStateFlow<ProbeUiState>(ProbeUiState.Idle)
    val probeState: StateFlow<ProbeUiState> = _probeState.asStateFlow()

    private val _selectedFormat = MutableStateFlow(settings.value.defaultFormat)
    val selectedFormat: StateFlow<DownloadFormat> = _selectedFormat.asStateFlow()

    private val _selectedQualityId = MutableStateFlow<String?>(null)
    val selectedQualityId: StateFlow<String?> = _selectedQualityId.asStateFlow()

    private val _playlistMode = MutableStateFlow(PlaylistMode.ALL)
    val playlistMode: StateFlow<PlaylistMode> = _playlistMode.asStateFlow()

    private val _selectedEntryIds = MutableStateFlow<Set<String>>(emptySet())
    val selectedEntryIds: StateFlow<Set<String>> = _selectedEntryIds.asStateFlow()

    private val _playlistSearch = MutableStateFlow("")
    val playlistSearch: StateFlow<String> = _playlistSearch.asStateFlow()

    private val _ytDlpVersion = MutableStateFlow("initializing...")
    val ytDlpVersion: StateFlow<String> = _ytDlpVersion.asStateFlow()

    private val _isUpdatingEngine = MutableStateFlow(false)
    val isUpdatingEngine: StateFlow<Boolean> = _isUpdatingEngine.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val events = _events.asSharedFlow()

    private val probeCounter = AtomicLong(0L)
    private val isEnqueuing = AtomicBoolean(false)
    private var activeProbeProcessId: String? = null
    private var probeJob: Job? = null

    init {
        viewModelScope.launch {
            _ytDlpVersion.value = YukiEngine.getInstalledVersion(getApplication())
        }
    }

    fun onUrlInputChanged(value: String) {
        _urlInput.value = value
    }

    fun clearProbe() {
        cancelProbe()
        _urlInput.value = ""
        _probeState.value = ProbeUiState.Idle
        _selectedEntryIds.value = emptySet()
        _playlistSearch.value = ""
    }

    fun handleIncomingText(rawText: String?, autoProbe: Boolean = true) {
        val url = FormatParser.extractFirstUrl(rawText) ?: return
        _urlInput.value = url
        if (autoProbe) {
            probeCurrentUrl()
        }
    }

    fun probeCurrentUrl() {
        val extracted = FormatParser.extractFirstUrl(_urlInput.value)
        if (extracted == null) {
            _events.tryEmit("Paste a valid http/https link first")
            return
        }
        _urlInput.value = extracted
        cancelProbe()

        val processId = "yuki_probe_${probeCounter.incrementAndGet()}"
        activeProbeProcessId = processId

        probeJob = viewModelScope.launch {
            _probeState.value = ProbeUiState.Loading(extracted)
            try {
                val media = YukiEngine.probeUrl(getApplication(), extracted, processId)
                val defaultFmt = settings.value.defaultFormat
                _selectedFormat.value = defaultFmt
                _selectedQualityId.value = defaultOptionFor(media, defaultFmt)?.id
                _playlistMode.value = PlaylistMode.ALL
                _selectedEntryIds.value = media.playlistEntries.map { it.id }.toSet()
                _playlistSearch.value = ""
                _probeState.value = ProbeUiState.Ready(media)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) return@launch
                _probeState.value = ProbeUiState.Error(
                    message = t.message?.take(260) ?: "Could not inspect this URL",
                    url = extracted
                )
            } finally {
                if (activeProbeProcessId == processId) {
                    activeProbeProcessId = null
                }
            }
        }
    }

    fun cancelProbe() {
        val previousProcessId = activeProbeProcessId
        activeProbeProcessId = null
        probeJob?.cancel()
        probeJob = null
        if (previousProcessId != null) {
            YukiEngine.cancelProcess(previousProcessId)
        }
        if (_probeState.value is ProbeUiState.Loading) {
            _probeState.value = ProbeUiState.Idle
        }
    }

    fun selectFormat(format: DownloadFormat) {
        _selectedFormat.value = format
        val ready = _probeState.value as? ProbeUiState.Ready ?: return
        _selectedQualityId.value = defaultOptionFor(ready.media, format)?.id
    }

    fun selectQuality(option: QualityOption) {
        _selectedQualityId.value = option.id
    }

    fun setPlaylistMode(mode: PlaylistMode) {
        _playlistMode.value = mode
    }

    fun setPlaylistSearch(query: String) {
        _playlistSearch.value = query
    }

    fun togglePlaylistEntry(entryId: String) {
        val current = _selectedEntryIds.value
        _selectedEntryIds.value = if (entryId in current) current - entryId else current + entryId
    }

    fun selectAllPlaylistEntries() {
        val ready = _probeState.value as? ProbeUiState.Ready ?: return
        _selectedEntryIds.value = ready.media.playlistEntries.map { it.id }.toSet()
    }

    fun clearPlaylistEntries() {
        _selectedEntryIds.value = emptySet()
    }

    fun enqueueSelectedDownload() {
        val ready = _probeState.value as? ProbeUiState.Ready ?: return
        if (!isEnqueuing.compareAndSet(false, true)) return

        val media = ready.media
        val format = _selectedFormat.value
        val options = optionsFor(media, format)
        val chosen = options.firstOrNull { it.id == _selectedQualityId.value } ?: options.firstOrNull()
        if (chosen == null) {
            isEnqueuing.set(false)
            _events.tryEmit("No playable format found")
            return
        }

        val bitrate = if (format == DownloadFormat.MP3) parseBitrate(chosen.label) else null

        viewModelScope.launch {
            try {
                if (!media.isPlaylist) {
                    val added = queueManager.enqueueSingle(
                        url = media.sourceUrl,
                        title = media.title,
                        uploader = media.uploader,
                        thumbnailUrl = media.thumbnailUrl,
                        format = format,
                        qualityLabel = chosen.label,
                        formatSelector = chosen.formatSelector,
                        audioBitrateKbps = bitrate
                    )
                    if (added) {
                        _events.emit("Queued: ${media.title}")
                    } else {
                        _events.emit("Already in queue: ${media.title}")
                    }
                } else {
                    val entries = if (_playlistMode.value == PlaylistMode.ALL) {
                        media.playlistEntries
                    } else {
                        val picked = _selectedEntryIds.value
                        media.playlistEntries.filter { it.id in picked }
                    }
                    if (entries.isEmpty()) {
                        _events.emit("Select at least one video from the playlist")
                        return@launch
                    }
                    val batch = entries.map { entry ->
                        DownloadEntity(
                            url = entry.url,
                            title = entry.title,
                            uploader = entry.uploader ?: media.uploader,
                            thumbnailUrl = entry.thumbnailUrl ?: media.thumbnailUrl,
                            format = format,
                            qualityLabel = chosen.label,
                            formatSelector = chosen.formatSelector,
                            audioBitrateKbps = bitrate
                        )
                    }
                    val addedCount = queueManager.enqueueBatch(batch)
                    when {
                        addedCount == 0 -> _events.emit("Selected videos are already in queue")
                        addedCount < batch.size -> {
                            val skipped = batch.size - addedCount
                            _events.emit("Queued $addedCount videos ($skipped duplicate skipped)")
                        }
                        else -> _events.emit("Queued $addedCount videos (${chosen.label})")
                    }
                }
            } finally {
                isEnqueuing.set(false)
            }
        }
    }

    fun cancelOrDelete(item: DownloadEntity) {
        viewModelScope.launch {
            queueManager.cancelOrRemove(item)
        }
    }

    fun retry(item: DownloadEntity) {
        viewModelScope.launch {
            queueManager.retry(item)
            _events.emit("Re-queued: ${item.title}")
        }
    }

    fun clearFinished() {
        viewModelScope.launch {
            dao.clearFinished()
        }
    }

    fun updateSettings(transform: (YukiSettings) -> YukiSettings) {
        settingsStore.update(transform)
    }

    fun updateYtDlpNow() {
        if (_isUpdatingEngine.value) return
        if (!YukiEngine.canUpdateNow()) {
            _events.tryEmit("Wait for active download/probe to finish")
            return
        }
        viewModelScope.launch {
            _isUpdatingEngine.value = true
            try {
                val status = YukiEngine.updateYtDlp(getApplication(), settings.value.ytDlpNightly)
                _ytDlpVersion.value = YukiEngine.getInstalledVersion(getApplication())
                val msg = when (status) {
                    YoutubeDL.UpdateStatus.DONE -> "yt-dlp updated to ${_ytDlpVersion.value}"
                    YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE -> "yt-dlp is up to date (${_ytDlpVersion.value})"
                }
                _events.emit(msg)
            } catch (t: Throwable) {
                _events.emit("Update failed: ${t.message?.take(120) ?: "unknown error"}")
            } finally {
                _isUpdatingEngine.value = false
            }
        }
    }

    fun optionsFor(media: ProbedMedia, format: DownloadFormat): List<QualityOption> =
        when (format) {
            DownloadFormat.MP4 -> media.mp4Options
            DownloadFormat.MP3 -> media.mp3Options
            DownloadFormat.ORIGINAL -> media.originalOptions
        }

    private fun defaultOptionFor(media: ProbedMedia, format: DownloadFormat): QualityOption? {
        val opts = optionsFor(media, format)
        return when (format) {
            DownloadFormat.MP4 -> opts.firstOrNull { it.height == 1080 } ?: opts.firstOrNull()
            else -> opts.firstOrNull()
        }
    }

    private fun parseBitrate(label: String): Int? =
        Regex("""(\d+)\s*kbps""", RegexOption.IGNORE_CASE).find(label)?.groupValues?.getOrNull(1)?.toIntOrNull()
}
