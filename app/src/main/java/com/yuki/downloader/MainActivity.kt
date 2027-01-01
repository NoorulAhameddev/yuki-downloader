package com.yuki.downloader

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ListAlt
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import com.yuki.downloader.data.DownloadStatus
import com.yuki.downloader.ui.YukiViewModel
import com.yuki.downloader.ui.screens.HomeScreen
import com.yuki.downloader.ui.screens.QueueScreen
import com.yuki.downloader.ui.screens.SettingsSheet
import com.yuki.downloader.ui.theme.YukiColors
import com.yuki.downloader.ui.theme.YukiTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val viewModel: YukiViewModel by viewModels()

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    private val storagePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestNotificationPermissionIfNeeded()
        requestStoragePermissionIfNeeded()
        handleShareIntent(intent)

        setContent {
            YukiTheme {
                val urlInput by viewModel.urlInput.collectAsState()
                val probeState by viewModel.probeState.collectAsState()
                val selectedFormat by viewModel.selectedFormat.collectAsState()
                val selectedQualityId by viewModel.selectedQualityId.collectAsState()
                val playlistMode by viewModel.playlistMode.collectAsState()
                val selectedEntryIds by viewModel.selectedEntryIds.collectAsState()
                val playlistSearch by viewModel.playlistSearch.collectAsState()
                val ytDlpVersion by viewModel.ytDlpVersion.collectAsState()
                val downloads by viewModel.downloads.collectAsState()
                val pendingCount by viewModel.pendingCount.collectAsState()
                val settings by viewModel.settings.collectAsState()
                val isUpdating by viewModel.isUpdatingEngine.collectAsState()

                var currentTab by remember { mutableIntStateOf(0) }
                var showSettings by remember { mutableStateOf(false) }
                val snackbarHostState = remember { SnackbarHostState() }
                val coroutineScope = rememberCoroutineScope()

                LaunchedEffect(Unit) {
                    viewModel.events.collect { msg ->
                        snackbarHostState.showSnackbar(msg)
                    }
                }

                val activeDownload = downloads.firstOrNull { it.status == DownloadStatus.RUNNING }

                Scaffold(
                    containerColor = YukiColors.Black,
                    contentWindowInsets = WindowInsets.safeDrawing,
                    snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                    bottomBar = {
                        NavigationBar(containerColor = YukiColors.Surface1) {
                            NavigationBarItem(
                                selected = currentTab == 0,
                                onClick = { currentTab = 0 },
                                icon = {
                                    Icon(Icons.Outlined.Download, contentDescription = "Download")
                                },
                                label = { Text("Download") },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = YukiColors.Ice,
                                    selectedTextColor = YukiColors.Ice,
                                    indicatorColor = YukiColors.IceMuted,
                                    unselectedIconColor = YukiColors.TextSecondary,
                                    unselectedTextColor = YukiColors.TextSecondary
                                )
                            )
                            NavigationBarItem(
                                selected = currentTab == 1,
                                onClick = { currentTab = 1 },
                                icon = {
                                    BadgedBox(
                                        badge = {
                                            if (pendingCount > 0) {
                                                Badge(
                                                    containerColor = YukiColors.IceStrong,
                                                    contentColor = YukiColors.Black
                                                ) {
                                                    Text(pendingCount.toString())
                                                }
                                            }
                                        }
                                    ) {
                                        Icon(Icons.Outlined.ListAlt, contentDescription = "Queue")
                                    }
                                },
                                label = { Text("Queue") },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = YukiColors.Ice,
                                    selectedTextColor = YukiColors.Ice,
                                    indicatorColor = YukiColors.IceMuted,
                                    unselectedIconColor = YukiColors.TextSecondary,
                                    unselectedTextColor = YukiColors.TextSecondary
                                )
                            )
                        }
                    }
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        if (currentTab == 0) {
                            HomeScreen(
                                urlInput = urlInput,
                                probeState = probeState,
                                selectedFormat = selectedFormat,
                                selectedQualityId = selectedQualityId,
                                playlistMode = playlistMode,
                                selectedEntryIds = selectedEntryIds,
                                playlistSearch = playlistSearch,
                                ytDlpVersion = ytDlpVersion,
                                activeDownload = activeDownload,
                                viewModel = viewModel,
                                onOpenSettings = { showSettings = true },
                                onOpenQueue = { currentTab = 1 }
                            )
                        } else {
                            QueueScreen(
                                downloads = downloads,
                                onCancelOrDelete = viewModel::cancelOrDelete,
                                onRetry = viewModel::retry,
                                onClearFinished = viewModel::clearFinished,
                                onMessage = { msg ->
                                    coroutineScope.launch { snackbarHostState.showSnackbar(msg) }
                                }
                            )
                        }
                    }
                }

                if (showSettings) {
                    SettingsSheet(
                        settings = settings,
                        ytDlpVersion = ytDlpVersion,
                        isUpdating = isUpdating,
                        onUpdateSettings = viewModel::updateSettings,
                        onUpdateYtDlp = viewModel::updateYtDlpNow,
                        onDismiss = { showSettings = false }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type?.startsWith("text/plain", ignoreCase = true) == true) {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
                ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
            viewModel.handleIncomingText(sharedText, autoProbe = true)
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun requestStoragePermissionIfNeeded() {
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }
    }
}
