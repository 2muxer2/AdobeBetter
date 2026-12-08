package com.adobebetter.app.updater

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class GitHubAsset(
    val name: String,
    @SerialName("browser_download_url")
    val browserDownloadUrl: String,
    val size: Long = 0L,
    @SerialName("content_type")
    val contentType: String = ""
)

@Serializable
data class GitHubRelease(
    @SerialName("tag_name")
    val tagName: String,
    val name: String = "",
    val body: String = "",
    @SerialName("html_url")
    val htmlUrl: String = "",
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    @SerialName("published_at")
    val publishedAt: String = "",
    val assets: List<GitHubAsset> = emptyList()
)

sealed interface UpdateCheckResult {
    data class UpdateAvailable(
        val release: GitHubRelease,
        val apkAsset: GitHubAsset?,
        val remoteVersion: String
    ) : UpdateCheckResult

    data class UpToDate(val currentVersion: String) : UpdateCheckResult
    data class NoReleasesYet(val repoSlug: String) : UpdateCheckResult
    data class Error(val message: String) : UpdateCheckResult
}

object GitHubReleaseParser {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    fun parseRelease(jsonText: String): GitHubRelease {
        return json.decodeFromString<GitHubRelease>(jsonText)
    }

    fun selectBestApkAsset(
        assets: List<GitHubAsset>,
        supportedAbis: List<String> = emptyList()
    ): GitHubAsset? {
        val apkAssets = assets.filter {
            it.name.endsWith(".apk", ignoreCase = true) ||
                it.contentType.equals("application/vnd.android.package-archive", ignoreCase = true)
        }
        if (apkAssets.isEmpty()) return null

        for (abi in supportedAbis) {
            val matched = apkAssets.firstOrNull {
                it.name.contains(abi, ignoreCase = true)
            }
            if (matched != null) return matched
        }

        val universal = apkAssets.firstOrNull {
            it.name.contains("universal", ignoreCase = true) ||
                (!it.name.contains("arm64", ignoreCase = true) &&
                    !it.name.contains("armeabi", ignoreCase = true) &&
                    !it.name.contains("x86", ignoreCase = true))
        }
        return universal ?: apkAssets.first()
    }

    fun evaluateRelease(
        release: GitHubRelease,
        currentVersionName: String,
        supportedAbis: List<String> = emptyList()
    ): UpdateCheckResult {
        if (release.draft) {
            return UpdateCheckResult.UpToDate(currentVersionName)
        }
        val remoteSemver = SemanticVersion.parse(release.tagName)
            ?: SemanticVersion.parse(release.name)
        val currentSemver = SemanticVersion.parse(currentVersionName)

        val isNewer = when {
            remoteSemver != null && currentSemver != null -> remoteSemver > currentSemver
            else -> release.tagName.trim().removePrefix("v") != currentVersionName.trim().removePrefix("v")
        }

        return if (isNewer) {
            UpdateCheckResult.UpdateAvailable(
                release = release,
                apkAsset = selectBestApkAsset(release.assets, supportedAbis),
                remoteVersion = release.tagName.ifBlank { release.name }
            )
        } else {
            UpdateCheckResult.UpToDate(currentVersionName)
        }
    }
}
