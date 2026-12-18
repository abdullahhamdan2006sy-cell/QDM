package com.qdm.downloadmanager.android.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        DownloadTaskEntity::class,
        DownloadChunkEntity::class,
        HlsSegmentEntity::class,
        DiagnosticLogEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class QdmDatabase : RoomDatabase() {
    abstract fun qdmDao(): QdmDao

    companion object {
        @Volatile
        private var INSTANCE: QdmDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE download_tasks ADD COLUMN mediaStoreUri TEXT")
                db.execSQL("ALTER TABLE download_tasks ADD COLUMN playbackSpeed REAL NOT NULL DEFAULT 1.0")
                db.execSQL("ALTER TABLE download_tasks ADD COLUMN subtitleOffsetMs INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE download_tasks ADD COLUMN subtitleSizeSp INTEGER NOT NULL DEFAULT 18")
                db.execSQL("UPDATE download_tasks SET threads = 0, speedBytesPerSec = 0, etaSeconds = -1 WHERE downloadedBytes = 0")
            }
        }

        fun getInstance(context: Context): QdmDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    QdmDatabase::class.java,
                    "qdm_database.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
