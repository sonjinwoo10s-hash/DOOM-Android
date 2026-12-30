package com.example.ai.offline

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.components.ChamferPanel
import com.example.ui.components.DataRow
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

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(pal.bg)
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        if (onBack != null) {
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
                Text(
                    text = "ADAPTIVE OFFLINE AI",
                    style = MaterialTheme.typography.titleMedium,
                    color = pal.white
                )
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                ChamferPanel(title = "ADAPTIVE OFFLINE AI", code = "PROFILE & VERIFY") {
                    Text(
                        text = "DOOM profiles device ABI, CPU features, RAM headroom alongside the 1 GB wake-word budget, storage, and accelerator support before authorizing any offline model.",
                        style = MaterialTheme.typography.bodySmall,
                        color = pal.textDim
                    )
                }
            }

            item {
                ChamferPanel(title = "HARDWARE CAPABILITY PROFILE", code = hardware.profile.name) {
                    DataRow("DEVICE", "${hardware.manufacturer} ${hardware.model}".trim())
                    DataRow("ANDROID", "${hardware.androidVersion} (API ${hardware.apiLevel})")
                    DataRow("CPU CORES", "${hardware.cpuCores} cores (${hardware.abis.joinToString(", ")})")
                    DataRow(
                        "CPU SIMD",
                        if (hardware.cpuFeatures.isNotEmpty()) hardware.cpuFeatures.joinToString(" ") else "Not exposed / JVM"
                    )
                    DataRow("SYSTEM RAM", "${hardware.totalRamMb} MB total (${hardware.availableRamMb} MB free)")
                    DataRow("FREE STORAGE", "${hardware.availableStorageMb} MB")
                    DataRow("GPU PROBE", hardware.gpuSummary)
                    DataRow("NPU PROBE", hardware.npuStatus, valueColor = pal.textMed)
                    DataRow("BACKEND", hardware.recommendedBackend.label, valueColor = pal.pri)
                    DataRow(
                        "COMPATIBILITY",
                        if (selection.isSupported) "SUPPORTED" else "UNSUPPORTED",
                        valueColor = if (selection.isSupported) pal.green else pal.red
                    )
                    if (!selection.isSupported || !hardware.compatible) {
                        Spacer(modifier = Modifier.height(8.dp))
                        OfflineErrorStateCard(
                            category = selection.errorCategory,
                            detail = selection.selectionReason,
                            actionLabel = if (selection.errorCategory == OfflineErrorCategory.INSUFFICIENT_RAM ||
                                selection.errorCategory == OfflineErrorCategory.INSUFFICIENT_STORAGE
                            ) "RE-CHECK DEVICE AUDIT" else null,
                            onAction = { scope.launch { modelManager.refreshProfile() } }
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = { scope.launch { modelManager.refreshProfile() } },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("refresh_offline_profile_button")
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, tint = pal.pri, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("REFRESH HARDWARE AUDIT", color = pal.pri, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }

            item {
                ChamferPanel(
                    title = "SELECTED MODEL VARIANT",
                    code = entry?.quantization ?: selection.errorCategory.name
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
                        Text(
                            text = entry.variantId,
                            style = MaterialTheme.typography.titleSmall,
                            color = pal.white
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        DataRow("FAMILY", "Qwen3-1.7B (Apache-2.0)")
                        DataRow("QUANTIZATION", entry.quantization)
                        DataRow("RUNTIME MIN", "${entry.minRuntimeLabel} (linked 0.21.0)")
                        DataRow(
                            "ARTIFACT SIZE",
                            if (entry.fileSize > 0L) "${entry.fileSize / (1024L * 1024L)} MB (.${entry.formatExtension})" else "Unverified (missing)"
                        )
                        DataRow("STORAGE REQ", "${entry.requiredStorageMb} MB")
                        DataRow("MIN TOTAL RAM", "${entry.minRamMb} MB")
                        if (entry.upstreamGpuPeakRamMb != null || entry.upstreamCpuPeakRamMb != null) {
                            DataRow(
                                "MODEL CARD REF. RSS",
                                "GPU ~${entry.upstreamGpuPeakRamMb ?: "?"} MB · CPU ~${entry.upstreamCpuPeakRamMb ?: "?"} MB (upstream ref)"
                            )
                        }
                        DataRow("LICENSE", entry.license)
                        DataRow(
                            "ARTIFACT STATUS",
                            entry.artifactStatus.name,
                            valueColor = if (entry.artifactStatus == ArtifactAvailabilityStatus.AVAILABLE) pal.green else pal.red
                        )

                        if (entry.artifactStatus == ArtifactAvailabilityStatus.MODEL_ARTIFACT_MISSING) {
                            Spacer(modifier = Modifier.height(8.dp))
                            OfflineErrorStateCard(
                                category = OfflineErrorCategory.MODEL_ARTIFACT_MISSING,
                                detail = entry.artifactStatusReason
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        when (progress.state) {
                            DownloadState.IDLE, DownloadState.CANCELLED, DownloadState.FAILED, DownloadState.ROLLED_BACK -> {
                                if (isInstalled) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(Icons.Default.CheckCircle, contentDescription = null, tint = pal.green, modifier = Modifier.size(18.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Model Verified & Installed", style = MaterialTheme.typography.bodySmall, color = pal.green)
                                        }
                                        OutlinedButton(
                                            onClick = { scope.launch { modelManager.deleteModel(entry.variantId) } },
                                            modifier = Modifier
                                                .heightIn(min = 48.dp)
                                                .testTag("delete_model_button")
                                        ) {
                                            Text("REMOVE", color = pal.red, style = MaterialTheme.typography.labelSmall)
                                        }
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
                                    Button(
                                        onClick = { showDownloadConfirm = true },
                                        enabled = canAttemptDownload,
                                        colors = ButtonDefaults.buttonColors(containerColor = pal.pri, contentColor = pal.dark),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .testTag("download_model_button")
                                    ) {
                                        Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = if (canAttemptDownload) {
                                                if (progress.state == DownloadState.FAILED || progress.state == DownloadState.CANCELLED) {
                                                    "RETRY DOWNLOAD & VERIFY (${entry.requiredStorageMb} MB)"
                                                } else {
                                                    "DOWNLOAD & VERIFY (${entry.requiredStorageMb} MB)"
                                                }
                                            } else {
                                                blockedLabel
                                            },
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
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
                                            color = pal.textDim
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(6.dp))
                                    LinearProgressIndicator(
                                        progress = { progress.percent / 100f },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(6.dp),
                                        color = pal.pri,
                                        trackColor = pal.border
                                    )
                                    Spacer(modifier = Modifier.height(10.dp))
                                    OutlinedButton(
                                        onClick = { modelManager.downloadManager.cancelDownload() },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .testTag("cancel_download_button")
                                    ) {
                                        Text("CANCEL / PAUSE DOWNLOAD", color = pal.red)
                                    }
                                }
                            }
                            DownloadState.INSTALLED -> {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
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
                            OutlinedButton(
                                onClick = { scope.launch { modelManager.rollbackToPreviousModel() } },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                            ) {
                                Text("ROLLBACK TO ${persisted.rollbackVariantId}", color = pal.acc2, style = MaterialTheme.typography.labelSmall)
                            }
                        }

                        if (progress.errorMessage != null) {
                            Spacer(modifier = Modifier.height(8.dp))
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
                ChamferPanel(title = "INFERENCE RUNTIME & DIAGNOSTICS", code = runtimeState.name) {
                    DataRow("RUNTIME STATE", runtimeState.name, valueColor = if (runtimeState == RuntimeExecutionState.READY) pal.green else pal.acc2)
                    DataRow("ACTIVE BACKEND", activeBackend.label)
                    DataRow("ENGINE.INITIALIZE()", deviceReport.engineInitStatus.name)
                    DataRow("LAST TEST", persisted.lastTestSummary)
                    if (runtimeErrorCategory != OfflineErrorCategory.NONE && !runtimeLastError.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(8.dp))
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
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedButton(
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
                                .heightIn(min = 48.dp)
                                .testTag("toggle_runtime_load_button")
                        ) {
                            Text(
                                text = if (runtimeState == RuntimeExecutionState.READY) "UNLOAD LITERT-LM MODEL" else "LOAD LITERT-LM INTO MEMORY",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (runtimeState == RuntimeExecutionState.READY) pal.acc2 else pal.green
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { scope.launch { modelManager.runDiagnosticAndPersist() } },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("run_offline_diagnostic_button")
                        ) {
                            Text("DIAGNOSTIC", style = MaterialTheme.typography.labelSmall, color = pal.pri)
                        }
                        OutlinedButton(
                            onClick = { scope.launch { modelManager.runHonestBenchmarkAsync() } },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("run_offline_benchmark_button")
                        ) {
                            Icon(Icons.Default.Speed, contentDescription = null, tint = pal.acc2, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("BENCHMARK", style = MaterialTheme.typography.labelSmall, color = pal.acc2)
                        }
                    }

                    benchmark?.let { report ->
                        Spacer(modifier = Modifier.height(10.dp))
                        report.steps.forEach { step ->
                            val color = when (step.status) {
                                "PASS" -> pal.green
                                "BLOCKED" -> pal.acc2
                                else -> pal.red
                            }
                            DataRow(step.name.uppercase(), "${step.status} (${"%.2f".format(step.durationMs)} ms)", valueColor = color)
                            Text(
                                text = step.detail,
                                style = MaterialTheme.typography.labelSmall,
                                color = pal.textDim
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                        }
                    }
                }
            }

            item {
                ChamferPanel(
                    title = "PHYSICAL DEVICE-TEST REPORT",
                    code = deviceReport.engineInitStatus.name
                ) {
                    DataRow("DEVICE & OS", "${deviceReport.deviceModel} · Android ${deviceReport.androidVersion} (API ${deviceReport.apiLevel})")
                    DataRow("ABIS", deviceReport.supportedAbis.joinToString(", ").ifBlank { "unknown" })
                    DataRow("RAM (TOTAL / AVAIL)", "${deviceReport.totalRamMb} MB / ${deviceReport.availableRamMb} MB")
                    DataRow("VARIANT", deviceReport.selectedVariantId)
                    DataRow("ARTIFACT BYTES", "${deviceReport.exactArtifactSizeBytes} bytes")
                    DataRow("DOWNLOAD", "${deviceReport.downloadState.name} (${deviceReport.downloadPercent.toInt()}%)")
                    DataRow(
                        "SHA-256 CHECKSUM",
                        deviceReport.checksumStatusLabel,
                        valueColor = if (deviceReport.checksumVerified) pal.green else pal.textMed
                    )
                    DataRow(
                        "ENGINE.INITIALIZE()",
                        deviceReport.engineInitStatus.name,
                        valueColor = when (deviceReport.engineInitStatus) {
                            NativeInitStatus.INITIALIZED -> pal.green
                            NativeInitStatus.NOT_ATTEMPTED -> pal.acc2
                            else -> pal.red
                        }
                    )
                    DataRow("ACTUAL BACKEND", deviceReport.actualSelectedBackend.label, valueColor = pal.pri)
                    DataRow(
                        "FALLBACK EVENT",
                        if (deviceReport.fallbackOccurred) deviceReport.fallbackEventDetail ?: "Fallback triggered" else "None",
                        valueColor = if (deviceReport.fallbackOccurred) pal.acc2 else pal.textMed
                    )
                    DataRow(
                        "MODEL LOAD TIME",
                        if (deviceReport.modelLoadTimeMs >= 0L) "${deviceReport.modelLoadTimeMs} ms" else "Unmeasured (not loaded)"
                    )
                    DataRow(
                        "TTFT (FIRST TOKEN)",
                        if (deviceReport.ttftMs >= 0L) "${deviceReport.ttftMs} ms" else "Unmeasured (not run)"
                    )
                    DataRow(
                        "DECODE SPEED",
                        if (deviceReport.decodeTokensPerSec > 0.0) "${"%.2f".format(deviceReport.decodeTokensPerSec)} tok/s (${deviceReport.tokensGenerated} tok)" else "Unmeasured (not run)"
                    )
                    DataRow(
                        "VMHWM / PSS",
                        "VmHWM=${if (deviceReport.measuredVmHwmMb > 0L) "${deviceReport.measuredVmHwmMb} MB" else "N/A"} · PSS=${if (deviceReport.measuredAppPssMb > 0L) "${deviceReport.measuredAppPssMb} MB" else "N/A"}"
                    )
                    if (!deviceReport.inferenceError.isNullOrBlank()) {
                        DataRow("ERROR / BLOCK", deviceReport.inferenceError.orEmpty(), valueColor = pal.red)
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = {
                            clipboardManager.setText(AnnotatedString(deviceReport.toShareableText()))
                            reportCopiedNotice = true
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("copy_device_report_button")
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, tint = pal.pri, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (reportCopiedNotice) "COPIED DEVICE-TEST REPORT" else "COPY DEVICE-TEST REPORT",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (reportCopiedNotice) pal.green else pal.pri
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
                Button(
                    onClick = {
                        showDownloadConfirm = false
                        scope.launch {
                            modelManager.acceptDownloadConsent()
                            modelManager.downloadAndInstallEntry(entry)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = pal.pri, contentColor = pal.dark)
                ) { Text("DOWNLOAD") }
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
            .background(pal.panel2, RoundedCornerShape(4.dp))
            .border(1.dp, pal.red, RoundedCornerShape(4.dp))
            .padding(10.dp)
            .testTag("offline_error_banner_${category.name.lowercase()}")
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = headline,
                tint = pal.red,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = headline,
                style = MaterialTheme.typography.labelSmall,
                color = pal.red,
                fontWeight = FontWeight.Bold
            )
        }
        if (detail.isNotBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(text = detail, style = MaterialTheme.typography.bodySmall, color = pal.textMed)
        }
        if (guidance.isNotBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(text = guidance, style = MaterialTheme.typography.labelSmall, color = pal.textDim)
        }
        if (actionLabel != null && onAction != null) {
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(
                onClick = onAction,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("offline_error_action_${category.name.lowercase()}")
            ) {
                Text(actionLabel, style = MaterialTheme.typography.labelSmall, color = pal.pri)
            }
        }
    }
}

