package com.example.ai.offline

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeveloperBoard
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.ModelTraining
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.components.ChamferPanel
import com.example.ui.components.DataRow
import com.example.ui.components.DoomAmbientBackdrop
import com.example.ui.components.DoomIconHalo
import com.example.ui.components.DoomIdentityBadge
import com.example.ui.components.DoomPrimaryButton
import com.example.ui.components.DoomProgressBar
import com.example.ui.components.DoomSecondaryButton
import com.example.ui.components.DoomStatusBadge
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalDoomPalette
import kotlinx.coroutines.launch

@Composable
fun OfflineAiSetupScreen(
    modelManager: OfflineModelManager,
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    if (onBack != null) {
        BackHandler(onBack = onBack)
    }

    val pal = LocalDoomPalette.current
    val clipboardManager = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val hardware by modelManager.hardwareProfile.collectAsStateWithLifecycle()
    val selection by modelManager.selectionResult.collectAsStateWithLifecycle()
    val progress by modelManager.downloadManager.progress.collectAsStateWithLifecycle()
    val selectedId by modelManager.selectedVariantId.collectAsStateWithLifecycle(initialValue = null)
    val installedId by modelManager.installedVariantId.collectAsStateWithLifecycle(initialValue = null)
    val persisted by modelManager.persistedProfile.collectAsStateWithLifecycle(initialValue = PersistedDeviceProfileState())
    val runtimeState by modelManager.runtime.state.collectAsStateWithLifecycle()
    val activeBackend by modelManager.runtime.activeBackend.collectAsStateWithLifecycle()
    val runtimeLastError by modelManager.runtime.lastError.collectAsStateWithLifecycle()
    val runtimeErrorCategory by modelManager.runtime.errorCategory.collectAsStateWithLifecycle()
    val benchmark by modelManager.lastBenchmark.collectAsStateWithLifecycle()
    val deviceReport by modelManager.deviceTestReport.collectAsStateWithLifecycle()

    var showDownloadConfirm by remember { mutableStateOf(false) }
    var reportCopiedNotice by remember { mutableStateOf(false) }

    val entry: ModelManifestEntry? = selection.entry
        ?: selectedId?.let { OfflineModelCatalog.findVariant(it) }
    val localFile = entry?.let { modelManager.getLocalModelFile(it.variantId) }
    val isInstalled = entry != null && installedId == entry.variantId && localFile != null
    val hasRollback = persisted.rollbackVariantId.isNotBlank() && persisted.rollbackFilePath.isNotBlank()

    DoomAmbientBackdrop(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
        ) {
            if (onBack != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(pal.obsidianVoid.copy(alpha = 0.85f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.testTag("offline_ai_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back",
                                tint = pal.pri
                            )
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                        DoomIdentityBadge(size = 30.dp)
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "ADAPTIVE OFFLINE AI",
                                style = MaterialTheme.typography.titleMedium,
                                color = pal.white,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "On-Device Inference & Verification Console",
                                style = MaterialTheme.typography.labelSmall,
                                color = pal.textDim
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(pal.borderB.copy(alpha = 0.55f))
                    )
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    ChamferPanel(
                        title = "ADAPTIVE OFFLINE AI",
                        code = "PROFILE & VERIFY",
                        headerIcon = Icons.Default.Memory,
                        accent = pal.pri
                    ) {
                        Text(
                            text = "DOOM profiles device ABI, CPU features, RAM headroom alongside the 1 GB wake-word budget, storage, and accelerator support before authorizing any offline model.",
                            style = MaterialTheme.typography.bodySmall,
                            color = pal.textMed
                        )
                    }
                }

                item {
                    ChamferPanel(
                        title = "HARDWARE CAPABILITY PROFILE",
                        code = hardware.profile.name,
                        headerIcon = Icons.Default.DeveloperBoard,
                        accent = if (selection.isSupported) pal.pri else pal.red
                    ) {
                        DataRow("DEVICE", "${hardware.manufacturer} ${hardware.model}".trim(), showDivider = true)
                        DataRow("ANDROID", "${hardware.androidVersion} (API ${hardware.apiLevel})", showDivider = true)
                        DataRow("CPU CORES", "${hardware.cpuCores} cores (${hardware.abis.joinToString(", ")})", showDivider = true)
                        DataRow(
                            "CPU SIMD",
                            if (hardware.cpuFeatures.isNotEmpty()) hardware.cpuFeatures.joinToString(" ") else "Not exposed / JVM",
                            showDivider = true
                        )
                        DataRow("SYSTEM RAM", "${hardware.totalRamMb} MB total (${hardware.availableRamMb} MB free)", showDivider = true)
                        DataRow("FREE STORAGE", "${hardware.availableStorageMb} MB", showDivider = true)
                        DataRow("GPU PROBE", hardware.gpuSummary, showDivider = true)
                        DataRow("NPU PROBE", hardware.npuStatus, valueColor = pal.textMed, showDivider = true)
                        DataRow("BACKEND", hardware.recommendedBackend.label, valueColor = pal.pri, showDivider = true)
                        DataRow(
                            "COMPATIBILITY",
                            if (selection.isSupported) "SUPPORTED" else "UNSUPPORTED",
                            valueColor = if (selection.isSupported) pal.green else pal.red
                        )
                        if (!selection.isSupported || !hardware.compatible) {
                            Spacer(modifier = Modifier.height(10.dp))
                            OfflineErrorStateCard(
                                category = selection.errorCategory,
                                detail = selection.selectionReason,
                                actionLabel = if (selection.errorCategory == OfflineErrorCategory.INSUFFICIENT_RAM ||
                                    selection.errorCategory == OfflineErrorCategory.INSUFFICIENT_STORAGE
                                ) "RE-CHECK DEVICE AUDIT" else null,
                                onAction = { scope.launch { modelManager.refreshProfile() } }
                            )
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        DoomSecondaryButton(
                            text = "REFRESH HARDWARE AUDIT",
                            icon = Icons.Default.Refresh,
                            onClick = { scope.launch { modelManager.refreshProfile() } },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("refresh_offline_profile_button")
                        )
                    }
                }

                item {
                    ChamferPanel(
                        title = "SELECTED MODEL VARIANT",
                        code = entry?.quantization ?: selection.errorCategory.name,
                        headerIcon = Icons.Default.ModelTraining,
                        accent = if (isInstalled) pal.green else pal.pri
                    ) {
                        if (entry == null) {
                            OfflineErrorStateCard(
                                category = selection.errorCategory.takeIf { it != OfflineErrorCategory.NONE }
                                    ?: OfflineErrorCategory.UNSUPPORTED_HARDWARE,
                                detail = selection.selectionReason.ifBlank {
                                    "No offline model variant is safe to install on this hardware configuration."
                                },
                                actionLabel = "REFRESH AUDIT",
                                onAction = { scope.launch { modelManager.refreshProfile() } }
                            )
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = entry.variantId,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = pal.white,
                                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                                )
                                DoomStatusBadge(
                                    label = entry.quantization,
                                    color = pal.acc2
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            DataRow("FAMILY", "Qwen3-1.7B (Apache-2.0)", showDivider = true)
                            DataRow("QUANTIZATION", entry.quantization, showDivider = true)
                            DataRow("RUNTIME MIN", "${entry.minRuntimeLabel} (linked 0.21.0)", showDivider = true)
                            DataRow(
                                "ARTIFACT SIZE",
                                if (entry.fileSize > 0L) "${entry.fileSize / (1024L * 1024L)} MB (.${entry.formatExtension})" else "Unverified (missing)",
                                showDivider = true
                            )
                            DataRow("STORAGE REQ", "${entry.requiredStorageMb} MB", showDivider = true)
                            DataRow("MIN TOTAL RAM", "${entry.minRamMb} MB", showDivider = true)
                            if (entry.upstreamGpuPeakRamMb != null || entry.upstreamCpuPeakRamMb != null) {
                                DataRow(
                                    "MODEL CARD REF. RSS",
                                    "GPU ~${entry.upstreamGpuPeakRamMb ?: "?"} MB · CPU ~${entry.upstreamCpuPeakRamMb ?: "?"} MB (upstream ref)",
                                    showDivider = true
                                )
                            }
                            DataRow("LICENSE", entry.license, showDivider = true)
                            DataRow(
                                "ARTIFACT STATUS",
                                entry.artifactStatus.name,
                                valueColor = if (entry.artifactStatus == ArtifactAvailabilityStatus.AVAILABLE) pal.green else pal.red
                            )

                            if (entry.artifactStatus == ArtifactAvailabilityStatus.MODEL_ARTIFACT_MISSING) {
                                Spacer(modifier = Modifier.height(10.dp))
                                OfflineErrorStateCard(
                                    category = OfflineErrorCategory.MODEL_ARTIFACT_MISSING,
                                    detail = entry.artifactStatusReason
                                )
                            }

                            Spacer(modifier = Modifier.height(12.dp))

                            when (progress.state) {
                                DownloadState.IDLE, DownloadState.CANCELLED, DownloadState.FAILED, DownloadState.ROLLED_BACK -> {
                                    if (isInstalled) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(pal.green.copy(alpha = 0.08f))
                                                .border(1.dp, pal.green.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                                                .padding(horizontal = 10.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = pal.green, modifier = Modifier.size(18.dp))
                                                Spacer(modifier = Modifier.width(8.dp))
                                                Text("Model Verified & Installed", style = MaterialTheme.typography.bodySmall, color = pal.green, fontWeight = FontWeight.SemiBold)
                                            }
                                            DoomSecondaryButton(
                                                text = "REMOVE",
                                                accent = pal.red,
                                                onClick = { scope.launch { modelManager.deleteModel(entry.variantId) } },
                                                modifier = Modifier.testTag("delete_model_button")
                                            )
                                        }
                                    } else {
                                        val canAttemptDownload = selection.isSupported &&
                                            entry.artifactStatus == ArtifactAvailabilityStatus.AVAILABLE
                                        val blockedLabel = when (selection.errorCategory) {
                                            OfflineErrorCategory.INSUFFICIENT_RAM -> "BLOCKED · INSUFFICIENT RAM"
                                            OfflineErrorCategory.INSUFFICIENT_STORAGE -> "BLOCKED · INSUFFICIENT STORAGE"
                                            OfflineErrorCategory.UNSUPPORTED_HARDWARE -> "BLOCKED · UNSUPPORTED HARDWARE"
                                            else -> "DOWNLOAD BLOCKED · ARTIFACT MISSING"
                                        }
                                        DoomPrimaryButton(
                                            text = if (canAttemptDownload) {
                                                if (progress.state == DownloadState.FAILED || progress.state == DownloadState.CANCELLED) {
                                                    "RETRY DOWNLOAD & VERIFY (${entry.requiredStorageMb} MB)"
                                                } else {
                                                    "DOWNLOAD & VERIFY (${entry.requiredStorageMb} MB)"
                                                }
                                            } else {
                                                blockedLabel
                                            },
                                            icon = Icons.Default.CloudDownload,
                                            enabled = canAttemptDownload,
                                            onClick = { showDownloadConfirm = true },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("download_model_button")
                                        )
                                    }
                                }
                                DownloadState.DOWNLOADING, DownloadState.VERIFYING -> {
                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = if (progress.state == DownloadState.VERIFYING) {
                                                    "Verifying SHA-256 Checksum…"
                                                } else {
                                                    "Downloading Model… (${progress.percent.toInt()}%)"
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = pal.pri
                                            )
                                            Text(
                                                text = "${progress.bytesDownloaded / (1024 * 1024)} MB / ${progress.totalBytes / (1024 * 1024)} MB",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontFamily = JetBrainsMonoFontFamily,
                                                color = pal.textDim
                                            )
                                        }
                                        Spacer(modifier = Modifier.height(7.dp))
                                        DoomProgressBar(
                                            progress = progress.percent / 100f,
                                            color = pal.pri,
                                            height = 7.dp
                                        )
                                        Spacer(modifier = Modifier.height(10.dp))
                                        DoomSecondaryButton(
                                            text = "CANCEL / PAUSE DOWNLOAD",
                                            accent = pal.red,
                                            onClick = { modelManager.downloadManager.cancelDownload() },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("cancel_download_button")
                                        )
                                    }
                                }
                                DownloadState.INSTALLED -> {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(pal.green.copy(alpha = 0.08f))
                                            .border(1.dp, pal.green.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                                            .padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = pal.green, modifier = Modifier.size(20.dp))
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = "Model Installed & SHA-256 Verified",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = pal.green,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }

                            if (hasRollback) {
                                Spacer(modifier = Modifier.height(8.dp))
                                DoomSecondaryButton(
                                    text = "ROLLBACK TO ${persisted.rollbackVariantId}",
                                    accent = pal.acc2,
                                    onClick = { scope.launch { modelManager.rollbackToPreviousModel() } },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }

                            if (progress.errorMessage != null) {
                                Spacer(modifier = Modifier.height(10.dp))
                                val downloadErrCat = progress.errorCategory.takeIf { it != OfflineErrorCategory.NONE }
                                    ?: OfflineErrorCategory.DOWNLOAD_FAILED
                                val downloadRetryLabel = when (downloadErrCat) {
                                    OfflineErrorCategory.DOWNLOAD_FAILED,
                                    OfflineErrorCategory.CHECKSUM_MISMATCH,
                                    OfflineErrorCategory.CANCELLED -> if (selection.isSupported && entry.artifactStatus == ArtifactAvailabilityStatus.AVAILABLE) "RETRY DOWNLOAD" else null
                                    OfflineErrorCategory.INSUFFICIENT_STORAGE -> "RE-CHECK STORAGE"
                                    else -> null
                                }
                                OfflineErrorStateCard(
                                    category = downloadErrCat,
                                    detail = progress.errorMessage.orEmpty(),
                                    actionLabel = downloadRetryLabel,
                                    onAction = {
                                        if (downloadErrCat == OfflineErrorCategory.INSUFFICIENT_STORAGE) {
                                            scope.launch { modelManager.refreshProfile() }
                                        } else {
                                            showDownloadConfirm = true
                                        }
                                    }
                                )
                            }
                        }
                    }
                }

                item {
                    val runtimeColor = if (runtimeState == RuntimeExecutionState.READY) pal.green else pal.acc2
                    ChamferPanel(
                        title = "INFERENCE RUNTIME & DIAGNOSTICS",
                        code = runtimeState.name,
                        headerIcon = Icons.Default.Speed,
                        accent = runtimeColor
                    ) {
                        DataRow("RUNTIME STATE", runtimeState.name, valueColor = runtimeColor, showDivider = true)
                        DataRow("ACTIVE BACKEND", activeBackend.label, showDivider = true)
                        DataRow("ENGINE.INITIALIZE()", deviceReport.engineInitStatus.name, showDivider = true)
                        DataRow("LAST TEST", persisted.lastTestSummary)
                        if (runtimeErrorCategory != OfflineErrorCategory.NONE && !runtimeLastError.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(10.dp))
                            OfflineErrorStateCard(
                                category = runtimeErrorCategory,
                                detail = runtimeLastError.orEmpty(),
                                actionLabel = if (isInstalled) "RETRY DIAGNOSTIC" else null,
                                onAction = { scope.launch { modelManager.runDiagnosticAndPersist() } }
                            )
                        } else if (!runtimeLastError.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Runtime note: $runtimeLastError",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (runtimeState == RuntimeExecutionState.READY) pal.textMed else pal.red
                            )
                        }
                        if (isInstalled) {
                            Spacer(modifier = Modifier.height(10.dp))
                            DoomSecondaryButton(
                                text = if (runtimeState == RuntimeExecutionState.READY) "UNLOAD LITERT-LM MODEL" else "LOAD LITERT-LM INTO MEMORY",
                                accent = if (runtimeState == RuntimeExecutionState.READY) pal.acc2 else pal.green,
                                onClick = {
                                    scope.launch {
                                        if (runtimeState == RuntimeExecutionState.READY) {
                                            modelManager.unloadModel("Unloaded by user")
                                        } else {
                                            modelManager.loadInstalledModel()
                                        }
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("toggle_runtime_load_button")
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            DoomSecondaryButton(
                                text = "DIAGNOSTIC",
                                onClick = { scope.launch { modelManager.runDiagnosticAndPersist() } },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("run_offline_diagnostic_button")
                            )
                            DoomSecondaryButton(
                                text = "BENCHMARK",
                                icon = Icons.Default.Speed,
                                accent = pal.acc2,
                                onClick = { scope.launch { modelManager.runHonestBenchmarkAsync() } },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("run_offline_benchmark_button")
                            )
                        }

                        benchmark?.let { report ->
                            Spacer(modifier = Modifier.height(12.dp))
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(pal.obsidianVoid.copy(alpha = 0.72f))
                                    .border(1.dp, pal.border, RoundedCornerShape(10.dp))
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                report.steps.forEach { step ->
                                    val color = when (step.status) {
                                        "PASS" -> pal.green
                                        "BLOCKED" -> pal.acc2
                                        else -> pal.red
                                    }
                                    DataRow(
                                        step.name.uppercase(),
                                        "${step.status} (${"%.2f".format(step.durationMs)} ms)",
                                        valueColor = color
                                    )
                                    Text(
                                        text = step.detail,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = pal.textDim
                                    )
                                }
                            }
                        }
                    }
                }

                item {
                    val initColor = when (deviceReport.engineInitStatus) {
                        NativeInitStatus.INITIALIZED -> pal.green
                        NativeInitStatus.NOT_ATTEMPTED -> pal.acc2
                        else -> pal.red
                    }
                    ChamferPanel(
                        title = "PHYSICAL DEVICE-TEST REPORT",
                        code = deviceReport.engineInitStatus.name,
                        headerIcon = Icons.Default.Assessment,
                        accent = initColor
                    ) {
                        DataRow("DEVICE & OS", "${deviceReport.deviceModel} · Android ${deviceReport.androidVersion} (API ${deviceReport.apiLevel})", showDivider = true)
                        DataRow("ABIS", deviceReport.supportedAbis.joinToString(", ").ifBlank { "unknown" }, showDivider = true)
                        DataRow("RAM (TOTAL / AVAIL)", "${deviceReport.totalRamMb} MB / ${deviceReport.availableRamMb} MB", showDivider = true)
                        DataRow("VARIANT", deviceReport.selectedVariantId, showDivider = true)
                        DataRow("ARTIFACT BYTES", "${deviceReport.exactArtifactSizeBytes} bytes", showDivider = true)
                        DataRow("DOWNLOAD", "${deviceReport.downloadState.name} (${deviceReport.downloadPercent.toInt()}%)", showDivider = true)
                        DataRow(
                            "SHA-256 CHECKSUM",
                            deviceReport.checksumStatusLabel,
                            valueColor = if (deviceReport.checksumVerified) pal.green else pal.textMed,
                            showDivider = true
                        )
                        DataRow(
                            "ENGINE.INITIALIZE()",
                            deviceReport.engineInitStatus.name,
                            valueColor = initColor,
                            showDivider = true
                        )
                        DataRow("ACTUAL BACKEND", deviceReport.actualSelectedBackend.label, valueColor = pal.pri, showDivider = true)
                        DataRow(
                            "FALLBACK EVENT",
                            if (deviceReport.fallbackOccurred) deviceReport.fallbackEventDetail ?: "Fallback triggered" else "None",
                            valueColor = if (deviceReport.fallbackOccurred) pal.acc2 else pal.textMed,
                            showDivider = true
                        )
                        DataRow(
                            "MODEL LOAD TIME",
                            if (deviceReport.modelLoadTimeMs >= 0L) "${deviceReport.modelLoadTimeMs} ms" else "Unmeasured (not loaded)",
                            showDivider = true
                        )
                        DataRow(
                            "TTFT (FIRST TOKEN)",
                            if (deviceReport.ttftMs >= 0L) "${deviceReport.ttftMs} ms" else "Unmeasured (not run)",
                            showDivider = true
                        )
                        DataRow(
                            "DECODE SPEED",
                            if (deviceReport.decodeTokensPerSec > 0.0) "${"%.2f".format(deviceReport.decodeTokensPerSec)} tok/s (${deviceReport.tokensGenerated} tok)" else "Unmeasured (not run)",
                            showDivider = true
                        )
                        DataRow(
                            "VMHWM / PSS",
                            "VmHWM=${if (deviceReport.measuredVmHwmMb > 0L) "${deviceReport.measuredVmHwmMb} MB" else "N/A"} · PSS=${if (deviceReport.measuredAppPssMb > 0L) "${deviceReport.measuredAppPssMb} MB" else "N/A"}"
                        )
                        if (!deviceReport.inferenceError.isNullOrBlank()) {
                            DataRow("ERROR / BLOCK", deviceReport.inferenceError.orEmpty(), valueColor = pal.red)
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        DoomSecondaryButton(
                            text = if (reportCopiedNotice) "COPIED DEVICE-TEST REPORT" else "COPY DEVICE-TEST REPORT",
                            icon = Icons.Default.ContentCopy,
                            accent = if (reportCopiedNotice) pal.green else pal.pri,
                            onClick = {
                                clipboardManager.setText(AnnotatedString(deviceReport.toShareableText()))
                                reportCopiedNotice = true
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("copy_device_report_button")
                        )
                    }
                }
            }
        }
    }

    if (showDownloadConfirm && entry != null) {
        AlertDialog(
            onDismissRequest = { showDownloadConfirm = false },
            containerColor = pal.panel,
            shape = RoundedCornerShape(18.dp),
            title = { Text("CONFIRM OFFLINE MODEL DOWNLOAD", color = pal.white, style = MaterialTheme.typography.titleMedium) },
            text = {
                Text(
                    text = "Variant: ${entry.variantId} (${entry.quantization})\n" +
                        "Storage required: ${entry.requiredStorageMb} MB\n" +
                        "Minimum RAM: ${entry.minRamMb} MB\n" +
                        "License: ${entry.license}\n" +
                        "Backend: ${selection.selectedBackend.label}\n\n" +
                        "DOOM will verify the full SHA-256 checksum over HTTPS before activating.",
                    style = MaterialTheme.typography.bodySmall,
                    color = pal.textMed
                )
            },
            confirmButton = {
                DoomPrimaryButton(
                    text = "DOWNLOAD",
                    icon = Icons.Default.CloudDownload,
                    onClick = {
                        showDownloadConfirm = false
                        scope.launch {
                            modelManager.acceptDownloadConsent()
                            modelManager.downloadAndInstallEntry(entry)
                        }
                    }
                )
            },
            dismissButton = {
                TextButton(onClick = { showDownloadConfirm = false }) {
                    Text("CANCEL", color = pal.textDim)
                }
            }
        )
    }
}

@Composable
private fun OfflineErrorStateCard(
    category: OfflineErrorCategory,
    detail: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    val pal = LocalDoomPalette.current
    val headline = when (category) {
        OfflineErrorCategory.DOWNLOAD_FAILED -> "DOWNLOAD FAILED · NETWORK / HTTP ERROR"
        OfflineErrorCategory.INSUFFICIENT_STORAGE -> "INSUFFICIENT STORAGE"
        OfflineErrorCategory.CHECKSUM_MISMATCH -> "SHA-256 CHECKSUM MISMATCH"
        OfflineErrorCategory.NATIVE_INIT_FAILED -> "NATIVE ENGINE INITIALIZATION FAILED"
        OfflineErrorCategory.INSUFFICIENT_RAM -> "INSUFFICIENT RAM"
        OfflineErrorCategory.OUT_OF_MEMORY -> "OUT OF MEMORY (OOM)"
        OfflineErrorCategory.MODEL_ARTIFACT_MISSING -> "MODEL ARTIFACT MISSING"
        OfflineErrorCategory.CONTAINER_INVALID -> "INVALID MODEL CONTAINER"
        OfflineErrorCategory.UNSUPPORTED_HARDWARE -> "UNSUPPORTED HARDWARE"
        OfflineErrorCategory.RUNTIME_INIT_FAILED -> "RUNTIME INITIALIZATION FAILED"
        OfflineErrorCategory.CANCELLED -> "DOWNLOAD PAUSED / CANCELLED"
        OfflineErrorCategory.NONE -> "STATUS NOTICE"
    }
    val guidance = when (category) {
        OfflineErrorCategory.DOWNLOAD_FAILED -> "Partial download bytes are preserved for HTTP Range resume. Verify HTTPS connectivity and retry."
        OfflineErrorCategory.INSUFFICIENT_STORAGE -> "Free internal device storage before downloading the verified .litertlm weights."
        OfflineErrorCategory.CHECKSUM_MISMATCH -> "Corrupted download bytes were automatically rejected and deleted for integrity safety."
        OfflineErrorCategory.NATIVE_INIT_FAILED -> "LiteRT-LM native Engine.initialize() could not initialize on this ABI/driver."
        OfflineErrorCategory.INSUFFICIENT_RAM -> "Total or live RAM is below the Qwen3-1.7B requirement alongside DOOM's wake-word budget (no artifact is missing)."
        OfflineErrorCategory.OUT_OF_MEMORY -> "Memory allocation failed during model load or decoding. Close background apps, unload, and retry."
        OfflineErrorCategory.MODEL_ARTIFACT_MISSING -> "Download a verified catalog artifact to enable local LLM execution."
        OfflineErrorCategory.CONTAINER_INVALID -> "Downloaded container failed binary header/size validation."
        OfflineErrorCategory.UNSUPPORTED_HARDWARE -> "Requires 64-bit ARM64/x86_64 CPU, >= 4 cores, and Android API 24+."
        OfflineErrorCategory.RUNTIME_INIT_FAILED -> "Check model container compatibility and backend initialization status."
        OfflineErrorCategory.CANCELLED -> "Tap download to resume from saved offset."
        OfflineErrorCategory.NONE -> ""
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(pal.red.copy(alpha = 0.08f))
            .border(1.dp, pal.red.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
            .padding(12.dp)
            .testTag("offline_error_banner_${category.name.lowercase()}")
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DoomIconHalo(
                icon = Icons.Default.Warning,
                color = pal.red,
                size = 32.dp,
                iconSize = 17.dp,
                contentDescription = headline
            )
            Text(
                text = headline,
                style = MaterialTheme.typography.labelSmall,
                color = pal.red,
                fontWeight = FontWeight.Bold
            )
        }
        if (detail.isNotBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(text = detail, style = MaterialTheme.typography.bodySmall, color = pal.text)
        }
        if (guidance.isNotBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(text = guidance, style = MaterialTheme.typography.labelSmall, color = pal.textDim)
        }
        if (actionLabel != null && onAction != null) {
            Spacer(modifier = Modifier.height(10.dp))
            DoomSecondaryButton(
                text = actionLabel,
                onClick = onAction,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("offline_error_action_${category.name.lowercase()}")
            )
        }
    }
}
