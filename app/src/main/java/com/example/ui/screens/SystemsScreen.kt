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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import com.example.ui.components.DoomEmptyState
import com.example.ui.components.DoomIconHalo
import com.example.ui.components.DoomPrimaryButton
import com.example.ui.components.DoomSecondaryButton
import com.example.ui.components.DoomSegmentedControl
import com.example.ui.components.DoomStatusBadge
import com.example.ui.components.NetSparkline
import com.example.ui.components.RingGauge
import com.example.ui.components.doomSwitchColors
import com.example.ui.components.doomTextFieldColors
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
    var activeTab by rememberSaveable { mutableIntStateOf(0) }
    var showRoutineDialog by rememberSaveable { mutableStateOf(false) }
    var showTaskDialog by rememberSaveable { mutableStateOf(false) }
    var showAccessibilityDisclosure by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = Color.Transparent,
        floatingActionButton = {
            if (activeTab == 1 || activeTab == 2) {
                FloatingActionButton(
                    onClick = { if (activeTab == 2) showRoutineDialog = true else showTaskDialog = true },
                    containerColor = pal.pri,
                    contentColor = pal.dark,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.testTag(if (activeTab == 2) "add_routine_fab" else "add_task_fab")
                ) {
                    Icon(Icons.Default.Add, contentDescription = "Add item")
                }
            }
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(14.dp, 12.dp, 14.dp, 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                ChamferPanel(
                    title = "RUNTIME & RAM BUDGET",
                    code = "${telemetry.appRamPssMb}/${telemetry.appRamBudgetMb}MB",
                    headerIcon = Icons.Default.Memory
                ) {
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
                    Spacer(modifier = Modifier.height(10.dp))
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
                    Spacer(modifier = Modifier.height(12.dp))
                    DataRow("PEAK APP RAM", "${telemetry.appRamPeakMb} MB (budget ${telemetry.appRamBudgetMb} MB)", valueColor = pal.acc2, showDivider = true)
                    DataRow("JVM HEAP USED", "${telemetry.appRamHeapMb} MB", showDivider = true)
                    DataRow("DEVICE MEMORY", "${telemetry.memUsedMb} / ${telemetry.memTotalMb} MB")
                }
            }

            item {
                ChamferPanel(
                    title = "AUTOMATION & WAKE ENGINE",
                    code = if (accessibilityConnected) "READY" else "MANUAL",
                    headerIcon = Icons.Default.AccessibilityNew
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                            DoomIconHalo(
                                icon = Icons.Default.AccessibilityNew,
                                color = if (accessibilityConnected) pal.green else pal.acc2
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text("Accessibility Control", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = pal.white)
                                Text(
                                    text = if (accessibilityConnected) {
                                        "Active for local UI reading, tapping & compose."
                                    } else {
                                        "Optional — enables hands-free UI tapping."
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = pal.textDim
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        DoomSecondaryButton(
                            text = if (accessibilityConnected) "MANAGE" else "ENABLE",
                            onClick = { showAccessibilityDisclosure = true },
                            modifier = Modifier.testTag("accessibility_settings_button")
                        )
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        val wakeTint = when (wakeMode) {
                            WakeMode.ACTIVE_LISTENING, WakeMode.STANDBY -> pal.green
                            WakeMode.MODEL_MISSING -> pal.red
                            WakeMode.PAUSED_FOR_TTS -> pal.pri
                            else -> pal.textDim
                        }
                        Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                            DoomIconHalo(icon = Icons.Default.Hearing, color = wakeTint)
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text("Wake (${wakeMode.name})", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = pal.white, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    text = "Local LiteRT KWS standby (OEM savers may pause).",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = pal.textDim
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        DoomSecondaryButton(
                            text = if (wakeServiceRunning) "STOP" else "START",
                            accent = if (wakeServiceRunning) pal.red else pal.pri,
                            onClick = onToggleWakeService
                        )
                    }
                }
            }

            item {
                ChamferPanel(
                    title = stringResource(R.string.panel_network),
                    code = telemetry.netFormatted,
                    headerIcon = Icons.Default.NetworkCheck
                ) {
                    NetSparkline(samples = telemetry.netHistory)
                }
            }

            item {
                DoomSegmentedControl(
                    items = listOf(
                        "PLANS (${executionPlans.size})" to "tab_plans",
                        "TASKS (${tasks.size})" to "tab_tasks",
                        "ROUTINES (${routines.count { it.enabled }})" to "tab_routines"
                    ),
                    selectedIndex = activeTab,
                    onSelect = { activeTab = it }
                )
            }

            when (activeTab) {
                0 -> {
                    if (executionPlans.isEmpty()) {
                        item {
                            DoomEmptyState(
                                icon = Icons.Default.History,
                                title = "NO EXECUTION PLANS",
                                message = "Issue a local or multi-step command on the HUD to inspect validated plans here."
                            )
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
                            DoomEmptyState(
                                icon = Icons.Default.TaskAlt,
                                title = "NO BACKGROUND TASKS",
                                message = stringResource(R.string.no_tasks_empty)
                            )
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
                            DoomEmptyState(
                                icon = Icons.Default.Schedule,
                                title = "NO ROUTINES",
                                message = stringResource(R.string.no_routines_empty)
                            )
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
            shape = RoundedCornerShape(18.dp),
            title = { Text("ACCESSIBILITY DISCLOSURE", style = MaterialTheme.typography.titleMedium, color = pal.white) },
            text = {
                Text(
                    text = stringResource(R.string.accessibility_disclosure_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = pal.text
                )
            },
            confirmButton = {
                DoomPrimaryButton(
                    text = "OPEN SETTINGS",
                    onClick = {
                        showAccessibilityDisclosure = false
                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                )
            },
            dismissButton = {
                TextButton(onClick = { showAccessibilityDisclosure = false }) {
                    Text("CANCEL", color = pal.textDim, style = MaterialTheme.typography.labelLarge)
                }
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
    ChamferPanel(accent = statusColor, modifier = Modifier.fillMaxWidth().clickable { onInspect() }) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(
                    text = plan.originalCommand,
                    style = MaterialTheme.typography.titleSmall,
                    color = pal.white,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    DoomStatusBadge(label = plan.status, color = statusColor, pulse = plan.status == "RUNNING")
                    Text(
                        text = "${plan.source.uppercase()} · $timeText",
                        style = MaterialTheme.typography.labelSmall,
                        color = pal.textDim
                    )
                }
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Default.Delete, contentDescription = "Delete plan", tint = pal.textDim, modifier = Modifier.size(18.dp))
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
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
    ChamferPanel(accent = statusColor, modifier = Modifier.fillMaxWidth().clickable { onInspect() }) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(task.title, style = MaterialTheme.typography.titleMedium, color = pal.white, maxLines = 1, overflow = TextOverflow.Ellipsis)
                DoomStatusBadge(
                    label = "${task.agent.uppercase(Locale.getDefault())} · ${task.status.uppercase(Locale.getDefault())}",
                    color = statusColor,
                    pulse = task.status == "running"
                )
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
        Text(
            text = (if (task.result.isNotBlank()) task.result else task.eventsLog).ifBlank { task.prompt },
            style = MaterialTheme.typography.bodySmall,
            color = pal.textMed,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis
        )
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

    ChamferPanel(
        accent = if (routine.enabled) pal.pri else pal.border,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(routine.name, style = MaterialTheme.typography.titleMedium, color = if (routine.enabled) pal.white else pal.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${routine.scheduleLabel.uppercase(Locale.getDefault())} · ${routine.runs} RUNS · $lastText", style = MaterialTheme.typography.labelSmall, color = pal.priDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Switch(checked = routine.enabled, onCheckedChange = onToggle, colors = doomSwitchColors())
        }
        if (routine.text.isNotBlank()) {
            Spacer(modifier = Modifier.height(5.dp))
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
        shape = RoundedCornerShape(18.dp),
        title = { Text("NEW ROUTINE", style = MaterialTheme.typography.titleMedium, color = pal.white) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") }, singleLine = true, colors = doomTextFieldColors(), shape = RoundedCornerShape(10.dp))
                OutlinedTextField(value = schedule, onValueChange = { schedule = it }, label = { Text("Schedule (e.g. Weekdays 08:30)") }, singleLine = true, colors = doomTextFieldColors(), shape = RoundedCornerShape(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("say", "prompt", "task").forEach { option ->
                        val active = kind == option
                        Box(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) pal.priGhost else pal.panel2)
                                .border(1.dp, if (active) pal.pri else pal.border, RoundedCornerShape(10.dp))
                                .clickable { kind = option }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(option.uppercase(Locale.getDefault()), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = if (active) pal.pri else pal.textDim)
                        }
                    }
                }
                OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text("Instruction or message") }, minLines = 2, colors = doomTextFieldColors(), shape = RoundedCornerShape(10.dp))
            }
        },
        confirmButton = {
            DoomPrimaryButton(
                text = stringResource(R.string.save).uppercase(Locale.getDefault()),
                enabled = name.isNotBlank(),
                onClick = { onConfirm(name, kind, schedule, text) }
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel).uppercase(Locale.getDefault()), color = pal.textDim) }
        }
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
        shape = RoundedCornerShape(18.dp),
        title = { Text("DISPATCH TASK", style = MaterialTheme.typography.titleMedium, color = pal.white) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Task title") }, singleLine = true, colors = doomTextFieldColors(), shape = RoundedCornerShape(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("researcher", "general").forEach { option ->
                        val active = agent == option
                        Box(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) pal.priGhost else pal.panel2)
                                .border(1.dp, if (active) pal.pri else pal.border, RoundedCornerShape(10.dp))
                                .clickable { agent = option }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(option.uppercase(Locale.getDefault()), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = if (active) pal.pri else pal.textDim)
                        }
                    }
                }
                OutlinedTextField(value = prompt, onValueChange = { prompt = it }, label = { Text("Task brief") }, minLines = 3, colors = doomTextFieldColors(), shape = RoundedCornerShape(10.dp))
            }
        },
        confirmButton = {
            DoomPrimaryButton(
                text = "LAUNCH",
                enabled = title.isNotBlank() && prompt.isNotBlank(),
                onClick = { onConfirm(title, agent, prompt) }
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel).uppercase(Locale.getDefault()), color = pal.textDim) }
        }
    )
}
