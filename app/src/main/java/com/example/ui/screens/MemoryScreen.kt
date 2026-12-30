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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Search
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
import androidx.compose.runtime.remember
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
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.data.ContactAliasEntity
import com.example.data.MemoryEntity
import com.example.ui.components.ChamferPanel
import com.example.ui.components.DoomEmptyState
import com.example.ui.components.DoomIconHalo
import com.example.ui.components.DoomPrimaryButton
import com.example.ui.components.DoomSecondaryButton
import com.example.ui.components.DoomSegmentedControl
import com.example.ui.components.DoomStatusBadge
import com.example.ui.components.doomSwitchColors
import com.example.ui.components.doomTextFieldColors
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
    var tab by rememberSaveable { mutableIntStateOf(0) }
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
        containerColor = Color.Transparent,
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
                shape = RoundedCornerShape(16.dp),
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
            DoomSegmentedControl(
                items = listOf(
                    "MEMORY (${memories.size})" to "tab_memory_facts",
                    "CONTACTS (${contacts.size})" to "tab_memory_contacts"
                ),
                selectedIndex = tab,
                onSelect = { tab = it }
            )
            Spacer(modifier = Modifier.height(10.dp))

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().testTag("memory_search_input"),
                placeholder = {
                    Text(if (tab == 0) "Search stored facts…" else "Search Arabic/English aliases…", color = pal.textDim)
                },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = pal.pri) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear search", tint = pal.textDim, modifier = Modifier.size(18.dp))
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = pal.white),
                colors = doomTextFieldColors()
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
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(50))
                                .background(if (active) pal.priGhost else pal.panel2.copy(alpha = 0.78f))
                                .border(1.dp, if (active) pal.pri else pal.border, RoundedCornerShape(50))
                                .clickable { selectedCategory = cat }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = cat.uppercase(Locale.getDefault()),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                color = if (active) pal.pri else pal.textDim
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (filteredMemories.isEmpty()) {
                        item {
                            DoomEmptyState(
                                icon = Icons.Default.Psychology,
                                title = "NO STORED MEMORIES",
                                message = stringResource(R.string.no_memories_empty)
                            )
                        }
                    } else {
                        items(filteredMemories, key = { it.id }) { mem ->
                            ChamferPanel(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        DoomStatusBadge(
                                            label = "${mem.category.uppercase(Locale.getDefault())} · ${mem.updatedDate}",
                                            color = pal.acc2
                                        )
                                        Text(
                                            text = mem.key.replace('_', ' '),
                                            style = MaterialTheme.typography.titleMedium,
                                            color = pal.white,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    IconButton(onClick = { onDeleteMemory(mem.id) }) {
                                        Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.delete), tint = pal.textDim, modifier = Modifier.size(20.dp))
                                    }
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(mem.value, style = MaterialTheme.typography.bodyMedium, color = pal.text)
                            }
                        }
                    }
                }
            } else {
                if (!contactsPermGranted) {
                    DoomSecondaryButton(
                        text = "ALLOW DEVICE CONTACTS LOOKUP",
                        icon = Icons.Default.Contacts,
                        onClick = { contactsPermLauncher.launch(Manifest.permission.READ_CONTACTS) },
                        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)
                    )
                }
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (filteredContacts.isEmpty()) {
                        item {
                            DoomEmptyState(
                                icon = Icons.Default.Contacts,
                                title = "NO CONTACT ALIASES",
                                message = "Add Arabic/English names, phone numbers, or WhatsApp group names so voice commands resolve accurately."
                            )
                        }
                    } else {
                        items(filteredContacts, key = { it.id }) { contact ->
                            ChamferPanel(
                                accent = if (contact.isWhatsAppGroup) pal.acc2 else pal.pri,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                                        DoomIconHalo(
                                            icon = if (contact.isWhatsAppGroup) Icons.Default.Group else Icons.Default.Person,
                                            color = if (contact.isWhatsAppGroup) pal.acc2 else pal.pri
                                        )
                                        Spacer(modifier = Modifier.width(10.dp))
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
                                    Spacer(modifier = Modifier.height(6.dp))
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
            shape = RoundedCornerShape(18.dp),
            title = { Text("STORE MEMORY", style = MaterialTheme.typography.titleMedium, color = pal.white) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        MEMORY_CATEGORIES.drop(1).forEach { option ->
                            val active = cat == option
                            Box(
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (active) pal.priGhost else pal.panel2)
                                    .border(1.dp, if (active) pal.pri else pal.border, RoundedCornerShape(10.dp))
                                    .clickable { cat = option }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(option.uppercase(Locale.getDefault()), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = if (active) pal.pri else pal.textDim)
                            }
                        }
                    }
                    OutlinedTextField(value = key, onValueChange = { key = it }, label = { Text("Key") }, singleLine = true, colors = doomTextFieldColors(), shape = RoundedCornerShape(10.dp))
                    OutlinedTextField(value = value, onValueChange = { value = it }, label = { Text("Fact or preference") }, minLines = 2, colors = doomTextFieldColors(), shape = RoundedCornerShape(10.dp))
                }
            },
            confirmButton = {
                DoomPrimaryButton(
                    text = stringResource(R.string.save).uppercase(Locale.getDefault()),
                    enabled = key.isNotBlank() && value.isNotBlank(),
                    onClick = { onAddMemory(cat, key, value); showAddMemoryDialog = false }
                )
            },
            dismissButton = { TextButton(onClick = { showAddMemoryDialog = false }) { Text(stringResource(R.string.cancel).uppercase(Locale.getDefault()), color = pal.textDim) } }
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
            shape = RoundedCornerShape(18.dp),
            title = { Text(if (init == null) "ADD CONTACT ALIAS" else "EDIT CONTACT ALIAS", style = MaterialTheme.typography.titleMedium, color = pal.white) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Display name") }, singleLine = true, colors = doomTextFieldColors(), shape = RoundedCornerShape(10.dp))
                    OutlinedTextField(value = aliases, onValueChange = { aliases = it }, label = { Text("Aliases (comma-sep, Arabic/English)") }, singleLine = true, colors = doomTextFieldColors(), shape = RoundedCornerShape(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("WhatsApp Group", style = MaterialTheme.typography.bodySmall, color = pal.text)
                        Switch(checked = isGroup, onCheckedChange = { isGroup = it }, colors = doomSwitchColors())
                    }
                    if (!isGroup) {
                        OutlinedTextField(value = phone, onValueChange = { phone = it }, label = { Text("Phone (+2010...)") }, singleLine = true, colors = doomTextFieldColors(), shape = RoundedCornerShape(10.dp))
                    }
                    OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Notes (optional)") }, singleLine = true, colors = doomTextFieldColors(), shape = RoundedCornerShape(10.dp))
                }
            },
            confirmButton = {
                DoomPrimaryButton(
                    text = stringResource(R.string.save).uppercase(Locale.getDefault()),
                    enabled = name.isNotBlank() && (isGroup || phone.isNotBlank()),
                    onClick = { onSaveContact(init?.id, name, aliases, phone, isGroup, notes); showContactDialog = false }
                )
            },
            dismissButton = { TextButton(onClick = { showContactDialog = false }) { Text(stringResource(R.string.cancel).uppercase(Locale.getDefault()), color = pal.textDim) } }
        )
    }
}
