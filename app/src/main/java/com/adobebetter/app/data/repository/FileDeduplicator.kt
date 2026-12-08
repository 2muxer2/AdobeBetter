package com.adobebetter.app.data.repository

import java.io.File
import java.security.MessageDigest

data class FileFingerprintEntry(
    val canonicalPath: String,
    val name: String,
    val sizeBytes: Long,
    val lastModified: Long
)

data class DuplicateGroup(
    val sha256: String,
    val sizeBytes: Long,
    val primaryPath: String,
    val entries: List<FileFingerprintEntry>
)

data class DuplicateAnalysis(
    val groups: List<DuplicateGroup>,
    val hashByPath: Map<String, String>,
    val groupSizeByPath: Map<String, Int>,
    val hiddenPaths: Set<String>
)

object FileDeduplicator {

    private val COPY_SUFFIX_REGEX = Regex("""(?i)(\s*\(\d+\)|[-_\s]+copy\d*|_dup\d*)$""")

    fun canonicalizePath(rawPath: String): String {
        val trimmed = rawPath.trim()
        if (trimmed.isEmpty()) return ""
        val normalizedSlashes = trimmed.replace('\\', '/')
        val aliasNormalized = when {
            normalizedSlashes == "/sdcard" -> "/storage/emulated/0"
            normalizedSlashes.startsWith("/sdcard/") -> "/storage/emulated/0/" + normalizedSlashes.removePrefix("/sdcard/")
            normalizedSlashes == "/mnt/sdcard" -> "/storage/emulated/0"
            normalizedSlashes.startsWith("/mnt/sdcard/") -> "/storage/emulated/0/" + normalizedSlashes.removePrefix("/mnt/sdcard/")
            normalizedSlashes == "/storage/self/primary" -> "/storage/emulated/0"
            normalizedSlashes.startsWith("/storage/self/primary/") -> "/storage/emulated/0/" + normalizedSlashes.removePrefix("/storage/self/primary/")
            else -> normalizedSlashes
        }

        val cleaned = aliasNormalized.replace(Regex("/+"), "/")
        return if (cleaned.length > 1) cleaned.trimEnd('/') else cleaned
    }

    fun <T> deduplicateByCanonicalPath(
        items: List<T>,
        pathSelector: (T) -> String
    ): List<T> {
        val seen = LinkedHashMap<String, T>(items.size)
        for (item in items) {
            val key = canonicalizePath(pathSelector(item))
            if (key.isNotEmpty() && !seen.containsKey(key)) {
                seen[key] = item
            }
        }
        return seen.values.toList()
    }

    suspend fun findContentDuplicates(
        entries: List<FileFingerprintEntry>,
        hashProvider: suspend (FileFingerprintEntry) -> String?
    ): DuplicateAnalysis {
        val uniqueEntries = deduplicateByCanonicalPath(entries) { it.canonicalPath }
        val bySize = uniqueEntries
            .filter { it.sizeBytes > 0L }
            .groupBy { it.sizeBytes }
            .filterValues { it.size > 1 }

        if (bySize.isEmpty()) {
            return DuplicateAnalysis(
                groups = emptyList(),
                hashByPath = emptyMap(),
                groupSizeByPath = emptyMap(),
                hiddenPaths = emptySet()
            )
        }

        val hashByPath = mutableMapOf<String, String>()
        val byHash = mutableMapOf<String, MutableList<FileFingerprintEntry>>()

        for ((_, sameSizeEntries) in bySize) {
            for (entry in sameSizeEntries) {
                val hash = hashProvider(entry) ?: continue
                hashByPath[entry.canonicalPath] = hash
                byHash.getOrPut(hash) { mutableListOf() }.add(entry)
            }
        }

        val groups = mutableListOf<DuplicateGroup>()
        val groupSizeByPath = mutableMapOf<String, Int>()
        val hiddenPaths = mutableSetOf<String>()

        for ((hash, groupEntries) in byHash) {
            if (groupEntries.size <= 1) continue
            val sorted = groupEntries.sortedWith(
                compareBy<FileFingerprintEntry> { hasCopySuffix(it.name) }
                    .thenBy { folderPriority(it.canonicalPath) }
                    .thenBy { it.name.length }
                    .thenBy { it.canonicalPath.length }
                    .thenByDescending { it.lastModified }
                    .thenBy { it.canonicalPath }
            )
            val primary = sorted.first()
            groups.add(
                DuplicateGroup(
                    sha256 = hash,
                    sizeBytes = primary.sizeBytes,
                    primaryPath = primary.canonicalPath,
                    entries = sorted
                )
            )
            for (entry in sorted) {
                groupSizeByPath[entry.canonicalPath] = sorted.size
                if (entry.canonicalPath != primary.canonicalPath) {
                    hiddenPaths.add(entry.canonicalPath)
                }
            }
        }

        groups.sortByDescending { it.sizeBytes * it.entries.size }
        return DuplicateAnalysis(
            groups = groups,
            hashByPath = hashByPath,
            groupSizeByPath = groupSizeByPath,
            hiddenPaths = hiddenPaths
        )
    }

    fun computeSha256(file: File): String? {
        if (!file.exists() || !file.isFile || !file.canRead()) return null
        return runCatching {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(16 * 1024)
            file.inputStream().use { input ->
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    digest.update(buffer, 0, read)
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        }.getOrNull()
    }

    private fun hasCopySuffix(fileName: String): Int {
        val base = fileName.substringBeforeLast('.')
        return if (COPY_SUFFIX_REGEX.containsMatchIn(base)) 1 else 0
    }

    private fun folderPriority(path: String): Int {
        val lower = path.lowercase()
        return when {
            lower.contains("/documents/") -> 0
            lower.contains("/pictures/") -> 1
            lower.contains("/dcim/") -> 2
            lower.contains("/download/") || lower.contains("/downloads/") -> 3
            else -> 4
        }
    }
}
