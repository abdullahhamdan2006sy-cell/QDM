package com.qdm.downloadmanager.android.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        DownloadTaskEntity::class,
        DownloadChunkEntity::class,
        HlsSegmentEntity::class,
        DiagnosticLogEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class QdmDatabase : RoomDatabase() {
    abstract fun qdmDao(): QdmDao

    companion object {
        @Volatile
        private var INSTANCE: QdmDatabase? = null

        fun getInstance(context: Context): QdmDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    QdmDatabase::class.java,
                    "qdm_database.db"
                )
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
