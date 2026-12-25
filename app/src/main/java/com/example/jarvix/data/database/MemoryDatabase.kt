package com.example.jarvix.data.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.jarvix.data.dao.EpisodicMemoryDao
import com.example.jarvix.data.dao.PreferredContactDao
import com.example.jarvix.data.dao.PriceHistoryDao
import com.example.jarvix.data.dao.ProceduralMemoryDao
import com.example.jarvix.data.dao.SemanticMemoryDao
import com.example.jarvix.data.dao.WorkingMemoryDao
import com.example.jarvix.data.entity.EpisodicMemoryEntity
import com.example.jarvix.data.entity.PreferredContactEntity
import com.example.jarvix.data.entity.PriceSnapshotEntity
import com.example.jarvix.data.entity.PriceWatchEntity
import com.example.jarvix.data.entity.ProceduralMemoryEntity
import com.example.jarvix.data.entity.SemanticMemoryEntity
import com.example.jarvix.data.entity.WorkingMemoryEntity

@Database(
    entities = [
        WorkingMemoryEntity::class,
        EpisodicMemoryEntity::class,
        SemanticMemoryEntity::class,
        ProceduralMemoryEntity::class,
        PreferredContactEntity::class,
        PriceSnapshotEntity::class,
        PriceWatchEntity::class
    ],
    version = 4,
    exportSchema = true
)
abstract class MemoryDatabase : RoomDatabase() {
    abstract fun workingMemoryDao(): WorkingMemoryDao
    abstract fun episodicMemoryDao(): EpisodicMemoryDao
    abstract fun semanticMemoryDao(): SemanticMemoryDao
    abstract fun proceduralMemoryDao(): ProceduralMemoryDao
    abstract fun preferredContactDao(): PreferredContactDao
    abstract fun priceHistoryDao(): PriceHistoryDao

    companion object {
        @Volatile
        private var instance: MemoryDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS index_working_memory_timestamp ON working_memory (timestamp)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_episodic_memory_timestamp ON episodic_memory (timestamp)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_procedural_memory_lastUsed ON procedural_memory (lastUsed)")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS preferred_contacts (
                        aliasKey TEXT NOT NULL PRIMARY KEY,
                        displayName TEXT NOT NULL,
                        phoneNumber TEXT NOT NULL,
                        lastUsedChannel TEXT NOT NULL,
                        lastSimHint TEXT,
                        lastCalledAt INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_preferred_contacts_lastCalledAt ON preferred_contacts (lastCalledAt)")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS price_snapshots (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        normalizedQuery TEXT NOT NULL,
                        platform TEXT NOT NULL,
                        title TEXT NOT NULL,
                        variantOrTiming TEXT,
                        priceInr REAL NOT NULL,
                        recordedAt INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_price_snapshots_normalizedQuery_platform ON price_snapshots (normalizedQuery, platform)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_price_snapshots_recordedAt ON price_snapshots (recordedAt)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS price_watches (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        goal TEXT NOT NULL,
                        normalizedQuery TEXT NOT NULL,
                        targetPriceInr REAL,
                        intervalHours INTEGER NOT NULL,
                        isActive INTEGER NOT NULL,
                        lastCheckedAt INTEGER NOT NULL,
                        lastBestPriceInr REAL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_price_watches_isActive_lastCheckedAt ON price_watches (isActive, lastCheckedAt)")
            }
        }

        fun getDatabase(context: Context): MemoryDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    MemoryDatabase::class.java,
                    "jarvix_memory_database"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
