package com.example.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Hearing
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.TelemetrySnapshot
import com.example.data.DoomPreferences
import com.example.data.ExecutionPlanEntity
import com.example.data.RoutineEntity
import com.example.data.TaskEntity
import com.example.ui.components.ChamferPanel
import com.example.ui.components.DataRow
import com.example.ui.components.NetSparkline
import com.example.ui.components.RingGauge
import com.example.ui.theme.LocalDoomPalette
import com.example.voice.WakeMode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SystemsScreen(
    telemetry: TelemetrySnapshot,
    prefs: DoomPreferences,
    accessibilityConnected: Boolean,
    wakeServiceRunning: Boolean,
    wakeMode: WakeMode,
    executionPlans: List<ExecutionPlanEntity>,
    tasks: List<TaskEntity>,
    routines: List<RoutineEntity>,
    onToggleRoutine: (RoutineEntity, Boolean) -> Unit,
    onRunRoutineNow: (RoutineEntity) -> Unit,
    onAddRoutine: (name: String, kind: String, schedule: String, text: String) -> Unit,
    onDeleteRoutine: (String) -> Unit,
    onLaunchTask: (title: String, agent: String, prompt: String) -> Unit,
    onCancelTask: (String) -> Unit,
    onDeleteTask: (String) -> Unit,
    onDeletePlan: (String) -> Unit,
    onToggleWakeService: () -> Unit,
    onInspectContent: (title: String, body: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val pal = LocalDoomPalette.current
    val context = LocalContext.current
    var activeTab by rememberSaveable { mutableIntStateOf(0) } // 0=Plans, 1=Tasks, 2=Routines
    var showRoutineDialog by rememberSaveable { mutableStateOf(false) }
    var showTaskDialog by rememberSaveable { mutableStateOf(false) }
    var showAccessibilityDisclosure by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = pal.bg,
        floatingActionButton = {
            if (activeTab == 1 || activeTab == 2) {
                FloatingActionButton(
                    onClick = { if (activeTab == 2) showRoutineDialog = true else showTaskDialog = true },
                    containerColor = pal.pri,
                    contentColor = pal.dark,
                    modifier = Modifier.testTag(if (activeTab == 2) "add_routine_fab" else "add_task_fab")
                ) {
                    Icon(Icons.Default.Add, contentDescription = "Add item")
                }
            }
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(14.dp, 12.dp, 14.dp, 88.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                ChamferPanel(title = "RUNTIME & RAM BUDGET", code = "${telemetry.appRamPssMb}/${telemetry.appRamBudgetMb}MB") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        RingGauge(
                            label = "APP RAM",
                            percent = telemetry.appRamBudgetPercent,
                            valueText = "${telemetry.appRamPssMb}M",
                            accent = if (telemetry.appRamPssMb > 850L) pal.red else pal.green
                        )
                        RingGauge(
                            label = "CPU",
                            percent = telemetry.cpuPercent,
                            valueText = "${telemetry.cpuPercent.toInt()}%"
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        RingGauge(
                            label = "BATTERY",
                            percent = telemetry.batteryPercent.coerceAtLeast(0).toFloat(),
                            valueText = if (telemetry.batteryPercent >= 0) "${telemetry.batteryPercent}%" else "N/A",
                            accent = if (telemetry.batteryCharging) pal.green else pal.pri
                        )
                        RingGauge(
                            label = "TEMP",
                            percent = telemetry.tempCelsius.coerceIn(0f, 100f),
                            valueText = if (telemetry.tempCelsius >= 0f) "${telemetry.tempCelsius.toInt()}°" else "N/A",
                            accent = if (telemetry.tempCelsius > 42f) pal.red else pal.acc2
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    DataRow("PEAK APP RAM", "${telemetry.appRamPeakMb} MB (budget ${telemetry.appRamBudgetMb} MB)", valueColor = pal.acc2)
                    DataRow("JVM HEAP USED", "${telemetry.appRamHeapMb} MB")
                    DataRow("DEVICE MEMORY", "${telemetry.memUsedMb} / ${telemetry.memTotalMb} MB")
                }
            }

            // Device Automation & Wake Service Status
            item {
                ChamferPanel(title = "ANDROID AUTOMATION & WAKE", code = if (accessibilityConnected) "READY" else "MANUAL") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.AccessibilityNew, contentDescription = null, tint = if (accessibilityConnected) pal.green else pal.acc2, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Accessibility Control", style = MaterialTheme.typography.bodyMedium, color = pal.white)
                            }
                            Text(
                                text = if (accessibilityConnected) {
                                    "Enabled for local UI reading, tapping, and WhatsApp compose."
                                } else {
                                    "Disabled. Required only for screen reading & hands-free tapping."
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = pal.textDim
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        OutlinedButton(
                            onClick = { showAccessibilityDisclosure = true },
                            modifier = Modifier.testTag("accessibility_settings_button")
                        ) {
                            Text(if (accessibilityConnected) "MANAGE" else "ENABLE", style = MaterialTheme.typography.labelSmall, color = pal.pri)
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                val iconColor = when (wakeMode) {
                                    WakeMode.ACTIVE_LISTENING, WakeMode.STANDBY -> pal.green
                                    WakeMode.MODEL_MISSING -> pal.red
                                    WakeMode.PAUSED_FOR_TTS -> pal.pri
                                    else -> pal.textDim
                                }
                                Icon(Icons.Default.Hearing, contentDescription = null, tint = iconColor, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Wake Service (${wakeMode.name})", style = MaterialTheme.typography.bodyMedium, color = pal.white)
                            }
                            Text(
                                text = "Local LiteRT KWS standby (no SpeechRecognizer loop). Doze/OEM savers may limit background runtime.",
                                style = MaterialTheme.typography.labelSmall,
                                color = pal.textDim
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        OutlinedButton(onClick = onToggleWakeService) {
                            Text(if (wakeServiceRunning) "STOP" else "START", style = MaterialTheme.typography.labelSmall, color = if (wakeServiceRunning) pal.red else pal.pri)
                        }
                    }
                }
            }

            item {
                ChamferPanel(title = stringResource(R.string.panel_network), code = telemetry.netFormatted) {
                    NetSparkline(samples = telemetry.netHistory)
                }
            }

            // Tab Switcher: Plans / Tasks / Routines
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(pal.panel2, RoundedCornerShape(4.dp))
                        .border(1.dp, pal.border, RoundedCornerShape(4.dp))
                ) {
                    listOf(
                        "PLANS (${executionPlans.size})" to "tab_plans",
                        "TASKS (${tasks.size})" to "tab_tasks",
                        "ROUTINES (${routines.count { it.enabled }})" to "tab_routines"
                    ).forEachIndexed { idx, (label, tag) ->
                        val active = activeTab == idx
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .background(if (active) pal.priGhost else pal.panel2)
                                .clickable { activeTab = idx }
                                .padding(vertical = 12.dp)
                                .testTag(tag),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (active) pal.pri else pal.textDim,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            when (activeTab) {
                0 -> {
                    if (executionPlans.isEmpty()) {
                        item {
                            ChamferPanel {
                                Text("No execution plans recorded yet. Issue a local or multi-step command on the HUD.", style = MaterialTheme.typography.bodyMedium, color = pal.textDim)
                            }
                        }
                    } else {
                        items(executionPlans, key = { it.id }) { plan ->
                            PlanHistoryCard(
                                plan = plan,
                                onInspect = {
                                    val detail = "Command: ${plan.originalCommand}\nSource: ${plan.source} (${plan.providerName})\nStatus: ${plan.status}\n\nSummary: ${plan.summary}\n\nSteps:\n${plan.stepsJson}"
                                    onInspectContent("PLAN · ${plan.status}", detail)
                                },
                                onDelete = { onDeletePlan(plan.id) }
                            )
                        }
                    }
                }
                1 -> {
                    if (tasks.isEmpty()) {
                        item {
                            ChamferPanel {
                                Text(stringResource(R.string.no_tasks_empty), style = MaterialTheme.typography.bodyMedium, color = pal.textDim)
                            }
                        }
                    } else {
                        items(tasks, key = { it.id }) { task ->
                            TaskItemCard(
                                task = task,
                                onInspect = {
                                    val body = if (task.status == "done") task.result else "${task.status.uppercase()}\n${task.error}\n\n${task.result}"
                                    onInspectContent(task.title, body.ifBlank { task.eventsLog })
                                },
                                onCancel = { onCancelTask(task.id) },
                                onDelete = { onDeleteTask(task.id) }
                            )
                        }
                    }
                }
                else -> {
                    if (routines.isEmpty()) {
                        item {
                            ChamferPanel {
                                Text(stringResource(R.string.no_routines_empty), style = MaterialTheme.typography.bodyMedium, color = pal.textDim)
                            }
                        }
                    } else {
                        items(routines, key = { it.id }) { routine ->
                            RoutineItemCard(
                                routine = routine,
                                onToggle = { onToggleRoutine(routine, it) },
                                onRunNow = { onRunRoutineNow(routine) },
                                onDelete = { onDeleteRoutine(routine.id) }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAccessibilityDisclosure) {
        AlertDialog(
            onDismissRequest = { showAccessibilityDisclosure = false },
            containerColor = pal.panel,
            title = { Text("ACCESSIBILITY DISCLOSURE", style = MaterialTheme.typography.titleMedium, color = pal.white) },
            text = {
                Text(
                    text = stringResource(R.string.accessibility_disclosure_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = pal.text
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showAccessibilityDisclosure = false
                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = pal.pri, contentColor = pal.dark)
                ) { Text("OPEN SETTINGS") }
            },
            dismissButton = {
                TextButton(onClick = { showAccessibilityDisclosure = false }) { Text("CANCEL", color = pal.textDim) }
            }
        )
    }

    if (showRoutineDialog) {
        AddRoutineDialog(
            onDismiss = { showRoutineDialog = false },
            onConfirm = { name, kind, sched, text ->
                onAddRoutine(name, kind, sched, text)
                showRoutineDialog = false
            }
        )
    }

    if (showTaskDialog) {
        AddTaskDialog(
            onDismiss = { showTaskDialog = false },
            onConfirm = { title, agent, prompt ->
                onLaunchTask(title, agent, prompt)
                showTaskDialog = false
            }
        )
    }
}

@Composable
private fun PlanHistoryCard(
    plan: ExecutionPlanEntity,
    onInspect: () -> Unit,
    onDelete: () -> Unit
) {
    val pal = LocalDoomPalette.current
    val statusColor = when (plan.status) {
        "SUCCEEDED" -> pal.green
        "COMPOSER_READY_USER_ACTION_REQUIRED", "UNCERTAIN", "NEEDS_CLARIFICATION" -> pal.acc2
        "RUNNING" -> pal.pri
        else -> pal.red
    }
    val timeText = SimpleDateFormat("dd MMM HH:mm", Locale.getDefault()).format(Date(plan.createdAt))
    ChamferPanel(modifier = Modifier.fillMaxWidth().clickable { onInspect() }) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = plan.originalCommand,
                    style = MaterialTheme.typography.titleSmall,
                    color = pal.white,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${plan.status} · ${plan.source.uppercase()} · $timeText",
                    style = MaterialTheme.typography.labelSmall,
                    color = statusColor
                )
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Default.Delete, contentDescription = "Delete plan", tint = pal.textDim, modifier = Modifier.size(18.dp))
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(plan.summary, style = MaterialTheme.typography.bodySmall, color = pal.textMed, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun TaskItemCard(
    task: TaskEntity,
    onInspect: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit
) {
    val pal = LocalDoomPalette.current
    val statusColor = when (task.status) {
        "done" -> pal.green
        "running" -> pal.acc2
        "failed" -> pal.red
        else -> pal.textDim
    }
    ChamferPanel(modifier = Modifier.fillMaxWidth().clickable { onInspect() }) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(task.title, style = MaterialTheme.typography.titleMedium, color = pal.white, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${task.agent.uppercase(Locale.getDefault())} · ${task.status.uppercase(Locale.getDefault())}", style = MaterialTheme.typography.labelSmall, color = statusColor)
            }
            Row {
                if (task.status == "running") {
                    IconButton(onClick = onCancel) {
                        Icon(Icons.Default.Cancel, contentDescription = "Cancel task", tint = pal.acc2, modifier = Modifier.size(20.dp))
                    }
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.delete), tint = pal.textDim, modifier = Modifier.size(20.dp))
                }
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text((if (task.result.isNotBlank()) task.result else task.eventsLog).ifBlank { task.prompt }, style = MaterialTheme.typography.bodySmall, color = pal.textMed, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun RoutineItemCard(
    routine: RoutineEntity,
    onToggle: (Boolean) -> Unit,
    onRunNow: () -> Unit,
    onDelete: () -> Unit
) {
    val pal = LocalDoomPalette.current
    val lastText = if (routine.lastRunMillis > 0L) {
        "Last ${SimpleDateFormat("dd MMM HH:mm", Locale.getDefault()).format(Date(routine.lastRunMillis))}"
    } else "Never run"

    ChamferPanel(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(routine.name, style = MaterialTheme.typography.titleMedium, color = if (routine.enabled) pal.white else pal.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${routine.scheduleLabel.uppercase(Locale.getDefault())} · ${routine.runs} RUNS · $lastText", style = MaterialTheme.typography.labelSmall, color = pal.priDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Switch(
                checked = routine.enabled,
                onCheckedChange = onToggle,
                colors = SwitchDefaults.colors(checkedThumbColor = pal.dark, checkedTrackColor = pal.pri, uncheckedTrackColor = pal.panel2)
            )
        }
        if (routine.text.isNotBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(routine.text, style = MaterialTheme.typography.bodySmall, color = pal.textMed, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onRunNow) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, tint = pal.pri, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text(stringResource(R.string.run_now).uppercase(Locale.getDefault()), style = MaterialTheme.typography.labelSmall, color = pal.pri)
            }
            if (!routine.isSystem) {
                TextButton(onClick = onDelete) {
                    Text(stringResource(R.string.delete).uppercase(Locale.getDefault()), style = MaterialTheme.typography.labelSmall, color = pal.red)
                }
            }
        }
    }
}

@Composable
private fun AddRoutineDialog(onDismiss: () -> Unit, onConfirm: (String, String, String, String) -> Unit) {
    val pal = LocalDoomPalette.current
    var name by rememberSaveable { mutableStateOf("") }
    var schedule by rememberSaveable { mutableStateOf("Daily 08:30") }
    var text by rememberSaveable { mutableStateOf("") }
    var kind by rememberSaveable { mutableStateOf("prompt") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = pal.panel,
        title = { Text("NEW ROUTINE", style = MaterialTheme.typography.titleMedium, color = pal.white) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") }, singleLine = true)
                OutlinedTextField(value = schedule, onValueChange = { schedule = it }, label = { Text("Schedule (e.g. Weekdays 08:30)") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("say", "prompt", "task").forEach { option ->
                        Box(
                            modifier = Modifier
                                .background(if (kind == option) pal.priGhost else pal.panel2, RoundedCornerShape(3.dp))
                                .border(1.dp, if (kind == option) pal.pri else pal.border, RoundedCornerShape(3.dp))
                                .clickable { kind = option }
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Text(option.uppercase(Locale.getDefault()), style = MaterialTheme.typography.labelSmall, color = if (kind == option) pal.pri else pal.textDim)
                        }
                    }
                }
                OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text("Instruction or message") }, minLines = 2)
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(name, kind, schedule, text) }, enabled = name.isNotBlank(), colors = ButtonDefaults.buttonColors(containerColor = pal.pri, contentColor = pal.dark)) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel), color = pal.textDim) } }
    )
}

@Composable
private fun AddTaskDialog(onDismiss: () -> Unit, onConfirm: (String, String, String) -> Unit) {
    val pal = LocalDoomPalette.current
    var title by rememberSaveable { mutableStateOf("") }
    var prompt by rememberSaveable { mutableStateOf("") }
    var agent by rememberSaveable { mutableStateOf("researcher") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = pal.panel,
        title = { Text("DISPATCH TASK", style = MaterialTheme.typography.titleMedium, color = pal.white) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Task title") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("researcher", "general").forEach { option ->
                        Box(
                            modifier = Modifier
                                .background(if (agent == option) pal.priGhost else pal.panel2, RoundedCornerShape(3.dp))
                                .border(1.dp, if (agent == option) pal.pri else pal.border, RoundedCornerShape(3.dp))
                                .clickable { agent = option }
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Text(option.uppercase(Locale.getDefault()), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = if (agent == option) pal.pri else pal.textDim)
                        }
                    }
                }
                OutlinedTextField(value = prompt, onValueChange = { prompt = it }, label = { Text("Task brief") }, minLines = 3)
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(title, agent, prompt) }, enabled = title.isNotBlank() && prompt.isNotBlank(), colors = ButtonDefaults.buttonColors(containerColor = pal.pri, contentColor = pal.dark)) {
                Text("LAUNCH")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel), color = pal.textDim) } }
    )
}
