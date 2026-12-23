package com.example.jarvix.data.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Remembers the user's preferred phone number, calling app channel, and SIM hint
 * for each spoken contact alias (e.g. "baba", "shreya", "mom").
 */
@Entity(
    tableName = "preferred_contacts",
    indices = [Index(value = ["lastCalledAt"])]
)
data class PreferredContactEntity(
    @PrimaryKey val aliasKey: String,
    val displayName: String,
    val phoneNumber: String,
    val lastUsedChannel: String = "sim", // "sim", "whatsapp", "whatsapp_business", "telegram", "meet"
    val lastSimHint: String? = null,
    val lastCalledAt: Long = System.currentTimeMillis()
)
