package com.adobebetter.app

import android.app.Application
import com.adobebetter.app.data.db.AppDatabase
import com.adobebetter.app.data.prefs.GlobalPreferences
import com.adobebetter.app.data.repository.FileRepository
import com.adobebetter.app.data.repository.SettingsRepository
import com.adobebetter.app.engine.export.DocumentExportEngine
import com.adobebetter.app.engine.image.ImageEditEngine
import com.adobebetter.app.engine.pdf.PdfEditEngine
import com.adobebetter.app.engine.pdf.PdfImageExtractor
import com.adobebetter.app.engine.pdf.PdfTextExtractor
import com.adobebetter.app.engine.thumbnail.ThumbnailEngine
import com.adobebetter.app.engine.translate.DocumentTranslationEngine
import com.adobebetter.app.updater.GitHubUpdateManager
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader

class AppContainer(application: Application) {
    val database: AppDatabase by lazy { AppDatabase.create(application) }
    val globalPreferences: GlobalPreferences by lazy { GlobalPreferences(application) }
    val settingsRepository: SettingsRepository by lazy {
        SettingsRepository(database.fileSettingsDao(), globalPreferences)
    }
    val fileRepository: FileRepository by lazy {
        FileRepository(
            context = application,
            hashCacheDao = database.fileHashCacheDao(),
            bookmarkedFolderDao = database.bookmarkedFolderDao(),
            settingsRepository = settingsRepository
        )
    }
    val thumbnailEngine: ThumbnailEngine by lazy { ThumbnailEngine(application) }
    val pdfTextExtractor: PdfTextExtractor by lazy { PdfTextExtractor(application) }
    val pdfImageExtractor: PdfImageExtractor by lazy { PdfImageExtractor(application) }
    val pdfEditEngine: PdfEditEngine by lazy { PdfEditEngine(application) }
    val imageEditEngine: ImageEditEngine by lazy { ImageEditEngine(application) }
    val documentExportEngine: DocumentExportEngine by lazy { DocumentExportEngine(application) }
    val translationEngine: DocumentTranslationEngine by lazy { DocumentTranslationEngine(application) }
    val updateManager: GitHubUpdateManager by lazy { GitHubUpdateManager(application) }
}

class AdobeBetterApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        PDFBoxResourceLoader.init(applicationContext)
        container = AppContainer(this)
    }
}
