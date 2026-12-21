package com.example.jarvix.data.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.example.jarvix.data.dao.EpisodicMemoryDao
import com.example.jarvix.data.dao.ProceduralMemoryDao
import com.example.jarvix.data.dao.SemanticMemoryDao
import com.example.jarvix.data.dao.WorkingMemoryDao
import com.example.jarvix.data.entity.EpisodicMemoryEntity
import com.example.jarvix.data.entity.ProceduralMemoryEntity
import com.example.jarvix.data.entity.SemanticMemoryEntity
import com.example.jarvix.data.entity.WorkingMemoryEntity

@Database(
    entities = [
        WorkingMemoryEntity::class,
        EpisodicMemoryEntity::class,
        SemanticMemoryEntity::class,
        ProceduralMemoryEntity::class
    ],
    version = 1,
    exportSchema = true
)
abstract class MemoryDatabase : RoomDatabase() {
    abstract fun workingMemoryDao(): WorkingMemoryDao
    abstract fun episodicMemoryDao(): EpisodicMemoryDao
    abstract fun semanticMemoryDao(): SemanticMemoryDao
    abstract fun proceduralMemoryDao(): ProceduralMemoryDao

    companion object {
        @Volatile
        private var Instance: MemoryDatabase? = null

        fun getDatabase(context: Context): MemoryDatabase {
            return Instance ?: synchronized(this) {
                Room.databaseBuilder(
                    context.applicationContext,
                    MemoryDatabase::class.java,
                    "jarvix_memory_database"
                )
                .build()
                .also { Instance = it }
            }
        }
    }
}
