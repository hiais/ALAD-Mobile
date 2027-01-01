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
import com.alad.app.core.audio.MediaProjectionVolumePolicy
import com.alad.app.core.audio.shizuku.ShizukuAudioCaptureSource
import com.alad.app.core.locale.AppLocaleManager
import com.alad.app.core.network.ALADWebSocketManager
import com.alad.app.data.repository.DubbingSessionRepository
import com.alad.app.data.repository.UserPreferencesRepository
import com.alad.app.presentation.main.supportedLanguagesByCode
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
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

class AudioDubbingForegroundService : Service() {

    companion object {
        private const val LEGACY_CHANNEL_ID = "alad_dubbing_channel"
        private const val CHANNEL_ID = "alad_dubbing_controls_v2"
        private const val NOTIFICATION_ID = 101

        const val ACTION_START = "ACTION_START"
        const val ACTION_START_SHIZUKU = "ACTION_START_SHIZUKU"
        const val ACTION_REFRESH_LOCALE = "ACTION_REFRESH_LOCALE"
        const val ACTION_STOP = "ACTION_STOP"
        const val EXTRA_RESULT_CODE = "EXTRA_RESULT_CODE"
        const val EXTRA_RESULT_DATA = "EXTRA_RESULT_DATA"
        const val EXTRA_AUTO_START_OVERLAY = "EXTRA_AUTO_START_OVERLAY"
        private const val TAG = "DubbingService"
        private const val VOLUME_GUARD_PREFS = "alad_volume_guard"
        private const val KEY_PENDING_RESTORE_VOLUME = "pending_restore_music_vol"

        /**
         * Restores STREAM_MUSIC if a previous MediaProjection session was killed before onDestroy().
         */
        fun restoreOrphanedMusicVolume(context: Context) {
            if (DubbingSessionRepository.isDubbingRunning.value) return
            try {
                val prefs = context.applicationContext.getSharedPreferences(VOLUME_GUARD_PREFS, Context.MODE_PRIVATE)
                val saved = prefs.getInt(KEY_PENDING_RESTORE_VOLUME, -1)
                if (saved < 0) return
                val am = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                val target = saved.coerceIn(0, maxVol)
                am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
                prefs.edit().remove(KEY_PENDING_RESTORE_VOLUME).apply()
                Log.i(TAG, "Recovered orphaned STREAM_MUSIC volume -> $target")
            } catch (e: Exception) {
                Log.w(TAG, "Failed to recover orphaned STREAM_MUSIC volume", e)
            }
        }

        val isRunning: StateFlow<Boolean> get() = DubbingSessionRepository.isDubbingRunning
        val audioAmplitude: StateFlow<Float> get() = DubbingSessionRepository.audioAmplitude

        internal fun resolveNotificationLanguageLabel(langCode: String, uiLocale: Locale): String {
            val normalized = langCode.trim()
            if (normalized.isEmpty()) return ""
            val lower = normalized.lowercase(Locale.ROOT)
            val canonicalTag = when (lower) {
                "iw" -> "he"
                "jw" -> "jv"
                else -> normalized
            }
            val display = Locale.forLanguageTag(canonicalTag).getDisplayLanguage(uiLocale).trim()
            if (display.isNotEmpty() &&
                !display.equals(canonicalTag, ignoreCase = true) &&
                !display.equals(normalized, ignoreCase = true)
            ) {
                return display.replaceFirstChar { ch ->
                    if (ch.isLowerCase()) ch.titlecase(uiLocale) else ch.toString()
                }
            }
            val fallback = supportedLanguagesByCode[lower]
                ?: supportedLanguagesByCode[lower.substringBefore('-')]
            if (fallback != null) {
                return fallback.substringAfter(' ', fallback).trim()
            }
            return normalized.uppercase(Locale.ROOT)
        }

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
    private var mediaProjectionCallback: MediaProjection.Callback? = null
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
    private var activeTargetLang: String = "zh"
    @Volatile
    private var lastNotificationSnapshot: NotificationSnapshot? = null

    private data class NotificationSnapshot(
        val status: String,
        val targetLang: String,
        val mode: String,
        val isMuted: Boolean
    )

    private fun buildNotificationSnapshot(
        status: String = DubbingSessionRepository.connectionStatus.value,
        targetLang: String = activeTargetLang,
        mode: String = activeDubbingMode,
        isMuted: Boolean = DubbingSessionRepository.isDubbingMuted.value
    ): NotificationSnapshot = NotificationSnapshot(
        status = status,
        targetLang = targetLang,
        mode = mode,
        isMuted = isMuted
    )

    // Thread-safe session-scoped STREAM_MUSIC baseline/ducking policy (MediaProjection fallback only).
    // Decoupled from AudioPlayerManager lifecycle so switching HYBRID <-> SUBTITLE_ONLY never blasts volume.
    private val musicVolumePolicy = MediaProjectionVolumePolicy()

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
        restoreOrphanedMusicVolume(this)
        createNotificationChannel()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refreshLocalizedNotification()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_SHIZUKU -> {
                startAsForeground(useMediaProjection = false)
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
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
                @Suppress("DEPRECATION")
                val data = intent.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
                if (resultCode != 0 && data != null) {
                    val promoted = try {
                        startAsForeground(useMediaProjection = true)
                        true
                    } catch (e: SecurityException) {
                        Log.e(TAG, "MediaProjection FGS promotion denied", e)
                        startAsForeground(useMediaProjection = false)
                        false
                    }
                    if (promoted) {
                        startDubbingWithMediaProjection(resultCode, data)
                    } else {
                        DubbingSessionRepository.setConnectionStatus("Error: Screen capture permission expired")
                        stopAndExit(preserveError = true)
                    }
                } else {
                    startAsForeground(useMediaProjection = false)
                    DubbingSessionRepository.setConnectionStatus("Error: Capture permission missing")
                    stopAndExit(preserveError = true)
                }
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

    private fun startAsForeground(useMediaProjection: Boolean) {
        val initialSnapshot = buildNotificationSnapshot(status = "Initializing...")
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

        // CRITICAL FOR ANDROID 14+: Register MediaProjection.Callback before starting capture.
        // Guard against stale callbacks from a previously stopped projection killing a newer session.
        val projectionCallback = object : MediaProjection.Callback() {
            override fun onStop() {
                if (mediaProjection !== projection) return
                Log.d(TAG, "MediaProjection stopped by system")
                Handler(Looper.getMainLooper()).post {
                    if (mediaProjection === projection) {
                        stopAndExit(preserveError = false)
                    }
                }
            }
        }
        projection.registerCallback(projectionCallback, Handler(Looper.getMainLooper()))
        mediaProjection = projection
        mediaProjectionCallback = projectionCallback

        val source = AudioCaptureManager().bind(projection, applicationInfo.uid)
        startDubbingSession(source)
    }

    private fun startDubbingSession(source: AudioCaptureSource) {
        captureSource = source
        lastNotificationSnapshot = buildNotificationSnapshot(status = "Initializing...")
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
                val overlayEnabled = repository.overlayEnabledFlow.first()
                val customWsUrl = repository.wsUrlFlow.first()
                val modelName = repository.modelNameFlow.first()
                val customPrompt = repository.customPromptFlow.first()

                activeDubbingMode = dubbingMode
                activeTargetLang = targetLang
                DubbingSessionRepository.setDubbingMode(dubbingMode)
                DubbingSessionRepository.setDubbingVolume(volumeRatio)
                DubbingSessionRepository.setDubbingMuted(isDubbingMuted)
                DubbingSessionRepository.setOriginalVolumeRatio(originalVolume)
                DubbingSessionRepository.setOriginalMuted(isOriginalMuted)
                DubbingSessionRepository.setShowDualSubtitles(showDualSubtitles)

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
                        combine(
                            DubbingSessionRepository.connectionStatus,
                            repository.targetLangFlow,
                            DubbingSessionRepository.dubbingMode,
                            DubbingSessionRepository.isDubbingMuted
                        ) { status, targetLang, mode, isMuted ->
                            activeTargetLang = targetLang
                            NotificationSnapshot(
                                status = status,
                                targetLang = targetLang,
                                mode = mode,
                                isMuted = isMuted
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
        val oldProjectionCallback = mediaProjectionCallback
        mediaProjectionCallback = null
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
                try {
                    if (oldProjection != null && oldProjectionCallback != null) {
                        oldProjection.unregisterCallback(oldProjectionCallback)
                    }
                } catch (_: Exception) {}
                try { oldProjection?.stop() } catch (e: Exception) { Log.w(TAG, "Error stopping MediaProjection", e) }
            }
        }
    }

    private fun captureSessionMusicBaseline() {
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val currentVol = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            val (restoreVol, safeMax) = musicVolumePolicy.captureBaseline(currentVol, maxVol)
            Log.d(TAG, "Captured STREAM_MUSIC baseline: $restoreVol / $safeMax")
        } catch (e: Exception) {
            Log.w(TAG, "Failed to capture STREAM_MUSIC baseline", e)
        }
    }

    private fun applyOriginalMediaVolume(ratio: Float, isMuted: Boolean) {
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val currentSysVol = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            val targetVol = musicVolumePolicy.computeTargetVolume(
                currentSysVol = currentSysVol,
                maxSysVol = maxVol,
                ratio = ratio,
                isMuted = isMuted
            )
            if (targetVol != null) {
                am.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)
                val actualAfter = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                musicVolumePolicy.recordAppliedVolume(actualAfter, currentSysVol)
                persistPendingRestoreVolume(musicVolumePolicy.pendingRestoreVolume())
                Log.d(TAG, "Applied STREAM_MUSIC: $currentSysVol -> $targetVol (actual=$actualAfter ratio=${ratio.coerceIn(0f, 1f)} muted=$isMuted)")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error adjusting STREAM_MUSIC volume", e)
        }
    }

    private fun restoreSessionMusicBaseline() {
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val currentSysVol = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            val restoreVol = musicVolumePolicy.computeRestoreVolumeAndReset(currentSysVol)
            if (restoreVol != null) {
                am.setStreamVolume(AudioManager.STREAM_MUSIC, restoreVol, 0)
                Log.d(TAG, "Restored STREAM_MUSIC baseline: $currentSysVol -> $restoreVol")
            }
            persistPendingRestoreVolume(null)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to restore STREAM_MUSIC baseline", e)
        }
    }

    private fun persistPendingRestoreVolume(volume: Int?) {
        try {
            val editor = getSharedPreferences(VOLUME_GUARD_PREFS, Context.MODE_PRIVATE).edit()
            if (volume != null && volume >= 0) {
                editor.putInt(KEY_PENDING_RESTORE_VOLUME, volume)
            } else {
                editor.remove(KEY_PENDING_RESTORE_VOLUME)
            }
            editor.apply()
        } catch (_: Exception) {}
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
        return when {
            status.startsWith("Error:", ignoreCase = true) -> status
            status.contains("Reconnect", ignoreCase = true) ->
                locCtx.getString(R.string.notif_status_reconnecting)
            status.startsWith("Initializing", ignoreCase = true) ->
                locCtx.getString(R.string.notif_status_initializing)
            else -> {
                val locales = locCtx.resources.configuration.locales
                val uiLocale = if (!locales.isEmpty) locales[0] else Locale.getDefault()
                val langLabel = resolveNotificationLanguageLabel(snapshot.targetLang, uiLocale)
                val modeLabel = locCtx.getString(
                    when (snapshot.mode) {
                        UserPreferencesRepository.MODE_AUDIO_ONLY -> R.string.mode_audio_only
                        UserPreferencesRepository.MODE_SUBTITLE_ONLY -> R.string.mode_subtitle_only
                        else -> R.string.mode_hybrid
                    }
                )
                val isEffectivelyMuted = snapshot.isMuted &&
                    snapshot.mode != UserPreferencesRepository.MODE_SUBTITLE_ONLY
                when {
                    langLabel.isEmpty() && isEffectivelyMuted ->
                        "$modeLabel · ${locCtx.getString(R.string.muted_label)}"
                    langLabel.isEmpty() -> modeLabel
                    isEffectivelyMuted ->
                        locCtx.getString(R.string.notif_status_connected_muted, langLabel, modeLabel)
                    else ->
                        locCtx.getString(R.string.notif_status_connected, langLabel, modeLabel)
                }
            }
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

        return NotificationCompat.Builder(this, CHANNEL_ID)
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
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                locCtx.getString(R.string.notif_action_disconnect),
                stopPendingIntent
            )
            .build()
    }
}
