package com.example.jarvix.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.jarvix.data.entity.WorkingMemoryEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface WorkingMemoryDao {
    @Query("SELECT * FROM working_memory ORDER BY timestamp DESC LIMIT :limit")
    fun getAll(limit: Int = 200): Flow<List<WorkingMemoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(memory: WorkingMemoryEntity)

    @Query("DELETE FROM working_memory WHERE timestamp < :cutoffMs")
    suspend fun pruneOlderThan(cutoffMs: Long)

    @Query("DELETE FROM working_memory")
    suspend fun clear()
}
