package com.adobebetter.app.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.adobebetter.app.data.model.OrientationLock
import com.adobebetter.app.data.model.PageColorFilter
import com.adobebetter.app.data.model.ReadingMode
import com.adobebetter.app.data.model.SaveBehavior
import com.adobebetter.app.data.model.ZoomMode

@Entity(tableName = "file_settings")
data class FileSettingsEntity(
    @PrimaryKey
    val canonicalPath: String,
    val contentHash: String? = null,
    val displayNameOverride: String? = null,
    val readingMode: ReadingMode = ReadingMode.FOLLOW_DEFAULT,
    val colorFilter: PageColorFilter = PageColorFilter.FOLLOW_DEFAULT,
    val defaultZoomMode: ZoomMode = ZoomMode.FOLLOW_DEFAULT,
    val customZoomFactor: Float? = null,
    val orientationLock: OrientationLock = OrientationLock.FOLLOW_DEFAULT,
    val keepScreenOn: Boolean? = null,
    val rememberPosition: Boolean? = null,
    val lastPageIndex: Int = 0,
    val lastScrollOffsetY: Float = 0f,
    val lastZoomFactor: Float = 1f,
    val pageRotationOverride: Int = 0,
    val isFavorite: Boolean = false,
    val isPinned: Boolean = false,
    val tags: String = "",
    val notes: String = "",
    val defaultSaveBehavior: SaveBehavior = SaveBehavior.FOLLOW_DEFAULT,
    val updatedAt: Long = System.currentTimeMillis()
)
