package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        MemoryEntity::class,
        RoutineEntity::class,
        TaskEntity::class,
        ChatMessageEntity::class,
        ProviderEntity::class,
        ContactAliasEntity::class,
        ExecutionPlanEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class DoomDatabase : RoomDatabase() {
    abstract fun doomDao(): DoomDao

    companion object {
        @Volatile
        private var INSTANCE: DoomDatabase? = null

        /**
         * Explicit non-destructive migration from v1 to v2.
         * Preserves existing memories, routines, tasks, and chat_messages untouched
         * while creating the v2 tables (providers, contact_aliases, execution_plans).
         */
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `providers` (
                        `id` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `baseUrl` TEXT NOT NULL,
                        `modelId` TEXT NOT NULL,
                        `compatibilityMode` TEXT NOT NULL,
                        `encryptedApiKey` TEXT NOT NULL,
                        `keyLast4` TEXT NOT NULL,
                        `allowLocalHttp` INTEGER NOT NULL,
                        `enabled` INTEGER NOT NULL,
                        `isDefault` INTEGER NOT NULL,
                        `maxTokens` INTEGER NOT NULL,
                        `timeoutSec` INTEGER NOT NULL,
                        `lastTestStatus` TEXT NOT NULL,
                        `lastTestLatencyMs` INTEGER NOT NULL,
                        `lastTestAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `contact_aliases` (
                        `id` TEXT NOT NULL,
                        `displayName` TEXT NOT NULL,
                        `aliasesCsv` TEXT NOT NULL,
                        `phoneNumber` TEXT NOT NULL,
                        `isWhatsAppGroup` INTEGER NOT NULL,
                        `notes` TEXT NOT NULL,
                        `usageCount` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `execution_plans` (
                        `id` TEXT NOT NULL,
                        `originalCommand` TEXT NOT NULL,
                        `source` TEXT NOT NULL,
                        `providerName` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `summary` TEXT NOT NULL,
                        `stepsJson` TEXT NOT NULL,
                        `stepResultsJson` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
            }
        }

        val ALL_MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_1_2)

        fun getInstance(context: Context): DoomDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    DoomDatabase::class.java,
                    "doctor_doom.db"
                )
                    .addMigrations(*ALL_MIGRATIONS)
                    // Intentionally NO fallbackToDestructiveMigration: unsafe upgrades fail loudly
                    // rather than silently wiping user data.
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}

/**
 * Built-in routines ported from memory/routines.json.
 */
fun defaultBuiltinRoutines(): List<RoutineEntity> = listOf(
    RoutineEntity(
        id = "r7e5649",
        name = "Opening briefing",
        kind = "builtin",
        builtinType = "briefing",
        text = "Deliver time-of-day greeting, today's weather summary, and active routine overview.",
        triggerType = "startup",
        scheduleLabel = "On launch",
        enabled = true,
        quiet = false,
        isSystem = true
    ),
    RoutineEntity(
        id = "rffad85",
        name = "Check-in",
        kind = "builtin",
        builtinType = "checkin",
        text = "Review active projects, goals, and timely check-ins when idle.",
        triggerType = "idle",
        scheduleLabel = "Idle · 15m",
        enabled = true,
        quiet = true,
        isSystem = true
    ),
    RoutineEntity(
        id = "rb8ae53",
        name = "News watch",
        kind = "builtin",
        builtinType = "news_watch",
        text = "Check watched world news topics and summarize key developments.",
        triggerType = "time",
        scheduleLabel = "Every 30m",
        enabled = true,
        quiet = true,
        isSystem = true
    )
)
