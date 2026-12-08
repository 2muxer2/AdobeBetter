package com.adobebetter.app.data.model

import com.adobebetter.app.data.db.FileSettingsEntity
import com.adobebetter.app.data.prefs.GlobalSettings

data class EffectiveFileSettings(
    val readingMode: ReadingMode,
    val colorFilter: PageColorFilter,
    val zoomMode: ZoomMode,
    val customZoomFactor: Float,
    val orientationLock: OrientationLock,
    val keepScreenOn: Boolean,
    val rememberPosition: Boolean,
    val pageRotationOverride: Int,
    val lastPageIndex: Int,
    val lastScrollOffsetY: Float,
    val lastZoomFactor: Float,
    val defaultSaveBehavior: SaveBehavior,
    val displayNameOverride: String?,
    val isFavorite: Boolean,
    val isPinned: Boolean,
    val tags: String,
    val notes: String,
    val hasCustomOverrides: Boolean
) {
    companion object {
        fun resolve(global: GlobalSettings, file: FileSettingsEntity?): EffectiveFileSettings {
            val readingMode = when (file?.readingMode) {
                null, ReadingMode.FOLLOW_DEFAULT -> global.defaultReadingMode
                else -> file.readingMode
            }
            val colorFilter = when (file?.colorFilter) {
                null, PageColorFilter.FOLLOW_DEFAULT -> global.defaultColorFilter
                else -> file.colorFilter
            }
            val zoomMode = when (file?.defaultZoomMode) {
                null, ZoomMode.FOLLOW_DEFAULT -> global.defaultZoomMode
                else -> file.defaultZoomMode
            }
            val orientationLock = when (file?.orientationLock) {
                null, OrientationLock.FOLLOW_DEFAULT -> global.defaultOrientationLock
                else -> file.orientationLock
            }
            val saveBehavior = when (file?.defaultSaveBehavior) {
                null, SaveBehavior.FOLLOW_DEFAULT -> global.defaultSaveBehavior
                else -> file.defaultSaveBehavior
            }

            val customZoom = file?.customZoomFactor ?: global.defaultCustomZoomFactor
            val keepScreenOn = file?.keepScreenOn ?: global.defaultKeepScreenOn
            val rememberPosition = file?.rememberPosition ?: global.defaultRememberPosition

            val hasOverrides = file != null && (
                !file.displayNameOverride.isNullOrBlank() ||
                    file.readingMode != ReadingMode.FOLLOW_DEFAULT ||
                    file.colorFilter != PageColorFilter.FOLLOW_DEFAULT ||
                    file.defaultZoomMode != ZoomMode.FOLLOW_DEFAULT ||
                    file.customZoomFactor != null ||
                    file.orientationLock != OrientationLock.FOLLOW_DEFAULT ||
                    file.keepScreenOn != null ||
                    file.rememberPosition != null ||
                    file.pageRotationOverride != 0 ||
                    file.defaultSaveBehavior != SaveBehavior.FOLLOW_DEFAULT ||
                    file.tags.isNotBlank() ||
                    file.notes.isNotBlank()
                )

            return EffectiveFileSettings(
                readingMode = readingMode,
                colorFilter = colorFilter,
                zoomMode = zoomMode,
                customZoomFactor = customZoom.coerceIn(0.5f, 4.0f),
                orientationLock = orientationLock,
                keepScreenOn = keepScreenOn,
                rememberPosition = rememberPosition,
                pageRotationOverride = ((file?.pageRotationOverride ?: 0) % 360 + 360) % 360,
                lastPageIndex = (file?.lastPageIndex ?: 0).coerceAtLeast(0),
                lastScrollOffsetY = file?.lastScrollOffsetY ?: 0f,
                lastZoomFactor = (file?.lastZoomFactor ?: customZoom).coerceIn(0.5f, 5.0f),
                defaultSaveBehavior = saveBehavior,
                displayNameOverride = file?.displayNameOverride?.takeIf { it.isNotBlank() },
                isFavorite = file?.isFavorite ?: false,
                isPinned = file?.isPinned ?: false,
                tags = file?.tags.orEmpty(),
                notes = file?.notes.orEmpty(),
                hasCustomOverrides = hasOverrides
            )
        }
    }
}
