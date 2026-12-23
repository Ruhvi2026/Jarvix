package com.example.jarvix.data.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "procedural_memory",
    indices = [Index(value = ["lastUsed"])]
)
data class ProceduralMemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val skillName: String,
    val steps: String,
    val lastUsed: Long = System.currentTimeMillis()
)
