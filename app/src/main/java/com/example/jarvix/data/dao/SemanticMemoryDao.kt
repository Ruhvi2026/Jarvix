package com.example.jarvix.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.jarvix.data.entity.SemanticMemoryEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SemanticMemoryDao {
    @Query("SELECT * FROM semantic_memory")
    fun getAll(): Flow<List<SemanticMemoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(memory: SemanticMemoryEntity)

    @Query("DELETE FROM semantic_memory WHERE id = :id")
    suspend fun deleteById(id: Int)

    @Query("DELETE FROM semantic_memory")
    suspend fun clear()
}
