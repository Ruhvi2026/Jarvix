package com.example.jarvix.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.jarvix.data.entity.PreferredContactEntity

@Dao
interface PreferredContactDao {
    @Query("SELECT * FROM preferred_contacts WHERE aliasKey = :aliasKey LIMIT 1")
    suspend fun getByAlias(aliasKey: String): PreferredContactEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(contact: PreferredContactEntity)

    @Query("DELETE FROM preferred_contacts WHERE aliasKey = :aliasKey")
    suspend fun deleteByAlias(aliasKey: String)

    @Query("DELETE FROM preferred_contacts")
    suspend fun clear()
}
