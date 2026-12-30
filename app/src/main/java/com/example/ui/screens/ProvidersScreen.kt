package com.example.ui.screens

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.data.DoomPreferences
import com.example.data.ProviderEntity
import com.example.security.KeystoreVault
import com.example.ui.components.ChamferPanel
import com.example.ui.theme.LocalDoomPalette
import java.util.Locale

@Composable
fun ProvidersScreen(
    providers: List<ProviderEntity>,
    prefs: DoomPreferences,
    busyTestId: String?,
    onSaveProvider: (
        existingId: String?,
        name: String,
        baseUrl: String,
        modelId: String,
        compatibilityMode: String,
        rawApiKey: String,
        allowLocalHttp: Boolean,
        enabled: Boolean,
        setAsDefault: Boolean
    ) -> Unit,
    onSetDefault: (String) -> Unit,
    onToggleEnabled: (ProviderEntity, Boolean) -> Unit,
    onTestProvider: (ProviderEntity) -> Unit,
    onDeleteProvider: (String) -> Unit,
    onSetUseCloudComplex: (Boolean) -> Unit,
    onSetAllowGeminiFallback: (Boolean) -> Unit,
    onOpenOfflineAi: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val pal = LocalDoomPalette.current
    var showDialog by rememberSaveable { mutableStateOf(false) }
    var editingProvider by remember { mutableStateOf<ProviderEntity?>(null) }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = pal.bg,
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    editingProvider = null
                    showDialog = true
                },
                containerColor = pal.pri,
                contentColor = pal.dark,
                modifier = Modifier.testTag("add_provider_fab")
            ) {
                Icon(Icons.Default.Add, contentDescription = "Add AI provider")
            }
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(14.dp, 12.dp, 14.dp, 88.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                ChamferPanel(title = "TWO-LAYER AI ROUTING", code = "PLAN ONLY") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Use cloud planner for complex commands",
                                style = MaterialTheme.typography.bodyMedium,
                                color = pal.white
                            )
                            Text(
                                text = "Simple commands always stay local. Cloud returns validated JSON plans only.",
                                style = MaterialTheme.typography.labelSmall,
                                color = pal.textDim
                            )
                        }
                        Switch(
                            checked = prefs.useCloudForComplex,
                            onCheckedChange = onSetUseCloudComplex,
                            colors = SwitchDefaults.colors(checkedThumbColor = pal.dark, checkedTrackColor = pal.pri)
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Optional Gemini fallback",
                                style = MaterialTheme.typography.bodyMedium,
                                color = pal.white
                            )
                            Text(
                                text = if (BuildConfig.FIREBASE_CONFIGURED) {
                                    "Disabled by default so Gemini is never mandatory."
                                } else {
                                    "Not configured in this build (missing google-services.json). Local commands and custom/offline AI remain active."
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (BuildConfig.FIREBASE_CONFIGURED) pal.textDim else pal.acc2
                            )
                        }
                        Switch(
                            checked = prefs.allowGeminiFallback,
                            onCheckedChange = onSetAllowGeminiFallback,
                            enabled = BuildConfig.FIREBASE_CONFIGURED || prefs.allowGeminiFallback,
                            colors = SwitchDefaults.colors(checkedThumbColor = pal.dark, checkedTrackColor = pal.acc2)
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = onOpenOfflineAi,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 2.dp)
                            .testTag("open_offline_ai_from_providers_button")
                    ) {
                        Text(
                            text = "ADAPTIVE OFFLINE AI & HARDWARE DIAGNOSTICS",
                            style = MaterialTheme.typography.labelSmall,
                            color = pal.pri
                        )
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(pal.panel2, RoundedCornerShape(4.dp))
                        .border(1.dp, pal.border, RoundedCornerShape(4.dp))
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Security,
                        contentDescription = null,
                        tint = pal.green,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "API keys are encrypted in Android Keystore (AES-256-GCM) and never logged or displayed back.",
                        style = MaterialTheme.typography.labelSmall,
                        color = pal.textMed
                    )
                }
            }

            item {
                Text(
                    text = "CUSTOM PROVIDERS (${providers.size})",
                    style = MaterialTheme.typography.titleSmall,
                    color = pal.white
                )
            }

            if (providers.isEmpty()) {
                item {
                    ChamferPanel {
                        Text(
                            text = "No custom endpoints configured. Tap + to add any OpenAI-compatible API, OpenRouter, Groq, DeepSeek, or a local LAN Ollama / llama.cpp server.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = pal.textDim
                        )
                    }
                }
            } else {
                items(providers, key = { it.id }) { provider ->
                    ProviderCard(
                        provider = provider,
                        testing = busyTestId == provider.id,
                        onSetDefault = { onSetDefault(provider.id) },
                        onToggleEnabled = { onToggleEnabled(provider, it) },
                        onTest = { onTestProvider(provider) },
                        onEdit = {
                            editingProvider = provider
                            showDialog = true
                        },
                        onDelete = { onDeleteProvider(provider.id) }
                    )
                }
            }
        }
    }

    if (showDialog) {
        ProviderEditorDialog(
            initial = editingProvider,
            onDismiss = { showDialog = false },
            onSave = { name, baseUrl, modelId, mode, apiKey, allowHttp, enabled, isDefault ->
                onSaveProvider(editingProvider?.id, name, baseUrl, modelId, mode, apiKey, allowHttp, enabled, isDefault)
                showDialog = false
            }
        )
    }
}

@Composable
private fun ProviderCard(
    provider: ProviderEntity,
    testing: Boolean,
    onSetDefault: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onTest: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val pal = LocalDoomPalette.current
    val modeLabel = when (provider.compatibilityMode) {
        "ollama" -> "OLLAMA / LOCAL"
        "openai_responses" -> "OPENAI COMPAT"
        else -> "OPENAI CHAT"
    }

    ChamferPanel(
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = provider.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = if (provider.enabled) pal.white else pal.textDim,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (provider.isDefault) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = "Default provider",
                            tint = pal.green,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                Text(
                    text = "$modeLabel · ${provider.modelId}",
                    style = MaterialTheme.typography.labelSmall,
                    color = pal.pri
                )
            }
            Switch(
                checked = provider.enabled,
                onCheckedChange = onToggleEnabled,
                colors = SwitchDefaults.colors(checkedThumbColor = pal.dark, checkedTrackColor = pal.pri)
            )
        }

        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = provider.baseUrl,
            style = MaterialTheme.typography.bodySmall,
            color = pal.textMed,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Key, contentDescription = null, tint = pal.acc2, modifier = Modifier.size(14.dp))
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = "Key: ${KeystoreVault.maskPreview(provider.hasApiKey, provider.keyLast4)}",
                style = MaterialTheme.typography.labelSmall,
                color = pal.textDim
            )
            if (provider.allowLocalHttp) {
                Spacer(modifier = Modifier.width(10.dp))
                Text("LAN HTTP", style = MaterialTheme.typography.labelSmall, color = pal.acc2)
            }
        }

        if (provider.lastTestStatus.isNotBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            val ok = provider.lastTestStatus.contains("OK")
            Text(
                text = "Last test: ${provider.lastTestStatus}",
                style = MaterialTheme.typography.labelSmall,
                color = if (ok) pal.green else pal.red,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(
                onClick = onTest,
                enabled = !testing,
                modifier = Modifier.testTag("test_provider_${provider.id}")
            ) {
                if (testing) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = pal.pri)
                } else {
                    Icon(Icons.Default.NetworkCheck, contentDescription = null, tint = pal.pri, modifier = Modifier.size(16.dp))
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text("TEST", style = MaterialTheme.typography.labelSmall, color = pal.pri)
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!provider.isDefault && provider.enabled) {
                    TextButton(onClick = onSetDefault) {
                        Text("DEFAULT", style = MaterialTheme.typography.labelSmall, color = pal.acc2)
                    }
                }
                IconButton(onClick = onEdit) {
                    Icon(Icons.Default.Edit, contentDescription = "Edit provider", tint = pal.textMed, modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete provider", tint = pal.red, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun ProviderEditorDialog(
    initial: ProviderEntity?,
    onDismiss: () -> Unit,
    onSave: (String, String, String, String, String, Boolean, Boolean, Boolean) -> Unit
) {
    val pal = LocalDoomPalette.current
    var name by rememberSaveable { mutableStateOf(initial?.name.orEmpty()) }
    var baseUrl by rememberSaveable { mutableStateOf(initial?.baseUrl ?: "https://api.openai.com/v1") }
    var modelId by rememberSaveable { mutableStateOf(initial?.modelId ?: "gpt-4o-mini") }
    var mode by rememberSaveable { mutableStateOf(initial?.compatibilityMode ?: "openai_chat") }
    var apiKey by rememberSaveable { mutableStateOf("") }
    var allowLocalHttp by rememberSaveable { mutableStateOf(initial?.allowLocalHttp ?: false) }
    var enabled by rememberSaveable { mutableStateOf(initial?.enabled ?: true) }
    var setDefault by rememberSaveable { mutableStateOf(initial?.isDefault ?: true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = pal.panel,
        title = {
            Text(
                text = if (initial == null) "ADD AI PROVIDER" else "EDIT AI PROVIDER",
                style = MaterialTheme.typography.titleMedium,
                color = pal.white
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Provider name (e.g. OpenRouter / Ollama)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("provider_name_input")
                )
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    label = { Text("Base URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("provider_url_input")
                )
                OutlinedTextField(
                    value = modelId,
                    onValueChange = { modelId = it },
                    label = { Text("Model ID") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("provider_model_input")
                )
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = {
                        Text(if (initial?.hasApiKey == true) "API Key (leave blank to keep)" else "API Key (optional for LAN)")
                    },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth().testTag("provider_key_input")
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("openai_chat" to "OPENAI", "ollama" to "OLLAMA").forEach { (id, label) ->
                        val active = mode == id
                        Box(
                            modifier = Modifier
                                .background(if (active) pal.priGhost else pal.panel2, RoundedCornerShape(3.dp))
                                .border(1.dp, if (active) pal.pri else pal.border, RoundedCornerShape(3.dp))
                                .clickable { mode = id }
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (active) pal.pri else pal.textDim
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Allow local LAN HTTP", style = MaterialTheme.typography.bodySmall, color = pal.text)
                    Switch(checked = allowLocalHttp, onCheckedChange = { allowLocalHttp = it })
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Set as default planner", style = MaterialTheme.typography.bodySmall, color = pal.text)
                    Switch(checked = setDefault, onCheckedChange = { setDefault = it })
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(name, baseUrl, modelId, mode, apiKey, allowLocalHttp, enabled, setDefault) },
                enabled = name.isNotBlank() && baseUrl.isNotBlank() && modelId.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = pal.pri, contentColor = pal.dark),
                modifier = Modifier.testTag("save_provider_button")
            ) { Text("SAVE") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("CANCEL", color = pal.textDim) }
        }
    )
}
