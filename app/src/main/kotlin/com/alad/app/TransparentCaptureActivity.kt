package com.alad.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.alad.app.core.audio.AudioCaptureManager
import com.alad.app.core.locale.AppLocaleManager
import com.alad.app.core.service.AudioDubbingForegroundService
import com.alad.app.data.repository.DubbingSessionRepository
import com.alad.app.data.repository.UserPreferencesRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class TransparentCaptureActivity : ComponentActivity() {

    companion object {
        private const val STATE_CONSENT_IN_PROGRESS = "STATE_CONSENT_IN_PROGRESS"
    }

    private var isConsentFlowInProgress = false

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocaleManager.wrapContext(newBase))
    }

    private val screenCaptureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        isConsentFlowInProgress = false
        DubbingSessionRepository.setCaptureConsentActive(false)
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            startDubbingService(result.resultCode, result.data!!)
            // Small delay to ensure foreground service transition completes before activity tear-down
            Handler(Looper.getMainLooper()).postDelayed({
                finishSilently()
            }, 200)
        } else {
            Toast.makeText(this, getString(R.string.toast_screen_capture_denied), Toast.LENGTH_SHORT).show()
            finishSilently()
        }
    }

    private val permissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val audioGranted = permissions[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (audioGranted) {
            requestScreenCapture()
        } else {
            isConsentFlowInProgress = false
            DubbingSessionRepository.setCaptureConsentActive(false)
            Toast.makeText(this, getString(R.string.toast_audio_permission_required), Toast.LENGTH_SHORT).show()
            finishSilently()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isConsentFlowInProgress = savedInstanceState?.getBoolean(STATE_CONSENT_IN_PROGRESS, false) ?: false
        if (savedInstanceState == null) {
            beginCaptureFlow()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_CONSENT_IN_PROGRESS, isConsentFlowInProgress)
    }

    override fun onStart() {
        super.onStart()
        if (isConsentFlowInProgress) {
            DubbingSessionRepository.setCaptureConsentActive(true)
        }
    }

    override fun onStop() {
        // Release consent suppression when user presses Home or switches away so the floating
        // capsule can never get permanently stuck hidden.
        DubbingSessionRepository.setCaptureConsentActive(false)
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!isConsentFlowInProgress) {
            beginCaptureFlow()
        }
    }

    override fun onDestroy() {
        if (isFinishing) {
            isConsentFlowInProgress = false
        }
        DubbingSessionRepository.setCaptureConsentActive(false)
        super.onDestroy()
    }

    private fun beginCaptureFlow() {
        isConsentFlowInProgress = true
        // Temporarily hide floating capsule overlay while the system MediaProjection consent dialog
        // is shown so Android 12+ untrusted touch protection never blocks "Start".
        DubbingSessionRepository.setCaptureConsentActive(true)

        lifecycleScope.launch {
            val apiKey = UserPreferencesRepository(applicationContext).apiKeyFlow.first().trim()
            if (apiKey.isEmpty()) {
                isConsentFlowInProgress = false
                DubbingSessionRepository.setCaptureConsentActive(false)
                Toast.makeText(
                    this@TransparentCaptureActivity,
                    getString(R.string.api_key_required_toast),
                    Toast.LENGTH_LONG
                ).show()
                val settingsIntent = Intent(this@TransparentCaptureActivity, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    putExtra(MainActivity.EXTRA_OPEN_SETTINGS, true)
                }
                startActivity(settingsIntent)
                finishSilently()
                return@launch
            }

            val permissionsToRequest = mutableListOf(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                permissionsToRequest.add(Manifest.permission.POST_NOTIFICATIONS)
            }
            val missingPermissions = permissionsToRequest.filter {
                ContextCompat.checkSelfPermission(this@TransparentCaptureActivity, it) != PackageManager.PERMISSION_GRANTED
            }
            if (missingPermissions.isEmpty()) {
                requestScreenCapture()
            } else {
                permissionsLauncher.launch(missingPermissions.toTypedArray())
            }
        }
    }

    private fun requestScreenCapture() {
        val mediaProjectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        screenCaptureLauncher.launch(AudioCaptureManager.createScreenCaptureIntent(mediaProjectionManager))
    }

    private fun startDubbingService(resultCode: Int, data: Intent) {
        val intent = Intent(this, AudioDubbingForegroundService::class.java).apply {
            action = AudioDubbingForegroundService.ACTION_START
            putExtra(AudioDubbingForegroundService.EXTRA_RESULT_CODE, resultCode)
            putExtra(AudioDubbingForegroundService.EXTRA_RESULT_DATA, data)
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun finishSilently() {
        if (!isFinishing && !isDestroyed) {
            finish()
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }
}
