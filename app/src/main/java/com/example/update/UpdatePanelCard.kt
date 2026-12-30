package com.example.update

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.components.ChamferPanel
import com.example.ui.components.DoomIconHalo
import com.example.ui.components.DoomPrimaryButton
import com.example.ui.components.DoomProgressBar
import com.example.ui.components.DoomSecondaryButton
import com.example.ui.components.DoomSegmentedControl
import com.example.ui.components.DoomStatusBadge
import com.example.ui.theme.JetBrainsMonoFontFamily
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
    val pulseStatus = state.status == UpdateCheckStatus.CHECKING_FOR_UPDATES ||
        state.status == UpdateCheckStatus.DOWNLOADING_UPDATE ||
        state.status == UpdateCheckStatus.VERIFYING_APK

    val cadenceHours = listOf(12L, 24L, 0L)
    val selectedCadenceIdx = cadenceHours.indexOf(state.checkIntervalHours).takeIf { it >= 0 } ?: 1

    ChamferPanel(
        title = stringResource(R.string.panel_updates),
        code = state.status.badgeLabel,
        accent = statusColor,
        headerIcon = Icons.Default.SystemUpdate,
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            DoomIconHalo(
                icon = Icons.Default.SystemUpdate,
                color = statusColor,
                size = 40.dp,
                iconSize = 20.dp,
                contentDescription = "DOOM Software Updates"
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Installed: v${state.installedVersionName} (code ${state.installedVersionCode})",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    color = pal.white
                )
                val lastCheckText = if (state.lastCheckedAtMs > 0L) {
                    val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
                    "Last check: ${fmt.format(Date(state.lastCheckedAtMs))}"
                } else {
                    "Last check: Never"
                }
                Text(
                    text = "$lastCheckText · GitHub Releases",
                    style = MaterialTheme.typography.labelSmall,
                    color = pal.textDim
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(pal.obsidianVoid.copy(alpha = 0.8f))
                .border(1.dp, statusColor.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            DoomStatusBadge(
                label = state.status.categoryCode,
                color = statusColor,
                pulse = pulseStatus,
                modifier = Modifier.testTag("update_status_badge")
            )
            Text(
                text = state.statusMessage,
                style = MaterialTheme.typography.bodySmall,
                color = pal.text,
                modifier = Modifier.testTag("update_status_message")
            )
        }

        val release = state.availableRelease
        if (release != null) {
            Spacer(modifier = Modifier.height(10.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(pal.panel2.copy(alpha = 0.72f))
                    .border(1.dp, pal.borderB.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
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
                    text = "${release.apkAsset.name} · $sizeMb · Published $datePart",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = JetBrainsMonoFontFamily,
                    color = pal.textDim
                )
                if (release.releaseNotes.isNotBlank()) {
                    Text(
                        text = release.releaseNotes.take(420),
                        style = MaterialTheme.typography.bodySmall,
                        color = pal.textMed
                    )
                }
                if (!state.verifiedCertSha256.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    DoomStatusBadge(
                        label = "Cert SHA-256: ${state.verifiedCertSha256.take(16)}…",
                        color = pal.green,
                        icon = Icons.Default.VerifiedUser
                    )
                }
            }
        }

        if (state.status == UpdateCheckStatus.DOWNLOADING_UPDATE) {
            Spacer(modifier = Modifier.height(10.dp))
            DoomProgressBar(
                progress = state.downloadProgressFraction,
                color = pal.pri,
                height = 7.dp
            )
            if (state.downloadTotalBytes > 0L) {
                Spacer(modifier = Modifier.height(5.dp))
                val dlMb = state.downloadProgressBytes / (1024.0 * 1024.0)
                val totMb = state.downloadTotalBytes / (1024.0 * 1024.0)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${(state.downloadProgressFraction * 100).toInt()}%",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = JetBrainsMonoFontFamily,
                        color = pal.pri
                    )
                    Text(
                        text = String.format(Locale.US, "%.1f / %.1f MB", dlMb, totMb),
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = JetBrainsMonoFontFamily,
                        color = pal.textDim
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        when (state.status) {
            UpdateCheckStatus.DOWNLOADING_UPDATE -> {
                DoomSecondaryButton(
                    text = stringResource(R.string.action_cancel_download),
                    icon = Icons.Default.Close,
                    accent = pal.red,
                    onClick = onCancelDownload,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("cancel_update_download_button")
                )
            }

            UpdateCheckStatus.SIGNATURE_VERIFIED,
            UpdateCheckStatus.READY_TO_INSTALL -> {
                DoomPrimaryButton(
                    text = stringResource(R.string.action_install_verified),
                    icon = Icons.Default.InstallMobile,
                    accent = pal.green,
                    onClick = onInstallVerified,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("install_verified_update_button")
                )
            }

            UpdateCheckStatus.INSTALLATION_REQUIRED -> {
                DoomPrimaryButton(
                    text = stringResource(R.string.action_authorize_install),
                    icon = Icons.Default.Security,
                    accent = pal.acc2,
                    onClick = onInstallVerified,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("authorize_install_source_button")
                )
            }

            UpdateCheckStatus.NEW_UPDATE_AVAILABLE -> {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    DoomPrimaryButton(
                        text = stringResource(R.string.action_download_install),
                        icon = Icons.Default.CloudDownload,
                        onClick = onDownloadAndInstall,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("download_install_update_button")
                    )
                    if (!state.isVersionSuppressed) {
                        DoomSecondaryButton(
                            text = "DISMISS",
                            accent = pal.textMed,
                            onClick = onDismissUpdate,
                            modifier = Modifier.testTag("dismiss_update_button")
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
            }

            else -> Unit
        }

        if (state.status != UpdateCheckStatus.DOWNLOADING_UPDATE) {
            DoomSecondaryButton(
                text = stringResource(R.string.action_check_updates),
                icon = Icons.Default.Refresh,
                enabled = !state.isBusy,
                onClick = onCheckForUpdates,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("check_updates_button")
            )
        }

        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = "Automatic background check cadence",
            style = MaterialTheme.typography.labelSmall,
            color = pal.textDim
        )
        Spacer(modifier = Modifier.height(6.dp))
        DoomSegmentedControl(
            items = listOf(
                "EVERY 12H" to "update_cadence_12",
                "EVERY 24H" to "update_cadence_24",
                "MANUAL" to "update_cadence_0"
            ),
            selectedIndex = selectedCadenceIdx,
            onSelect = { idx -> onIntervalHoursChanged(cadenceHours[idx]) }
        )
    }
}
