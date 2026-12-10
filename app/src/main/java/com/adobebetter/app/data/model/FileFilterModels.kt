package com.adobebetter.app.data.model

import java.util.Calendar

enum class DateFilter {
    ANY,
    TODAY,
    LAST_7_DAYS,
    LAST_30_DAYS,
    THIS_YEAR,
    OLDER_THAN_YEAR
}

enum class SizeFilter {
    ANY,
    UNDER_1_MB,
    MB_1_TO_10,
    MB_10_TO_50,
    OVER_50_MB
}

enum class NameMatchMode {
    CONTAINS,
    STARTS_WITH,
    ENDS_WITH,
    EXACT
}

enum class FilterScope {
    WHOLE_STORAGE,
    CURRENT_FOLDER
}

data class FileFilterState(
    val typeFilter: TypeFilter = TypeFilter.ALL,
    val dateFilter: DateFilter = DateFilter.ANY,
    val sizeFilter: SizeFilter = SizeFilter.ANY,
    val nameFilter: String = "",
    val nameMatchMode: NameMatchMode = NameMatchMode.CONTAINS,
    val scope: FilterScope = FilterScope.WHOLE_STORAGE
) {
    val activeFilterCount: Int
        get() {
            var count = 0
            if (dateFilter != DateFilter.ANY) count++
            if (sizeFilter != SizeFilter.ANY) count++
            if (nameFilter.isNotBlank()) count++
            return count
        }

    val hasActiveFilters: Boolean
        get() = typeFilter != TypeFilter.ALL || activeFilterCount > 0
}

object FileFilterMatcher {

    private const val ONE_MB = 1024L * 1024L
    private const val TEN_MB = 10L * ONE_MB
    private const val FIFTY_MB = 50L * ONE_MB
    private const val DAY_MS = 24L * 60L * 60L * 1000L

    fun matches(
        item: DocumentFileItem,
        filter: FileFilterState,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        val trimmedName = filter.nameFilter.trim().lowercase()
        if (item.isDirectory) {
            // Keep directories navigable unless user explicitly filters by name
            return trimmedName.isEmpty() || matchesName(item.displayName, item.name, trimmedName, filter.nameMatchMode)
        }

        val matchesType = when (filter.typeFilter) {
            TypeFilter.ALL -> true
            TypeFilter.PDF -> item.type == DocumentType.PDF
            TypeFilter.IMAGE -> item.type == DocumentType.IMAGE
            TypeFilter.TEXT -> item.type == DocumentType.TEXT
        }
        if (!matchesType) return false

        if (trimmedName.isNotEmpty() && !matchesName(item.displayName, item.name, trimmedName, filter.nameMatchMode)) {
            return false
        }

        if (!matchesDate(item.lastModified, filter.dateFilter, nowMillis)) {
            return false
        }

        if (!matchesSize(item.sizeBytes, filter.sizeFilter)) {
            return false
        }

        return true
    }

    private fun matchesName(
        displayName: String,
        rawName: String,
        needleLower: String,
        mode: NameMatchMode
    ): Boolean {
        val candidates = listOf(
            displayName.lowercase(),
            rawName.lowercase(),
            rawName.substringBeforeLast('.').lowercase()
        ).distinct()

        return when (mode) {
            NameMatchMode.CONTAINS -> candidates.any { it.contains(needleLower) }
            NameMatchMode.STARTS_WITH -> candidates.any { it.startsWith(needleLower) }
            NameMatchMode.ENDS_WITH -> candidates.any { it.endsWith(needleLower) }
            NameMatchMode.EXACT -> candidates.any { it == needleLower }
        }
    }

    private fun matchesDate(
        lastModifiedMillis: Long,
        dateFilter: DateFilter,
        nowMillis: Long
    ): Boolean {
        if (dateFilter == DateFilter.ANY) return true
        if (lastModifiedMillis <= 0L) return false

        val calStartOfToday = Calendar.getInstance().apply {
            timeInMillis = nowMillis
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val startOfTodayMs = calStartOfToday.timeInMillis

        val calStartOfYear = Calendar.getInstance().apply {
            timeInMillis = nowMillis
            set(Calendar.MONTH, Calendar.JANUARY)
            set(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val startOfYearMs = calStartOfYear.timeInMillis

        return when (dateFilter) {
            DateFilter.ANY -> true
            DateFilter.TODAY -> lastModifiedMillis >= startOfTodayMs
            DateFilter.LAST_7_DAYS -> lastModifiedMillis >= nowMillis - 7L * DAY_MS
            DateFilter.LAST_30_DAYS -> lastModifiedMillis >= nowMillis - 30L * DAY_MS
            DateFilter.THIS_YEAR -> lastModifiedMillis >= startOfYearMs
            DateFilter.OLDER_THAN_YEAR -> lastModifiedMillis < nowMillis - 365L * DAY_MS
        }
    }

    private fun matchesSize(sizeBytes: Long, sizeFilter: SizeFilter): Boolean {
        return when (sizeFilter) {
            SizeFilter.ANY -> true
            SizeFilter.UNDER_1_MB -> sizeBytes < ONE_MB
            SizeFilter.MB_1_TO_10 -> sizeBytes in ONE_MB..TEN_MB
            SizeFilter.MB_10_TO_50 -> sizeBytes in (TEN_MB + 1L)..FIFTY_MB
            SizeFilter.OVER_50_MB -> sizeBytes > FIFTY_MB
        }
    }
}
