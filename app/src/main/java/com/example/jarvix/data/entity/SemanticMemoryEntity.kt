package com.example.jarvix.data.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "semantic_memory")
data class SemanticMemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val concept: String,
    val definition: String,
    val relatedConcepts: String // comma separated or JSON string
)
