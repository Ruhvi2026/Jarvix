package com.example.jarvix.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.jarvix.data.entity.ProceduralMemoryEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ProceduralMemoryDao {
    @Query("SELECT * FROM procedural_memory ORDER BY lastUsed DESC LIMIT :limit")
    fun getAll(limit: Int = 200): Flow<List<ProceduralMemoryEntity>>

    @Query("SELECT * FROM procedural_memory WHERE skillName = :skillName ORDER BY lastUsed DESC LIMIT 1")
    suspend fun getBySkillName(skillName: String): ProceduralMemoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(memory: ProceduralMemoryEntity)

    @Query("DELETE FROM procedural_memory WHERE skillName = :skillName")
    suspend fun deleteBySkillName(skillName: String)

    @Query("DELETE FROM procedural_memory WHERE id = :id")
    suspend fun deleteById(id: Int)

    @Query("DELETE FROM procedural_memory")
    suspend fun clear()
}
