package com.adobebetter.app.data.model

data class DocumentFileItem(
    val canonicalPath: String,
    val uriString: String,
    val name: String,
    val displayName: String,
    val parentPath: String,
    val isDirectory: Boolean,
    val type: DocumentType,
    val sizeBytes: Long,
    val lastModified: Long,
    val childCount: Int = 0,
    val contentHash: String? = null,
    val duplicateGroupSize: Int = 1,
    val isDuplicateHidden: Boolean = false,
    val hasCustomSettings: Boolean = false,
    val isFavorite: Boolean = false,
    val isPinned: Boolean = false,
    val pageCount: Int? = null,
    val tags: String = "",
    val isSafUri: Boolean = false
) {
    val stableKey: String
        get() = if (canonicalPath.isNotBlank()) canonicalPath else uriString
}
