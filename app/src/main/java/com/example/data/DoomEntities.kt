package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "memories")
data class MemoryEntity(
    @PrimaryKey val id: String,
    val category: String,      // identity, preferences, projects, relationships, wishes, notes
    val key: String,
    val value: String,
    val updatedDate: String
)

@Entity(tableName = "routines")
data class RoutineEntity(
    @PrimaryKey val id: String,
    val name: String,
    val kind: String,          // builtin, say, prompt, task
    val builtinType: String,   // briefing, checkin, news_watch, ""
    val text: String,
    val triggerType: String,   // startup, idle, time
    val scheduleLabel: String,
    val enabled: Boolean,
    val quiet: Boolean,
    val isSystem: Boolean,
    val runs: Int = 0,
    val lastRunMillis: Long = 0L,
    val lastResult: String = ""
)

@Entity(tableName = "tasks")
data class TaskEntity(
    @PrimaryKey val id: String,
    val title: String,
    val prompt: String,
    val agent: String,         // researcher, general
    val status: String,        // queued, running, done, failed, cancelled
    val budgetMinutes: Int,
    val result: String = "",
    val error: String = "",
    val eventsLog: String = "",
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(tableName = "chat_messages")
data class ChatMessageEntity(
    @PrimaryKey val id: String,
    val role: String,          // user, model, system
    val text: String,
    val timestamp: Long,
    val toolSummary: String = ""
)

@Entity(tableName = "providers")
data class ProviderEntity(
    @PrimaryKey val id: String,
    val name: String,
    val baseUrl: String,
    val modelId: String,
    val compatibilityMode: String = "openai_chat",  // openai_chat, openai_responses, ollama
    val encryptedApiKey: String = "",
    val keyLast4: String = "",
    val allowLocalHttp: Boolean = false,
    val enabled: Boolean = true,
    val isDefault: Boolean = false,
    val maxTokens: Int = 1024,
    val timeoutSec: Int = 30,
    val lastTestStatus: String = "",
    val lastTestLatencyMs: Long = -1L,
    val lastTestAt: Long = 0L
) {
    val hasApiKey: Boolean get() = encryptedApiKey.isNotBlank()
}

@Entity(tableName = "contact_aliases")
data class ContactAliasEntity(
    @PrimaryKey val id: String,
    val displayName: String,
    val aliasesCsv: String,       // comma-separated Arabic/English aliases e.g. "أحمد,ahmed,احمد"
    val phoneNumber: String = "", // E.164 or local digits (blank for groups)
    val isWhatsAppGroup: Boolean = false,
    val notes: String = "",
    val usageCount: Int = 0,
    val updatedAt: Long = System.currentTimeMillis()
) {
    fun aliasList(): List<String> =
        (listOf(displayName) + aliasesCsv.split(","))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
}

@Entity(tableName = "execution_plans")
data class ExecutionPlanEntity(
    @PrimaryKey val id: String,
    val originalCommand: String,
    val source: String,           // local, cloud_custom, cloud_gemini
    val providerName: String,
    val status: String,           // PENDING, RUNNING, SUCCEEDED, PARTIAL, FAILED, UNCERTAIN, CANCELLED, NEEDS_CLARIFICATION
    val summary: String,
    val stepsJson: String,
    val stepResultsJson: String,
    val createdAt: Long,
    val updatedAt: Long
)
