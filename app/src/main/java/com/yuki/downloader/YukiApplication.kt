package com.yuki.downloader

import android.app.Application
import com.yuki.downloader.engine.YukiEngine
import com.yuki.downloader.worker.DownloadNotifications
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class YukiApplication : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        DownloadNotifications.ensureChannels(this)
        appScope.launch {
            runCatching { YukiEngine.ensureInitialized(this@YukiApplication) }
        }
    }
}
