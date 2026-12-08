package com.adobebetter.app.data.repository

import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import com.adobebetter.app.data.db.BookmarkedFolderDao
import com.adobebetter.app.data.db.BookmarkedFolderEntity
import com.adobebetter.app.data.db.FileHashCacheDao
import com.adobebetter.app.data.db.FileHashCacheEntity
import com.adobebetter.app.data.db.FileSettingsEntity
import com.adobebetter.app.data.model.DocumentFileItem
import com.adobebetter.app.data.model.DocumentType
import com.adobebetter.app.data.model.EffectiveFileSettings
import com.adobebetter.app.data.prefs.GlobalSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File

data class StorageRootShortcut(
    val id: String,
    val pathOrUri: String,
    val isSafUri: Boolean,
    val customLabel: String? = null
)

data class ScanFilesResult(
    val items: List<DocumentFileItem>,
    val duplicateAnalysis: DuplicateAnalysis
)

class FileRepository(
    private val context: Context,
    private val hashCacheDao: FileHashCacheDao,
    private val bookmarkedFolderDao: BookmarkedFolderDao,
    private val settingsRepository: SettingsRepository
) {
    val bookmarkedFoldersFlow: Flow<List<BookmarkedFolderEntity>> = bookmarkedFolderDao.observeAll()

    fun getPrimaryStoragePath(): String {
        val raw = Environment.getExternalStorageDirectory()?.absolutePath ?: "/storage/emulated/0"
        return FileDeduplicator.canonicalizePath(raw)
    }

    fun getBuiltInRoots(): List<StorageRootShortcut> {
        val primary = getPrimaryStoragePath()
        val candidates = listOf(
            StorageRootShortcut("storage", primary, isSafUri = false),
            StorageRootShortcut(
                "downloads",
                FileDeduplicator.canonicalizePath(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).absolutePath
                ),
                isSafUri = false
            ),
            StorageRootShortcut(
                "documents",
                FileDeduplicator.canonicalizePath(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS).absolutePath
                ),
                isSafUri = false
            ),
            StorageRootShortcut(
                "pictures",
                FileDeduplicator.canonicalizePath(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES).absolutePath
                ),
                isSafUri = false
            ),
            StorageRootShortcut(
                "dcim",
                FileDeduplicator.canonicalizePath(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM).absolutePath
                ),
                isSafUri = false
            )
        )
        return candidates.filterIndexed { index, shortcut ->
            index == 0 || File(shortcut.pathOrUri).exists()
        }
    }

    suspend fun listDirectory(
        directoryPath: String,
        settingsMap: Map<String, FileSettingsEntity>,
        globalSettings: GlobalSettings
    ): List<DocumentFileItem> = withContext(Dispatchers.IO) {
        val canonicalDir = FileDeduplicator.canonicalizePath(directoryPath)
        val dir = File(canonicalDir)
        if (!dir.exists() || !dir.isDirectory || !dir.canRead()) {
            return@withContext emptyList()
        }
        val children = dir.listFiles() ?: return@withContext emptyList()
        val mapped = children.mapNotNull { child ->
            if (child.name.startsWith(".")) return@mapNotNull null
            if (child.isDirectory) {
                val childCanonical = resolveCanonicalPath(child)
                val visibleCount = child.listFiles()?.count {
                    !it.name.startsWith(".") && (it.isDirectory || DocumentType.isSupported(it.name))
                } ?: 0
                DocumentFileItem(
                    canonicalPath = childCanonical,
                    uriString = Uri.fromFile(File(childCanonical)).toString(),
                    name = child.name,
                    displayName = child.name,
                    parentPath = canonicalDir,
                    isDirectory = true,
                    type = DocumentType.UNKNOWN,
                    sizeBytes = 0L,
                    lastModified = child.lastModified(),
                    childCount = visibleCount
                )
            } else if (DocumentType.isSupported(child.name)) {
                toFileItem(child, canonicalDir, settingsMap, globalSettings)
            } else {
                null
            }
        }
        FileDeduplicator.deduplicateByCanonicalPath(mapped) { it.canonicalPath }
    }

    suspend fun listSafDirectory(
        treeUriString: String,
        settingsMap: Map<String, FileSettingsEntity>,
        globalSettings: GlobalSettings
    ): List<DocumentFileItem> = withContext(Dispatchers.IO) {
        val uri = Uri.parse(treeUriString)
        val docDir = DocumentFile.fromTreeUri(context, uri) ?: return@withContext emptyList()
        val files = docDir.listFiles()
        files.mapNotNull { doc ->
            val name = doc.name ?: return@mapNotNull null
            if (name.startsWith(".")) return@mapNotNull null
            val docUri = doc.uri.toString()
            if (doc.isDirectory) {
                DocumentFileItem(
                    canonicalPath = docUri,
                    uriString = docUri,
                    name = name,
                    displayName = name,
                    parentPath = treeUriString,
                    isDirectory = true,
                    type = DocumentType.UNKNOWN,
                    sizeBytes = 0L,
                    lastModified = doc.lastModified(),
                    childCount = 0,
                    isSafUri = true
                )
            } else {
                val type = DocumentType.fromMimeType(doc.type, name)
                if (type == DocumentType.UNKNOWN) return@mapNotNull null
                val entity = settingsMap[docUri]
                val effective = EffectiveFileSettings.resolve(globalSettings, entity)
                DocumentFileItem(
                    canonicalPath = docUri,
                    uriString = docUri,
                    name = name,
                    displayName = effective.displayNameOverride ?: name,
                    parentPath = treeUriString,
                    isDirectory = false,
                    type = type,
                    sizeBytes = doc.length(),
                    lastModified = doc.lastModified(),
                    hasCustomSettings = effective.hasCustomOverrides,
                    isFavorite = effective.isFavorite,
                    isPinned = effective.isPinned,
                    tags = effective.tags,
                    isSafUri = true
                )
            }
        }
    }

    suspend fun scanAllSupportedFiles(
        settingsMap: Map<String, FileSettingsEntity>,
        globalSettings: GlobalSettings
    ): ScanFilesResult = withContext(Dispatchers.IO) {
        val roots = linkedSetOf<String>()
        roots.add(getPrimaryStoragePath())
        getBuiltInRoots().forEach { if (!it.isSafUri) roots.add(it.pathOrUri) }

        val collectedFiles = LinkedHashMap<String, File>()
        val visitedDirs = HashSet<String>()

        fun walk(dir: File, depth: Int) {
            if (depth > 10) return
            val canonicalDir = resolveCanonicalPath(dir)
            if (!visitedDirs.add(canonicalDir)) return
            val name = dir.name
            if (name.startsWith(".") || isIgnoredSystemDir(canonicalDir)) return
            val children = dir.listFiles() ?: return
            for (child in children) {
                if (child.name.startsWith(".")) continue
                if (child.isDirectory) {
                    walk(child, depth + 1)
                } else if (child.isFile && DocumentType.isSupported(child.name)) {
                    val canonicalFile = resolveCanonicalPath(child)
                    if (!collectedFiles.containsKey(canonicalFile)) {
                        collectedFiles[canonicalFile] = File(canonicalFile)
                    }
                }
            }
        }

        for (root in roots) {
            val dir = File(root)
            if (dir.exists() && dir.isDirectory && dir.canRead()) {
                walk(dir, 0)
            }
        }

        // Also include SAF bookmarked folders
        val safItems = mutableListOf<DocumentFileItem>()
        for (bookmark in bookmarkedFolderDao.getAll()) {
            if (bookmark.isSafUri) {
                safItems += listSafDirectory(bookmark.uriOrPath, settingsMap, globalSettings)
                    .filter { !it.isDirectory }
            }
        }

        val fingerprints = collectedFiles.values.map { file ->
            FileFingerprintEntry(
                canonicalPath = file.absolutePath,
                name = file.name,
                sizeBytes = file.length(),
                lastModified = file.lastModified()
            )
        }

        val duplicateAnalysis = FileDeduplicator.findContentDuplicates(fingerprints) { entry ->
            getOrComputeSha256(entry)
        }

        val fileItems = collectedFiles.values.map { file ->
            val path = file.absolutePath
            val baseItem = toFileItem(
                file = file,
                parentPath = FileDeduplicator.canonicalizePath(file.parent.orEmpty()),
                settingsMap = settingsMap,
                globalSettings = globalSettings
            )
            val hash = duplicateAnalysis.hashByPath[path]
            val groupSize = duplicateAnalysis.groupSizeByPath[path] ?: 1
            val hidden = path in duplicateAnalysis.hiddenPaths
            baseItem.copy(
                contentHash = hash,
                duplicateGroupSize = groupSize,
                isDuplicateHidden = hidden
            )
        }

        val allItems = FileDeduplicator.deduplicateByCanonicalPath(fileItems + safItems) { it.canonicalPath }
        ScanFilesResult(items = allItems, duplicateAnalysis = duplicateAnalysis)
    }

    suspend fun getOrComputeSha256(entry: FileFingerprintEntry): String? {
        val cached = hashCacheDao.getByPath(entry.canonicalPath)
        if (cached != null &&
            cached.sizeBytes == entry.sizeBytes &&
            cached.lastModified == entry.lastModified
        ) {
            return cached.sha256
        }
        val computed = FileDeduplicator.computeSha256(File(entry.canonicalPath)) ?: return null
        hashCacheDao.upsert(
            FileHashCacheEntity(
                canonicalPath = entry.canonicalPath,
                sizeBytes = entry.sizeBytes,
                lastModified = entry.lastModified,
                sha256 = computed
            )
        )
        return computed
    }

    suspend fun resolveItemFromUri(
        uri: Uri,
        settingsMap: Map<String, FileSettingsEntity>,
        globalSettings: GlobalSettings
    ): DocumentFileItem? = withContext(Dispatchers.IO) {
        if (uri.scheme == "file") {
            val file = File(uri.path ?: return@withContext null)
            if (!file.exists()) return@withContext null
            return@withContext toFileItem(
                file = File(resolveCanonicalPath(file)),
                parentPath = FileDeduplicator.canonicalizePath(file.parent.orEmpty()),
                settingsMap = settingsMap,
                globalSettings = globalSettings
            )
        }

        val uriStr = uri.toString()
        val mime = context.contentResolver.getType(uri)
        var name = "Document"
        var sizeBytes = 0L
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIdx >= 0) name = cursor.getString(nameIdx) ?: name
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) sizeBytes = cursor.getLong(sizeIdx)
            }
        }
        val type = DocumentType.fromMimeType(mime, name)
        val entity = settingsMap[uriStr]
        val effective = EffectiveFileSettings.resolve(globalSettings, entity)
        DocumentFileItem(
            canonicalPath = uriStr,
            uriString = uriStr,
            name = name,
            displayName = effective.displayNameOverride ?: name,
            parentPath = "",
            isDirectory = false,
            type = if (type == DocumentType.UNKNOWN) DocumentType.PDF else type,
            sizeBytes = sizeBytes,
            lastModified = System.currentTimeMillis(),
            hasCustomSettings = effective.hasCustomOverrides,
            isFavorite = effective.isFavorite,
            isPinned = effective.isPinned,
            tags = effective.tags,
            isSafUri = true
        )
    }

    suspend fun createFolder(parentPath: String, folderName: String): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanName = folderName.trim().replace('/', '_')
            require(cleanName.isNotEmpty()) { "Folder name cannot be empty" }
            val target = File(FileDeduplicator.canonicalizePath(parentPath), cleanName)
            if (!target.exists() && !target.mkdirs()) {
                error("Could not create folder ${target.absolutePath}")
            }
            target
        }
    }

    suspend fun renameFile(item: DocumentFileItem, newName: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val sanitized = newName.trim().replace('/', '_')
            require(sanitized.isNotEmpty()) { "Name cannot be empty" }
            if (item.isSafUri) {
                val doc = DocumentFile.fromSingleUri(context, Uri.parse(item.uriString))
                    ?: error("Cannot access document")
                if (!doc.renameTo(sanitized)) error("Rename failed")
                doc.uri.toString()
            } else {
                val src = File(item.canonicalPath)
                val dest = File(src.parentFile, sanitized)
                if (dest.exists()) error("A file named $sanitized already exists")
                if (!src.renameTo(dest)) error("Could not rename file")
                val newCanonical = resolveCanonicalPath(dest)
                settingsRepository.migratePath(item.canonicalPath, newCanonical)
                hashCacheDao.deleteByPath(item.canonicalPath)
                MediaScannerConnection.scanFile(context, arrayOf(newCanonical), null, null)
                newCanonical
            }
        }
    }

    suspend fun duplicateFile(item: DocumentFileItem): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            require(!item.isDirectory && !item.isSafUri) { "Only local files can be duplicated directly" }
            val src = File(item.canonicalPath)
            val base = src.nameWithoutExtension
            val ext = src.extension
            var idx = 1
            var candidate: File
            do {
                val suffix = if (ext.isNotEmpty()) " ($idx).$ext" else " ($idx)"
                candidate = File(src.parentFile, "$base$suffix")
                idx++
            } while (candidate.exists())
            src.copyTo(candidate, overwrite = false)
            MediaScannerConnection.scanFile(context, arrayOf(candidate.absolutePath), null, null)
            FileDeduplicator.canonicalizePath(candidate.absolutePath)
        }
    }

    suspend fun deleteFile(item: DocumentFileItem): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (item.isSafUri) {
                val doc = DocumentFile.fromSingleUri(context, Uri.parse(item.uriString))
                    ?: error("Cannot access document")
                if (!doc.delete()) error("Could not delete document")
            } else {
                val target = File(item.canonicalPath)
                if (target.isDirectory) {
                    if (!target.deleteRecursively()) error("Could not delete folder")
                } else {
                    if (!target.delete()) error("Could not delete file")
                }
                hashCacheDao.deleteByPath(item.canonicalPath)
            }
        }
    }

    suspend fun addBookmarkedFolder(treeUri: Uri): BookmarkedFolderEntity = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
        val doc = DocumentFile.fromTreeUri(context, treeUri)
        val name = doc?.name ?: treeUri.lastPathSegment ?: "Folder"
        val entity = BookmarkedFolderEntity(
            uriOrPath = treeUri.toString(),
            displayName = name,
            isSafUri = true
        )
        bookmarkedFolderDao.upsert(entity)
        entity
    }

    suspend fun removeBookmarkedFolder(uriOrPath: String) {
        bookmarkedFolderDao.delete(uriOrPath)
    }

    fun resolveCanonicalPath(file: File): String {
        val raw = runCatching { file.canonicalPath }.getOrElse { file.absolutePath }
        return FileDeduplicator.canonicalizePath(raw)
    }

    private fun toFileItem(
        file: File,
        parentPath: String,
        settingsMap: Map<String, FileSettingsEntity>,
        globalSettings: GlobalSettings
    ): DocumentFileItem {
        val canonical = resolveCanonicalPath(file)
        val entity = settingsMap[canonical]
        val effective = EffectiveFileSettings.resolve(globalSettings, entity)
        return DocumentFileItem(
            canonicalPath = canonical,
            uriString = Uri.fromFile(File(canonical)).toString(),
            name = file.name,
            displayName = effective.displayNameOverride ?: file.name,
            parentPath = parentPath,
            isDirectory = false,
            type = DocumentType.fromFileName(file.name),
            sizeBytes = file.length(),
            lastModified = file.lastModified(),
            contentHash = entity?.contentHash,
            hasCustomSettings = effective.hasCustomOverrides,
            isFavorite = effective.isFavorite,
            isPinned = effective.isPinned,
            tags = effective.tags,
            isSafUri = false
        )
    }

    private fun isIgnoredSystemDir(canonicalPath: String): Boolean {
        val lower = canonicalPath.lowercase()
        return lower.contains("/android/data") ||
            lower.contains("/android/obb") ||
            lower.endsWith("/.thumbnails") ||
            lower.endsWith("/lost.dir")
    }
}
