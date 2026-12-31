package com.alad.app.core.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import com.alad.app.MainActivity
import com.alad.app.core.audio.AudioCaptureManager
import com.alad.app.core.audio.AudioCaptureSource
import com.alad.app.core.audio.AudioPlayerManager
import com.alad.app.core.audio.AudioUtils
import com.alad.app.core.audio.shizuku.ShizukuAudioCaptureSource
import com.alad.app.core.network.ALADWebSocketManager
import com.alad.app.data.repository.DubbingSessionRepository
import com.alad.app.data.repository.UserPreferencesRepository
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class AudioDubbingForegroundService : Service() {

    companion object {
        private const val CHANNEL_ID = "alad_dubbing_channel"
        private const val NOTIFICATION_ID = 101

        const val ACTION_START = "ACTION_START"
        const val ACTION_START_SHIZUKU = "ACTION_START_SHIZUKU"
        const val ACTION_STOP = "ACTION_STOP"
        const val EXTRA_RESULT_CODE = "EXTRA_RESULT_CODE"
        const val EXTRA_RESULT_DATA = "EXTRA_RESULT_DATA"
        private const val TAG = "DubbingService"

        val isRunning: StateFlow<Boolean> get() = DubbingSessionRepository.isDubbingRunning
        val audioAmplitude: StateFlow<Float> get() = DubbingSessionRepository.audioAmplitude
    }

    private val coroutineExceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Log.e(TAG, "Unhandled exception in serviceScope", throwable)
    }

    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob() + coroutineExceptionHandler)

    private var mediaProjection: MediaProjection? = null
    private var captureSource: AudioCaptureSource? = null
    private var audioPlayerManager: AudioPlayerManager? = null
    private var webSocketManager: ALADWebSocketManager? = null
    private var okHttpClient: OkHttpClient? = null
    private var settingsObservationJob: Job? = null
    private var sessionJob: Job? = null
    @Volatile
    private var activeDubbingMode: String = UserPreferencesRepository.MODE_HYBRID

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

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_SHIZUKU -> {
                startAsForeground(useMediaProjection = false, backendLabel = "Shizuku")
                startDubbingWithShizuku()
            }
            ACTION_START -> {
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
            ACTION_STOP -> {
                stopAndExit(preserveError = false)
            }
        }
        return START_NOT_STICKY
    }

    private fun startAsForeground(useMediaProjection: Boolean, backendLabel: String) {
        val notification = createNotification("Connected via $backendLabel")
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
        DubbingSessionRepository.setDubbingRunning(true)
        DubbingSessionRepository.setActiveCaptureBackend(source.backendName)
        DubbingSessionRepository.setConnectionStatus("Initializing (${source.backendName})...")
        DubbingSessionRepository.clearSubtitle()

        sessionJob?.cancel()
        sessionJob = serviceScope.launch {
            try {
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
                val customWsUrl = repository.wsUrlFlow.first()
                val modelName = repository.modelNameFlow.first()
                val customPrompt = repository.customPromptFlow.first()

                DubbingSessionRepository.setDubbingVolume(volumeRatio)
                DubbingSessionRepository.setDubbingMuted(isDubbingMuted)
                DubbingSessionRepository.setOriginalVolumeRatio(originalVolume)
                DubbingSessionRepository.setOriginalMuted(isOriginalMuted)
                DubbingSessionRepository.setShowDualSubtitles(showDualSubtitles)

                val client = OkHttpClient.Builder()
                    .pingInterval(15, TimeUnit.SECONDS)
                    .retryOnConnectionFailure(true)
                    .build()
                okHttpClient = client

                val wsManager = ALADWebSocketManager(client)
                webSocketManager = wsManager

                fun ensureAudioPlayerState(mode: String) {
                    if (mode == UserPreferencesRepository.MODE_SUBTITLE_ONLY) {
                        audioPlayerManager?.stop()
                        audioPlayerManager = null
                    } else if (audioPlayerManager == null) {
                        val player = AudioPlayerManager(applicationContext)
                        player.start()
                        player.setDubbingAudio(
                            DubbingSessionRepository.dubbingVolume.value,
                            DubbingSessionRepository.isDubbingMuted.value
                        )
                        player.setOriginalMediaAudio(
                            DubbingSessionRepository.originalVolumeRatio.value,
                            DubbingSessionRepository.isOriginalMuted.value
                        )
                        audioPlayerManager = player
                    }
                }

                ensureAudioPlayerState(dubbingMode)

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

                activeDubbingMode = dubbingMode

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
                        ) { ratio, muted -> Pair(ratio, muted) }.collect { (ratio, muted) ->
                            audioPlayerManager?.setOriginalMediaAudio(ratio, muted)
                        }
                    }

                    // Lazy init/teardown AudioPlayerManager when switching SUBTITLE_ONLY <-> HYBRID/AUDIO_ONLY
                    launch {
                        repository.dubbingModeFlow.collect { newMode ->
                            activeDubbingMode = newMode
                            ensureAudioPlayerState(newMode)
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
                                activeConfig = newConfig
                                audioPlayerManager?.flush()
                                wsManager.disconnect()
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

                source.start(
                    onAudioData = { pcmData ->
                        webSocketManager?.sendAudioData(pcmData)
                        val currentAmp = DubbingSessionRepository.audioAmplitude.value
                        val newAmp = AudioUtils.processPcmAmplitude(pcmData, currentAmp)
                        DubbingSessionRepository.setAudioAmplitude(newAmp)
                    },
                    onError = { errMsg ->
                        Log.e(TAG, "Capture error (${source.backendName}): $errMsg")
                        DubbingSessionRepository.setConnectionStatus("Error: $errMsg")
                        Handler(Looper.getMainLooper()).post {
                            stopAndExit(preserveError = true)
                        }
                    }
                )
            } catch (e: Exception) {
                Log.e(TAG, "Error during dubbing session startup", e)
                DubbingSessionRepository.setConnectionStatus("Error: ${e.message}")
                Handler(Looper.getMainLooper()).post {
                    stopAndExit(preserveError = true)
                }
            }
        }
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

        captureSource?.stop()
        captureSource = null

        audioPlayerManager?.stop()
        audioPlayerManager = null

        webSocketManager?.disconnect()
        webSocketManager = null

        okHttpClient?.let { client ->
            try {
                client.dispatcher.executorService.shutdown()
                client.connectionPool.evictAll()
            } catch (_: Exception) {}
        }
        okHttpClient = null

        mediaProjection?.stop()
        mediaProjection = null

        DubbingSessionRepository.resetSession(preserveError = preserveError)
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
            val name = "Live Dubbing Service"
            val descriptionText = "Capturing and streaming audio for dubbing"
            val importance = NotificationManager.IMPORTANCE_LOW
            val channel = NotificationChannel(CHANNEL_ID, name, importance).apply {
                description = descriptionText
            }
            val notificationManager =
                getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun createNotification(contentText: String): Notification {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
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
            .setContentTitle("ALAD Live Dubbing")
            .setContentText(contentText)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(pendingIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Disconnect", stopPendingIntent)
            .setOngoing(true)
            .build()
    }
}
