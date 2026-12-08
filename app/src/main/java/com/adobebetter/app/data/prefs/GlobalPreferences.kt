package com.adobebetter.app.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.adobebetter.app.BuildConfig
import com.adobebetter.app.data.model.AppLanguage
import com.adobebetter.app.data.model.AppThemeMode
import com.adobebetter.app.data.model.BrowserViewMode
import com.adobebetter.app.data.model.OrientationLock
import com.adobebetter.app.data.model.PageColorFilter
import com.adobebetter.app.data.model.ReadingMode
import com.adobebetter.app.data.model.SaveBehavior
import com.adobebetter.app.data.model.SortOrder
import com.adobebetter.app.data.model.ZoomMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "adobe_better_prefs")

data class GlobalSettings(
    val themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val language: AppLanguage = AppLanguage.SYSTEM,
    val defaultReadingMode: ReadingMode = ReadingMode.CONTINUOUS_VERTICAL,
    val defaultColorFilter: PageColorFilter = PageColorFilter.ORIGINAL,
    val defaultZoomMode: ZoomMode = ZoomMode.FIT_WIDTH,
    val defaultCustomZoomFactor: Float = 1.0f,
    val defaultOrientationLock: OrientationLock = OrientationLock.AUTO,
    val defaultKeepScreenOn: Boolean = false,
    val defaultRememberPosition: Boolean = true,
    val defaultSaveBehavior: SaveBehavior = SaveBehavior.ASK,
    val browserViewMode: BrowserViewMode = BrowserViewMode.GRID,
    val sortOrder: SortOrder = SortOrder.NAME_ASC,
    val hideDuplicates: Boolean = true,
    val openInSeparateWindow: Boolean = true,
    val githubRepo: String = BuildConfig.GITHUB_REPO,
    val lastUpdateCheckTime: Long = 0L
)

class GlobalPreferences(private val context: Context) {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val LANGUAGE = stringPreferencesKey("language")
        val DEFAULT_READING_MODE = stringPreferencesKey("default_reading_mode")
        val DEFAULT_COLOR_FILTER = stringPreferencesKey("default_color_filter")
        val DEFAULT_ZOOM_MODE = stringPreferencesKey("default_zoom_mode")
        val DEFAULT_CUSTOM_ZOOM = floatPreferencesKey("default_custom_zoom")
        val DEFAULT_ORIENTATION = stringPreferencesKey("default_orientation")
        val DEFAULT_KEEP_SCREEN_ON = booleanPreferencesKey("default_keep_screen_on")
        val DEFAULT_REMEMBER_POS = booleanPreferencesKey("default_remember_pos")
        val DEFAULT_SAVE_BEHAVIOR = stringPreferencesKey("default_save_behavior")
        val BROWSER_VIEW_MODE = stringPreferencesKey("browser_view_mode")
        val SORT_ORDER = stringPreferencesKey("sort_order")
        val HIDE_DUPLICATES = booleanPreferencesKey("hide_duplicates")
        val OPEN_SEPARATE_WINDOW = booleanPreferencesKey("open_separate_window")
        val GITHUB_REPO = stringPreferencesKey("github_repo")
        val LAST_UPDATE_CHECK = longPreferencesKey("last_update_check")
    }

    val settingsFlow: Flow<GlobalSettings> = context.dataStore.data.map { prefs ->
        GlobalSettings(
            themeMode = parseEnum(prefs[Keys.THEME_MODE], AppThemeMode.SYSTEM),
            language = parseEnum(prefs[Keys.LANGUAGE], AppLanguage.SYSTEM),
            defaultReadingMode = parseEnum(prefs[Keys.DEFAULT_READING_MODE], ReadingMode.CONTINUOUS_VERTICAL),
            defaultColorFilter = parseEnum(prefs[Keys.DEFAULT_COLOR_FILTER], PageColorFilter.ORIGINAL),
            defaultZoomMode = parseEnum(prefs[Keys.DEFAULT_ZOOM_MODE], ZoomMode.FIT_WIDTH),
            defaultCustomZoomFactor = prefs[Keys.DEFAULT_CUSTOM_ZOOM] ?: 1.0f,
            defaultOrientationLock = parseEnum(prefs[Keys.DEFAULT_ORIENTATION], OrientationLock.AUTO),
            defaultKeepScreenOn = prefs[Keys.DEFAULT_KEEP_SCREEN_ON] ?: false,
            defaultRememberPosition = prefs[Keys.DEFAULT_REMEMBER_POS] ?: true,
            defaultSaveBehavior = parseEnum(prefs[Keys.DEFAULT_SAVE_BEHAVIOR], SaveBehavior.ASK),
            browserViewMode = parseEnum(prefs[Keys.BROWSER_VIEW_MODE], BrowserViewMode.GRID),
            sortOrder = parseEnum(prefs[Keys.SORT_ORDER], SortOrder.NAME_ASC),
            hideDuplicates = prefs[Keys.HIDE_DUPLICATES] ?: true,
            openInSeparateWindow = prefs[Keys.OPEN_SEPARATE_WINDOW] ?: true,
            githubRepo = prefs[Keys.GITHUB_REPO]?.takeIf { it.isNotBlank() } ?: BuildConfig.GITHUB_REPO,
            lastUpdateCheckTime = prefs[Keys.LAST_UPDATE_CHECK] ?: 0L
        )
    }

    suspend fun update(transform: (GlobalSettings) -> GlobalSettings) {
        context.dataStore.edit { prefs ->
            val current = GlobalSettings(
                themeMode = parseEnum(prefs[Keys.THEME_MODE], AppThemeMode.SYSTEM),
                language = parseEnum(prefs[Keys.LANGUAGE], AppLanguage.SYSTEM),
                defaultReadingMode = parseEnum(prefs[Keys.DEFAULT_READING_MODE], ReadingMode.CONTINUOUS_VERTICAL),
                defaultColorFilter = parseEnum(prefs[Keys.DEFAULT_COLOR_FILTER], PageColorFilter.ORIGINAL),
                defaultZoomMode = parseEnum(prefs[Keys.DEFAULT_ZOOM_MODE], ZoomMode.FIT_WIDTH),
                defaultCustomZoomFactor = prefs[Keys.DEFAULT_CUSTOM_ZOOM] ?: 1.0f,
                defaultOrientationLock = parseEnum(prefs[Keys.DEFAULT_ORIENTATION], OrientationLock.AUTO),
                defaultKeepScreenOn = prefs[Keys.DEFAULT_KEEP_SCREEN_ON] ?: false,
                defaultRememberPosition = prefs[Keys.DEFAULT_REMEMBER_POS] ?: true,
                defaultSaveBehavior = parseEnum(prefs[Keys.DEFAULT_SAVE_BEHAVIOR], SaveBehavior.ASK),
                browserViewMode = parseEnum(prefs[Keys.BROWSER_VIEW_MODE], BrowserViewMode.GRID),
                sortOrder = parseEnum(prefs[Keys.SORT_ORDER], SortOrder.NAME_ASC),
                hideDuplicates = prefs[Keys.HIDE_DUPLICATES] ?: true,
                openInSeparateWindow = prefs[Keys.OPEN_SEPARATE_WINDOW] ?: true,
                githubRepo = prefs[Keys.GITHUB_REPO]?.takeIf { it.isNotBlank() } ?: BuildConfig.GITHUB_REPO,
                lastUpdateCheckTime = prefs[Keys.LAST_UPDATE_CHECK] ?: 0L
            )
            val updated = transform(current)
            prefs[Keys.THEME_MODE] = updated.themeMode.name
            prefs[Keys.LANGUAGE] = updated.language.name
            prefs[Keys.DEFAULT_READING_MODE] = updated.defaultReadingMode.name
            prefs[Keys.DEFAULT_COLOR_FILTER] = updated.defaultColorFilter.name
            prefs[Keys.DEFAULT_ZOOM_MODE] = updated.defaultZoomMode.name
            prefs[Keys.DEFAULT_CUSTOM_ZOOM] = updated.defaultCustomZoomFactor
            prefs[Keys.DEFAULT_ORIENTATION] = updated.defaultOrientationLock.name
            prefs[Keys.DEFAULT_KEEP_SCREEN_ON] = updated.defaultKeepScreenOn
            prefs[Keys.DEFAULT_REMEMBER_POS] = updated.defaultRememberPosition
            prefs[Keys.DEFAULT_SAVE_BEHAVIOR] = updated.defaultSaveBehavior.name
            prefs[Keys.BROWSER_VIEW_MODE] = updated.browserViewMode.name
            prefs[Keys.SORT_ORDER] = updated.sortOrder.name
            prefs[Keys.HIDE_DUPLICATES] = updated.hideDuplicates
            prefs[Keys.OPEN_SEPARATE_WINDOW] = updated.openInSeparateWindow
            prefs[Keys.GITHUB_REPO] = updated.githubRepo.trim().ifEmpty { BuildConfig.GITHUB_REPO }
            prefs[Keys.LAST_UPDATE_CHECK] = updated.lastUpdateCheckTime
        }
    }

    private inline fun <reified T : Enum<T>> parseEnum(raw: String?, fallback: T): T {
        if (raw.isNullOrBlank()) return fallback
        return runCatching { enumValueOf<T>(raw) }.getOrDefault(fallback)
    }
}
