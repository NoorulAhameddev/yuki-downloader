package com.yuki.downloader.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.PlaylistPlay
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.yuki.downloader.data.DownloadEntity
import com.yuki.downloader.data.DownloadFormat
import com.yuki.downloader.data.DownloadStatus
import com.yuki.downloader.data.ProbedMedia
import com.yuki.downloader.data.QualityOption
import com.yuki.downloader.engine.FormatParser
import com.yuki.downloader.ui.PlaylistMode
import com.yuki.downloader.ui.ProbeUiState
import com.yuki.downloader.ui.YukiViewModel
import com.yuki.downloader.ui.theme.YukiColors

@Composable
fun HomeScreen(
    urlInput: String,
    probeState: ProbeUiState,
    selectedFormat: DownloadFormat,
    selectedQualityId: String?,
    playlistMode: PlaylistMode,
    selectedEntryIds: Set<String>,
    playlistSearch: String,
    ytDlpVersion: String,
    activeDownload: DownloadEntity?,
    viewModel: YukiViewModel,
    onOpenSettings: () -> Unit,
    onOpenQueue: () -> Unit
) {
    val clipboard = LocalClipboardManager.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(YukiColors.Black)
    ) {
        // Header bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "YUKI",
                    style = MaterialTheme.typography.headlineSmall.copy(
                        letterSpacing = 1.6.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    color = YukiColors.TextPrimary
                )
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    color = YukiColors.IceMuted,
                    shape = RoundedCornerShape(6.dp),
                    border = BorderStroke(1.dp, YukiColors.Border)
                ) {
                    Text(
                        text = ytDlpVersion,
                        style = MaterialTheme.typography.labelSmall,
                        color = YukiColors.Ice,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                    )
                }
            }
            IconButton(onClick = onOpenSettings) {
                Icon(
                    imageVector = Icons.Outlined.Settings,
                    contentDescription = "Settings",
                    tint = YukiColors.TextSecondary
                )
            }
        }

        // Active background download status strip
        if (activeDownload != null && activeDownload.status == DownloadStatus.RUNNING) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .clickable(onClick = onOpenQueue),
                color = YukiColors.Surface2,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, YukiColors.Border)
            ) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = activeDownload.title,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = activeDownload.statusLine,
                            style = MaterialTheme.typography.labelSmall,
                            color = YukiColors.Ice
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    LinearProgressIndicator(
                        progress = { (activeDownload.progress / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(RoundedCornerShape(2.dp)),
                        color = YukiColors.IceStrong,
                        trackColor = YukiColors.Border
                    )
                }
            }
        }

        // Instant URL Bar
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            OutlinedTextField(
                value = urlInput,
                onValueChange = viewModel::onUrlInputChanged,
                modifier = Modifier.fillMaxWidth(),
                placeholder = {
                    Text(
                        text = "Paste link (YouTube, IG, X, Reddit...)",
                        color = YukiColors.TextSecondary,
                        fontSize = 13.5.sp
                    )
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { viewModel.probeCurrentUrl() }),
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (urlInput.isNotBlank()) {
                            IconButton(onClick = viewModel::clearProbe) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = "Clear",
                                    tint = YukiColors.TextSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        } else {
                            IconButton(
                                onClick = {
                                    val clip = clipboard.getText()?.text
                                    if (!clip.isNullOrBlank()) {
                                        viewModel.handleIncomingText(clip, autoProbe = true)
                                    }
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.ContentPaste,
                                    contentDescription = "Paste",
                                    tint = YukiColors.Ice,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                    }
                },
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = YukiColors.Surface1,
                    unfocusedContainerColor = YukiColors.Surface1,
                    focusedBorderColor = YukiColors.IceStrong,
                    unfocusedBorderColor = YukiColors.Border,
                    focusedTextColor = YukiColors.TextPrimary,
                    unfocusedTextColor = YukiColors.TextPrimary,
                    cursorColor = YukiColors.Ice
                )
            )

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        if (urlInput.isBlank()) {
                            val clip = clipboard.getText()?.text
                            if (!clip.isNullOrBlank()) {
                                viewModel.handleIncomingText(clip, autoProbe = true)
                                return@Button
                            }
                        }
                        viewModel.probeCurrentUrl()
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = YukiColors.IceMuted,
                        contentColor = YukiColors.Ice
                    ),
                    border = BorderStroke(1.dp, YukiColors.IceStrong.copy(alpha = 0.4f))
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Search,
                        contentDescription = null,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (urlInput.isBlank()) "Paste & Fetch Qualities" else "Fetch Qualities",
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        // Main Content Body
        Box(modifier = Modifier.weight(1f)) {
            when (probeState) {
                ProbeUiState.Idle -> IdlePromptView()
                is ProbeUiState.Loading -> ProbingView(
                    url = probeState.url,
                    onCancel = viewModel::cancelProbe
                )
                is ProbeUiState.Error -> ProbeErrorView(
                    message = probeState.message,
                    onRetry = viewModel::probeCurrentUrl
                )
                is ProbeUiState.Ready -> ProbedMediaPanel(
                    media = probeState.media,
                    selectedFormat = selectedFormat,
                    selectedQualityId = selectedQualityId,
                    playlistMode = playlistMode,
                    selectedEntryIds = selectedEntryIds,
                    playlistSearch = playlistSearch,
                    options = viewModel.optionsFor(probeState.media, selectedFormat),
                    viewModel = viewModel
                )
            }
        }
    }
}

@Composable
private fun IdlePromptView() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "Paste a link or Share from any app",
            style = MaterialTheme.typography.titleMedium,
            color = YukiColors.TextPrimary
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Videos, Shorts, and Playlists • Saved to Downloads/Yuki Downloader",
            style = MaterialTheme.typography.labelMedium,
            color = YukiColors.TextSecondary
        )
        Spacer(modifier = Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("MP4", "MP3", "Original").forEach { tag ->
                Surface(
                    color = YukiColors.Surface1,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, YukiColors.Border)
                ) {
                    Text(
                        text = tag,
                        style = MaterialTheme.typography.labelSmall,
                        color = YukiColors.Ice,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ProbingView(url: String, onCancel: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Surface(
            color = YukiColors.Surface1,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, YukiColors.Border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "Inspecting formats...",
                    style = MaterialTheme.typography.titleMedium,
                    color = YukiColors.Ice
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = url,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(12.dp))
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp),
                    color = YukiColors.IceStrong,
                    trackColor = YukiColors.Border
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = onCancel,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, YukiColors.Border)
                ) {
                    Text("Cancel", color = YukiColors.TextSecondary)
                }
            }
        }
    }
}

@Composable
private fun ProbeErrorView(message: String, onRetry: () -> Unit) {
    Surface(
        color = YukiColors.Surface1,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, YukiColors.Danger.copy(alpha = 0.4f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "Could not fetch media info",
                style = MaterialTheme.typography.titleMedium,
                color = YukiColors.Danger
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.labelSmall,
                color = YukiColors.TextSecondary
            )
            Spacer(modifier = Modifier.height(12.dp))
            OutlinedButton(
                onClick = onRetry,
                border = BorderStroke(1.dp, YukiColors.Border)
            ) {
                Text("Retry", color = YukiColors.Ice)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProbedMediaPanel(
    media: ProbedMedia,
    selectedFormat: DownloadFormat,
    selectedQualityId: String?,
    playlistMode: PlaylistMode,
    selectedEntryIds: Set<String>,
    playlistSearch: String,
    options: List<QualityOption>,
    viewModel: YukiViewModel
) {
    val chosenOption = options.firstOrNull { it.id == selectedQualityId } ?: options.firstOrNull()
    val filteredEntries = if (playlistSearch.isBlank()) {
        media.playlistEntries
    } else {
        media.playlistEntries.filter { it.title.contains(playlistSearch, ignoreCase = true) }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Preview Card
            item {
                Surface(
                    color = YukiColors.Surface1,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, YukiColors.Border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!media.thumbnailUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = media.thumbnailUrl,
                                contentDescription = media.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(width = 104.dp, height = 62.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(YukiColors.Surface2)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                media.extractorName?.let { ext ->
                                    Text(
                                        text = ext.uppercase(),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = YukiColors.Ice
                                    )
                                }
                                if (media.isPlaylist) {
                                    Text(
                                        text = "PLAYLIST • ${media.playlistEntries.size}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = YukiColors.Warning
                                    )
                                } else {
                                    FormatParser.formatDuration(media.durationSeconds)?.let { dur ->
                                        Text(
                                            text = dur,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = YukiColors.TextSecondary
                                        )
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = media.title,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            media.uploader?.let { up ->
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = up,
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            // Format Segmented Switch
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    DownloadFormat.entries.forEach { fmt ->
                        val active = fmt == selectedFormat
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .clickable { viewModel.selectFormat(fmt) },
                            color = if (active) YukiColors.IceMuted else YukiColors.Surface1,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(
                                1.dp,
                                if (active) YukiColors.IceStrong else YukiColors.Border
                            )
                        ) {
                            Column(
                                modifier = Modifier.padding(vertical = 9.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = fmt.label,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.5.sp,
                                    color = if (active) YukiColors.Ice else YukiColors.TextPrimary
                                )
                                Text(
                                    text = fmt.shortDesc,
                                    fontSize = 10.5.sp,
                                    color = YukiColors.TextSecondary
                                )
                            }
                        }
                    }
                }
            }

            // Quality Selection Grid
            item {
                Text(
                    text = "SELECT QUALITY",
                    style = MaterialTheme.typography.labelSmall,
                    color = YukiColors.TextSecondary
                )
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    options.forEach { option ->
                        val selected = option.id == chosenOption?.id
                        val sizeStr = FormatParser.formatBytes(option.estimatedBytes)
                        Surface(
                            modifier = Modifier.clickable { viewModel.selectQuality(option) },
                            color = if (selected) YukiColors.IceMuted else YukiColors.Surface1,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(
                                1.dp,
                                if (selected) YukiColors.IceStrong else YukiColors.Border
                            )
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                                Text(
                                    text = option.label,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp,
                                    color = if (selected) YukiColors.Ice else YukiColors.TextPrimary
                                )
                                Text(
                                    text = if (sizeStr != null) "${option.detail} • ~$sizeStr" else option.detail,
                                    fontSize = 11.sp,
                                    color = YukiColors.TextSecondary
                                )
                            }
                        }
                    }
                }
            }

            // Playlist Mode & Selective Video List
            if (media.isPlaylist) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            PlaylistModeButton(
                                title = "Download All (${media.playlistEntries.size})",
                                active = playlistMode == PlaylistMode.ALL,
                                onClick = { viewModel.setPlaylistMode(PlaylistMode.ALL) },
                                modifier = Modifier.weight(1f)
                            )
                            PlaylistModeButton(
                                title = "Select Videos (${selectedEntryIds.size})",
                                active = playlistMode == PlaylistMode.SELECTIVE,
                                onClick = { viewModel.setPlaylistMode(PlaylistMode.SELECTIVE) },
                                modifier = Modifier.weight(1f)
                            )
                        }

                        if (playlistMode == PlaylistMode.SELECTIVE) {
                            OutlinedTextField(
                                value = playlistSearch,
                                onValueChange = viewModel::setPlaylistSearch,
                                modifier = Modifier.fillMaxWidth(),
                                placeholder = { Text("Filter playlist videos...", fontSize = 13.sp) },
                                singleLine = true,
                                shape = RoundedCornerShape(10.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedContainerColor = YukiColors.Surface1,
                                    unfocusedContainerColor = YukiColors.Surface1,
                                    focusedBorderColor = YukiColors.IceStrong,
                                    unfocusedBorderColor = YukiColors.Border
                                )
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${selectedEntryIds.size} of ${media.playlistEntries.size} selected",
                                    style = MaterialTheme.typography.labelSmall
                                )
                                Row {
                                    TextButton(onClick = viewModel::selectAllPlaylistEntries) {
                                        Text("All", color = YukiColors.Ice)
                                    }
                                    TextButton(onClick = viewModel::clearPlaylistEntries) {
                                        Text("None", color = YukiColors.TextSecondary)
                                    }
                                }
                            }
                        }
                    }
                }

                if (playlistMode == PlaylistMode.SELECTIVE) {
                    items(filteredEntries, key = { it.id }) { entry ->
                        val checked = entry.id in selectedEntryIds
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { viewModel.togglePlaylistEntry(entry.id) },
                            color = YukiColors.Surface1,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(
                                1.dp,
                                if (checked) YukiColors.IceStrong.copy(alpha = 0.5f) else YukiColors.Border
                            )
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { viewModel.togglePlaylistEntry(entry.id) },
                                    colors = CheckboxDefaults.colors(
                                        checkedColor = YukiColors.IceStrong,
                                        checkmarkColor = YukiColors.Black
                                    )
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = entry.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    FormatParser.formatDuration(entry.durationSeconds)?.let { dur ->
                                        Text(
                                            text = dur,
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Sticky Instant Download Action Bar
        Surface(
            color = YukiColors.Black,
            border = BorderStroke(1.dp, YukiColors.Border),
            modifier = Modifier.fillMaxWidth()
        ) {
            val count = if (!media.isPlaylist) 1 else if (playlistMode == PlaylistMode.ALL) media.playlistEntries.size else selectedEntryIds.size
            val actionText = if (media.isPlaylist) {
                "Queue $count Videos • ${selectedFormat.label} (${chosenOption?.label ?: ""})"
            } else {
                "Download ${selectedFormat.label} • ${chosenOption?.label ?: "Best"}"
            }

            Button(
                onClick = viewModel::enqueueSelectedDownload,
                enabled = count > 0,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .height(48.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = YukiColors.IceStrong,
                    contentColor = YukiColors.Black
                )
            ) {
                Icon(
                    imageVector = if (media.isPlaylist) Icons.Outlined.PlaylistPlay else Icons.Outlined.Download,
                    contentDescription = null,
                    modifier = Modifier.size(19.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = actionText,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun PlaylistModeButton(
    title: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.clickable(onClick = onClick),
        color = if (active) YukiColors.IceMuted else YukiColors.Surface1,
        shape = RoundedCornerShape(9.dp),
        border = BorderStroke(1.dp, if (active) YukiColors.IceStrong else YukiColors.Border)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            color = if (active) YukiColors.Ice else YukiColors.TextSecondary,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp)
        )
    }
}
