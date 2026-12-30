package com.example.update

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.components.ChamferPanel
import com.example.ui.theme.LocalDoomPalette
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DoomUpdatePanel(
    state: UpdateUiState,
    onCheckForUpdates: () -> Unit,
    onDownloadAndInstall: () -> Unit,
    onCancelDownload: () -> Unit,
    onInstallVerified: () -> Unit,
    onDismissUpdate: () -> Unit,
    onIntervalHoursChanged: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val pal = LocalDoomPalette.current
    val statusColor = when (state.status) {
        UpdateCheckStatus.YOU_ARE_UP_TO_DATE,
        UpdateCheckStatus.SIGNATURE_VERIFIED,
        UpdateCheckStatus.READY_TO_INSTALL -> pal.green
        UpdateCheckStatus.NEW_UPDATE_AVAILABLE,
        UpdateCheckStatus.CHECKING_FOR_UPDATES,
        UpdateCheckStatus.DOWNLOADING_UPDATE,
        UpdateCheckStatus.VERIFYING_APK -> pal.pri
        UpdateCheckStatus.INSTALLATION_REQUIRED -> pal.acc2
        UpdateCheckStatus.DOWNLOAD_FAILED,
        UpdateCheckStatus.NO_INTERNET,
        UpdateCheckStatus.RELEASE_NOT_FOUND,
        UpdateCheckStatus.INVALID_RELEASE,
        UpdateCheckStatus.INCOMPATIBLE_UPDATE,
        UpdateCheckStatus.UPDATE_FAILED -> pal.red
        UpdateCheckStatus.IDLE -> pal.textDim
    }

    ChamferPanel(
        title = stringResource(R.string.panel_updates),
        code = state.status.badgeLabel,
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Installed: v${state.installedVersionName} (versionCode ${state.installedVersionCode})",
                    style = MaterialTheme.typography.bodySmall,
                    color = pal.white
                )
                val lastCheckText = if (state.lastCheckedAtMs > 0L) {
                    val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
                    "Last check: ${fmt.format(Date(state.lastCheckedAtMs))}"
                } else {
                    "Last check: Never"
                }
                Text(
                    text = "$lastCheckText · Source: GitHub Releases",
                    style = MaterialTheme.typography.labelSmall,
                    color = pal.textDim
                )
            }
            Icon(
                imageVector = Icons.Default.SystemUpdate,
                contentDescription = "DOOM Software Updates",
                tint = statusColor,
                modifier = Modifier.size(22.dp)
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(pal.panel2, RoundedCornerShape(4.dp))
                .border(1.dp, statusColor.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                .padding(10.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = state.status.categoryCode,
                    style = MaterialTheme.typography.labelSmall,
                    color = statusColor,
                    modifier = Modifier.testTag("update_status_badge")
                )
                Text(
                    text = state.statusMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = pal.white,
                    modifier = Modifier.testTag("update_status_message")
                )
            }
        }

        val release = state.availableRelease
        if (release != null) {
            Spacer(modifier = Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(pal.panel2, RoundedCornerShape(4.dp))
                    .border(1.dp, pal.border, RoundedCornerShape(4.dp))
                    .padding(10.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "${release.releaseName} (${release.tagName} · code ${release.versionCode})",
                        style = MaterialTheme.typography.titleSmall,
                        color = pal.pri
                    )
                    val sizeMb = if (release.apkAsset.sizeBytes > 0L) {
                        String.format(Locale.US, "%.1f MB", release.apkAsset.sizeBytes / (1024.0 * 1024.0))
                    } else {
                        "Unknown size"
                    }
                    val datePart = release.publishedAt.takeIf { it.isNotBlank() }?.take(10) ?: "Unknown date"
                    Text(
                        text = "Asset: ${release.apkAsset.name} · $sizeMb · Published $datePart",
                        style = MaterialTheme.typography.labelSmall,
                        color = pal.textDim
                    )
                    if (release.releaseNotes.isNotBlank()) {
                        Text(
                            text = release.releaseNotes.take(420),
                            style = MaterialTheme.typography.bodySmall,
                            color = pal.white
                        )
                    }
                    if (!state.verifiedCertSha256.isNullOrBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.VerifiedUser,
                                contentDescription = "Signing certificate verified",
                                tint = pal.green,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Cert SHA-256 verified: ${state.verifiedCertSha256.take(16)}…",
                                style = MaterialTheme.typography.labelSmall,
                                color = pal.green
                            )
                        }
                    }
                }
            }
        }

        if (state.status == UpdateCheckStatus.DOWNLOADING_UPDATE) {
            Spacer(modifier = Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = { state.downloadProgressFraction },
                modifier = Modifier.fillMaxWidth(),
                color = pal.pri,
                trackColor = pal.panel2
            )
            if (state.downloadTotalBytes > 0L) {
                Spacer(modifier = Modifier.height(4.dp))
                val dlMb = state.downloadProgressBytes / (1024.0 * 1024.0)
                val totMb = state.downloadTotalBytes / (1024.0 * 1024.0)
                Text(
                    text = String.format(Locale.US, "%.1f / %.1f MB", dlMb, totMb),
                    style = MaterialTheme.typography.labelSmall,
                    color = pal.textDim
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        when (state.status) {
            UpdateCheckStatus.DOWNLOADING_UPDATE -> {
                OutlinedButton(
                    onClick = onCancelDownload,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("cancel_update_download_button")
                ) {
                    Text(stringResource(R.string.action_cancel_download), style = MaterialTheme.typography.labelSmall, color = pal.red)
                }
            }

            UpdateCheckStatus.SIGNATURE_VERIFIED,
            UpdateCheckStatus.READY_TO_INSTALL -> {
                Button(
                    onClick = onInstallVerified,
                    colors = ButtonDefaults.buttonColors(containerColor = pal.green, contentColor = pal.dark),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("install_verified_update_button")
                ) {
                    Icon(Icons.Default.InstallMobile, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.action_install_verified), style = MaterialTheme.typography.labelSmall)
                }
            }

            UpdateCheckStatus.INSTALLATION_REQUIRED -> {
                Button(
                    onClick = onInstallVerified,
                    colors = ButtonDefaults.buttonColors(containerColor = pal.acc2, contentColor = pal.dark),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("authorize_install_source_button")
                ) {
                    Icon(Icons.Default.Security, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.action_authorize_install), style = MaterialTheme.typography.labelSmall)
                }
            }

            UpdateCheckStatus.NEW_UPDATE_AVAILABLE -> {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = onDownloadAndInstall,
                        colors = ButtonDefaults.buttonColors(containerColor = pal.pri, contentColor = pal.dark),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("download_install_update_button")
                    ) {
                        Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.action_download_install), style = MaterialTheme.typography.labelSmall)
                    }
                    if (!state.isVersionSuppressed) {
                        OutlinedButton(
                            onClick = onDismissUpdate,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("dismiss_update_button")
                        ) {
                            Text("DISMISS", style = MaterialTheme.typography.labelSmall, color = pal.textDim)
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
            }

            else -> Unit
        }

        if (state.status != UpdateCheckStatus.DOWNLOADING_UPDATE) {
            OutlinedButton(
                onClick = onCheckForUpdates,
                enabled = !state.isBusy,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("check_updates_button")
            ) {
                Icon(Icons.Default.Refresh, contentDescription = null, tint = pal.pri, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.action_check_updates), style = MaterialTheme.typography.labelSmall, color = pal.pri)
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        Text("Automatic background check cadence", style = MaterialTheme.typography.labelSmall, color = pal.textDim)
        Spacer(modifier = Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            listOf(12L to "EVERY 12H", 24L to "EVERY 24H", 0L to "MANUAL").forEach { (hours, label) ->
                val active = state.checkIntervalHours == hours
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .background(if (active) pal.priGhost else pal.panel2, RoundedCornerShape(3.dp))
                        .border(1.dp, if (active) pal.pri else pal.border, RoundedCornerShape(3.dp))
                        .clickable { onIntervalHoursChanged(hours) }
                        .padding(vertical = 12.dp)
                        .testTag("update_cadence_$hours"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(label, style = MaterialTheme.typography.labelSmall, color = if (active) pal.pri else pal.textDim)
                }
            }
        }
    }
}
