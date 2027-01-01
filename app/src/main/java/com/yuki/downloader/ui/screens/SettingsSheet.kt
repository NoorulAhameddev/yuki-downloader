package com.yuki.downloader.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.yuki.downloader.data.DownloadFormat
import com.yuki.downloader.data.YukiSettings
import com.yuki.downloader.engine.YukiEngine
import com.yuki.downloader.ui.theme.YukiColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(
    settings: YukiSettings,
    ytDlpVersion: String,
    isUpdating: Boolean,
    onUpdateSettings: ((YukiSettings) -> YukiSettings) -> Unit,
    onUpdateYtDlp: () -> Unit,
    onDismiss: () -> Unit,
    isEngineBusy: Boolean = false
) {
    val engineBusyState by YukiEngine.isBusy.collectAsState()
    val waitForActiveOperation = (isEngineBusy || engineBusyState) && !isUpdating

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = YukiColors.Surface1,
        contentColor = YukiColors.TextPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "Yuki Settings",
                style = MaterialTheme.typography.headlineSmall
            )

            // Default Format
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("DEFAULT FORMAT", style = MaterialTheme.typography.labelSmall)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    DownloadFormat.entries.forEach { fmt ->
                        val active = settings.defaultFormat == fmt
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .clickable { onUpdateSettings { it.copy(defaultFormat = fmt) } },
                            color = if (active) YukiColors.IceMuted else YukiColors.Surface2,
                            shape = RoundedCornerShape(9.dp),
                            border = BorderStroke(1.dp, if (active) YukiColors.IceStrong else YukiColors.Border)
                        ) {
                            Text(
                                text = fmt.label,
                                fontWeight = FontWeight.SemiBold,
                                color = if (active) YukiColors.Ice else YukiColors.TextPrimary,
                                modifier = Modifier.padding(vertical = 10.dp, horizontal = 12.dp)
                            )
                        }
                    }
                }
            }

            SettingToggleRow(
                title = "Embed Metadata & Thumbnails",
                subtitle = "Writes title, artist, and cover art into MP4/MP3",
                checked = settings.embedMetadata,
                onCheckedChange = { v -> onUpdateSettings { it.copy(embedMetadata = v) } }
            )

            SettingToggleRow(
                title = "SponsorBlock Removal",
                subtitle = "Strip sponsor & self-promo segments (may re-encode Original)",
                checked = settings.sponsorBlockEnabled,
                onCheckedChange = { v -> onUpdateSettings { it.copy(sponsorBlockEnabled = v) } }
            )

            SettingToggleRow(
                title = "Use Nightly yt-dlp Channel",
                subtitle = "Faster YouTube fixes (default: Stable)",
                checked = settings.ytDlpNightly,
                onCheckedChange = { v -> onUpdateSettings { it.copy(ytDlpNightly = v) } }
            )

            // Update yt-dlp
            Surface(
                color = YukiColors.Surface2,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, YukiColors.Border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("yt-dlp Engine", style = MaterialTheme.typography.titleMedium)
                        Text("Current: $ytDlpVersion", style = MaterialTheme.typography.labelSmall)
                        if (waitForActiveOperation) {
                            Text(
                                text = "Wait for active download/probe to finish",
                                style = MaterialTheme.typography.labelSmall,
                                color = YukiColors.Warning
                            )
                        }
                    }
                    Button(
                        onClick = onUpdateYtDlp,
                        enabled = !isUpdating && !waitForActiveOperation,
                        shape = RoundedCornerShape(9.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = YukiColors.IceMuted,
                            contentColor = YukiColors.Ice
                        ),
                        border = BorderStroke(1.dp, YukiColors.IceStrong.copy(alpha = 0.5f))
                    ) {
                        if (isUpdating) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = YukiColors.Ice
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                        }
                        Text(if (isUpdating) "Updating..." else "Update")
                    }
                }
            }

            // Custom Extra yt-dlp Flags
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("POWER-USER EXTRA FLAGS (OPTIONAL)", style = MaterialTheme.typography.labelSmall)
                OutlinedTextField(
                    value = settings.customArgs,
                    onValueChange = { v -> onUpdateSettings { it.copy(customArgs = v) } },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("e.g. --sub-langs en --write-subs") },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = YukiColors.Black,
                        unfocusedContainerColor = YukiColors.Black,
                        focusedBorderColor = YukiColors.IceStrong,
                        unfocusedBorderColor = YukiColors.Border
                    )
                )
            }

            Text(
                text = "Storage: Downloads/Yuki Downloader/ • No account or login used • Max 1 active download",
                style = MaterialTheme.typography.labelSmall,
                color = YukiColors.TextSecondary
            )

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.titleMedium)
            Text(text = subtitle, style = MaterialTheme.typography.labelMedium)
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = YukiColors.Black,
                checkedTrackColor = YukiColors.IceStrong,
                uncheckedThumbColor = YukiColors.TextSecondary,
                uncheckedTrackColor = YukiColors.Surface2
            )
        )
    }
}
