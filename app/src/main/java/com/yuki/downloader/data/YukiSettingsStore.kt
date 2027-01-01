package com.yuki.downloader.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class YukiSettingsStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("yuki_settings", Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<YukiSettings> = _settings.asStateFlow()

    private val changeListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        _settings.value = load()
    }

    init {
        prefs.registerOnSharedPreferenceChangeListener(changeListener)
    }

    private fun load(): YukiSettings {
        val formatName = prefs.getString(KEY_DEFAULT_FORMAT, DownloadFormat.MP4.name)
        val defaultFormat = runCatching { DownloadFormat.valueOf(formatName ?: "") }
            .getOrDefault(DownloadFormat.MP4)
        return YukiSettings(
            defaultFormat = defaultFormat,
            sponsorBlockEnabled = prefs.getBoolean(KEY_SPONSOR_BLOCK, false),
            embedMetadata = prefs.getBoolean(KEY_EMBED_METADATA, true),
            customArgs = prefs.getString(KEY_CUSTOM_ARGS, "") ?: "",
            ytDlpNightly = prefs.getBoolean(KEY_YTDLP_NIGHTLY, false)
        )
    }

    fun update(transform: (YukiSettings) -> YukiSettings) {
        val updated = transform(_settings.value)
        prefs.edit()
            .putString(KEY_DEFAULT_FORMAT, updated.defaultFormat.name)
            .putBoolean(KEY_SPONSOR_BLOCK, updated.sponsorBlockEnabled)
            .putBoolean(KEY_EMBED_METADATA, updated.embedMetadata)
            .putString(KEY_CUSTOM_ARGS, updated.customArgs)
            .putBoolean(KEY_YTDLP_NIGHTLY, updated.ytDlpNightly)
            .apply()
        _settings.value = updated
    }

    companion object {
        private const val KEY_DEFAULT_FORMAT = "default_format"
        private const val KEY_SPONSOR_BLOCK = "sponsor_block"
        private const val KEY_EMBED_METADATA = "embed_metadata"
        private const val KEY_CUSTOM_ARGS = "custom_args"
        private const val KEY_YTDLP_NIGHTLY = "ytdlp_nightly"

        @Volatile
        private var instance: YukiSettingsStore? = null

        fun getInstance(context: Context): YukiSettingsStore {
            return instance ?: synchronized(this) {
                instance ?: YukiSettingsStore(context.applicationContext).also { instance = it }
            }
        }
    }
}
