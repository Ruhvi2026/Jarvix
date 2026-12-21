package com.example.jarvix.data.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "working_memory")
data class WorkingMemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val content: String,
    val timestamp: Long = System.currentTimeMillis()
)
