package com.adobebetter.app.data.repository

import com.adobebetter.app.data.db.FileSettingsDao
import com.adobebetter.app.data.db.FileSettingsEntity
import com.adobebetter.app.data.model.EffectiveFileSettings
import com.adobebetter.app.data.model.OrientationLock
import com.adobebetter.app.data.model.PageColorFilter
import com.adobebetter.app.data.model.ReadingMode
import com.adobebetter.app.data.model.SaveBehavior
import com.adobebetter.app.data.model.ZoomMode
import com.adobebetter.app.data.prefs.GlobalPreferences
import com.adobebetter.app.data.prefs.GlobalSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first

class SettingsRepository(
    private val fileSettingsDao: FileSettingsDao,
    private val globalPreferences: GlobalPreferences
) {
    val globalSettingsFlow: Flow<GlobalSettings> = globalPreferences.settingsFlow

    val allFileSettingsFlow: Flow<List<FileSettingsEntity>> = fileSettingsDao.observeAll()

    val favoritesFlow: Flow<List<FileSettingsEntity>> = fileSettingsDao.observeFavorites()

    fun observeEffectiveSettings(canonicalPath: String): Flow<EffectiveFileSettings> {
        val normalized = FileDeduplicator.canonicalizePath(canonicalPath)
        return combine(
            globalPreferences.settingsFlow,
            fileSettingsDao.observeByPath(normalized)
        ) { global, file ->
            EffectiveFileSettings.resolve(global, file)
        }
    }

    fun observeFileSettingsEntity(canonicalPath: String): Flow<FileSettingsEntity?> {
        return fileSettingsDao.observeByPath(FileDeduplicator.canonicalizePath(canonicalPath))
    }

    suspend fun getFileSettingsEntity(canonicalPath: String): FileSettingsEntity? {
        return fileSettingsDao.getByPath(FileDeduplicator.canonicalizePath(canonicalPath))
    }

    suspend fun getEffectiveSettings(canonicalPath: String): EffectiveFileSettings {
        val normalized = FileDeduplicator.canonicalizePath(canonicalPath)
        val global = globalPreferences.settingsFlow.first()
        val file = fileSettingsDao.getByPath(normalized)
        return EffectiveFileSettings.resolve(global, file)
    }

    suspend fun saveFileSettings(entity: FileSettingsEntity) {
        val normalized = FileDeduplicator.canonicalizePath(entity.canonicalPath)
        fileSettingsDao.upsert(
            entity.copy(
                canonicalPath = normalized,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun resetFileToDefaults(canonicalPath: String) {
        val normalized = FileDeduplicator.canonicalizePath(canonicalPath)
        val existing = fileSettingsDao.getByPath(normalized) ?: return
        fileSettingsDao.upsert(
            FileSettingsEntity(
                canonicalPath = normalized,
                contentHash = existing.contentHash,
                isFavorite = existing.isFavorite,
                isPinned = existing.isPinned,
                lastPageIndex = existing.lastPageIndex,
                lastScrollOffsetY = existing.lastScrollOffsetY,
                lastZoomFactor = existing.lastZoomFactor,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun applyFileSettingsAsGlobalDefaults(entity: FileSettingsEntity) {
        globalPreferences.update { current ->
            current.copy(
                defaultReadingMode = if (entity.readingMode == ReadingMode.FOLLOW_DEFAULT) {
                    current.defaultReadingMode
                } else {
                    entity.readingMode
                },
                defaultColorFilter = if (entity.colorFilter == PageColorFilter.FOLLOW_DEFAULT) {
                    current.defaultColorFilter
                } else {
                    entity.colorFilter
                },
                defaultZoomMode = if (entity.defaultZoomMode == ZoomMode.FOLLOW_DEFAULT) {
                    current.defaultZoomMode
                } else {
                    entity.defaultZoomMode
                },
                defaultCustomZoomFactor = entity.customZoomFactor ?: current.defaultCustomZoomFactor,
                defaultOrientationLock = if (entity.orientationLock == OrientationLock.FOLLOW_DEFAULT) {
                    current.defaultOrientationLock
                } else {
                    entity.orientationLock
                },
                defaultKeepScreenOn = entity.keepScreenOn ?: current.defaultKeepScreenOn,
                defaultRememberPosition = entity.rememberPosition ?: current.defaultRememberPosition,
                defaultSaveBehavior = if (entity.defaultSaveBehavior == SaveBehavior.FOLLOW_DEFAULT) {
                    current.defaultSaveBehavior
                } else {
                    entity.defaultSaveBehavior
                }
            )
        }
    }

    suspend fun toggleFavorite(canonicalPath: String) {
        val normalized = FileDeduplicator.canonicalizePath(canonicalPath)
        val existing = fileSettingsDao.getByPath(normalized) ?: FileSettingsEntity(canonicalPath = normalized)
        fileSettingsDao.upsert(
            existing.copy(
                isFavorite = !existing.isFavorite,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun updateReadingProgress(
        canonicalPath: String,
        pageIndex: Int,
        scrollOffsetY: Float,
        zoomFactor: Float
    ) {
        val normalized = FileDeduplicator.canonicalizePath(canonicalPath)
        val existing = fileSettingsDao.getByPath(normalized)
        if (existing == null) {
            fileSettingsDao.upsert(
                FileSettingsEntity(
                    canonicalPath = normalized,
                    lastPageIndex = pageIndex,
                    lastScrollOffsetY = scrollOffsetY,
                    lastZoomFactor = zoomFactor,
                    updatedAt = System.currentTimeMillis()
                )
            )
        } else {
            fileSettingsDao.updateReadingProgress(
                canonicalPath = normalized,
                pageIndex = pageIndex,
                scrollOffsetY = scrollOffsetY,
                zoomFactor = zoomFactor
            )
        }
    }

    suspend fun migratePath(oldPath: String, newPath: String) {
        val oldNorm = FileDeduplicator.canonicalizePath(oldPath)
        val newNorm = FileDeduplicator.canonicalizePath(newPath)
        val existing = fileSettingsDao.getByPath(oldNorm) ?: return
        fileSettingsDao.upsert(existing.copy(canonicalPath = newNorm, updatedAt = System.currentTimeMillis()))
        fileSettingsDao.deleteByPath(oldNorm)
    }

    suspend fun updateGlobalSettings(transform: (GlobalSettings) -> GlobalSettings) {
        globalPreferences.update(transform)
    }
}
