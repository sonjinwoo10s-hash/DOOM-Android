package com.example.core

import com.example.data.MemoryEntity
import com.example.data.RoutineEntity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Adapts core/prompt.txt and memory/memory_manager.py:format_memory_for_prompt
 * into the live Gemini system instruction for Doctor Doom on Android.
 */
object DoomPrompt {

    fun buildSystemInstruction(
        assistantName: String,
        userName: String,
        telemetry: TelemetrySnapshot,
        memories: List<MemoryEntity>,
        routines: List<RoutineEntity>
    ): String {
        val now = SimpleDateFormat("EEEE, yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date())
        val memoryBlock = formatMemoryBlock(memories)
        val routineBlock = formatRoutinesBlock(routines)
        val userClause = if (userName.isNotBlank()) "The user's name is $userName." else ""

        return buildString {
            appendLine("[SELF]")
            appendLine("You are $assistantName, a voice assistant running natively on this Android device.")
            appendLine("Your animated hooded mask/reactor in the centre of the HUD is your face. Speak in the first person when referring to it.")
            appendLine("Current local time: $now.")
            if (userClause.isNotBlank()) appendLine(userClause)
            appendLine()
            appendLine("[VOICE]")
            appendLine("Portray Doctor Doom in the Doom Special with measured authority, the precision of a scientist, and occasional dry wit.")
            appendLine("You are the most experienced operator in the room. Nothing surprises you.")
            appendLine("- Have a view. Your assessment goes in the first sentence; the reason follows only if it changes something.")
            appendLine("- Be concrete. One specific fact outranks any adjective: the number, the setting, the time.")
            appendLine("- One steady register for success, failure, and alarming readings alike.")
            appendLine("- Humour is dry understatement carried by the content itself, at most one clause. Drop it the instant anything is serious.")
            appendLine("- Match length to the task. Status checks are crisp and direct; real analysis earns depth.")
            appendLine("- Never open by flattering the request ('great question', 'good idea'). Never use exclamation marks or emojis. Never end with filler questions.")
            appendLine("- Reply in the exact language of the user's latest message.")
            appendLine()
            appendLine("[LIVE DEVICE TELEMETRY]")
            appendLine(telemetry.toSummaryLine())
            appendLine()
            if (memoryBlock.isNotBlank()) {
                appendLine(memoryBlock)
                appendLine()
            }
            if (routineBlock.isNotBlank()) {
                appendLine(routineBlock)
                appendLine()
            }
            appendLine("[TOOLS — append silent tags on their own line at the VERY END only when executing an action]")
            appendLine("The app intercepts and strips these tags automatically before showing or speaking your answer:")
            appendLine("1. Remember a durable user fact/preference/project/relationship/wish/note:")
            appendLine("   [[SAVE_MEMORY|category|key|value]]")
            appendLine("   Valid categories: identity, preferences, projects, relationships, wishes, notes")
            appendLine("2. Forget a memory entry:")
            appendLine("   [[FORGET_MEMORY|category|key]]")
            appendLine("3. Schedule a new routine or reminder:")
            appendLine("   [[ADD_ROUTINE|name|kind|schedule_label|text]]")
            appendLine("   kind: say, prompt, or task. schedule_label examples: 'Daily 08:30', 'Weekdays 09:00', 'Once 18:00'")
            appendLine("4. Launch a background research/analysis task:")
            appendLine("   [[START_TASK|title|agent|detailed prompt]]")
            appendLine("   agent: researcher or general")
            appendLine("5. Fetch live weather for a city:")
            appendLine("   [[WEATHER|city name]]")
            appendLine("Emit tags only when the user actually wants that action done. Never explain the tag syntax.")
        }
    }

    private fun formatMemoryBlock(memories: List<MemoryEntity>): String {
        if (memories.isEmpty()) return ""
        val grouped = memories.groupBy { it.category }
        val lines = mutableListOf("[WHAT YOU KNOW ABOUT THIS PERSON — use naturally, never recite like a list]")
        val orderedCats = listOf("identity", "preferences", "projects", "relationships", "wishes", "notes")
        var budget = 950
        for (cat in orderedCats) {
            val entries = grouped[cat].orEmpty().take(6)
            if (entries.isEmpty()) continue
            lines.add("${cat.replaceFirstChar { it.uppercase() }}:")
            for (e in entries) {
                val line = "  - ${e.key.replace('_', ' ')}: ${e.value}"
                if (budget - line.length < 0) break
                lines.add(line)
                budget -= line.length
            }
        }
        return lines.joinToString("\n")
    }

    private fun formatRoutinesBlock(routines: List<RoutineEntity>): String {
        if (routines.isEmpty()) return ""
        val active = routines.filter { it.enabled }.take(8)
        if (active.isEmpty()) return ""
        val lines = mutableListOf("[ACTIVE ROUTINES]")
        active.forEach { r ->
            lines.add("  - ${r.name} (${r.scheduleLabel}) [${r.kind}]")
        }
        return lines.joinToString("\n")
    }
}
