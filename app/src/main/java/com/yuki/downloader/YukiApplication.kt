package com.yuki.downloader

import android.app.Application
import android.util.Log
import com.yuki.downloader.engine.YukiEngine
import com.yuki.downloader.worker.DownloadNotifications
import com.yuki.downloader.worker.DownloadWorker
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
            runCatching { DownloadWorker.reconcileQueue(this@YukiApplication) }
                .onFailure { Log.w(TAG, "Queue reconciliation failed during startup", it) }
            runCatching { YukiEngine.ensureInitialized(this@YukiApplication) }
                .onFailure { Log.w(TAG, "Engine initialization failed during startup", it) }
        }
    }

    companion object {
        private const val TAG = "YukiApplication"
    }
}
