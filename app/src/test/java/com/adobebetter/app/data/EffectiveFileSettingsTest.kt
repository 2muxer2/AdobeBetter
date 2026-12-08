package com.adobebetter.app.data

import com.adobebetter.app.data.db.FileSettingsEntity
import com.adobebetter.app.data.model.EffectiveFileSettings
import com.adobebetter.app.data.model.OrientationLock
import com.adobebetter.app.data.model.PageColorFilter
import com.adobebetter.app.data.model.ReadingMode
import com.adobebetter.app.data.model.SaveBehavior
import com.adobebetter.app.data.model.ZoomMode
import com.adobebetter.app.data.prefs.GlobalSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EffectiveFileSettingsTest {

    @Test
    fun inheritsGlobalDefaultsWhenNoFileEntityOrFollowDefault() {
        val global = GlobalSettings(
            defaultReadingMode = ReadingMode.SINGLE_PAGE_HORIZONTAL,
            defaultColorFilter = PageColorFilter.SEPIA,
            defaultZoomMode = ZoomMode.FIT_PAGE,
            defaultOrientationLock = OrientationLock.PORTRAIT,
            defaultKeepScreenOn = true,
            defaultRememberPosition = true,
            defaultSaveBehavior = SaveBehavior.SAVE_COPY
        )

        val resolvedNull = EffectiveFileSettings.resolve(global, null)
        assertEquals(ReadingMode.SINGLE_PAGE_HORIZONTAL, resolvedNull.readingMode)
        assertEquals(PageColorFilter.SEPIA, resolvedNull.colorFilter)
        assertEquals(ZoomMode.FIT_PAGE, resolvedNull.zoomMode)
        assertEquals(OrientationLock.PORTRAIT, resolvedNull.orientationLock)
        assertTrue(resolvedNull.keepScreenOn)
        assertTrue(resolvedNull.rememberPosition)
        assertEquals(SaveBehavior.SAVE_COPY, resolvedNull.defaultSaveBehavior)
        assertFalse(resolvedNull.hasCustomOverrides)

        val defaultEntity = FileSettingsEntity(canonicalPath = "/storage/emulated/0/a.pdf")
        val resolvedDefault = EffectiveFileSettings.resolve(global, defaultEntity)
        assertEquals(ReadingMode.SINGLE_PAGE_HORIZONTAL, resolvedDefault.readingMode)
        assertFalse(resolvedDefault.hasCustomOverrides)
    }

    @Test
    fun appliesPerFileOverridesOverGlobalDefaults() {
        val global = GlobalSettings(
            defaultReadingMode = ReadingMode.CONTINUOUS_VERTICAL,
            defaultColorFilter = PageColorFilter.ORIGINAL,
            defaultKeepScreenOn = false
        )
        val fileEntity = FileSettingsEntity(
            canonicalPath = "/storage/emulated/0/manual.pdf",
            displayNameOverride = "Czech Manual",
            readingMode = ReadingMode.SINGLE_PAGE_VERTICAL,
            colorFilter = PageColorFilter.DARK_INVERT,
            defaultZoomMode = ZoomMode.CUSTOM,
            customZoomFactor = 1.75f,
            orientationLock = OrientationLock.LANDSCAPE,
            keepScreenOn = true,
            pageRotationOverride = 90,
            defaultSaveBehavior = SaveBehavior.OVERWRITE,
            tags = "work, manual"
        )

        val resolved = EffectiveFileSettings.resolve(global, fileEntity)
        assertEquals("Czech Manual", resolved.displayNameOverride)
        assertEquals(ReadingMode.SINGLE_PAGE_VERTICAL, resolved.readingMode)
        assertEquals(PageColorFilter.DARK_INVERT, resolved.colorFilter)
        assertEquals(ZoomMode.CUSTOM, resolved.zoomMode)
        assertEquals(1.75f, resolved.customZoomFactor, 0.001f)
        assertEquals(OrientationLock.LANDSCAPE, resolved.orientationLock)
        assertTrue(resolved.keepScreenOn)
        assertEquals(90, resolved.pageRotationOverride)
        assertEquals(SaveBehavior.OVERWRITE, resolved.defaultSaveBehavior)
        assertTrue(resolved.hasCustomOverrides)
    }
}
