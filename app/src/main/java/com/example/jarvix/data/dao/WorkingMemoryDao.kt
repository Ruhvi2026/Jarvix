package com.example.jarvix.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.jarvix.data.entity.WorkingMemoryEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface WorkingMemoryDao {
    @Query("SELECT * FROM working_memory ORDER BY timestamp DESC")
    fun getAll(): Flow<List<WorkingMemoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(memory: WorkingMemoryEntity)

    @Query("DELETE FROM working_memory")
    suspend fun clear()
}
