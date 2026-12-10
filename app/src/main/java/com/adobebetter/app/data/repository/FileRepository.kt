package com.adobebetter.app.data.repository

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.MediaStore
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
import java.util.concurrent.ConcurrentHashMap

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

    fun getAllMountedStorageRoots(): List<StorageRootShortcut> {
        val primary = getPrimaryStoragePath()
        val roots = LinkedHashMap<String, StorageRootShortcut>()
        roots[primary] = StorageRootShortcut("storage", primary, isSafUri = false)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                val sm = context.getSystemService(Context.STORAGE_SERVICE) as? StorageManager
                sm?.storageVolumes?.forEachIndexed { idx, vol ->
                    val dir = vol.directory ?: return@forEachIndexed
                    val canonical = resolveCanonicalPath(dir)
                    if (!roots.containsKey(canonical) && dir.exists() && dir.canRead()) {
                        val desc = runCatching { vol.getDescription(context) }.getOrNull()
                        roots[canonical] = StorageRootShortcut(
                            id = "sd_card_$idx",
                            pathOrUri = canonical,
                            isSafUri = false,
                            customLabel = desc?.takeIf { it.isNotBlank() }
                        )
                    }
                }
            }
        }

        // Fallback & complementary discovery via app-specific external directories (works API 26+)
        runCatching {
            context.getExternalFilesDirs(null)?.forEachIndexed { idx, extDir ->
                val rawPath = extDir?.absolutePath ?: return@forEachIndexed
                val rootPath = rawPath.substringBefore("/Android/data", "")
                if (rootPath.isNotBlank()) {
                    val rootFile = File(rootPath)
                    if (rootFile.exists() && rootFile.canRead()) {
                        val canonical = resolveCanonicalPath(rootFile)
                        if (!roots.containsKey(canonical)) {
                            roots[canonical] = StorageRootShortcut(
                                id = "sd_card_ext_$idx",
                                pathOrUri = canonical,
                                isSafUri = false
                            )
                        }
                    }
                }
            }
        }

        return roots.values.toList()
    }

    fun getBuiltInRoots(): List<StorageRootShortcut> {
        val primary = getPrimaryStoragePath()
        val list = mutableListOf(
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
        ).filterIndexed { index, shortcut ->
            index == 0 || File(shortcut.pathOrUri).exists()
        }.toMutableList()

        getAllMountedStorageRoots().forEach { root ->
            if (root.pathOrUri != primary && list.none { it.pathOrUri == root.pathOrUri }) {
                list.add(root)
            }
        }
        return list
    }

    private val directoryCache = ConcurrentHashMap<String, List<DocumentFileItem>>()

    fun getCachedDirectory(directoryPath: String): List<DocumentFileItem>? {
        val key = FileDeduplicator.canonicalizePath(directoryPath)
        return directoryCache[key]
    }

    fun invalidateDirectoryCache(directoryPath: String? = null) {
        if (directoryPath == null) {
            directoryCache.clear()
        } else {
            val key = FileDeduplicator.canonicalizePath(directoryPath)
            directoryCache.remove(key)
            val parent = File(key).parent?.let { FileDeduplicator.canonicalizePath(it) }
            if (parent != null) {
                directoryCache.remove(parent)
            }
        }
    }

    suspend fun listDirectory(
        directoryPath: String,
        settingsMap: Map<String, FileSettingsEntity>,
        globalSettings: GlobalSettings
    ): List<DocumentFileItem> = withContext(Dispatchers.IO) {
        val dirFile = File(FileDeduplicator.canonicalizePath(directoryPath))
        val canonicalDir = resolveCanonicalPath(dirFile)
        val dir = File(canonicalDir)
        if (!dir.exists() || !dir.isDirectory || !dir.canRead()) {
            return@withContext emptyList()
        }
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return@withContext emptyList()
        val mapped = children.mapNotNull { child ->
            val name = child.name
            if (name.startsWith(".")) return@mapNotNull null
            val childCanonical = if (canonicalDir == "/") "/$name" else "$canonicalDir/$name"
            if (child.isDirectory) {
                DocumentFileItem(
                    canonicalPath = childCanonical,
                    uriString = Uri.fromFile(File(childCanonical)).toString(),
                    name = name,
                    displayName = name,
                    parentPath = canonicalDir,
                    isDirectory = true,
                    type = DocumentType.UNKNOWN,
                    sizeBytes = 0L,
                    lastModified = child.lastModified(),
                    childCount = -1
                )
            } else if (DocumentType.isSupported(name)) {
                toFileItem(
                    file = child,
                    parentPath = canonicalDir,
                    settingsMap = settingsMap,
                    globalSettings = globalSettings,
                    canonicalOverride = childCanonical
                )
            } else {
                null
            }
        }
        val result = FileDeduplicator.deduplicateByCanonicalPath(mapped) { it.canonicalPath }
        directoryCache[canonicalDir] = result
        result
    }

    suspend fun computeSubfolderCounts(folderPaths: List<String>): Map<String, Int> = withContext(Dispatchers.IO) {
        if (folderPaths.isEmpty()) return@withContext emptyMap()
        val counts = HashMap<String, Int>(folderPaths.size)
        for (path in folderPaths) {
            val count = runCatching {
                File(path).list()?.count { !it.startsWith(".") }
            }.getOrNull() ?: 0
            counts[path] = count
        }
        counts
    }

    suspend fun listSubdirectoriesFast(directoryPath: String): List<File> = withContext(Dispatchers.IO) {
        val canonicalDir = FileDeduplicator.canonicalizePath(directoryPath)
        val dir = File(canonicalDir)
        if (!dir.exists() || !dir.isDirectory || !dir.canRead()) {
            return@withContext emptyList()
        }
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return@withContext emptyList()
        children
            .filter { it.isDirectory && !it.name.startsWith(".") && it.canRead() }
            .sortedBy { it.name.lowercase() }
    }

    suspend fun listSafDirectory(
        treeUriString: String,
        settingsMap: Map<String, FileSettingsEntity>,
        globalSettings: GlobalSettings
    ): List<DocumentFileItem> = withContext(Dispatchers.IO) {
        val uri = Uri.parse(treeUriString)
        val docDir = DocumentFile.fromTreeUri(context, uri) ?: return@withContext emptyList()
        val files = runCatching { docDir.listFiles() }.getOrNull() ?: return@withContext emptyList()
        files.mapNotNull { doc ->
            documentFileToItem(doc, treeUriString, settingsMap, globalSettings)
        }
    }

    suspend fun discoverAllSupportedFiles(
        settingsMap: Map<String, FileSettingsEntity>,
        globalSettings: GlobalSettings
    ): List<DocumentFileItem> = withContext(Dispatchers.IO) {
        val collectedLocalFiles = LinkedHashMap<String, File>()
        val visitedDirs = HashSet<String>()

        fun walk(dir: File, depth: Int) {
            if (depth > 25) return
            val canonicalDir = resolveCanonicalPath(dir)
            if (!visitedDirs.add(canonicalDir)) return
            val name = dir.name
            if (name.startsWith(".") || isIgnoredSystemDir(canonicalDir)) return
            val children = runCatching { dir.listFiles() }.getOrNull() ?: return
            for (child in children) {
                if (child.name.startsWith(".")) continue
                if (child.isDirectory) {
                    walk(child, depth + 1)
                } else if (child.isFile && DocumentType.isSupported(child.name)) {
                    val canonicalFile = resolveCanonicalPath(child)
                    if (!collectedLocalFiles.containsKey(canonicalFile)) {
                        collectedLocalFiles[canonicalFile] = File(canonicalFile)
                    }
                }
            }
        }

        // 1. Walk all mounted storage roots (internal storage + SD cards)
        for (root in getAllMountedStorageRoots()) {
            val dir = File(root.pathOrUri)
            if (dir.exists() && dir.isDirectory && dir.canRead()) {
                walk(dir, 0)
            }
        }
        getBuiltInRoots().forEach { shortcut ->
            if (!shortcut.isSafUri) {
                val dir = File(shortcut.pathOrUri)
                if (dir.exists() && dir.isDirectory && dir.canRead()) {
                    walk(dir, 0)
                }
            }
        }

        // 2. Query Android MediaStore (catches files indexed by OS and files accessible when scoped storage applies)
        val mediaStoreContentItems = queryMediaStoreFiles(
            collectedLocalFiles = collectedLocalFiles,
            settingsMap = settingsMap,
            globalSettings = globalSettings
        )

        val localFileItems = collectedLocalFiles.values.map { file ->
            toFileItem(
                file = file,
                parentPath = FileDeduplicator.canonicalizePath(file.parent.orEmpty()),
                settingsMap = settingsMap,
                globalSettings = globalSettings
            )
        }

        // 3. Walk SAF bookmarked folders recursively
        val safItems = mutableListOf<DocumentFileItem>()
        for (bookmark in bookmarkedFolderDao.getAll()) {
            if (bookmark.isSafUri) {
                val docDir = DocumentFile.fromTreeUri(context, Uri.parse(bookmark.uriOrPath))
                if (docDir != null) {
                    walkSafDirectoryRecursive(
                        dir = docDir,
                        parentKey = bookmark.uriOrPath,
                        depth = 0,
                        maxDepth = 10,
                        settingsMap = settingsMap,
                        globalSettings = globalSettings,
                        out = safItems
                    )
                }
            }
        }

        val combined = localFileItems + mediaStoreContentItems + safItems
        FileDeduplicator.deduplicateByCanonicalPath(combined) { it.stableKey }
    }

    suspend fun analyzeDuplicates(items: List<DocumentFileItem>): DuplicateAnalysis = withContext(Dispatchers.IO) {
        val fingerprints = items
            .filter { !it.isDirectory && !it.isSafUri && it.canonicalPath.startsWith("/") }
            .map {
                FileFingerprintEntry(
                    canonicalPath = it.canonicalPath,
                    name = it.name,
                    sizeBytes = it.sizeBytes,
                    lastModified = it.lastModified
                )
            }
        FileDeduplicator.findContentDuplicates(fingerprints) { entry ->
            getOrComputeSha256(entry)
        }
    }

    suspend fun scanAllSupportedFiles(
        settingsMap: Map<String, FileSettingsEntity>,
        globalSettings: GlobalSettings
    ): ScanFilesResult = withContext(Dispatchers.IO) {
        val discovered = discoverAllSupportedFiles(settingsMap, globalSettings)
        val duplicateAnalysis = analyzeDuplicates(discovered)
        val decorated = discovered.map { item ->
            val hash = duplicateAnalysis.hashByPath[item.canonicalPath]
            val groupSize = duplicateAnalysis.groupSizeByPath[item.canonicalPath] ?: 1
            val hidden = item.canonicalPath in duplicateAnalysis.hiddenPaths
            item.copy(
                contentHash = hash ?: item.contentHash,
                duplicateGroupSize = groupSize,
                isDuplicateHidden = hidden
            )
        }
        ScanFilesResult(items = decorated, duplicateAnalysis = duplicateAnalysis)
    }

    private fun queryMediaStoreFiles(
        collectedLocalFiles: LinkedHashMap<String, File>,
        settingsMap: Map<String, FileSettingsEntity>,
        globalSettings: GlobalSettings
    ): List<DocumentFileItem> {
        val fallbackContentItems = mutableListOf<DocumentFileItem>()
        val uris = listOf(
            MediaStore.Files.getContentUri("external"),
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        )

        @Suppress("DEPRECATION")
        val dataColName = MediaStore.MediaColumns.DATA
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            dataColName,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.MIME_TYPE
        )

        val seenUris = HashSet<String>()

        for (tableUri in uris) {
            runCatching {
                context.contentResolver.query(tableUri, projection, null, null, null)?.use { cursor ->
                    val idCol = cursor.getColumnIndex(MediaStore.MediaColumns._ID)
                    val dataCol = cursor.getColumnIndex(dataColName)
                    val nameCol = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                    val sizeCol = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
                    val dateCol = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
                    val mimeCol = cursor.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE)

                    while (cursor.moveToNext()) {
                        val id = if (idCol >= 0) cursor.getLong(idCol) else continue
                        val rawPath = if (dataCol >= 0) cursor.getString(dataCol) else null
                        val dispName = if (nameCol >= 0) cursor.getString(nameCol) else null
                        val mime = if (mimeCol >= 0) cursor.getString(mimeCol) else null
                        val size = if (sizeCol >= 0) cursor.getLong(sizeCol) else 0L
                        val modifiedSec = if (dateCol >= 0) cursor.getLong(dateCol) else 0L

                        val fileName = dispName
                            ?: rawPath?.substringAfterLast('/')
                            ?: continue

                        if (fileName.startsWith(".")) continue
                        val docType = DocumentType.fromMimeType(mime, fileName)
                        if (docType == DocumentType.UNKNOWN) continue

                        if (!rawPath.isNullOrBlank()) {
                            val file = File(rawPath)
                            val canonicalPath = resolveCanonicalPath(file)
                            if (isIgnoredSystemDir(canonicalPath)) continue
                            if (file.exists() && file.isFile && file.canRead()) {
                                if (!collectedLocalFiles.containsKey(canonicalPath)) {
                                    collectedLocalFiles[canonicalPath] = File(canonicalPath)
                                }
                                continue
                            }
                        }

                        // Fallback to MediaStore content URI when direct File access is restricted
                        val contentUri = ContentUris.withAppendedId(tableUri, id).toString()
                        if (!seenUris.add(contentUri)) continue
                        val entity = settingsMap[contentUri]
                        val effective = EffectiveFileSettings.resolve(globalSettings, entity)
                        fallbackContentItems.add(
                            DocumentFileItem(
                                canonicalPath = contentUri,
                                uriString = contentUri,
                                name = fileName,
                                displayName = effective.displayNameOverride ?: fileName,
                                parentPath = rawPath?.substringBeforeLast('/', "") ?: "",
                                isDirectory = false,
                                type = docType,
                                sizeBytes = size,
                                lastModified = if (modifiedSec > 0L) modifiedSec * 1000L else 0L,
                                hasCustomSettings = effective.hasCustomOverrides,
                                isFavorite = effective.isFavorite,
                                isPinned = effective.isPinned,
                                tags = effective.tags,
                                isSafUri = true
                            )
                        )
                    }
                }
            }
        }

        return fallbackContentItems
    }

    private fun walkSafDirectoryRecursive(
        dir: DocumentFile,
        parentKey: String,
        depth: Int,
        maxDepth: Int,
        settingsMap: Map<String, FileSettingsEntity>,
        globalSettings: GlobalSettings,
        out: MutableList<DocumentFileItem>
    ) {
        if (depth > maxDepth) return
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return
        for (child in children) {
            val name = child.name ?: continue
            if (name.startsWith(".")) continue
            if (child.isDirectory) {
                walkSafDirectoryRecursive(
                    dir = child,
                    parentKey = child.uri.toString(),
                    depth = depth + 1,
                    maxDepth = maxDepth,
                    settingsMap = settingsMap,
                    globalSettings = globalSettings,
                    out = out
                )
            } else {
                documentFileToItem(child, parentKey, settingsMap, globalSettings)?.let { out.add(it) }
            }
        }
    }

    private fun documentFileToItem(
        doc: DocumentFile,
        parentKey: String,
        settingsMap: Map<String, FileSettingsEntity>,
        globalSettings: GlobalSettings
    ): DocumentFileItem? {
        val name = doc.name ?: return null
        if (name.startsWith(".")) return null
        val docUri = doc.uri.toString()
        return if (doc.isDirectory) {
            DocumentFileItem(
                canonicalPath = docUri,
                uriString = docUri,
                name = name,
                displayName = name,
                parentPath = parentKey,
                isDirectory = true,
                type = DocumentType.UNKNOWN,
                sizeBytes = 0L,
                lastModified = doc.lastModified(),
                childCount = 0,
                isSafUri = true
            )
        } else {
            val type = DocumentType.fromMimeType(doc.type, name)
            if (type == DocumentType.UNKNOWN) return null
            val entity = settingsMap[docUri]
            val effective = EffectiveFileSettings.resolve(globalSettings, entity)
            DocumentFileItem(
                canonicalPath = docUri,
                uriString = docUri,
                name = name,
                displayName = effective.displayNameOverride ?: name,
                parentPath = parentKey,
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

    suspend fun deleteFilesByPaths(paths: List<String>): Int = withContext(Dispatchers.IO) {
        var deletedCount = 0
        val deletedPaths = mutableListOf<String>()
        for (raw in paths) {
            val canonical = FileDeduplicator.canonicalizePath(raw)
            val file = File(canonical)
            if (file.exists() && file.isFile && file.delete()) {
                hashCacheDao.deleteByPath(canonical)
                invalidateDirectoryCache(canonical)
                deletedPaths.add(canonical)
                deletedCount++
            }
        }
        if (deletedPaths.isNotEmpty()) {
            MediaScannerConnection.scanFile(context, deletedPaths.toTypedArray(), null, null)
        }
        deletedCount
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
            invalidateDirectoryCache(parentPath)
            invalidateDirectoryCache(target.absolutePath)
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
                invalidateDirectoryCache(item.canonicalPath)
                invalidateDirectoryCache(newCanonical)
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
            invalidateDirectoryCache(candidate.absolutePath)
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
                invalidateDirectoryCache(item.canonicalPath)
                MediaScannerConnection.scanFile(context, arrayOf(item.canonicalPath), null, null)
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

    suspend fun addLocalFolderBookmark(folderPath: String): BookmarkedFolderEntity = withContext(Dispatchers.IO) {
        val dir = File(FileDeduplicator.canonicalizePath(folderPath))
        val canonical = resolveCanonicalPath(dir)
        val name = dir.name.ifBlank { canonical }
        val entity = BookmarkedFolderEntity(
            uriOrPath = canonical,
            displayName = name,
            isSafUri = false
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
        globalSettings: GlobalSettings,
        canonicalOverride: String? = null
    ): DocumentFileItem {
        val canonical = canonicalOverride ?: resolveCanonicalPath(file)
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
