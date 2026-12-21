package com.example.jarvix.data.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "episodic_memory")
data class EpisodicMemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val eventDescription: String,
    val context: String,
    val timestamp: Long = System.currentTimeMillis()
)
