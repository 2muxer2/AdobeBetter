package com.adobebetter.app.engine.export

import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import com.adobebetter.app.data.model.DocumentFileItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

class DocumentExportEngine(private val context: Context) {

    fun getDefaultExportDirectory(sourceItem: DocumentFileItem? = null): File {
        if (sourceItem != null && !sourceItem.isSafUri && sourceItem.canonicalPath.startsWith("/")) {
            val parent = File(sourceItem.canonicalPath).parentFile
            if (parent != null && parent.exists() && parent.canWrite()) {
                return parent
            }
        }
        val docs = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
        val exportDir = File(docs, "AdobeBetter Exports")
        if (exportDir.exists() || exportDir.mkdirs()) {
            return exportDir
        }
        return File(context.filesDir, "exports").apply { mkdirs() }
    }

    fun generateUniqueFile(directory: File, desiredBaseName: String, extension: String): File {
        if (!directory.exists()) directory.mkdirs()
        val cleanBase = desiredBaseName.replace(Regex("""[/\\:*?"<>|]"""), "_").ifBlank { "export" }
        val cleanExt = extension.trimStart('.')
        var candidate = File(directory, "$cleanBase.$cleanExt")
        var idx = 1
        while (candidate.exists()) {
            candidate = File(directory, "${cleanBase}_$idx.$cleanExt")
            idx++
        }
        return candidate
    }

    suspend fun writeToNewLocalFile(
        targetFile: File,
        mimeType: String,
        writer: suspend (OutputStream) -> Result<Unit>
    ): Result<String> = withContext(Dispatchers.IO) {
        val result = writer(FileOutputStream(targetFile))
        if (result.isSuccess) {
            MediaScannerConnection.scanFile(context, arrayOf(targetFile.absolutePath), arrayOf(mimeType), null)
            Result.success(targetFile.absolutePath)
        } else {
            runCatching { targetFile.delete() }
            Result.failure(result.exceptionOrNull() ?: IllegalStateException("Export failed"))
        }
    }

    suspend fun writeToSafUri(
        uri: Uri,
        writer: suspend (OutputStream) -> Result<Unit>
    ): Result<String> = withContext(Dispatchers.IO) {
        val out = context.contentResolver.openOutputStream(uri, "wt")
            ?: context.contentResolver.openOutputStream(uri, "w")
            ?: return@withContext Result.failure(IllegalStateException("Unable to open destination file"))
        val res = writer(out)
        if (res.isSuccess) Result.success(uri.toString())
        else Result.failure(res.exceptionOrNull() ?: IllegalStateException("Export failed"))
    }
}
