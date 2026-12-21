package com.example.jarvix.data.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "procedural_memory")
data class ProceduralMemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val skillName: String,
    val steps: String, // could be JSON string
    val lastUsed: Long = System.currentTimeMillis()
)
