package com.adobebetter.app.data

import com.adobebetter.app.data.model.DateFilter
import com.adobebetter.app.data.model.DocumentFileItem
import com.adobebetter.app.data.model.DocumentType
import com.adobebetter.app.data.model.FileFilterMatcher
import com.adobebetter.app.data.model.FileFilterState
import com.adobebetter.app.data.model.FilterScope
import com.adobebetter.app.data.model.NameMatchMode
import com.adobebetter.app.data.model.SizeFilter
import com.adobebetter.app.data.model.TypeFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class FileFilterMatcherTest {

    private val mb = 1024L * 1024L

    private fun makeItem(
        name: String = "invoice_2026.pdf",
        displayName: String = name,
        type: DocumentType = DocumentType.PDF,
        sizeBytes: Long = 2L * mb,
        lastModified: Long = 0L,
        isDirectory: Boolean = false
    ) = DocumentFileItem(
        canonicalPath = "/storage/emulated/0/Documents/$name",
        uriString = "file:///storage/emulated/0/Documents/$name",
        name = name,
        displayName = displayName,
        parentPath = "/storage/emulated/0/Documents",
        isDirectory = isDirectory,
        type = type,
        sizeBytes = sizeBytes,
        lastModified = lastModified
    )

    @Test
    fun matchesNameAcrossAllModes() {
        val item = makeItem(name = "Quarterly_Report_2026.pdf", displayName = "Quarterly_Report_2026.pdf")

        assertTrue(
            FileFilterMatcher.matches(
                item,
                FileFilterState(nameFilter = "report", nameMatchMode = NameMatchMode.CONTAINS)
            )
        )
        assertTrue(
            FileFilterMatcher.matches(
                item,
                FileFilterState(nameFilter = "quarterly", nameMatchMode = NameMatchMode.STARTS_WITH)
            )
        )
        assertFalse(
            FileFilterMatcher.matches(
                item,
                FileFilterState(nameFilter = "report", nameMatchMode = NameMatchMode.STARTS_WITH)
            )
        )
        assertTrue(
            FileFilterMatcher.matches(
                item,
                FileFilterState(nameFilter = "2026", nameMatchMode = NameMatchMode.ENDS_WITH)
            )
        )
        assertTrue(
            FileFilterMatcher.matches(
                item,
                FileFilterState(nameFilter = "quarterly_report_2026", nameMatchMode = NameMatchMode.EXACT)
            )
        )
        assertTrue(
            FileFilterMatcher.matches(
                item,
                FileFilterState(nameFilter = "quarterly_report_2026.pdf", nameMatchMode = NameMatchMode.EXACT)
            )
        )
    }

    @Test
    fun matchesSizeBucketsCorrectly() {
        val small = makeItem(sizeBytes = 500L * 1024L)
        val medium = makeItem(sizeBytes = 5L * mb)
        val large = makeItem(sizeBytes = 25L * mb)
        val huge = makeItem(sizeBytes = 75L * mb)

        assertTrue(FileFilterMatcher.matches(small, FileFilterState(sizeFilter = SizeFilter.UNDER_1_MB)))
        assertFalse(FileFilterMatcher.matches(medium, FileFilterState(sizeFilter = SizeFilter.UNDER_1_MB)))

        assertTrue(FileFilterMatcher.matches(medium, FileFilterState(sizeFilter = SizeFilter.MB_1_TO_10)))
        assertFalse(FileFilterMatcher.matches(large, FileFilterState(sizeFilter = SizeFilter.MB_1_TO_10)))

        assertTrue(FileFilterMatcher.matches(large, FileFilterState(sizeFilter = SizeFilter.MB_10_TO_50)))
        assertTrue(FileFilterMatcher.matches(huge, FileFilterState(sizeFilter = SizeFilter.OVER_50_MB)))
    }

    @Test
    fun matchesDateBucketsCorrectly() {
        val cal = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 8, 14, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val now = cal.timeInMillis
        val dayMs = 24L * 60L * 60L * 1000L

        val todayItem = makeItem(lastModified = now - 2L * 60L * 60L * 1000L)
        val fiveDaysAgoItem = makeItem(lastModified = now - 5L * dayMs)
        val twentyDaysAgoItem = makeItem(lastModified = now - 20L * dayMs)
        val earlierThisYearItem = makeItem(lastModified = now - 120L * dayMs)
        val oldItem = makeItem(lastModified = now - 400L * dayMs)

        assertTrue(FileFilterMatcher.matches(todayItem, FileFilterState(dateFilter = DateFilter.TODAY), now))
        assertFalse(FileFilterMatcher.matches(fiveDaysAgoItem, FileFilterState(dateFilter = DateFilter.TODAY), now))

        assertTrue(FileFilterMatcher.matches(fiveDaysAgoItem, FileFilterState(dateFilter = DateFilter.LAST_7_DAYS), now))
        assertFalse(FileFilterMatcher.matches(twentyDaysAgoItem, FileFilterState(dateFilter = DateFilter.LAST_7_DAYS), now))

        assertTrue(FileFilterMatcher.matches(twentyDaysAgoItem, FileFilterState(dateFilter = DateFilter.LAST_30_DAYS), now))
        assertTrue(FileFilterMatcher.matches(earlierThisYearItem, FileFilterState(dateFilter = DateFilter.THIS_YEAR), now))
        assertTrue(FileFilterMatcher.matches(oldItem, FileFilterState(dateFilter = DateFilter.OLDER_THAN_YEAR), now))
    }

    @Test
    fun matchesCombinedFiltersAndKeepsDirectoriesNavigable() {
        val now = 1_800_000_000_000L
        val folder = makeItem(name = "Invoices", type = DocumentType.UNKNOWN, sizeBytes = 0L, isDirectory = true)
        val matchingPdf = makeItem(name = "tax_invoice.pdf", type = DocumentType.PDF, sizeBytes = 3L * mb, lastModified = now - 1000L)
        val wrongTypeImg = makeItem(name = "tax_invoice.png", type = DocumentType.IMAGE, sizeBytes = 3L * mb, lastModified = now - 1000L)

        val filter = FileFilterState(
            typeFilter = TypeFilter.PDF,
            dateFilter = DateFilter.LAST_7_DAYS,
            sizeFilter = SizeFilter.MB_1_TO_10,
            nameFilter = "tax",
            nameMatchMode = NameMatchMode.STARTS_WITH
        )

        assertTrue(FileFilterMatcher.matches(matchingPdf, filter, now))
        assertFalse(FileFilterMatcher.matches(wrongTypeImg, filter, now))
        assertFalse(FileFilterMatcher.matches(folder, filter, now))

        // Without name filter, folders remain navigable even when date/size/type filters are active
        val noNameFilter = filter.copy(nameFilter = "")
        assertTrue(FileFilterMatcher.matches(folder, noNameFilter, now))
    }

    @Test
    fun filterScopeDefaultsToWholeStorageAndTracksActiveFilters() {
        val initial = FileFilterState()
        assertEquals(FilterScope.WHOLE_STORAGE, initial.scope)
        assertFalse(initial.hasActiveFilters)

        val pdfWholeStorage = initial.copy(typeFilter = TypeFilter.PDF)
        assertEquals(FilterScope.WHOLE_STORAGE, pdfWholeStorage.scope)
        assertTrue(pdfWholeStorage.hasActiveFilters)

        val folderOnly = pdfWholeStorage.copy(scope = FilterScope.CURRENT_FOLDER)
        assertEquals(FilterScope.CURRENT_FOLDER, folderOnly.scope)
        assertTrue(folderOnly.hasActiveFilters)
    }
}
