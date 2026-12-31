package com.yuki.downloader.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters

class YukiTypeConverters {
    @TypeConverter
    fun fromFormat(value: DownloadFormat): String = value.name

    @TypeConverter
    fun toFormat(value: String): DownloadFormat = DownloadFormat.valueOf(value)

    @TypeConverter
    fun fromStatus(value: DownloadStatus): String = value.name

    @TypeConverter
    fun toStatus(value: String): DownloadStatus = DownloadStatus.valueOf(value)
}

@Database(
    entities = [DownloadEntity::class],
    version = 1,
    exportSchema = false
)
@TypeConverters(YukiTypeConverters::class)
abstract class YukiDatabase : RoomDatabase() {
    abstract fun downloadDao(): DownloadDao

    companion object {
        @Volatile
        private var instance: YukiDatabase? = null

        fun getInstance(context: Context): YukiDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    YukiDatabase::class.java,
                    "yuki_downloader.db"
                ).build().also { instance = it }
            }
        }
    }
}
