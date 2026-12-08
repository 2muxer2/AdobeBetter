package com.adobebetter.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface FileSettingsDao {
    @Query("SELECT * FROM file_settings WHERE canonicalPath = :canonicalPath LIMIT 1")
    fun observeByPath(canonicalPath: String): Flow<FileSettingsEntity?>

    @Query("SELECT * FROM file_settings WHERE canonicalPath = :canonicalPath LIMIT 1")
    suspend fun getByPath(canonicalPath: String): FileSettingsEntity?

    @Query("SELECT * FROM file_settings WHERE contentHash = :contentHash LIMIT 1")
    suspend fun getByContentHash(contentHash: String): FileSettingsEntity?

    @Query("SELECT * FROM file_settings")
    fun observeAll(): Flow<List<FileSettingsEntity>>

    @Query("SELECT * FROM file_settings")
    suspend fun getAll(): List<FileSettingsEntity>

    @Query("SELECT * FROM file_settings WHERE isFavorite = 1 OR isPinned = 1 ORDER BY isPinned DESC, updatedAt DESC")
    fun observeFavorites(): Flow<List<FileSettingsEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: FileSettingsEntity)

    @Query("DELETE FROM file_settings WHERE canonicalPath = :canonicalPath")
    suspend fun deleteByPath(canonicalPath: String)

    @Query(
        "UPDATE file_settings SET lastPageIndex = :pageIndex, lastScrollOffsetY = :scrollOffsetY, " +
            "lastZoomFactor = :zoomFactor, updatedAt = :updatedAt WHERE canonicalPath = :canonicalPath"
    )
    suspend fun updateReadingProgress(
        canonicalPath: String,
        pageIndex: Int,
        scrollOffsetY: Float,
        zoomFactor: Float,
        updatedAt: Long = System.currentTimeMillis()
    )
}
