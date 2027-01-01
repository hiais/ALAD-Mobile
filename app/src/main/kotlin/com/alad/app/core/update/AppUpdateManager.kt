package com.alad.app.core.update

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.alad.app.data.repository.UserPreferencesRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File

sealed class AppUpdateState {
    data object Idle : AppUpdateState()
    data object Checking : AppUpdateState()
    data class UpToDate(val currentVersion: String) : AppUpdateState()
    data class Available(val release: UpdateRelease) : AppUpdateState()
    data class Downloading(
        val release: UpdateRelease,
        val downloadedBytes: Long,
        val totalBytes: Long
    ) : AppUpdateState() {
        val progress: Float
            get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else -1f
    }
    data class ReadyToInstall(val release: UpdateRelease, val apkFile: File) : AppUpdateState()
    data class PermissionRequired(val release: UpdateRelease, val apkFile: File) : AppUpdateState()
    data class Error(val release: UpdateRelease?, val message: String) : AppUpdateState()
}

object AppUpdateManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow<AppUpdateState>(AppUpdateState.Idle)
    val state: StateFlow<AppUpdateState> = _state.asStateFlow()

    private val _showDialog = MutableStateFlow(false)
    val showDialog: StateFlow<Boolean> = _showDialog.asStateFlow()

    private var checkJob: Job? = null
    private var downloadJob: Job? = null

    fun getCurrentVersionInfo(context: Context): Pair<String, Long> {
        return try {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
            val versionName = info.versionName ?: "0.0.0"
            val versionCode = info.longVersionCode
            versionName to versionCode
        } catch (_: Exception) {
            "0.0.0" to 0L
        }
    }

    fun isDebugPackage(context: Context): Boolean {
        return context.packageName.endsWith(".dev")
    }

    fun checkForUpdates(
        context: Context,
        repository: UserPreferencesRepository,
        isManual: Boolean
    ) {
        if (checkJob?.isActive == true || downloadJob?.isActive == true) {
            if (isManual) _showDialog.value = true
            return
        }

        val appContext = context.applicationContext
        checkJob = scope.launch {
            try {
                val now = System.currentTimeMillis()
                if (!isManual) {
                    val autoCheckEnabled = repository.autoCheckUpdatesFlow.first()
                    if (!autoCheckEnabled) return@launch
                    val lastCheck = repository.lastUpdateCheckMsFlow.first()
                    if (!AppUpdateChecker.shouldAutoCheck(autoCheckEnabled, lastCheck, now)) return@launch
                } else {
                    _state.value = AppUpdateState.Checking
                    _showDialog.value = true
                }

                val release = AppUpdateChecker.fetchLatestRelease()
                val (currentVersion, _) = getCurrentVersionInfo(appContext)
                if (release == null) {
                    if (isManual) {
                        _state.value = AppUpdateState.Error(null, "Failed to check releases")
                    }
                    return@launch
                }
                repository.updateLastUpdateCheckMs(now)

                val skippedTag = repository.skippedUpdateTagFlow.first()
                val shouldNotify = AppUpdateChecker.shouldNotifyUpdate(
                    candidateTag = release.tagName,
                    currentVersionName = currentVersion,
                    skippedTag = skippedTag,
                    ignoreSkipped = isManual
                )

                if (shouldNotify) {
                    _state.value = AppUpdateState.Available(release)
                    _showDialog.value = true
                } else if (isManual) {
                    _state.value = AppUpdateState.UpToDate(currentVersion)
                    _showDialog.value = true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isManual) {
                    _state.value = AppUpdateState.Error(null, e.message ?: "Network error")
                    _showDialog.value = true
                }
            }
        }
    }

    fun startDownload(context: Context, release: UpdateRelease) {
        if (downloadJob?.isActive == true) return
        val appContext = context.applicationContext
        _state.value = AppUpdateState.Downloading(release, 0L, release.apkSizeBytes)
        _showDialog.value = true

        downloadJob = scope.launch {
            when (
                val result = ApkDownloader.download(appContext, release) { downloaded, total ->
                    _state.value = AppUpdateState.Downloading(release, downloaded, total)
                }
            ) {
                is ApkDownloader.Result.Success -> {
                    if (ApkInstaller.canRequestPackageInstalls(appContext)) {
                        _state.value = AppUpdateState.ReadyToInstall(release, result.apkFile)
                        ApkInstaller.launchInstall(appContext, result.apkFile)
                    } else {
                        _state.value = AppUpdateState.PermissionRequired(release, result.apkFile)
                    }
                }
                is ApkDownloader.Result.Failure -> {
                    _state.value = AppUpdateState.Error(release, result.reason)
                }
            }
        }
    }

    fun installOrRequestPermission(context: Context, release: UpdateRelease, apkFile: File) {
        val appContext = context.applicationContext
        if (ApkInstaller.canRequestPackageInstalls(appContext)) {
            _state.value = AppUpdateState.ReadyToInstall(release, apkFile)
            if (!ApkInstaller.launchInstall(appContext, apkFile)) {
                _state.value = AppUpdateState.Error(release, "Unable to launch installer")
            }
        } else {
            _state.value = AppUpdateState.PermissionRequired(release, apkFile)
            ApkInstaller.openInstallPermissionSettings(appContext)
        }
    }

    fun onResumeCheckPendingPermission(context: Context) {
        val current = _state.value
        if (current is AppUpdateState.PermissionRequired &&
            ApkInstaller.canRequestPackageInstalls(context)
        ) {
            _state.value = AppUpdateState.ReadyToInstall(current.release, current.apkFile)
        }
    }

    fun skipVersion(repository: UserPreferencesRepository, tagName: String) {
        scope.launch {
            repository.updateSkippedUpdateTag(tagName)
        }
        dismissDialog()
    }

    fun dismissDialog() {
        _showDialog.value = false
    }
}
