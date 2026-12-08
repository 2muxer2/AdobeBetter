package com.adobebetter.app.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "bookmarked_folders")
data class BookmarkedFolderEntity(
    @PrimaryKey
    val uriOrPath: String,
    val displayName: String,
    val isSafUri: Boolean,
    val addedAt: Long = System.currentTimeMillis()
)
