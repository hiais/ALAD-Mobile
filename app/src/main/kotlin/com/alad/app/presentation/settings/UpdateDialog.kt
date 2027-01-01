package com.alad.app.presentation.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alad.app.R
import com.alad.app.core.update.ApkInstaller
import com.alad.app.core.update.AppUpdateChecker
import com.alad.app.core.update.AppUpdateManager
import com.alad.app.core.update.AppUpdateState
import com.alad.app.data.repository.UserPreferencesRepository
import com.alad.app.ui.theme.ALADThemeTokens

@Composable
fun AppUpdateDialogHost(repository: UserPreferencesRepository) {
    val showDialog by AppUpdateManager.showDialog.collectAsState()
    if (!showDialog) return

    val state by AppUpdateManager.state.collectAsState()
    val context = LocalContext.current
    val colors = ALADThemeTokens.colors
    val isDebug = AppUpdateManager.isDebugPackage(context)

    when (val s = state) {
        AppUpdateState.Idle -> Unit

        AppUpdateState.Checking -> {
            AlertDialog(
                onDismissRequest = { AppUpdateManager.dismissDialog() },
                containerColor = colors.sheetSurface,
                shape = RoundedCornerShape(24.dp),
                title = {
                    Text(
                        text = stringResource(R.string.update_dialog_title),
                        color = colors.textPrimary,
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = colors.mixerDubbing
                        )
                        Text(
                            text = stringResource(R.string.update_checking),
                            color = colors.textSecondary,
                            fontSize = 14.sp
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = { AppUpdateManager.dismissDialog() }) {
                        Text(stringResource(R.string.update_later), color = colors.textSecondary)
                    }
                }
            )
        }

        is AppUpdateState.UpToDate -> {
            AlertDialog(
                onDismissRequest = { AppUpdateManager.dismissDialog() },
                containerColor = colors.sheetSurface,
                shape = RoundedCornerShape(24.dp),
                title = {
                    Text(
                        text = stringResource(R.string.update_dialog_title),
                        color = colors.textPrimary,
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    Text(
                        text = stringResource(R.string.update_up_to_date, s.currentVersion),
                        color = colors.textSecondary,
                        fontSize = 14.sp
                    )
                },
                confirmButton = {
                    TextButton(onClick = { AppUpdateManager.dismissDialog() }) {
                        Text(stringResource(R.string.done), color = colors.mixerDubbing, fontWeight = FontWeight.Bold)
                    }
                }
            )
        }

        is AppUpdateState.Available -> {
            val release = s.release
            val sizeLabel = formatBytesMb(release.apkSizeBytes)
            AlertDialog(
                onDismissRequest = { AppUpdateManager.dismissDialog() },
                containerColor = colors.sheetSurface,
                shape = RoundedCornerShape(24.dp),
                title = {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.update_available_title, release.tagName),
                            color = colors.textPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp
                        )
                        if (sizeLabel.isNotEmpty()) {
                            Text(
                                text = sizeLabel,
                                color = colors.textMuted,
                                fontSize = 12.sp
                            )
                        }
                    }
                },
                text = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = AppUpdateChecker.formatReleaseNotesForDisplay(release.releaseNotes)
                                .ifBlank { stringResource(R.string.update_notes_empty) },
                            color = colors.textSecondary,
                            fontSize = 13.sp,
                            lineHeight = 19.sp
                        )
                        if (isDebug) {
                            Text(
                                text = stringResource(R.string.update_debug_notice),
                                color = colors.statusWarn,
                                fontSize = 12.sp
                            )
                        }
                    }
                },
                confirmButton = {
                    if (isDebug) {
                        TextButton(onClick = {
                            ApkInstaller.openInBrowser(context, release.htmlUrl)
                            AppUpdateManager.dismissDialog()
                        }) {
                            Text(
                                text = stringResource(R.string.update_open_browser),
                                color = colors.mixerDubbing,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    } else {
                        TextButton(onClick = { AppUpdateManager.startDownload(context, release) }) {
                            Text(
                                text = stringResource(R.string.update_now),
                                color = colors.mixerDubbing,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                },
                dismissButton = {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { AppUpdateManager.skipVersion(repository, release.tagName) }) {
                            Text(stringResource(R.string.update_skip_version), color = colors.textMuted)
                        }
                        TextButton(onClick = { AppUpdateManager.dismissDialog() }) {
                            Text(stringResource(R.string.update_later), color = colors.textSecondary)
                        }
                    }
                }
            )
        }

        is AppUpdateState.Downloading -> {
            AlertDialog(
                onDismissRequest = { AppUpdateManager.dismissDialog() },
                containerColor = colors.sheetSurface,
                shape = RoundedCornerShape(24.dp),
                title = {
                    Text(
                        text = stringResource(R.string.update_downloading, s.release.tagName),
                        color = colors.textPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (s.progress >= 0f) {
                            LinearProgressIndicator(
                                progress = { s.progress },
                                modifier = Modifier.fillMaxWidth(),
                                color = colors.mixerDubbing,
                                trackColor = colors.subtleFill
                            )
                            Text(
                                text = "${(s.progress * 100).toInt()}% · ${formatBytesMb(s.downloadedBytes)} / ${formatBytesMb(s.totalBytes)}",
                                color = colors.textMuted,
                                fontSize = 12.sp
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth(),
                                color = colors.mixerDubbing,
                                trackColor = colors.subtleFill
                            )
                            Text(
                                text = formatBytesMb(s.downloadedBytes),
                                color = colors.textMuted,
                                fontSize = 12.sp
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { AppUpdateManager.dismissDialog() }) {
                        Text(stringResource(R.string.update_later), color = colors.textSecondary)
                    }
                }
            )
        }

        is AppUpdateState.PermissionRequired -> {
            AlertDialog(
                onDismissRequest = { AppUpdateManager.dismissDialog() },
                containerColor = colors.sheetSurface,
                shape = RoundedCornerShape(24.dp),
                title = {
                    Text(
                        text = stringResource(R.string.update_install_permission_title),
                        color = colors.textPrimary,
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    Text(
                        text = stringResource(R.string.update_install_permission_desc),
                        color = colors.textSecondary,
                        fontSize = 14.sp
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        AppUpdateManager.installOrRequestPermission(context, s.release, s.apkFile)
                    }) {
                        Text(
                            text = stringResource(R.string.update_grant_permission),
                            color = colors.mixerDubbing,
                            fontWeight = FontWeight.Bold
                        )
                    }
                },
                dismissButton = {
                    TextButton(onClick = { AppUpdateManager.dismissDialog() }) {
                        Text(stringResource(R.string.update_later), color = colors.textSecondary)
                    }
                }
            )
        }

        is AppUpdateState.ReadyToInstall -> {
            AlertDialog(
                onDismissRequest = { AppUpdateManager.dismissDialog() },
                containerColor = colors.sheetSurface,
                shape = RoundedCornerShape(24.dp),
                title = {
                    Text(
                        text = stringResource(R.string.update_available_title, s.release.tagName),
                        color = colors.textPrimary,
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    Text(
                        text = stringResource(R.string.update_ready_desc),
                        color = colors.textSecondary,
                        fontSize = 14.sp
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        AppUpdateManager.installOrRequestPermission(context, s.release, s.apkFile)
                    }) {
                        Text(
                            text = stringResource(R.string.update_install_now),
                            color = colors.mixerDubbing,
                            fontWeight = FontWeight.Bold
                        )
                    }
                },
                dismissButton = {
                    TextButton(onClick = { AppUpdateManager.dismissDialog() }) {
                        Text(stringResource(R.string.update_later), color = colors.textSecondary)
                    }
                }
            )
        }

        is AppUpdateState.Error -> {
            val release = s.release
            AlertDialog(
                onDismissRequest = { AppUpdateManager.dismissDialog() },
                containerColor = colors.sheetSurface,
                shape = RoundedCornerShape(24.dp),
                title = {
                    Text(
                        text = stringResource(R.string.update_error_title),
                        color = colors.textPrimary,
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    Column {
                        Text(
                            text = s.message,
                            color = colors.textSecondary,
                            fontSize = 13.5.sp
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                    }
                },
                confirmButton = {
                    if (release != null) {
                        TextButton(onClick = { AppUpdateManager.startDownload(context, release) }) {
                            Text(
                                text = stringResource(R.string.update_retry),
                                color = colors.mixerDubbing,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    } else {
                        TextButton(onClick = { AppUpdateManager.dismissDialog() }) {
                            Text(stringResource(R.string.done), color = colors.mixerDubbing, fontWeight = FontWeight.Bold)
                        }
                    }
                },
                dismissButton = if (release != null) {
                    {
                        TextButton(onClick = {
                            ApkInstaller.openInBrowser(context, release.htmlUrl)
                            AppUpdateManager.dismissDialog()
                        }) {
                            Text(stringResource(R.string.update_open_browser), color = colors.textSecondary)
                        }
                    }
                } else null
            )
        }
    }
}

private fun formatBytesMb(bytes: Long): String {
    if (bytes <= 0L) return ""
    val mb = bytes.toDouble() / (1024.0 * 1024.0)
    return String.format("%.1f MB", mb)
}
