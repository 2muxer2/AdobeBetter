package com.adobebetter.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface BookmarkedFolderDao {
    @Query("SELECT * FROM bookmarked_folders ORDER BY addedAt ASC")
    fun observeAll(): Flow<List<BookmarkedFolderEntity>>

    @Query("SELECT * FROM bookmarked_folders ORDER BY addedAt ASC")
    suspend fun getAll(): List<BookmarkedFolderEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: BookmarkedFolderEntity)

    @Query("DELETE FROM bookmarked_folders WHERE uriOrPath = :uriOrPath")
    suspend fun delete(uriOrPath: String)
}
