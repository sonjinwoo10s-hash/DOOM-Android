package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface DoomDao {

    // Memories
    @Query("SELECT * FROM memories ORDER BY updatedDate DESC, category ASC, key ASC")
    fun observeMemories(): Flow<List<MemoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMemory(memory: MemoryEntity)

    @Query("DELETE FROM memories WHERE id = :id")
    suspend fun deleteMemoryById(id: String)

    @Query("DELETE FROM memories WHERE LOWER(category) = LOWER(:category) AND LOWER(key) = LOWER(:key)")
    suspend fun deleteMemoryByKey(category: String, key: String)

    // Routines
    @Query("SELECT * FROM routines ORDER BY enabled DESC, isSystem DESC, name ASC")
    fun observeRoutines(): Flow<List<RoutineEntity>>

    @Query("SELECT COUNT(*) FROM routines")
    suspend fun countRoutines(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRoutine(routine: RoutineEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRoutines(routines: List<RoutineEntity>)

    @Query("UPDATE routines SET enabled = :enabled WHERE id = :id")
    suspend fun setRoutineEnabled(id: String, enabled: Boolean)

    @Query("UPDATE routines SET runs = runs + 1, lastRunMillis = :atMillis, lastResult = :result WHERE id = :id")
    suspend fun recordRoutineRun(id: String, atMillis: Long, result: String)

    @Query("DELETE FROM routines WHERE id = :id")
    suspend fun deleteRoutineById(id: String)

    // Background Tasks
    @Query("SELECT * FROM tasks ORDER BY createdAt DESC")
    fun observeTasks(): Flow<List<TaskEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTask(task: TaskEntity)

    @Query("DELETE FROM tasks WHERE id = :id")
    suspend fun deleteTaskById(id: String)

    // Chat Messages
    @Query("SELECT * FROM chat_messages ORDER BY timestamp ASC")
    fun observeMessages(): Flow<List<ChatMessageEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMessage(message: ChatMessageEntity)

    @Query("DELETE FROM chat_messages")
    suspend fun clearMessages()

    // Custom AI Providers
    @Query("SELECT * FROM providers ORDER BY isDefault DESC, enabled DESC, name ASC")
    fun observeProviders(): Flow<List<ProviderEntity>>

    @Query("SELECT * FROM providers WHERE id = :id LIMIT 1")
    suspend fun getProviderById(id: String): ProviderEntity?

    @Query("SELECT * FROM providers WHERE isDefault = 1 AND enabled = 1 LIMIT 1")
    suspend fun getDefaultProvider(): ProviderEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProvider(provider: ProviderEntity)

    @Query("DELETE FROM providers WHERE id = :id")
    suspend fun deleteProviderById(id: String)

    @Query("UPDATE providers SET isDefault = 0")
    suspend fun clearDefaultProviders()

    @Query("UPDATE providers SET isDefault = 1, enabled = 1 WHERE id = :id")
    suspend fun markProviderDefault(id: String)

    @Transaction
    suspend fun setDefaultProvider(id: String) {
        clearDefaultProviders()
        markProviderDefault(id)
    }

    @Query("UPDATE providers SET lastTestStatus = :status, lastTestLatencyMs = :latencyMs, lastTestAt = :atMillis WHERE id = :id")
    suspend fun recordProviderTest(id: String, status: String, latencyMs: Long, atMillis: Long)

    // Contact Aliases
    @Query("SELECT * FROM contact_aliases ORDER BY usageCount DESC, displayName ASC")
    fun observeContacts(): Flow<List<ContactAliasEntity>>

    @Query("SELECT * FROM contact_aliases")
    suspend fun getAllContacts(): List<ContactAliasEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertContact(contact: ContactAliasEntity)

    @Query("UPDATE contact_aliases SET usageCount = usageCount + 1, updatedAt = :atMillis WHERE id = :id")
    suspend fun incrementContactUsage(id: String, atMillis: Long)

    @Query("DELETE FROM contact_aliases WHERE id = :id")
    suspend fun deleteContactById(id: String)

    // Execution Plans
    @Query("SELECT * FROM execution_plans ORDER BY createdAt DESC LIMIT 50")
    fun observeExecutionPlans(): Flow<List<ExecutionPlanEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertExecutionPlan(plan: ExecutionPlanEntity)

    @Query("DELETE FROM execution_plans WHERE id = :id")
    suspend fun deleteExecutionPlanById(id: String)

    @Query("DELETE FROM execution_plans")
    suspend fun clearExecutionPlans()
}
