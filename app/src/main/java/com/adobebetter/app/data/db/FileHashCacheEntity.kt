package com.adobebetter.app.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "file_hash_cache")
data class FileHashCacheEntity(
    @PrimaryKey
    val canonicalPath: String,
    val sizeBytes: Long,
    val lastModified: Long,
    val sha256: String
)
