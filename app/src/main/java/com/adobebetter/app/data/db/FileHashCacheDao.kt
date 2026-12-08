package com.adobebetter.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface FileHashCacheDao {
    @Query("SELECT * FROM file_hash_cache WHERE canonicalPath = :canonicalPath LIMIT 1")
    suspend fun getByPath(canonicalPath: String): FileHashCacheEntity?

    @Query("SELECT * FROM file_hash_cache")
    suspend fun getAll(): List<FileHashCacheEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: FileHashCacheEntity)

    @Query("DELETE FROM file_hash_cache WHERE canonicalPath = :canonicalPath")
    suspend fun deleteByPath(canonicalPath: String)
}
