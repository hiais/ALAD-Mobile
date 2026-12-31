package com.alad.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.alad.app.core.audio.shizuku.ShizukuHelper
import com.alad.app.core.service.AudioDubbingForegroundService
import com.alad.app.data.repository.DubbingSessionRepository
import com.alad.app.data.repository.UserPreferencesRepository
import com.alad.app.presentation.main.MainScreen
import com.alad.app.presentation.main.MainViewModel
import com.alad.app.presentation.main.MainViewModelFactory
import com.alad.app.presentation.settings.SettingsScreen
import com.alad.app.presentation.settings.SettingsViewModel
import com.alad.app.presentation.settings.SettingsViewModelFactory
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku

class MainActivity : ComponentActivity() {

    private lateinit var repository: UserPreferencesRepository
    private lateinit var mainViewModel: MainViewModel
    private var pendingStartAfterShizukuGrant = false

    private val shizukuPermissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == ShizukuHelper.PERMISSION_REQUEST_CODE && pendingStartAfterShizukuGrant) {
            pendingStartAfterShizukuGrant = false
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                startShizukuDubbingService()
            } else {
                Toast.makeText(this, "Shizuku denied, falling back to MediaProjection", Toast.LENGTH_SHORT).show()
                checkAudioPermissionsAndLaunchCapture()
            }
        }
    }

    private val screenCaptureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            startMediaProjectionDubbingService(result.resultCode, result.data!!)
        } else {
            Toast.makeText(this, "Screen capture permission denied", Toast.LENGTH_SHORT).show()
            mainViewModel.updateStatus("Disconnected")
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val audioGranted = permissions[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (audioGranted) {
            launchScreenCapture()
        } else {
            Toast.makeText(this, "Audio permission is required", Toast.LENGTH_SHORT).show()
            mainViewModel.updateStatus("Disconnected")
        }
    }

    private val notificationOnlyLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        startShizukuDubbingService()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        repository = UserPreferencesRepository(applicationContext)
        mainViewModel = ViewModelProvider(this, MainViewModelFactory(repository))[MainViewModel::class.java]

        try {
            Shizuku.addRequestPermissionResultListener(shizukuPermissionListener)
        } catch (_: Throwable) {}

        setContent {
            com.alad.app.ui.theme.ALADTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    var currentScreen by remember { mutableStateOf("MAIN") }

                    when (currentScreen) {
                        "MAIN" -> {
                            MainScreen(
                                viewModel = mainViewModel,
                                onNavigateToSettings = { currentScreen = "SETTINGS" },
                                onConnectClicked = {
                                    handleConnectClick(onNeedApiKey = { currentScreen = "SETTINGS" })
                                },
                                onDisconnectClicked = { stopDubbingService() }
                            )
                        }
                        "SETTINGS" -> {
                            val settingsViewModel: SettingsViewModel = viewModel(
                                factory = SettingsViewModelFactory(repository)
                            )
                            SettingsScreen(
                                viewModel = settingsViewModel,
                                onBack = { currentScreen = "MAIN" }
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        DubbingSessionRepository.setAppInForeground(true)
    }

    override fun onPause() {
        super.onPause()
        DubbingSessionRepository.setAppInForeground(false)
    }

    override fun onDestroy() {
        super.onDestroy()
        DubbingSessionRepository.setAppInForeground(false)
        try {
            Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener)
        } catch (_: Throwable) {}
    }

    private fun handleConnectClick(onNeedApiKey: () -> Unit) {
        lifecycleScope.launch {
            val apiKey = repository.apiKeyFlow.first().trim()
            if (apiKey.isEmpty()) {
                Toast.makeText(this@MainActivity, getString(R.string.api_key_required_toast), Toast.LENGTH_LONG).show()
                mainViewModel.updateStatus("Error: Missing Gemini API Key")
                onNeedApiKey()
                return@launch
            }

            val captureMode = repository.captureModeFlow.first()
            if (captureMode == UserPreferencesRepository.CAPTURE_MODE_AUTO) {
                if (ShizukuHelper.hasPermission()) {
                    ensureNotificationAndStartShizuku()
                    return@launch
                } else if (ShizukuHelper.isAvailable()) {
                    pendingStartAfterShizukuGrant = true
                    if (!ShizukuHelper.requestPermission()) {
                        pendingStartAfterShizukuGrant = false
                        checkAudioPermissionsAndLaunchCapture()
                    }
                    return@launch
                }
            }

            checkAudioPermissionsAndLaunchCapture()
        }
    }

    private fun ensureNotificationAndStartShizuku() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationOnlyLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            startShizukuDubbingService()
        }
    }

    private fun checkAudioPermissionsAndLaunchCapture() {
        val permissionsToRequest = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissionsToRequest.add(Manifest.permission.POST_NOTIFICATIONS)
        }

        val missingPermissions = permissionsToRequest.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }

        if (missingPermissions.isEmpty()) {
            launchScreenCapture()
        } else {
            permissionLauncher.launch(missingPermissions.toTypedArray())
        }
    }

    private fun launchScreenCapture() {
        val mediaProjectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        screenCaptureLauncher.launch(mediaProjectionManager.createScreenCaptureIntent())
    }

    private fun startShizukuDubbingService() {
        val intent = Intent(this, AudioDubbingForegroundService::class.java).apply {
            action = AudioDubbingForegroundService.ACTION_START_SHIZUKU
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun startMediaProjectionDubbingService(resultCode: Int, data: Intent) {
        val intent = Intent(this, AudioDubbingForegroundService::class.java).apply {
            action = AudioDubbingForegroundService.ACTION_START
            putExtra(AudioDubbingForegroundService.EXTRA_RESULT_CODE, resultCode)
            putExtra(AudioDubbingForegroundService.EXTRA_RESULT_DATA, data)
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun stopDubbingService() {
        val intent = Intent(this, AudioDubbingForegroundService::class.java).apply {
            action = AudioDubbingForegroundService.ACTION_STOP
        }
        startService(intent)
        mainViewModel.updateStatus("Disconnected")
    }
}
