package com.adobebetter.app.ui.main

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.adobebetter.app.R
import com.adobebetter.app.ui.theme.formatFileSize
import com.adobebetter.app.updater.GitHubAsset
import com.adobebetter.app.updater.GitHubUpdateManager
import com.adobebetter.app.updater.UpdateCheckResult
import kotlin.math.roundToInt

@Composable
fun UpdateDialog(
    state: UpdateDialogState,
    updateManager: GitHubUpdateManager,
    onDownloadApk: (GitHubAsset) -> Unit,
    onDismiss: () -> Unit
) {
    val result = state.checkResult ?: return
    val context = LocalContext.current

    AlertDialog(
        onDismissRequest = { if (!state.isDownloading) onDismiss() },
        title = {
            Text(
                text = when (result) {
                    is UpdateCheckResult.UpdateAvailable ->
                        stringResource(R.string.update_available_title, result.remoteVersion)
                    is UpdateCheckResult.UpToDate ->
                        stringResource(R.string.settings_section_updates)
                    is UpdateCheckResult.NoReleasesYet ->
                        stringResource(R.string.settings_section_updates)
                    is UpdateCheckResult.Error ->
                        stringResource(R.string.settings_section_updates)
                }
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                when (result) {
                    is UpdateCheckResult.UpdateAvailable -> {
                        if (result.release.body.isNotBlank()) {
                            Text(
                                text = stringResource(R.string.update_release_notes),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = result.release.body,
                                style = MaterialTheme.typography.bodySmall
                            )
                            Spacer(Modifier.height(10.dp))
                        }

                        if (state.isDownloading) {
                            val pct = (state.downloadProgress * 100).roundToInt().coerceIn(0, 100)
                            Text(stringResource(R.string.downloading_update, pct))
                            Spacer(Modifier.height(6.dp))
                            LinearProgressIndicator(
                                progress = { state.downloadProgress },
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else if (state.downloadedApk != null) {
                            if (state.needsInstallPermission) {
                                Text(
                                    text = stringResource(R.string.install_permission_needed),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        } else if (result.apkAsset == null) {
                            Text(
                                text = stringResource(R.string.update_no_apk_found, result.remoteVersion),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }

                        if (!state.errorMessage.isNullOrBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = state.errorMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }

                    is UpdateCheckResult.UpToDate -> {
                        Text(stringResource(R.string.up_to_date_message, result.currentVersion))
                    }

                    is UpdateCheckResult.NoReleasesYet -> {
                        Text(stringResource(R.string.no_releases_yet_message, result.repoSlug))
                    }

                    is UpdateCheckResult.Error -> {
                        Text(
                            text = stringResource(R.string.update_error_message, result.message),
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        },
        confirmButton = {
            when (result) {
                is UpdateCheckResult.UpdateAvailable -> {
                    val downloaded = state.downloadedApk
                    val asset = result.apkAsset
                    when {
                        state.isDownloading -> Unit
                        downloaded != null && state.needsInstallPermission -> {
                            Button(
                                onClick = {
                                    context.startActivity(updateManager.buildInstallPermissionIntent())
                                }
                            ) {
                                Text(stringResource(R.string.open_install_settings))
                            }
                        }
                        downloaded != null -> {
                            Button(
                                onClick = {
                                    context.startActivity(updateManager.buildInstallIntent(downloaded))
                                }
                            ) {
                                Text(stringResource(R.string.install_update))
                            }
                        }
                        asset != null -> {
                            Button(onClick = { onDownloadApk(asset) }) {
                                Text(
                                    if (asset.size > 0L) {
                                        stringResource(R.string.download_update, formatFileSize(asset.size))
                                    } else {
                                        stringResource(R.string.download_update_generic)
                                    }
                                )
                            }
                        }
                        result.release.htmlUrl.isNotBlank() -> {
                            Button(
                                onClick = {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse(result.release.htmlUrl))
                                    )
                                }
                            ) {
                                Text(stringResource(R.string.open_on_github))
                            }
                        }
                    }
                }
                else -> {
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.close))
                    }
                }
            }
        },
        dismissButton = {
            if (result is UpdateCheckResult.UpdateAvailable && !state.isDownloading) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.cancel))
                }
            }
        }
    )
}
