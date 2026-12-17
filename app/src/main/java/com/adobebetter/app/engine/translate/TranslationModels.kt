package com.adobebetter.app.engine.translate

import java.util.Locale

enum class TranslationLanguage(val code: String) {
    ENGLISH("en"),
    CZECH("cs"),
    RUSSIAN("ru");

    companion object {
        fun fromCode(code: String?): TranslationLanguage? {
            if (code.isNullOrBlank()) return null
            val norm = code.trim().lowercase(Locale.ROOT).substringBefore('-').substringBefore('_')
            return entries.firstOrNull { it.code == norm }
        }
    }
}

enum class PdfTranslationScope {
    ALL_PAGES,
    CURRENT_PAGE
}

enum class TranslationEngineUsed {
    ONLINE_NEURAL,
    ON_DEVICE_MLKIT
}

data class DetectedLanguageInfo(
    val code: String,
    val knownLanguage: TranslationLanguage?,
    val confidence: Float
)

data class TranslationProgressState(
    val isRunning: Boolean = false,
    val currentStep: Int = 0,
    val totalSteps: Int = 0,
    val detail: String = "",
    val detectedSourceCode: String? = null,
    val targetLanguage: TranslationLanguage? = null
)

data class DocumentTranslationSummary(
    val sourceCode: String,
    val targetLanguage: TranslationLanguage,
    val translatedBlocksCount: Int,
    val engineUsed: TranslationEngineUsed
)
