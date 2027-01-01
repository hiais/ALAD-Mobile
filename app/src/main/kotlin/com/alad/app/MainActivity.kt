package com.alad.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.alad.app.core.audio.AudioCaptureManager
import com.alad.app.core.audio.shizuku.ShizukuHelper
import com.alad.app.core.locale.AppLocaleManager
import com.alad.app.core.service.AudioDubbingForegroundService
import com.alad.app.core.service.OverlayWidgetService
import com.alad.app.core.update.AppUpdateManager
import com.alad.app.data.repository.DubbingSessionRepository
import com.alad.app.data.repository.UserPreferencesRepository
import com.alad.app.presentation.main.MainScreen
import com.alad.app.presentation.main.MainViewModel
import com.alad.app.presentation.main.MainViewModelFactory
import com.alad.app.presentation.settings.AppUpdateDialogHost
import com.alad.app.presentation.settings.SettingsScreen
import com.alad.app.presentation.settings.SettingsViewModel
import com.alad.app.presentation.settings.SettingsViewModelFactory
import com.alad.app.ui.theme.ALADTheme
import com.alad.app.ui.theme.AmbientBackground
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku

class MainActivity : ComponentActivity() {

    companion object {
        const val EXTRA_OPEN_SETTINGS = "EXTRA_OPEN_SETTINGS"
        private const val STATE_CURRENT_SCREEN = "STATE_CURRENT_SCREEN"
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocaleManager.wrapContext(newBase))
    }

    private lateinit var repository: UserPreferencesRepository
    private lateinit var mainViewModel: MainViewModel
    private var pendingStartAfterShizukuGrant = false
    private val currentScreenState = mutableStateOf("MAIN")

    private val shizukuPermissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == ShizukuHelper.PERMISSION_REQUEST_CODE && pendingStartAfterShizukuGrant) {
            pendingStartAfterShizukuGrant = false
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                startShizukuDubbingService()
            } else {
                Toast.makeText(this, getString(R.string.toast_shizuku_fallback), Toast.LENGTH_SHORT).show()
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
            Toast.makeText(this, getString(R.string.toast_screen_capture_denied), Toast.LENGTH_SHORT).show()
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
            Toast.makeText(this, getString(R.string.toast_audio_permission_required), Toast.LENGTH_SHORT).show()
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

        AudioDubbingForegroundService.restoreOrphanedMusicVolume(this)
        repository = UserPreferencesRepository(applicationContext)
        mainViewModel = ViewModelProvider(this, MainViewModelFactory(repository))[MainViewModel::class.java]
        savedInstanceState?.getString(STATE_CURRENT_SCREEN)?.let { saved ->
            currentScreenState.value = saved
        }
        if (intent?.getBooleanExtra(EXTRA_OPEN_SETTINGS, false) == true) {
            currentScreenState.value = "SETTINGS"
            intent.removeExtra(EXTRA_OPEN_SETTINGS)
        }

        try {
            Shizuku.addRequestPermissionResultListener(shizukuPermissionListener)
        } catch (_: Throwable) {}

        AppUpdateManager.checkForUpdates(applicationContext, repository, isManual = false)

        setContent {
            val themeMode by repository.themeModeFlow.collectAsState(initial = UserPreferencesRepository.THEME_SYSTEM)
            val systemDark = isSystemInDarkTheme()
            val isDarkTheme = when (themeMode) {
                UserPreferencesRepository.THEME_LIGHT -> false
                UserPreferencesRepository.THEME_DARK -> true
                else -> systemDark
            }

            DisposableEffect(isDarkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = if (isDarkTheme) {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    },
                    navigationBarStyle = if (isDarkTheme) {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    }
                )
                onDispose {}
            }

            ALADTheme(darkTheme = isDarkTheme) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    var currentScreen by currentScreenState
                    val stateHolder = rememberSaveableStateHolder()
                    val layoutDirection = LocalLayoutDirection.current
                    val dir = if (layoutDirection == LayoutDirection.Rtl) -1 else 1

                    BackHandler(enabled = currentScreen == "SETTINGS") {
                        currentScreen = "MAIN"
                    }

                    // Single shared AmbientBackground avoids double full-screen radial gradient fill during transitions
                    AmbientBackground {
                        AnimatedContent(
                            targetState = currentScreen,
                            transitionSpec = {
                                val slideSpec = spring<IntOffset>(dampingRatio = 0.90f, stiffness = 420f)
                                val enterFade = fadeIn(tween(180, delayMillis = 45, easing = LinearOutSlowInEasing))
                                val exitFade = fadeOut(tween(90, easing = FastOutLinearInEasing))
                                val transform = if (targetState == "SETTINGS") {
                                    (slideInHorizontally(slideSpec) { width -> (width / 3) * dir } +
                                        enterFade) togetherWith
                                        (slideOutHorizontally(slideSpec) { width -> -(width / 5) * dir } +
                                            exitFade)
                                } else {
                                    (slideInHorizontally(slideSpec) { width -> -(width / 5) * dir } +
                                        enterFade) togetherWith
                                        (slideOutHorizontally(slideSpec) { width -> (width / 3) * dir } +
                                            exitFade)
                                }
                                transform.apply {
                                    targetContentZIndex = if (targetState == "SETTINGS") 1f else 0f
                                }
                            },
                            label = "root_screen_transition"
                        ) { screen ->
                            stateHolder.SaveableStateProvider(screen) {
                                when (screen) {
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
                                            onBack = { currentScreen = "MAIN" },
                                            onCheckUpdates = {
                                                AppUpdateManager.checkForUpdates(
                                                    applicationContext,
                                                    repository,
                                                    isManual = true
                                                )
                                            }
                                        )
                                    }
                                }
                            }
                        }
                        AppUpdateDialogHost(repository = repository)
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_CURRENT_SCREEN, currentScreenState.value)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_OPEN_SETTINGS, false)) {
            currentScreenState.value = "SETTINGS"
            intent.removeExtra(EXTRA_OPEN_SETTINGS)
        }
    }

    override fun onStart() {
        super.onStart()
        DubbingSessionRepository.setAppInForeground(true)
    }

    override fun onResume() {
        super.onResume()
        DubbingSessionRepository.setAppInForeground(true)
        AppUpdateManager.onResumeCheckPendingPermission(this)
        restoreOverlayIfEnabled()
    }

    private fun restoreOverlayIfEnabled() {
        lifecycleScope.launch {
            try {
                val shouldRunOverlay = OverlayWidgetService.shouldKeepServiceAlive(
                    controllerEnabled = repository.overlayEnabledFlow.first(),
                    isDubbingRunning = DubbingSessionRepository.isDubbingRunning.value,
                    dubbingMode = DubbingSessionRepository.dubbingMode.value,
                    isSubtitleOverlayVisible = DubbingSessionRepository.isSubtitleOverlayVisible.value
                )
                if (shouldRunOverlay &&
                    !isFinishing &&
                    !isDestroyed &&
                    lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) &&
                    Settings.canDrawOverlays(this@MainActivity) &&
                    !OverlayWidgetService.isWidgetActive.value
                ) {
                    startService(Intent(this@MainActivity, OverlayWidgetService::class.java))
                }
            } catch (e: Exception) {
                Log.w("MainActivity", "Failed to restore OverlayWidgetService", e)
            }
        }
    }

    override fun onStop() {
        super.onStop()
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
        screenCaptureLauncher.launch(AudioCaptureManager.createScreenCaptureIntent(mediaProjectionManager))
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
