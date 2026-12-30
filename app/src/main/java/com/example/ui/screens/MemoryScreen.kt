package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.data.ContactAliasEntity
import com.example.data.MemoryEntity
import com.example.ui.components.ChamferPanel
import com.example.ui.theme.LocalDoomPalette
import java.util.Locale

private val MEMORY_CATEGORIES = listOf("all", "identity", "preferences", "projects", "relationships", "wishes", "notes")

@Composable
fun MemoryScreen(
    memories: List<MemoryEntity>,
    contacts: List<ContactAliasEntity>,
    onAddMemory: (category: String, key: String, value: String) -> Unit,
    onDeleteMemory: (String) -> Unit,
    onSaveContact: (id: String?, displayName: String, aliasesCsv: String, phone: String, isGroup: Boolean, notes: String) -> Unit,
    onDeleteContact: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val pal = LocalDoomPalette.current
    val context = LocalContext.current
    var tab by rememberSaveable { mutableIntStateOf(0) } // 0 = Facts, 1 = Contacts & Aliases
    var query by rememberSaveable { mutableStateOf("") }
    var selectedCategory by rememberSaveable { mutableStateOf("all") }
    var showAddMemoryDialog by rememberSaveable { mutableStateOf(false) }
    var showContactDialog by rememberSaveable { mutableStateOf(false) }
    var editingContact by remember { mutableStateOf<ContactAliasEntity?>(null) }

    var contactsPermGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
        )
    }
    val contactsPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> contactsPermGranted = granted }

    val filteredMemories = remember(memories, query, selectedCategory) {
        val q = query.trim().lowercase(Locale.getDefault())
        memories.filter { m ->
            val catOk = selectedCategory == "all" || m.category.equals(selectedCategory, ignoreCase = true)
            val qOk = q.isEmpty() ||
                m.key.lowercase(Locale.getDefault()).contains(q) ||
                m.value.lowercase(Locale.getDefault()).contains(q) ||
                m.category.lowercase(Locale.getDefault()).contains(q)
            catOk && qOk
        }
    }

    val filteredContacts = remember(contacts, query) {
        val q = query.trim().lowercase(Locale.getDefault())
        contacts.filter { c ->
            q.isEmpty() ||
                c.displayName.lowercase(Locale.getDefault()).contains(q) ||
                c.aliasesCsv.lowercase(Locale.getDefault()).contains(q) ||
                c.phoneNumber.contains(q)
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = pal.bg,
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    if (tab == 0) showAddMemoryDialog = true else {
                        editingContact = null
                        showContactDialog = true
                    }
                },
                containerColor = pal.pri,
                contentColor = pal.dark,
                modifier = Modifier.testTag(if (tab == 0) "add_memory_fab" else "add_contact_fab")
            ) {
                Icon(Icons.Default.Add, contentDescription = if (tab == 0) stringResource(R.string.add_memory) else "Add contact alias")
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 14.dp)
        ) {
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(pal.panel2, RoundedCornerShape(4.dp))
                    .border(1.dp, pal.border, RoundedCornerShape(4.dp))
            ) {
                listOf(
                    "MEMORY (${memories.size})" to "tab_memory_facts",
                    "CONTACTS (${contacts.size})" to "tab_memory_contacts"
                ).forEachIndexed { idx, (label, tag) ->
                    val active = tab == idx
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .background(if (active) pal.priGhost else pal.panel2)
                            .clickable { tab = idx }
                            .padding(vertical = 12.dp)
                            .testTag(tag),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(label, style = MaterialTheme.typography.labelSmall, color = if (active) pal.pri else pal.textDim)
                    }
                }
            }
            Spacer(modifier = Modifier.height(10.dp))

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().testTag("memory_search_input"),
                placeholder = {
                    Text(if (tab == 0) "Search stored facts…" else "Search Arabic/English aliases…", color = pal.textDim)
                },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = pal.pri) },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = pal.white),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = pal.pri,
                    unfocusedBorderColor = pal.border,
                    focusedContainerColor = pal.panel,
                    unfocusedContainerColor = pal.panel
                )
            )
            Spacer(modifier = Modifier.height(10.dp))

            if (tab == 0) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MEMORY_CATEGORIES.forEach { cat ->
                        val active = selectedCategory == cat
                        Box(
                            modifier = Modifier
                                .background(if (active) pal.priGhost else pal.panel2, RoundedCornerShape(3.dp))
                                .border(1.dp, if (active) pal.pri else pal.border, RoundedCornerShape(3.dp))
                                .clickable { selectedCategory = cat }
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Text(cat.uppercase(Locale.getDefault()), style = MaterialTheme.typography.labelSmall, color = if (active) pal.pri else pal.textDim)
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 88.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (filteredMemories.isEmpty()) {
                        item {
                            ChamferPanel {
                                Text(stringResource(R.string.no_memories_empty), style = MaterialTheme.typography.bodyMedium, color = pal.textDim)
                            }
                        }
                    } else {
                        items(filteredMemories, key = { it.id }) { mem ->
                            ChamferPanel(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("${mem.category.uppercase(Locale.getDefault())} · ${mem.updatedDate}", style = MaterialTheme.typography.labelSmall, color = pal.acc2)
                                        Text(mem.key.replace('_', ' '), style = MaterialTheme.typography.titleMedium, color = pal.white, fontWeight = FontWeight.SemiBold)
                                    }
                                    IconButton(onClick = { onDeleteMemory(mem.id) }) {
                                        Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.delete), tint = pal.textDim, modifier = Modifier.size(20.dp))
                                    }
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(mem.value, style = MaterialTheme.typography.bodyMedium, color = pal.text)
                            }
                        }
                    }
                }
            } else {
                if (!contactsPermGranted) {
                    OutlinedButton(
                        onClick = { contactsPermLauncher.launch(Manifest.permission.READ_CONTACTS) },
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                    ) {
                        Icon(Icons.Default.Contacts, contentDescription = null, tint = pal.pri, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("ALLOW DEVICE CONTACTS LOOKUP (OPTIONAL)", style = MaterialTheme.typography.labelSmall, color = pal.pri)
                    }
                }
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 88.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (filteredContacts.isEmpty()) {
                        item {
                            ChamferPanel {
                                Text(
                                    text = "No saved contact aliases yet. Add Arabic/English names, phone numbers, or WhatsApp group names so voice commands resolve accurately.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = pal.textDim
                                )
                            }
                        }
                    } else {
                        items(filteredContacts, key = { it.id }) { contact ->
                            ChamferPanel(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = if (contact.isWhatsAppGroup) Icons.Default.Group else Icons.Default.Person,
                                            contentDescription = null,
                                            tint = if (contact.isWhatsAppGroup) pal.acc2 else pal.pri,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Column {
                                            Text(contact.displayName, style = MaterialTheme.typography.titleMedium, color = pal.white)
                                            Text(
                                                text = if (contact.isWhatsAppGroup) "WhatsApp Group" else contact.phoneNumber.ifBlank { "No phone number" },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = pal.priDim
                                            )
                                        }
                                    }
                                    Row {
                                        IconButton(onClick = {
                                            editingContact = contact
                                            showContactDialog = true
                                        }) {
                                            Icon(Icons.Default.Edit, contentDescription = "Edit contact", tint = pal.textMed, modifier = Modifier.size(18.dp))
                                        }
                                        IconButton(onClick = { onDeleteContact(contact.id) }) {
                                            Icon(Icons.Default.Delete, contentDescription = "Delete contact", tint = pal.red, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                }
                                if (contact.aliasesCsv.isNotBlank()) {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text("Aliases: ${contact.aliasesCsv}", style = MaterialTheme.typography.bodySmall, color = pal.textMed)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddMemoryDialog) {
        var cat by rememberSaveable { mutableStateOf("notes") }
        var key by rememberSaveable { mutableStateOf("") }
        var value by rememberSaveable { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddMemoryDialog = false },
            containerColor = pal.panel,
            title = { Text("STORE MEMORY", style = MaterialTheme.typography.titleMedium, color = pal.white) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        MEMORY_CATEGORIES.drop(1).forEach { option ->
                            Box(
                                modifier = Modifier
                                    .background(if (cat == option) pal.priGhost else pal.panel2, RoundedCornerShape(3.dp))
                                    .border(1.dp, if (cat == option) pal.pri else pal.border, RoundedCornerShape(3.dp))
                                    .clickable { cat = option }
                                    .padding(horizontal = 10.dp, vertical = 10.dp)
                            ) {
                                Text(option.uppercase(Locale.getDefault()), style = MaterialTheme.typography.labelSmall, color = if (cat == option) pal.pri else pal.textDim)
                            }
                        }
                    }
                    OutlinedTextField(value = key, onValueChange = { key = it }, label = { Text("Key") }, singleLine = true)
                    OutlinedTextField(value = value, onValueChange = { value = it }, label = { Text("Fact or preference") }, minLines = 2)
                }
            },
            confirmButton = {
                Button(
                    onClick = { onAddMemory(cat, key, value); showAddMemoryDialog = false },
                    enabled = key.isNotBlank() && value.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = pal.pri, contentColor = pal.dark)
                ) { Text(stringResource(R.string.save)) }
            },
            dismissButton = { TextButton(onClick = { showAddMemoryDialog = false }) { Text(stringResource(R.string.cancel), color = pal.textDim) } }
        )
    }

    if (showContactDialog) {
        val init = editingContact
        var name by rememberSaveable(init?.id) { mutableStateOf(init?.displayName.orEmpty()) }
        var aliases by rememberSaveable(init?.id) { mutableStateOf(init?.aliasesCsv.orEmpty()) }
        var phone by rememberSaveable(init?.id) { mutableStateOf(init?.phoneNumber.orEmpty()) }
        var isGroup by rememberSaveable(init?.id) { mutableStateOf(init?.isWhatsAppGroup ?: false) }
        var notes by rememberSaveable(init?.id) { mutableStateOf(init?.notes.orEmpty()) }
        AlertDialog(
            onDismissRequest = { showContactDialog = false },
            containerColor = pal.panel,
            title = { Text(if (init == null) "ADD CONTACT ALIAS" else "EDIT CONTACT ALIAS", style = MaterialTheme.typography.titleMedium, color = pal.white) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Display name") }, singleLine = true)
                    OutlinedTextField(value = aliases, onValueChange = { aliases = it }, label = { Text("Aliases (comma-sep, Arabic/English)") }, singleLine = true)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("WhatsApp Group", style = MaterialTheme.typography.bodySmall, color = pal.text)
                        Switch(checked = isGroup, onCheckedChange = { isGroup = it })
                    }
                    if (!isGroup) {
                        OutlinedTextField(value = phone, onValueChange = { phone = it }, label = { Text("Phone (+2010...)") }, singleLine = true)
                    }
                    OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Notes (optional)") }, singleLine = true)
                }
            },
            confirmButton = {
                Button(
                    onClick = { onSaveContact(init?.id, name, aliases, phone, isGroup, notes); showContactDialog = false },
                    enabled = name.isNotBlank() && (isGroup || phone.isNotBlank()),
                    colors = ButtonDefaults.buttonColors(containerColor = pal.pri, contentColor = pal.dark)
                ) { Text(stringResource(R.string.save)) }
            },
            dismissButton = { TextButton(onClick = { showContactDialog = false }) { Text(stringResource(R.string.cancel), color = pal.textDim) } }
        )
    }
}
