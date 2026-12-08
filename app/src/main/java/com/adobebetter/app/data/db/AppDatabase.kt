package com.adobebetter.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import com.adobebetter.app.data.model.OrientationLock
import com.adobebetter.app.data.model.PageColorFilter
import com.adobebetter.app.data.model.ReadingMode
import com.adobebetter.app.data.model.SaveBehavior
import com.adobebetter.app.data.model.ZoomMode

class Converters {
    @TypeConverter
    fun fromReadingMode(value: ReadingMode): String = value.name

    @TypeConverter
    fun toReadingMode(value: String): ReadingMode =
        runCatching { ReadingMode.valueOf(value) }.getOrDefault(ReadingMode.FOLLOW_DEFAULT)

    @TypeConverter
    fun fromPageColorFilter(value: PageColorFilter): String = value.name

    @TypeConverter
    fun toPageColorFilter(value: String): PageColorFilter =
        runCatching { PageColorFilter.valueOf(value) }.getOrDefault(PageColorFilter.FOLLOW_DEFAULT)

    @TypeConverter
    fun fromZoomMode(value: ZoomMode): String = value.name

    @TypeConverter
    fun toZoomMode(value: String): ZoomMode =
        runCatching { ZoomMode.valueOf(value) }.getOrDefault(ZoomMode.FOLLOW_DEFAULT)

    @TypeConverter
    fun fromOrientationLock(value: OrientationLock): String = value.name

    @TypeConverter
    fun toOrientationLock(value: String): OrientationLock =
        runCatching { OrientationLock.valueOf(value) }.getOrDefault(OrientationLock.FOLLOW_DEFAULT)

    @TypeConverter
    fun fromSaveBehavior(value: SaveBehavior): String = value.name

    @TypeConverter
    fun toSaveBehavior(value: String): SaveBehavior =
        runCatching { SaveBehavior.valueOf(value) }.getOrDefault(SaveBehavior.FOLLOW_DEFAULT)
}

@Database(
    entities = [
        FileSettingsEntity::class,
        FileHashCacheEntity::class,
        BookmarkedFolderEntity::class
    ],
    version = 1,
    exportSchema = false
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun fileSettingsDao(): FileSettingsDao
    abstract fun fileHashCacheDao(): FileHashCacheDao
    abstract fun bookmarkedFolderDao(): BookmarkedFolderDao

    companion object {
        fun create(context: Context): AppDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                AppDatabase::class.java,
                "adobe_better.db"
            ).fallbackToDestructiveMigration().build()
        }
    }
}
