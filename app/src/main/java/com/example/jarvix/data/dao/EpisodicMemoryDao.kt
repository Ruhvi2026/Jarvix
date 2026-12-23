package com.example.jarvix.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.jarvix.data.entity.EpisodicMemoryEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface EpisodicMemoryDao {
    @Query("SELECT * FROM episodic_memory ORDER BY timestamp DESC LIMIT :limit")
    fun getAll(limit: Int = 200): Flow<List<EpisodicMemoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(memory: EpisodicMemoryEntity)

    @Query("DELETE FROM episodic_memory WHERE timestamp < :cutoffMs")
    suspend fun pruneOlderThan(cutoffMs: Long)

    @Query("DELETE FROM episodic_memory")
    suspend fun clear()
}
