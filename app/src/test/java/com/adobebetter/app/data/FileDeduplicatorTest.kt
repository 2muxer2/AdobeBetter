package com.adobebetter.app.data

import com.adobebetter.app.data.repository.FileDeduplicator
import com.adobebetter.app.data.repository.FileFingerprintEntry
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FileDeduplicatorTest {

    @Test
    fun canonicalizesAndroidStorageAliasesWithoutDuplicates() {
        val paths = listOf(
            "/sdcard/Documents/report.pdf",
            "/storage/emulated/0/Documents/report.pdf/",
            "/storage/self/primary/Documents/report.pdf",
            "/mnt/sdcard/Documents/report.pdf"
        )
        val normalized = paths.map { FileDeduplicator.canonicalizePath(it) }.toSet()
        assertEquals(setOf("/storage/emulated/0/Documents/report.pdf"), normalized)

        val deduped = FileDeduplicator.deduplicateByCanonicalPath(paths) { it }
        assertEquals(1, deduped.size)
    }

    @Test
    fun detectsExactContentDuplicatesAndSelectsPrimaryCopy() = runTest {
        val entries = listOf(
            FileFingerprintEntry("/storage/emulated/0/Download/report (1).pdf", "report (1).pdf", 4096L, 2000L),
            FileFingerprintEntry("/storage/emulated/0/Documents/report.pdf", "report.pdf", 4096L, 1000L),
            FileFingerprintEntry("/storage/emulated/0/Documents/unique.pdf", "unique.pdf", 4096L, 1500L),
            FileFingerprintEntry("/storage/emulated/0/Pictures/photo.png", "photo.png", 9999L, 3000L)
        )

        val hashes = mapOf(
            "/storage/emulated/0/Download/report (1).pdf" to "hash_report",
            "/storage/emulated/0/Documents/report.pdf" to "hash_report",
            "/storage/emulated/0/Documents/unique.pdf" to "hash_unique"
        )

        var hashCallsForUniqueSize = 0
        val analysis = FileDeduplicator.findContentDuplicates(entries) { entry ->
            if (entry.sizeBytes == 9999L) hashCallsForUniqueSize++
            hashes[entry.canonicalPath]
        }

        // Size 9999L occurs only once, so it must never be hashed
        assertEquals(0, hashCallsForUniqueSize)
        assertEquals(1, analysis.groups.size)

        val group = analysis.groups.first()
        assertEquals("/storage/emulated/0/Documents/report.pdf", group.primaryPath)
        assertEquals(2, analysis.groupSizeByPath["/storage/emulated/0/Documents/report.pdf"])
        assertEquals(2, analysis.groupSizeByPath["/storage/emulated/0/Download/report (1).pdf"])

        assertTrue("/storage/emulated/0/Download/report (1).pdf" in analysis.hiddenPaths)
        assertFalse("/storage/emulated/0/Documents/report.pdf" in analysis.hiddenPaths)
        assertFalse("/storage/emulated/0/Documents/unique.pdf" in analysis.hiddenPaths)
    }
}
