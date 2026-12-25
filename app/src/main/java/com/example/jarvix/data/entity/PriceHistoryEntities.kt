package com.example.jarvix.data.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "price_snapshots",
    indices = [
        Index(value = ["normalizedQuery", "platform"]),
        Index(value = ["recordedAt"])
    ]
)
data class PriceSnapshotEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val normalizedQuery: String,
    val platform: String,
    val title: String,
    val variantOrTiming: String? = null,
    val priceInr: Double,
    val recordedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "price_watches",
    indices = [Index(value = ["isActive", "lastCheckedAt"])]
)
data class PriceWatchEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val goal: String,
    val normalizedQuery: String,
    val targetPriceInr: Double? = null,
    val intervalHours: Int = 24,
    val isActive: Boolean = true,
    val lastCheckedAt: Long = System.currentTimeMillis(),
    val lastBestPriceInr: Double? = null
)
