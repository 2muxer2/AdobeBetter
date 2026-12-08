package com.adobebetter.app.data.model

import java.util.Locale

enum class DocumentType {
    PDF,
    IMAGE,
    TEXT,
    UNKNOWN;

    companion object {
        private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "bmp", "gif", "heic", "heif", "jfif")
        private val TEXT_EXTENSIONS = setOf("txt", "md", "markdown", "log", "csv", "json", "xml", "rtf", "html", "htm", "ini", "cfg", "yaml", "yml")

        fun fromFileName(name: String): DocumentType {
            val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
            return when {
                ext == "pdf" -> PDF
                ext in IMAGE_EXTENSIONS -> IMAGE
                ext in TEXT_EXTENSIONS -> TEXT
                else -> UNKNOWN
            }
        }

        fun fromMimeType(mimeType: String?, fileName: String?): DocumentType {
            val mime = mimeType?.lowercase(Locale.ROOT).orEmpty()
            return when {
                mime == "application/pdf" -> PDF
                mime.startsWith("image/") -> IMAGE
                mime.startsWith("text/") || mime == "application/json" || mime == "application/xml" -> TEXT
                !fileName.isNullOrBlank() -> fromFileName(fileName)
                else -> UNKNOWN
            }
        }

        fun isSupported(name: String): Boolean = fromFileName(name) != UNKNOWN
    }
}

enum class ReadingMode {
    FOLLOW_DEFAULT,
    CONTINUOUS_VERTICAL,
    SINGLE_PAGE_HORIZONTAL,
    SINGLE_PAGE_VERTICAL
}

enum class PageColorFilter {
    FOLLOW_DEFAULT,
    ORIGINAL,
    DARK_INVERT,
    SEPIA,
    HIGH_CONTRAST
}

enum class ZoomMode {
    FOLLOW_DEFAULT,
    FIT_WIDTH,
    FIT_PAGE,
    CUSTOM
}

enum class OrientationLock {
    FOLLOW_DEFAULT,
    AUTO,
    PORTRAIT,
    LANDSCAPE
}

enum class SaveBehavior {
    FOLLOW_DEFAULT,
    ASK,
    SAVE_COPY,
    OVERWRITE
}

enum class AppThemeMode {
    SYSTEM,
    LIGHT,
    DARK
}

enum class SortOrder {
    NAME_ASC,
    NAME_DESC,
    DATE_DESC,
    DATE_ASC,
    SIZE_DESC,
    SIZE_ASC,
    TYPE_ASC
}

enum class BrowserViewMode {
    GRID,
    LIST
}

enum class TypeFilter {
    ALL,
    PDF,
    IMAGE,
    TEXT
}

enum class AppLanguage(val tag: String) {
    SYSTEM(""),
    ENGLISH("en"),
    CZECH("cs"),
    RUSSIAN("ru");

    companion object {
        fun fromTag(tag: String?): AppLanguage {
            if (tag.isNullOrBlank()) return SYSTEM
            val lower = tag.lowercase(Locale.ROOT)
            return entries.firstOrNull { it.tag.isNotEmpty() && lower.startsWith(it.tag) } ?: SYSTEM
        }
    }
}
