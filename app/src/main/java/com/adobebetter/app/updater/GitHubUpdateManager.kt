package com.adobebetter.app.updater

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.adobebetter.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

class GitHubUpdateManager(private val context: Context) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    suspend fun checkForUpdate(
        repoSlug: String = BuildConfig.GITHUB_REPO,
        currentVersion: String = BuildConfig.VERSION_NAME
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        val cleanSlug = normalizeRepoSlug(repoSlug)
        if (!cleanSlug.contains('/')) {
            return@withContext UpdateCheckResult.Error("Invalid GitHub repository format (expected owner/repo)")
        }

        val url = "https://api.github.com/repos/$cleanSlug/releases/latest"
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "AdobeBetter/${BuildConfig.VERSION_NAME}")
            .build()

        runCatching {
            client.newCall(request).execute().use { response ->
                when (response.code) {
                    200 -> {
                        val body = response.body?.string().orEmpty()
                        val release = GitHubReleaseParser.parseRelease(body)
                        GitHubReleaseParser.evaluateRelease(
                            release = release,
                            currentVersionName = currentVersion,
                            supportedAbis = Build.SUPPORTED_ABIS.toList()
                        )
                    }
                    404 -> UpdateCheckResult.NoReleasesYet(cleanSlug)
                    403, 429 -> UpdateCheckResult.Error("GitHub API rate limit reached. Please try again later.")
                    else -> UpdateCheckResult.Error("HTTP ${response.code} ${response.message}".trim())
                }
            }
        }.getOrElse { err ->
            UpdateCheckResult.Error(err.localizedMessage ?: "Network error")
        }
    }

    suspend fun downloadApk(
        asset: GitHubAsset,
        onProgress: (progress: Float, downloadedBytes: Long, totalBytes: Long) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
            updatesDir.listFiles()?.forEach { it.delete() }
            val safeName = asset.name.replace(Regex("""[^A-Za-z0-9._-]"""), "_")
                .ifBlank { "AdobeBetter-update.apk" }
            val destFile = File(updatesDir, safeName)

            val request = Request.Builder()
                .url(asset.browserDownloadUrl)
                .header("Accept", "application/octet-stream")
                .header("User-Agent", "AdobeBetter/${BuildConfig.VERSION_NAME}")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    error("Download failed with HTTP ${response.code}")
                }
                val body = response.body ?: error("Empty response body")
                val totalBytes = body.contentLength().takeIf { it > 0L } ?: asset.size

                body.byteStream().use { input ->
                    FileOutputStream(destFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        var downloaded = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            val progress = if (totalBytes > 0L) {
                                (downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                            } else {
                                -1f
                            }
                            onProgress(progress, downloaded, totalBytes)
                        }
                    }
                }
            }

            // Validate APK ZIP header (PK\x03\x04)
            require(destFile.exists() && destFile.length() > 4L) { "Downloaded file is empty" }
            val header = ByteArray(4)
            destFile.inputStream().use { it.read(header) }
            require(
                header[0] == 'P'.code.toByte() &&
                    header[1] == 'K'.code.toByte() &&
                    header[2] == 3.toByte() &&
                    header[3] == 4.toByte()
            ) { "Downloaded file is not a valid APK package" }

            destFile
        }
    }

    fun canRequestPackageInstalls(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun buildInstallPermissionIntent(): Intent {
        return Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun buildInstallIntent(apkFile: File): Intent {
        val apkUri = FileProvider.getUriForFile(
            context,
            "${BuildConfig.APPLICATION_ID}.fileprovider",
            apkFile
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun normalizeRepoSlug(raw: String): String {
        return raw.trim()
            .removePrefix("https://github.com/")
            .removePrefix("http://github.com/")
            .removeSuffix(".git")
            .trim('/')
    }
}
