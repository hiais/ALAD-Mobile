package com.alad.app.core.service

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.alad.app.MainActivity
import com.alad.app.R
import com.alad.app.TransparentCaptureActivity
import com.alad.app.core.audio.shizuku.ShizukuHelper
import com.alad.app.core.locale.AppLocaleManager
import com.alad.app.data.repository.DubbingSessionRepository
import com.alad.app.data.repository.UserPreferencesRepository
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ALADTileService : TileService() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocaleManager.wrapContext(newBase))
    }

    companion object {
        private const val TAG = "ALADTileService"

        fun requestTileRefresh(context: Context) {
            try {
                requestListeningState(
                    context.applicationContext,
                    ComponentName(context.applicationContext, ALADTileService::class.java)
                )
            } catch (e: Exception) {
                Log.w(TAG, "Failed to request QS tile refresh", e)
            }
        }
    }

    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Log.e(TAG, "Unhandled error in ALADTileService", throwable)
    }
    private val tileScope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob() + exceptionHandler)
    private var clickJob: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        syncTileState(DubbingSessionRepository.isDubbingRunning.value)
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) {
            unlockAndRun { handleTileClick() }
            return
        }
        handleTileClick()
    }

    override fun onDestroy() {
        super.onDestroy()
        tileScope.cancel()
    }

    private fun handleTileClick() {
        if (DubbingSessionRepository.isDubbingRunning.value) {
            val stopIntent = Intent(this, AudioDubbingForegroundService::class.java).apply {
                action = AudioDubbingForegroundService.ACTION_STOP
            }
            try {
                startService(stopIntent)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to send stop intent from QS tile", e)
            }
            syncTileState(isRunning = false)
            return
        }

        if (clickJob?.isActive == true) return
        clickJob = tileScope.launch {
            val prefs = UserPreferencesRepository(applicationContext)
            val apiKey = prefs.apiKeyFlow.first().trim()
            if (apiKey.isEmpty()) {
                Toast.makeText(
                    applicationContext,
                    AppLocaleManager.localizedContext(this@ALADTileService)
                        .getString(R.string.api_key_required_toast),
                    Toast.LENGTH_LONG
                ).show()
                val settingsIntent = Intent(this@ALADTileService, MainActivity::class.java).apply {
                    putExtra(MainActivity.EXTRA_OPEN_SETTINGS, true)
                }
                launchActivityAndCollapse(settingsIntent)
                return@launch
            }

            val captureMode = prefs.captureModeFlow.first()
            val dubbingMode = prefs.dubbingModeFlow.first()
            val overlayEnabled = prefs.overlayEnabledFlow.first()

            if (captureMode == UserPreferencesRepository.CAPTURE_MODE_AUTO) {
                var shizukuReady = withContext(Dispatchers.IO) { ShizukuHelper.hasPermission() }
                if (!shizukuReady) {
                    // Brief cold-start grace window for ShizukuProvider binder attachment
                    delay(120)
                    shizukuReady = withContext(Dispatchers.IO) { ShizukuHelper.hasPermission() }
                }
                if (shizukuReady) {
                    DubbingSessionRepository.setDubbingMode(dubbingMode)
                    val shouldAutoStartOverlay = (overlayEnabled || dubbingMode != UserPreferencesRepository.MODE_AUDIO_ONLY) &&
                        Settings.canDrawOverlays(applicationContext) &&
                        !OverlayWidgetService.isWidgetActive.value
                    val startIntent = Intent(this@ALADTileService, AudioDubbingForegroundService::class.java).apply {
                        action = AudioDubbingForegroundService.ACTION_START_SHIZUKU
                        putExtra(AudioDubbingForegroundService.EXTRA_AUTO_START_OVERLAY, shouldAutoStartOverlay)
                    }
                    try {
                        ContextCompat.startForegroundService(this@ALADTileService, startIntent)
                        syncTileState(isRunning = true)
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to start Shizuku dubbing from QS tile", e)
                        syncTileState(isRunning = false)
                    }
                    return@launch
                }
            }

            // Fallback to MediaProjection consent flow via TransparentCaptureActivity
            val captureIntent = Intent(this@ALADTileService, TransparentCaptureActivity::class.java)
            launchActivityAndCollapse(captureIntent)
        }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun launchActivityAndCollapse(intent: Intent) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pendingIntent = PendingIntent.getActivity(
                this,
                intent.component?.className.hashCode(),
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            startActivityAndCollapse(pendingIntent)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun syncTileState(isRunning: Boolean) {
        val tile = qsTile ?: return
        val locCtx = AppLocaleManager.localizedContext(this)
        tile.state = if (isRunning) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = locCtx.getString(R.string.qs_tile_label)
        tile.icon = Icon.createWithResource(this, R.drawable.ic_stat_alad)
        tile.subtitle = locCtx.getString(
            if (isRunning) R.string.qs_tile_subtitle_active else R.string.qs_tile_subtitle_idle
        )
        tile.updateTile()
    }
}
