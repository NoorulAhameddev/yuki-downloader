package com.yuki.downloader.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

class YukiTypeConverters {
    @TypeConverter
    fun fromFormat(value: DownloadFormat): String = value.name

    @TypeConverter
    fun toFormat(value: String): DownloadFormat =
        runCatching { DownloadFormat.valueOf(value) }.getOrDefault(DownloadFormat.MP4)

    @TypeConverter
    fun fromStatus(value: DownloadStatus): String = value.name

    @TypeConverter
    fun toStatus(value: String): DownloadStatus =
        runCatching { DownloadStatus.valueOf(value) }.getOrDefault(DownloadStatus.FAILED)
}

@Database(
    entities = [DownloadEntity::class],
    version = 2,
    exportSchema = true
)
@TypeConverters(YukiTypeConverters::class)
abstract class YukiDatabase : RoomDatabase() {
    abstract fun downloadDao(): DownloadDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_downloads_status` ON `downloads` (`status`)"
                )
            }
        }

        @Volatile
        private var instance: YukiDatabase? = null

        fun getInstance(context: Context): YukiDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    YukiDatabase::class.java,
                    "yuki_downloader.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
