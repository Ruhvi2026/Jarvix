package com.example.jarvix.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.jarvix.data.entity.PriceSnapshotEntity
import com.example.jarvix.data.entity.PriceWatchEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface PriceHistoryDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSnapshots(snapshots: List<PriceSnapshotEntity>)

    @Query(
        "SELECT * FROM price_snapshots WHERE normalizedQuery = :normalizedQuery AND platform = :platform ORDER BY recordedAt DESC LIMIT 1"
    )
    suspend fun getLatestSnapshot(normalizedQuery: String, platform: String): PriceSnapshotEntity?

    @Query("SELECT * FROM price_snapshots WHERE normalizedQuery = :normalizedQuery ORDER BY recordedAt DESC LIMIT :limit")
    suspend fun getSnapshotsForQuery(normalizedQuery: String, limit: Int = 20): List<PriceSnapshotEntity>

    @Query("DELETE FROM price_snapshots WHERE recordedAt < :cutoffMs")
    suspend fun pruneOlderThan(cutoffMs: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertWatch(watch: PriceWatchEntity): Long

    @Query("SELECT * FROM price_watches ORDER BY lastCheckedAt DESC")
    fun observeAllWatches(): Flow<List<PriceWatchEntity>>

    @Query("SELECT * FROM price_watches WHERE isActive = 1")
    suspend fun getActiveWatches(): List<PriceWatchEntity>

    @Query("UPDATE price_watches SET lastCheckedAt = :checkedAt, lastBestPriceInr = :bestPrice WHERE id = :id")
    suspend fun updateWatchCheck(id: Int, checkedAt: Long, bestPrice: Double?)

    @Query("UPDATE price_watches SET isActive = :active WHERE id = :id")
    suspend fun setWatchActive(id: Int, active: Boolean)

    @Query("DELETE FROM price_watches WHERE id = :id")
    suspend fun deleteWatchById(id: Int)

    @Query("DELETE FROM price_snapshots")
    suspend fun clearSnapshots()

    @Query("DELETE FROM price_watches")
    suspend fun clearWatches()
}
