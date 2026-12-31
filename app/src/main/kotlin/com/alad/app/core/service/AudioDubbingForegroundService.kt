package com.alad.app.core.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.media.AudioManager
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import com.alad.app.MainActivity
import com.alad.app.R
import com.alad.app.core.audio.AudioCaptureManager
import com.alad.app.core.audio.AudioCaptureSource
import com.alad.app.core.audio.AudioPlayerManager
import com.alad.app.core.audio.AudioUtils
import com.alad.app.core.audio.shizuku.ShizukuAudioCaptureSource
import com.alad.app.core.locale.AppLocaleManager
import com.alad.app.core.network.ALADWebSocketManager
import com.alad.app.data.repository.DubbingSessionRepository
import com.alad.app.data.repository.UserPreferencesRepository
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import kotlin.math.pow

class AudioDubbingForegroundService : Service() {

    companion object {
        private const val LEGACY_CHANNEL_ID = "alad_dubbing_channel"
        private const val CHANNEL_ID = "alad_dubbing_controls_v2"
        private const val NOTIFICATION_ID = 101

        const val ACTION_START = "ACTION_START"
        const val ACTION_START_SHIZUKU = "ACTION_START_SHIZUKU"
        const val ACTION_TOGGLE_MUTE = "ACTION_TOGGLE_MUTE"
        const val ACTION_CYCLE_SUBTITLE = "ACTION_CYCLE_SUBTITLE"
        const val ACTION_TOGGLE_SUBTITLE_LOCK = "ACTION_TOGGLE_SUBTITLE_LOCK"
        const val ACTION_REFRESH_LOCALE = "ACTION_REFRESH_LOCALE"
        const val ACTION_STOP = "ACTION_STOP"
        const val EXTRA_RESULT_CODE = "EXTRA_RESULT_CODE"
        const val EXTRA_RESULT_DATA = "EXTRA_RESULT_DATA"
        const val EXTRA_AUTO_START_OVERLAY = "EXTRA_AUTO_START_OVERLAY"
        private const val TAG = "DubbingService"

        val isRunning: StateFlow<Boolean> get() = DubbingSessionRepository.isDubbingRunning
        val audioAmplitude: StateFlow<Float> get() = DubbingSessionRepository.audioAmplitude

        // Process-scoped single-thread daemon teardown queue so rapid Stop -> Service recreate -> Start
        // always serializes old AudioPolicy/Shizuku teardown before new capture startup, never throwing RejectedExecutionException.
        private val teardownExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "ALADSessionTeardown").apply { isDaemon = true }
        }
        @Volatile
        private var pendingTeardownFuture: Future<*>? = null
    }

    private val coroutineExceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Log.e(TAG, "Unhandled exception in serviceScope", throwable)
    }

    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob() + coroutineExceptionHandler)

    @Volatile
    private var mediaProjection: MediaProjection? = null
    @Volatile
    private var captureSource: AudioCaptureSource? = null
    @Volatile
    private var audioPlayerManager: AudioPlayerManager? = null
    @Volatile
    private var webSocketManager: ALADWebSocketManager? = null
    @Volatile
    private var okHttpClient: OkHttpClient? = null
    @Volatile
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var settingsObservationJob: Job? = null
    private var sessionJob: Job? = null
    @Volatile
    private var activeDubbingMode: String = UserPreferencesRepository.MODE_HYBRID
    @Volatile
    private var activeBackendLabel: String = "Shizuku"
    @Volatile
    private var lastNotificationSnapshot: NotificationSnapshot? = null

    private data class NotificationSnapshot(
        val status: String,
        val isMuted: Boolean,
        val mode: String,
        val backend: String,
        val isSubtitleVisible: Boolean,
        val showDualSubtitles: Boolean,
        val isSubtitleLocked: Boolean
    )

    private fun buildNotificationSnapshot(
        status: String = DubbingSessionRepository.connectionStatus.value,
        isMuted: Boolean = DubbingSessionRepository.isDubbingMuted.value,
        mode: String = activeDubbingMode,
        backend: String = DubbingSessionRepository.activeCaptureBackend.value.ifBlank { activeBackendLabel },
        isSubtitleVisible: Boolean = DubbingSessionRepository.isSubtitleOverlayVisible.value,
        showDualSubtitles: Boolean = DubbingSessionRepository.showDualSubtitles.value,
        isSubtitleLocked: Boolean = DubbingSessionRepository.isSubtitleLocked.value
    ): NotificationSnapshot = NotificationSnapshot(
        status = status,
        isMuted = isMuted,
        mode = mode,
        backend = backend,
        isSubtitleVisible = isSubtitleVisible,
        showDualSubtitles = showDualSubtitles,
        isSubtitleLocked = isSubtitleLocked
    )

    // Session-scoped STREAM_MUSIC volume baseline (captured once on session start, restored once on stop)
    // Decoupled from AudioPlayerManager lifecycle so switching HYBRID <-> SUBTITLE_ONLY never blasts volume.
    private var sessionInitialMusicVolume: Int = -1
    private var sessionMaxMusicVolume: Int = 15
    private var lastAppliedMusicVolume: Int = -1

    private data class ConnectionConfig(
        val apiKey: String,
        val sourceLang: String,
        val targetLang: String,
        val targetDialect: String,
        val voicePersona: String,
        val customWsUrl: String,
        val modelName: String,
        val customPrompt: String
    )

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocaleManager.wrapContext(newBase))
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refreshLocalizedNotification()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_SHIZUKU -> {
                activeBackendLabel = "Shizuku"
                startAsForeground(useMediaProjection = false, backendLabel = "Shizuku")
                startDubbingWithShizuku()
                if (intent.getBooleanExtra(EXTRA_AUTO_START_OVERLAY, false) &&
                    Settings.canDrawOverlays(applicationContext) &&
                    !OverlayWidgetService.isWidgetActive.value
                ) {
                    try {
                        startService(Intent(applicationContext, OverlayWidgetService::class.java))
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed to auto-start overlay after FGS promotion", e)
                    }
                }
            }
            ACTION_START -> {
                activeBackendLabel = "MediaProjection"
                startAsForeground(useMediaProjection = true, backendLabel = "MediaProjection")
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
                @Suppress("DEPRECATION")
                val data = intent.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
                if (resultCode != 0 && data != null) {
                    startDubbingWithMediaProjection(resultCode, data)
                } else {
                    DubbingSessionRepository.setConnectionStatus("Error: Capture permission missing")
                    stopAndExit(preserveError = true)
                }
            }
            ACTION_TOGGLE_MUTE -> {
                if (!DubbingSessionRepository.isDubbingRunning.value && captureSource == null) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                DubbingSessionRepository.toggleDubbingMute()
                val nowMuted = DubbingSessionRepository.isDubbingMuted.value
                serviceScope.launch {
                    try {
                        UserPreferencesRepository(applicationContext).updateDubbingMuted(nowMuted)
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed to persist mute toggle from notification", e)
                    }
                }
                updateNotification(buildNotificationSnapshot(isMuted = nowMuted))
            }
            ACTION_CYCLE_SUBTITLE -> {
                if (!DubbingSessionRepository.isDubbingRunning.value && captureSource == null) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                val result = OverlayPolicy.nextSubtitleCycleState(
                    dubbingMode = activeDubbingMode,
                    isSubtitleVisible = DubbingSessionRepository.isSubtitleOverlayVisible.value,
                    showDualSubtitles = DubbingSessionRepository.showDualSubtitles.value
                )
                when (result.nextState) {
                    SubtitleDisplayState.DUAL -> {
                        DubbingSessionRepository.setShowDualSubtitles(true)
                        DubbingSessionRepository.setSubtitleOverlayVisibility(true)
                        if (result.switchModeToHybrid) {
                            activeDubbingMode = UserPreferencesRepository.MODE_HYBRID
                            DubbingSessionRepository.setDubbingMode(UserPreferencesRepository.MODE_HYBRID)
                        }
                        if (Settings.canDrawOverlays(applicationContext) && !OverlayWidgetService.isWidgetActive.value) {
                            try {
                                startService(Intent(applicationContext, OverlayWidgetService::class.java))
                            } catch (e: Exception) {
                                Log.w(TAG, "Failed to start overlay after notification subtitle toggle", e)
                            }
                        }
                        serviceScope.launch {
                            try {
                                val prefs = UserPreferencesRepository(applicationContext)
                                prefs.updateShowDualSubtitles(true)
                                if (result.switchModeToHybrid) {
                                    prefs.updateDubbingMode(UserPreferencesRepository.MODE_HYBRID)
                                }
                            } catch (e: Exception) {
                                Log.w(TAG, "Failed to persist dual subtitle toggle from notification", e)
                            }
                        }
                    }
                    SubtitleDisplayState.SINGLE -> {
                        DubbingSessionRepository.setShowDualSubtitles(false)
                        serviceScope.launch {
                            try {
                                UserPreferencesRepository(applicationContext).updateShowDualSubtitles(false)
                            } catch (e: Exception) {
                                Log.w(TAG, "Failed to persist single subtitle toggle from notification", e)
                            }
                        }
                    }
                    SubtitleDisplayState.OFF -> {
                        DubbingSessionRepository.setSubtitleOverlayVisibility(false)
                    }
                }
                updateNotification(buildNotificationSnapshot())
            }
            ACTION_TOGGLE_SUBTITLE_LOCK -> {
                if (!DubbingSessionRepository.isDubbingRunning.value && captureSource == null) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                DubbingSessionRepository.toggleSubtitleLocked()
                val nowLocked = DubbingSessionRepository.isSubtitleLocked.value
                if (!nowLocked && activeDubbingMode != UserPreferencesRepository.MODE_AUDIO_ONLY) {
                    if (!DubbingSessionRepository.isSubtitleOverlayVisible.value) {
                        DubbingSessionRepository.setSubtitleOverlayVisibility(true)
                    }
                    if (Settings.canDrawOverlays(applicationContext) && !OverlayWidgetService.isWidgetActive.value) {
                        try {
                            startService(Intent(applicationContext, OverlayWidgetService::class.java))
                        } catch (e: Exception) {
                            Log.w(TAG, "Failed to start overlay after subtitle unlock from notification", e)
                        }
                    }
                }
                serviceScope.launch {
                    try {
                        UserPreferencesRepository(applicationContext).updateSubtitleLocked(nowLocked)
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed to persist subtitle lock toggle from notification", e)
                    }
                }
                updateNotification(buildNotificationSnapshot(isSubtitleLocked = nowLocked))
            }
            ACTION_REFRESH_LOCALE -> {
                if (DubbingSessionRepository.isDubbingRunning.value || lastNotificationSnapshot != null) {
                    refreshLocalizedNotification()
                } else {
                    stopSelf()
                }
            }
            ACTION_STOP -> {
                stopAndExit(preserveError = false)
            }
        }
        return START_NOT_STICKY
    }

    private fun startAsForeground(useMediaProjection: Boolean, backendLabel: String) {
        val initialSnapshot = buildNotificationSnapshot(
            status = "Initializing ($backendLabel)...",
            backend = backendLabel
        )
        lastNotificationSnapshot = initialSnapshot
        val notification = createNotification(initialSnapshot)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val serviceType = when {
                useMediaProjection && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                useMediaProjection ->
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                else ->
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            }
            startForeground(NOTIFICATION_ID, notification, serviceType)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun startDubbingWithShizuku() {
        stopDubbingInternal(preserveError = false)
        val source = ShizukuAudioCaptureSource(applicationContext, applicationInfo.uid)
        startDubbingSession(source)
    }

    private fun startDubbingWithMediaProjection(resultCode: Int, data: Intent) {
        stopDubbingInternal(preserveError = false)

        val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = projectionManager.getMediaProjection(resultCode, data)
        if (projection == null) {
            Log.e(TAG, "Failed to get MediaProjection! ResultCode: $resultCode")
            DubbingSessionRepository.setConnectionStatus("Error: Screen capture denied")
            stopAndExit(preserveError = true)
            return
        }

        // CRITICAL FOR ANDROID 14+: Register MediaProjection.Callback before starting capture
        val projectionCallback = object : MediaProjection.Callback() {
            override fun onStop() {
                Log.d(TAG, "MediaProjection stopped by system")
                Handler(Looper.getMainLooper()).post {
                    stopAndExit(preserveError = false)
                }
            }
        }
        projection.registerCallback(projectionCallback, Handler(Looper.getMainLooper()))
        mediaProjection = projection

        val source = AudioCaptureManager().bind(projection, applicationInfo.uid)
        startDubbingSession(source)
    }

    private fun startDubbingSession(source: AudioCaptureSource) {
        captureSource = source
        activeBackendLabel = source.backendName
        DubbingSessionRepository.setDubbingRunning(true)
        DubbingSessionRepository.setSubtitleOverlayVisibility(true)
        DubbingSessionRepository.setActiveCaptureBackend(source.backendName)
        DubbingSessionRepository.setConnectionStatus("Initializing (${source.backendName})...")
        DubbingSessionRepository.clearSubtitle()
        ALADTileService.requestTileRefresh(applicationContext)

        sessionJob?.cancel()
        sessionJob = serviceScope.launch {
            try {
                // Ensure any previous session's async teardown finishes before starting a new AudioPolicy/capture
                try {
                    pendingTeardownFuture?.get(1500, TimeUnit.MILLISECONDS)
                } catch (_: Exception) {}
                if (!isActive || captureSource !== source) return@launch

                val useSoftwareMixer = source.handlesOriginalAudioPassthrough
                if (!useSoftwareMixer) {
                    captureSessionMusicBaseline()
                }
                val repository = UserPreferencesRepository(applicationContext)

                val apiKey = repository.apiKeyFlow.first().trim()
                if (apiKey.isEmpty()) {
                    DubbingSessionRepository.setConnectionStatus("Error: Missing Gemini API Key")
                    Handler(Looper.getMainLooper()).post { stopAndExit(preserveError = true) }
                    return@launch
                }

                val sourceLang = repository.sourceLangFlow.first()
                val targetLang = repository.targetLangFlow.first()
                val targetDialect = repository.targetDialectFlow.first()
                val volumeRatio = repository.volumeRatioFlow.first()
                val isDubbingMuted = repository.isDubbingMutedFlow.first()
                val originalVolume = repository.originalVolumeFlow.first()
                val isOriginalMuted = repository.isOriginalMutedFlow.first()
                val voicePersona = repository.voicePersonaFlow.first()
                val dubbingMode = repository.dubbingModeFlow.first()
                val showDualSubtitles = repository.showDualSubtitlesFlow.first()
                val subtitleLocked = repository.subtitleLockedFlow.first()
                val overlayEnabled = repository.overlayEnabledFlow.first()
                val customWsUrl = repository.wsUrlFlow.first()
                val modelName = repository.modelNameFlow.first()
                val customPrompt = repository.customPromptFlow.first()

                activeDubbingMode = dubbingMode
                DubbingSessionRepository.setDubbingMode(dubbingMode)
                DubbingSessionRepository.setDubbingVolume(volumeRatio)
                DubbingSessionRepository.setDubbingMuted(isDubbingMuted)
                DubbingSessionRepository.setOriginalVolumeRatio(originalVolume)
                DubbingSessionRepository.setOriginalMuted(isOriginalMuted)
                DubbingSessionRepository.setShowDualSubtitles(showDualSubtitles)
                DubbingSessionRepository.setSubtitleLocked(subtitleLocked)

                val needsOverlayService = OverlayWidgetService.shouldKeepServiceAlive(
                    controllerEnabled = overlayEnabled,
                    isDubbingRunning = true,
                    dubbingMode = dubbingMode,
                    isSubtitleOverlayVisible = DubbingSessionRepository.isSubtitleOverlayVisible.value
                )
                if (needsOverlayService && Settings.canDrawOverlays(applicationContext)) {
                    Handler(Looper.getMainLooper()).post {
                        if (!DubbingSessionRepository.isDubbingRunning.value) return@post
                        try {
                            startService(Intent(applicationContext, OverlayWidgetService::class.java))
                        } catch (e: Exception) {
                            Log.w(TAG, "Failed to start overlay for session subtitles/controller", e)
                        }
                    }
                }

                val client = OkHttpClient.Builder()
                    .pingInterval(15, TimeUnit.SECONDS)
                    .retryOnConnectionFailure(true)
                    .build()
                okHttpClient = client

                val wsManager = ALADWebSocketManager(client)
                webSocketManager = wsManager

                fun ensureAudioPlayerState(mode: String) {
                    wsManager.shouldDecodeAudio = (mode != UserPreferencesRepository.MODE_SUBTITLE_ONLY)
                    if (mode == UserPreferencesRepository.MODE_SUBTITLE_ONLY) {
                        audioPlayerManager?.stop()
                        audioPlayerManager = null
                    } else if (audioPlayerManager == null) {
                        val player = AudioPlayerManager(
                            context = applicationContext,
                            useMediaUsage = useSoftwareMixer
                        )
                        player.start()
                        player.setDubbingAudio(
                            DubbingSessionRepository.dubbingVolume.value,
                            DubbingSessionRepository.isDubbingMuted.value
                        )
                        audioPlayerManager = player
                    }
                }

                ensureAudioPlayerState(dubbingMode)
                if (useSoftwareMixer) {
                    source.setOriginalAudioVolume(originalVolume, isOriginalMuted)
                } else {
                    applyOriginalMediaVolume(originalVolume, isOriginalMuted)
                }

                wsManager.onStatusChanged = { status ->
                    DubbingSessionRepository.setConnectionStatus(status)
                }
                wsManager.onTextMessageReceived = { textDelta ->
                    DubbingSessionRepository.appendSubtitleText(textDelta)
                }
                wsManager.onSourceTextReceived = { sourceChunk ->
                    DubbingSessionRepository.appendSourceSubtitleText(sourceChunk)
                }
                wsManager.onTurnComplete = {
                    DubbingSessionRepository.onTurnComplete()
                }
                wsManager.onInterrupted = {
                    audioPlayerManager?.flush()
                }
                wsManager.onFatalError = { errMsg ->
                    if (webSocketManager === wsManager) {
                        Log.e(TAG, "Fatal WebSocket error; stopping session: $errMsg")
                        DubbingSessionRepository.setConnectionStatus(errMsg)
                        Handler(Looper.getMainLooper()).post {
                            if (webSocketManager === wsManager || captureSource === source) {
                                stopAndExit(preserveError = true)
                            }
                        }
                    }
                }

                activeDubbingMode = dubbingMode
                DubbingSessionRepository.setDubbingMode(dubbingMode)

                wsManager.onBinaryMessageReceived = { audioChunk ->
                    if (activeDubbingMode != UserPreferencesRepository.MODE_SUBTITLE_ONLY) {
                        audioPlayerManager?.playAudioData(audioChunk)
                    }
                }

                val initialConfig = ConnectionConfig(
                    apiKey = apiKey,
                    sourceLang = sourceLang,
                    targetLang = targetLang,
                    targetDialect = targetDialect,
                    voicePersona = voicePersona,
                    customWsUrl = customWsUrl,
                    modelName = modelName,
                    customPrompt = customPrompt
                )

                if (!isActive || captureSource !== source) return@launch

                wsManager.connect(
                    apiKey = initialConfig.apiKey,
                    sourceLang = initialConfig.sourceLang,
                    targetLang = initialConfig.targetLang,
                    voicePersona = initialConfig.voicePersona,
                    dubbingMode = dubbingMode,
                    targetDialect = initialConfig.targetDialect,
                    customWsUrl = initialConfig.customWsUrl,
                    modelName = initialConfig.modelName,
                    customPrompt = initialConfig.customPrompt
                )

                registerNetworkRecoveryCallback(wsManager)

                // Reactive observation for live mixer, mode switching, and session config updates
                settingsObservationJob?.cancel()
                settingsObservationJob = serviceScope.launch {
                    launch {
                        combine(
                            DubbingSessionRepository.dubbingVolume,
                            DubbingSessionRepository.isDubbingMuted
                        ) { vol, muted -> Pair(vol, muted) }.collect { (vol, muted) ->
                            audioPlayerManager?.setDubbingAudio(vol, muted)
                        }
                    }

                    launch {
                        combine(
                            DubbingSessionRepository.originalVolumeRatio,
                            DubbingSessionRepository.isOriginalMuted
                        ) { ratio, muted -> Pair(ratio, muted) }
                            .distinctUntilChanged()
                            .conflate()
                            .collect { (ratio, muted) ->
                                if (useSoftwareMixer) {
                                    source.setOriginalAudioVolume(ratio, muted)
                                } else {
                                    applyOriginalMediaVolume(ratio, muted)
                                    delay(40L)
                                }
                            }
                    }

                    // Lazy init/teardown AudioPlayerManager and ensure floating subtitles overlay when switching modes
                    launch {
                        repository.dubbingModeFlow.collect { newMode ->
                            val previousMode = activeDubbingMode
                            activeDubbingMode = newMode
                            DubbingSessionRepository.setDubbingMode(newMode)
                            ensureAudioPlayerState(newMode)
                            if (newMode != UserPreferencesRepository.MODE_AUDIO_ONLY &&
                                DubbingSessionRepository.isDubbingRunning.value
                            ) {
                                if (previousMode == UserPreferencesRepository.MODE_AUDIO_ONLY) {
                                    DubbingSessionRepository.setSubtitleOverlayVisibility(true)
                                }
                                if (DubbingSessionRepository.isSubtitleOverlayVisible.value &&
                                    Settings.canDrawOverlays(applicationContext)
                                ) {
                                    Handler(Looper.getMainLooper()).post {
                                        if (DubbingSessionRepository.isDubbingRunning.value &&
                                            DubbingSessionRepository.dubbingMode.value != UserPreferencesRepository.MODE_AUDIO_ONLY
                                        ) {
                                            try {
                                                startService(Intent(applicationContext, OverlayWidgetService::class.java))
                                            } catch (e: Exception) {
                                                Log.w(TAG, "Failed to start overlay for subtitles after mode switch", e)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Keep foreground notification synced on discrete state changes only (never audio amplitude/subtitles)
                    launch {
                        val coreStatusFlow = combine(
                            DubbingSessionRepository.connectionStatus,
                            DubbingSessionRepository.isDubbingMuted,
                            DubbingSessionRepository.dubbingMode,
                            DubbingSessionRepository.activeCaptureBackend
                        ) { status, isMuted, mode, backend ->
                            listOf(status, isMuted, mode, backend.ifBlank { activeBackendLabel })
                        }
                        val subtitleStateFlow = combine(
                            DubbingSessionRepository.isSubtitleOverlayVisible,
                            DubbingSessionRepository.showDualSubtitles,
                            DubbingSessionRepository.isSubtitleLocked
                        ) { isSubVisible, showDual, isLocked ->
                            Triple(isSubVisible, showDual, isLocked)
                        }
                        combine(coreStatusFlow, subtitleStateFlow) { core, sub ->
                            NotificationSnapshot(
                                status = core[0] as String,
                                isMuted = core[1] as Boolean,
                                mode = core[2] as String,
                                backend = core[3] as String,
                                isSubtitleVisible = sub.first,
                                showDualSubtitles = sub.second,
                                isSubtitleLocked = sub.third
                            )
                        }.distinctUntilChanged().collect { snapshot ->
                            if (DubbingSessionRepository.isDubbingRunning.value) {
                                updateNotification(snapshot)
                            }
                        }
                    }

                    // Reconnect WebSocket when language, dialect, voice persona, model, endpoint, or prompt changes
                    launch {
                        var activeConfig = initialConfig
                        val coreConfigFlow = combine(
                            repository.apiKeyFlow,
                            repository.sourceLangFlow,
                            repository.targetLangFlow,
                            repository.targetDialectFlow,
                            repository.voicePersonaFlow
                        ) { key, src, tgt, dialect, voice ->
                            listOf(key.trim(), src, tgt, dialect, voice)
                        }
                        val advancedConfigFlow = combine(
                            repository.wsUrlFlow,
                            repository.modelNameFlow,
                            repository.customPromptFlow
                        ) { wsUrl, model, prompt ->
                            Triple(wsUrl, model, prompt)
                        }

                        combine(coreConfigFlow, advancedConfigFlow) { core, adv ->
                            ConnectionConfig(
                                apiKey = core[0],
                                sourceLang = core[1],
                                targetLang = core[2],
                                targetDialect = core[3],
                                voicePersona = core[4],
                                customWsUrl = adv.first,
                                modelName = adv.second,
                                customPrompt = adv.third
                            )
                        }.collect { newConfig ->
                            if (newConfig != activeConfig && newConfig.apiKey.isNotEmpty()) {
                                if (webSocketManager !== wsManager) return@collect
                                activeConfig = newConfig
                                audioPlayerManager?.flush()
                                wsManager.disconnect(notifyStatus = false)
                                wsManager.connect(
                                    apiKey = newConfig.apiKey,
                                    sourceLang = newConfig.sourceLang,
                                    targetLang = newConfig.targetLang,
                                    voicePersona = newConfig.voicePersona,
                                    dubbingMode = activeDubbingMode,
                                    targetDialect = newConfig.targetDialect,
                                    customWsUrl = newConfig.customWsUrl,
                                    modelName = newConfig.modelName,
                                    customPrompt = newConfig.customPrompt
                                )
                            }
                        }
                    }
                }

                if (!isActive || captureSource !== source) return@launch

                // Conservative digital-silence gating: after 3s of pure digital zero (paused video),
                // drop upload rate from 25Hz to 0.5Hz keepalive (~98% bandwidth/radio savings) without
                // ever clipping quiet speech or breaking Gemini server-side turnComplete VAD.
                var consecutiveSilentChunks = 0
                val silenceTailChunks = 75       // 75 * 40ms = 3.0s full trailing silence for server VAD
                val keepaliveIntervalChunks = 50 // 50 * 40ms = 2.0s keepalive interval during pause

                source.start(
                    onAudioData = { pcmData ->
                        val isSilent = AudioUtils.isDigitalSilence(pcmData)
                        if (isSilent) {
                            consecutiveSilentChunks++
                            val shouldSend = consecutiveSilentChunks <= silenceTailChunks ||
                                ((consecutiveSilentChunks - silenceTailChunks) % keepaliveIntervalChunks == 0)
                            if (shouldSend) {
                                webSocketManager?.sendAudioData(pcmData)
                            }
                            if (DubbingSessionRepository.isAmplitudeObserved &&
                                DubbingSessionRepository.audioAmplitude.value > 0.002f
                            ) {
                                val decayed = AudioUtils.smoothAmplitude(
                                    DubbingSessionRepository.audioAmplitude.value,
                                    0f,
                                    alpha = 0.5f
                                )
                                DubbingSessionRepository.setAudioAmplitude(if (decayed < 0.002f) 0f else decayed)
                            }
                        } else {
                            consecutiveSilentChunks = 0
                            webSocketManager?.sendAudioData(pcmData)
                            if (DubbingSessionRepository.isAmplitudeObserved) {
                                val currentAmp = DubbingSessionRepository.audioAmplitude.value
                                val newAmp = AudioUtils.processPcmAmplitude(pcmData, currentAmp)
                                DubbingSessionRepository.setAudioAmplitude(newAmp)
                            }
                        }
                    },
                    onError = { errMsg ->
                        if (captureSource === source) {
                            Log.e(TAG, "Capture error (${source.backendName}): $errMsg")
                            DubbingSessionRepository.setConnectionStatus("Error: $errMsg")
                            Handler(Looper.getMainLooper()).post {
                                if (captureSource === source) {
                                    stopAndExit(preserveError = true)
                                }
                            }
                        }
                    }
                )
            } catch (e: Exception) {
                if (captureSource === source) {
                    Log.e(TAG, "Error during dubbing session startup", e)
                    DubbingSessionRepository.setConnectionStatus("Error: ${e.message}")
                    Handler(Looper.getMainLooper()).post {
                        if (captureSource === source) {
                            stopAndExit(preserveError = true)
                        }
                    }
                }
            }
        }
    }

    private fun registerNetworkRecoveryCallback(wsManager: ALADWebSocketManager) {
        unregisterNetworkRecoveryCallback()
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            var initialized = false
            var currentNetwork: Network? = null
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    if (!initialized) {
                        initialized = true
                        currentNetwork = network
                        return
                    }
                    val switched = currentNetwork != null && currentNetwork != network
                    currentNetwork = network
                    if (webSocketManager === wsManager) {
                        wsManager.onNetworkAvailable(networkSwitched = switched)
                    }
                }

                override fun onLost(network: Network) {
                    if (currentNetwork == network) {
                        currentNetwork = null
                    }
                }
            }
            cm.registerDefaultNetworkCallback(callback)
            networkCallback = callback
        } catch (e: Exception) {
            Log.w(TAG, "Failed to register network recovery callback", e)
        }
    }

    private fun unregisterNetworkRecoveryCallback() {
        val cb = networkCallback ?: return
        networkCallback = null
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            cm?.unregisterNetworkCallback(cb)
        } catch (_: Exception) {}
    }

    private fun stopAndExit(preserveError: Boolean) {
        stopDubbingInternal(preserveError)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun stopDubbingInternal(preserveError: Boolean) {
        sessionJob?.cancel()
        sessionJob = null

        settingsObservationJob?.cancel()
        settingsObservationJob = null
        unregisterNetworkRecoveryCallback()

        // Snapshot and clear active references synchronously so UI & state reset in <1ms (ANR-free)
        val oldSource = captureSource
        captureSource = null
        val oldPlayer = audioPlayerManager
        audioPlayerManager = null
        val oldWs = webSocketManager
        webSocketManager = null
        val oldClient = okHttpClient
        okHttpClient = null
        val oldProjection = mediaProjection
        mediaProjection = null
        lastNotificationSnapshot = null

        restoreSessionMusicBaseline()
        DubbingSessionRepository.resetSession(preserveError = preserveError)
        ALADTileService.requestTileRefresh(applicationContext)

        if (oldSource != null || oldPlayer != null || oldWs != null || oldClient != null || oldProjection != null) {
            pendingTeardownFuture = teardownExecutor.submit {
                try { oldSource?.stop() } catch (e: Exception) { Log.w(TAG, "Error stopping captureSource", e) }
                try { oldPlayer?.stop() } catch (e: Exception) { Log.w(TAG, "Error stopping audioPlayer", e) }
                try { oldWs?.destroy() } catch (e: Exception) { Log.w(TAG, "Error destroying wsManager", e) }
                try {
                    oldClient?.dispatcher?.executorService?.shutdown()
                    oldClient?.connectionPool?.evictAll()
                } catch (_: Exception) {}
                try { oldProjection?.stop() } catch (e: Exception) { Log.w(TAG, "Error stopping MediaProjection", e) }
            }
        }
    }

    private fun captureSessionMusicBaseline() {
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            sessionMaxMusicVolume = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val currentVol = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            sessionInitialMusicVolume = if (currentVol > 0) {
                currentVol
            } else {
                (sessionMaxMusicVolume * 0.5f).toInt().coerceAtLeast(1)
            }
            lastAppliedMusicVolume = currentVol
            Log.d(TAG, "Captured STREAM_MUSIC baseline: $sessionInitialMusicVolume / $sessionMaxMusicVolume")
        } catch (e: Exception) {
            Log.w(TAG, "Failed to capture STREAM_MUSIC baseline", e)
        }
    }

    private fun applyOriginalMediaVolume(ratio: Float, isMuted: Boolean) {
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            if (sessionInitialMusicVolume <= 0) {
                captureSessionMusicBaseline()
            }
            val currentSysVol = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            // If the user adjusted hardware volume buttons externally, apply an additive delta to the
            // baseline (never divide by small ratios, which would explode baseline on stop/restore).
            if (lastAppliedMusicVolume >= 0 && currentSysVol != lastAppliedMusicVolume) {
                val delta = currentSysVol - lastAppliedMusicVolume
                val updatedBaseline = (sessionInitialMusicVolume + delta)
                    .coerceIn(1, sessionMaxMusicVolume)
                Log.d(TAG, "Hardware volume changed externally ($lastAppliedMusicVolume -> $currentSysVol); shifted baseline $sessionInitialMusicVolume -> $updatedBaseline")
                sessionInitialMusicVolume = updatedBaseline
            }

            val clampedRatio = ratio.coerceIn(0f, 1f)
            val targetVol = if (isMuted || clampedRatio <= 0.005f) {
                0
            } else {
                // Mild perceptual curve (ratio^0.65) prevents 25%-35% slider positions from
                // dropping into the -60dB near-silent zone on OEM 160-step log volume scales.
                val mapped = clampedRatio.toDouble().pow(0.65).toFloat()
                (sessionInitialMusicVolume * mapped).toInt().coerceIn(1, sessionMaxMusicVolume)
            }
            if (targetVol != currentSysVol) {
                am.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)
                Log.d(TAG, "Applied STREAM_MUSIC: $currentSysVol -> $targetVol (ratio=$clampedRatio muted=$isMuted base=$sessionInitialMusicVolume)")
            }
            lastAppliedMusicVolume = targetVol
        } catch (e: Exception) {
            Log.w(TAG, "Error adjusting STREAM_MUSIC volume", e)
        }
    }

    private fun restoreSessionMusicBaseline() {
        if (sessionInitialMusicVolume < 0) return
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val currentSysVol = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            // Only restore if we were the ones holding ducked volume (avoid fighting manual hardware volume changes if already restored)
            if (currentSysVol != sessionInitialMusicVolume) {
                am.setStreamVolume(AudioManager.STREAM_MUSIC, sessionInitialMusicVolume, 0)
                Log.d(TAG, "Restored STREAM_MUSIC baseline: $currentSysVol -> $sessionInitialMusicVolume")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to restore STREAM_MUSIC baseline", e)
        } finally {
            sessionInitialMusicVolume = -1
            lastAppliedMusicVolume = -1
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        if (DubbingSessionRepository.isDubbingRunning.value || captureSource != null) {
            stopDubbingInternal(preserveError = false)
        }
        serviceScope.cancel()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val locCtx = AppLocaleManager.localizedContext(this)
            val name = locCtx.getString(R.string.notif_channel_name)
            val descriptionText = locCtx.getString(R.string.notif_channel_desc)
            // Use silent IMPORTANCE_DEFAULT so ColorOS/HyperOS/OriginOS do not fold live controls
            // into "Unimportant notifications" while keeping zero sound/vibration/heads-up banner.
            val channel = NotificationChannel(CHANNEL_ID, name, NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = descriptionText
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
            val notificationManager =
                getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            try {
                notificationManager.deleteNotificationChannel(LEGACY_CHANNEL_ID)
            } catch (_: Exception) {}
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun refreshLocalizedNotification() {
        createNotificationChannel()
        val snapshot = lastNotificationSnapshot ?: return
        try {
            val notificationManager =
                getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.notify(NOTIFICATION_ID, createNotification(snapshot))
        } catch (e: Exception) {
            Log.w(TAG, "Failed to refresh localized notification", e)
        }
    }

    private fun updateNotification(snapshot: NotificationSnapshot) {
        if (snapshot == lastNotificationSnapshot) return
        lastNotificationSnapshot = snapshot
        try {
            val notificationManager =
                getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.notify(NOTIFICATION_ID, createNotification(snapshot))
        } catch (e: Exception) {
            Log.w(TAG, "Failed to refresh foreground notification", e)
        }
    }

    private fun formatNotificationText(locCtx: Context, snapshot: NotificationSnapshot): String {
        val status = snapshot.status
        val backend = snapshot.backend
        return when {
            status.startsWith("Error:", ignoreCase = true) -> status
            status.contains("Reconnect", ignoreCase = true) ->
                locCtx.getString(R.string.notif_status_reconnecting)
            status.startsWith("Initializing", ignoreCase = true) ->
                locCtx.getString(R.string.notif_status_initializing, backend)
            snapshot.mode == UserPreferencesRepository.MODE_SUBTITLE_ONLY ->
                locCtx.getString(R.string.notif_status_subtitle_only, backend)
            snapshot.isMuted ->
                locCtx.getString(R.string.notif_status_connected_muted, backend)
            else ->
                locCtx.getString(R.string.notif_status_connected, backend)
        }
    }

    private fun createNotification(snapshot: NotificationSnapshot): Notification {
        val locCtx = AppLocaleManager.localizedContext(this)
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopIntent = Intent(this, AudioDubbingForegroundService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this, 1, stopIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(locCtx.getString(R.string.notif_title))
            .setContentText(formatNotificationText(locCtx, snapshot))
            .setSmallIcon(R.drawable.ic_stat_alad)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pendingIntent)
            .setOngoing(true)

        val cycleSubIntent = Intent(this, AudioDubbingForegroundService::class.java).apply {
            action = ACTION_CYCLE_SUBTITLE
        }
        val cycleSubPendingIntent = PendingIntent.getService(
            this, 3, cycleSubIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val subtitleState = OverlayPolicy.currentSubtitleDisplayState(
            dubbingMode = snapshot.mode,
            isSubtitleVisible = snapshot.isSubtitleVisible,
            showDualSubtitles = snapshot.showDualSubtitles
        )
        val subActionLabel = locCtx.getString(
            when (subtitleState) {
                SubtitleDisplayState.DUAL -> R.string.notif_action_sub_dual
                SubtitleDisplayState.SINGLE -> R.string.notif_action_sub_single
                SubtitleDisplayState.OFF -> R.string.notif_action_sub_off
            }
        )

        if (snapshot.mode != UserPreferencesRepository.MODE_SUBTITLE_ONLY) {
            val toggleMuteIntent = Intent(this, AudioDubbingForegroundService::class.java).apply {
                action = ACTION_TOGGLE_MUTE
            }
            val toggleMutePendingIntent = PendingIntent.getService(
                this, 2, toggleMuteIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val muteIcon = if (snapshot.isMuted) {
                android.R.drawable.ic_lock_silent_mode_off
            } else {
                android.R.drawable.ic_lock_silent_mode
            }
            val muteLabel = locCtx.getString(
                if (snapshot.isMuted) R.string.notif_action_unmute else R.string.notif_action_mute
            )
            builder.addAction(muteIcon, muteLabel, toggleMutePendingIntent)
            builder.addAction(android.R.drawable.ic_menu_view, subActionLabel, cycleSubPendingIntent)
        } else {
            val toggleLockIntent = Intent(this, AudioDubbingForegroundService::class.java).apply {
                action = ACTION_TOGGLE_SUBTITLE_LOCK
            }
            val toggleLockPendingIntent = PendingIntent.getService(
                this, 4, toggleLockIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val lockIcon = if (snapshot.isSubtitleLocked) {
                android.R.drawable.ic_menu_crop
            } else {
                android.R.drawable.ic_lock_lock
            }
            val lockLabel = locCtx.getString(
                if (snapshot.isSubtitleLocked) R.string.notif_action_sub_unlock else R.string.notif_action_sub_lock
            )
            builder.addAction(android.R.drawable.ic_menu_view, subActionLabel, cycleSubPendingIntent)
            builder.addAction(lockIcon, lockLabel, toggleLockPendingIntent)
        }

        builder.addAction(
            android.R.drawable.ic_menu_close_clear_cancel,
            locCtx.getString(R.string.notif_action_disconnect),
            stopPendingIntent
        )

        return builder.build()
    }
}
