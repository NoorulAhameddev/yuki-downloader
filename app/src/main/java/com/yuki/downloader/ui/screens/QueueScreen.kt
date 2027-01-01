package com.yuki.downloader.ui.screens

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.yuki.downloader.data.DownloadEntity
import com.yuki.downloader.data.DownloadStatus
import com.yuki.downloader.engine.FormatParser
import com.yuki.downloader.engine.MediaStoreExporter
import com.yuki.downloader.ui.theme.YukiColors

@Composable
fun QueueScreen(
    downloads: List<DownloadEntity>,
    onCancelOrDelete: (DownloadEntity) -> Unit,
    onRetry: (DownloadEntity) -> Unit,
    onClearFinished: () -> Unit,
    onMessage: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val hasFinished = downloads.any {
        it.status == DownloadStatus.COMPLETED ||
            it.status == DownloadStatus.FAILED ||
            it.status == DownloadStatus.CANCELED
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(YukiColors.Black)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "Downloads Queue",
                    style = MaterialTheme.typography.headlineSmall
                )
                Text(
                    text = "1 active at a time • Downloads/Yuki Downloader",
                    style = MaterialTheme.typography.labelSmall
                )
            }
            if (hasFinished) {
                TextButton(onClick = onClearFinished) {
                    Text("Clear Finished", color = YukiColors.Ice)
                }
            }
        }

        if (downloads.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Queue is empty",
                    style = MaterialTheme.typography.bodyMedium,
                    color = YukiColors.TextSecondary
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(downloads, key = { it.id }) { item ->
                    DownloadItemCard(
                        item = item,
                        onOpen = { openMediaUri(context, item, onMessage) },
                        onShare = { shareMediaUri(context, item, onMessage) },
                        onRetry = { onRetry(item) },
                        onCancelOrDelete = { onCancelOrDelete(item) }
                    )
                }
            }
        }
    }
}

@Composable
private fun DownloadItemCard(
    item: DownloadEntity,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onRetry: () -> Unit,
    onCancelOrDelete: () -> Unit
) {
    var showLogs by remember { mutableStateOf(false) }

    val borderColor = when (item.status) {
        DownloadStatus.RUNNING -> YukiColors.IceStrong.copy(alpha = 0.6f)
        DownloadStatus.FAILED -> YukiColors.Danger.copy(alpha = 0.45f)
        else -> YukiColors.Border
    }

    val statusColor = when (item.status) {
        DownloadStatus.RUNNING -> YukiColors.Ice
        DownloadStatus.QUEUED -> YukiColors.Warning
        DownloadStatus.COMPLETED -> YukiColors.Success
        DownloadStatus.FAILED -> YukiColors.Danger
        DownloadStatus.CANCELED -> YukiColors.TextSecondary
    }

    Surface(
        color = YukiColors.Surface1,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!item.thumbnailUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = item.thumbnailUrl,
                        contentDescription = item.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(width = 76.dp, height = 48.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .background(YukiColors.Surface2)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    val sizeText = FormatParser.formatBytes(item.fileSizeBytes)
                    val meta = buildString {
                        append(item.format.label)
                        append(" • ")
                        append(item.qualityLabel)
                        if (sizeText != null) {
                            append(" • ")
                            append(sizeText)
                        }
                    }
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.labelSmall,
                        color = YukiColors.TextSecondary
                    )
                }
                IconButton(onClick = onCancelOrDelete) {
                    Icon(
                        imageVector = if (item.status == DownloadStatus.RUNNING || item.status == DownloadStatus.QUEUED) {
                            Icons.Outlined.Close
                        } else {
                            Icons.Outlined.DeleteOutline
                        },
                        contentDescription = "Cancel or remove",
                        tint = YukiColors.TextSecondary,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            if (item.status == DownloadStatus.RUNNING) {
                LinearProgressIndicator(
                    progress = { (item.progress / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp)),
                    color = YukiColors.IceStrong,
                    trackColor = YukiColors.Border
                )
                Spacer(modifier = Modifier.height(6.dp))
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = item.errorMessage?.takeIf { item.status == DownloadStatus.FAILED } ?: item.statusLine,
                    style = MaterialTheme.typography.labelSmall,
                    color = statusColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (item.logTail.isNotBlank()) {
                        TextButton(onClick = { showLogs = !showLogs }) {
                            Text(
                                text = if (showLogs) "Hide Log" else "Log",
                                color = YukiColors.TextSecondary,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                    if (item.status == DownloadStatus.FAILED || item.status == DownloadStatus.CANCELED) {
                        IconButton(onClick = onRetry) {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription = "Retry",
                                tint = YukiColors.Ice,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                    if (item.status == DownloadStatus.COMPLETED && !item.outputUri.isNullOrBlank()) {
                        IconButton(onClick = onShare) {
                            Icon(
                                imageVector = Icons.Outlined.Share,
                                contentDescription = "Share",
                                tint = YukiColors.TextSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        IconButton(onClick = onOpen) {
                            Icon(
                                imageVector = Icons.Outlined.OpenInNew,
                                contentDescription = "Open",
                                tint = YukiColors.Ice,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                }
            }

            if (showLogs && item.logTail.isNotBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Surface(
                    color = YukiColors.Black,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, YukiColors.Border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = item.logTail,
                        style = MaterialTheme.typography.labelSmall,
                        color = YukiColors.TextSecondary,
                        modifier = Modifier.padding(8.dp)
                    )
                }
            }
        }
    }
}

private fun openMediaUri(
    context: Context,
    item: DownloadEntity,
    onMessage: (String) -> Unit
) {
    val uriStr = item.outputUri
    if (!MediaStoreExporter.isUriAccessible(context, uriStr)) {
        onMessage("This file is no longer accessible. It may have been moved or deleted.")
        return
    }
    val uri = Uri.parse(uriStr)
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, item.mimeType ?: "*/*")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    try {
        context.startActivity(Intent.createChooser(intent, "Open with"))
    } catch (_: ActivityNotFoundException) {
        onMessage("No app found to open this file.")
    } catch (_: SecurityException) {
        onMessage("Permission denied while opening this file.")
    } catch (_: Exception) {
        onMessage("Unable to open this file.")
    }
}

private fun shareMediaUri(
    context: Context,
    item: DownloadEntity,
    onMessage: (String) -> Unit
) {
    val uriStr = item.outputUri
    if (!MediaStoreExporter.isUriAccessible(context, uriStr)) {
        onMessage("This file is no longer accessible. It may have been moved or deleted.")
        return
    }
    val uri = Uri.parse(uriStr)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = item.mimeType ?: "*/*"
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newRawUri(item.title, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    try {
        context.startActivity(Intent.createChooser(intent, "Share ${item.title}"))
    } catch (_: ActivityNotFoundException) {
        onMessage("No app found to share this file.")
    } catch (_: SecurityException) {
        onMessage("Permission denied while sharing this file.")
    } catch (_: Exception) {
        onMessage("Unable to share this file.")
    }
}
