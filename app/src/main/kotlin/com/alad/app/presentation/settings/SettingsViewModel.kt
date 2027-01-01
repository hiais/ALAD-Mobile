package com.alad.app.presentation.settings

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.alad.app.core.network.ALADWebSocketManager
import com.alad.app.data.repository.DubbingSessionRepository
import com.alad.app.data.repository.UserPreferencesRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.TimeUnit

sealed class ConnectionTestState {
    data object Idle : ConnectionTestState()
    data object Testing : ConnectionTestState()
    data class Success(val latencyMs: Long) : ConnectionTestState()
    data class Error(val message: String) : ConnectionTestState()
}

class SettingsViewModel(private val repository: UserPreferencesRepository) : ViewModel() {
    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Log.e("SettingsViewModel", "Unhandled coroutine error", throwable)
    }

    private var saveSubtitleStyleJob: Job? = null
    private var subtitleStyleSaveSeq = 0L
    @Volatile private var hasPendingSubtitleStyleSave = false

    private val _themeMode = MutableStateFlow(UserPreferencesRepository.THEME_SYSTEM)
    val themeMode: StateFlow<String> = _themeMode.asStateFlow()

    private val _userApiKey = MutableStateFlow("")
    val userApiKey: StateFlow<String> = _userApiKey.asStateFlow()

    private val _customWsUrl = MutableStateFlow("")
    val customWsUrl: StateFlow<String> = _customWsUrl.asStateFlow()

    private val _modelName = MutableStateFlow(ALADWebSocketManager.DEFAULT_MODEL)
    val modelName: StateFlow<String> = _modelName.asStateFlow()

    private val _customPrompt = MutableStateFlow("")
    val customPrompt: StateFlow<String> = _customPrompt.asStateFlow()

    private val _captureMode = MutableStateFlow(UserPreferencesRepository.CAPTURE_MODE_AUTO)
    val captureMode: StateFlow<String> = _captureMode.asStateFlow()

    private val _voicePersona = MutableStateFlow(UserPreferencesRepository.VOICE_AUTO)
    val voicePersona: StateFlow<String> = _voicePersona.asStateFlow()

    private val _dubbingMode = MutableStateFlow(UserPreferencesRepository.MODE_HYBRID)
    val dubbingMode: StateFlow<String> = _dubbingMode.asStateFlow()

    private val _showDualSubtitles = MutableStateFlow(true)
    val showDualSubtitles: StateFlow<Boolean> = _showDualSubtitles.asStateFlow()

    private val _subtitleFontSize = MutableStateFlow(UserPreferencesRepository.DEFAULT_SUBTITLE_FONT_SIZE)
    val subtitleFontSize: StateFlow<Float> = _subtitleFontSize.asStateFlow()

    private val _subtitleBgAlpha = MutableStateFlow(UserPreferencesRepository.DEFAULT_SUBTITLE_BG_ALPHA)
    val subtitleBgAlpha: StateFlow<Float> = _subtitleBgAlpha.asStateFlow()

    private val _subtitleWidthDp = MutableStateFlow(UserPreferencesRepository.DEFAULT_SUBTITLE_WIDTH_DP)
    val subtitleWidthDp: StateFlow<Int> = _subtitleWidthDp.asStateFlow()

    private val _autoCheckUpdates = MutableStateFlow(false)
    val autoCheckUpdates: StateFlow<Boolean> = _autoCheckUpdates.asStateFlow()

    private val _connectionTestState = MutableStateFlow<ConnectionTestState>(ConnectionTestState.Idle)
    val connectionTestState: StateFlow<ConnectionTestState> = _connectionTestState.asStateFlow()

    init {
        viewModelScope.launch(exceptionHandler) {
            try {
                _themeMode.value = repository.themeModeFlow.first()
                _userApiKey.value = repository.apiKeyFlow.first()
                _customWsUrl.value = repository.wsUrlFlow.first()
                _modelName.value = repository.modelNameFlow.first()
                _customPrompt.value = repository.customPromptFlow.first()
                _captureMode.value = repository.captureModeFlow.first()
                _voicePersona.value = repository.voicePersonaFlow.first()
                _dubbingMode.value = repository.dubbingModeFlow.first()
                _subtitleFontSize.value = repository.subtitleFontSizeFlow.first()
                _subtitleBgAlpha.value = repository.subtitleBgAlphaFlow.first()
                _subtitleWidthDp.value = repository.subtitleWidthDpFlow.first()
                _autoCheckUpdates.value = repository.autoCheckUpdatesFlow.first()
            } catch (e: Exception) {
                Log.e("SettingsViewModel", "Failed to load preferences", e)
            }
        }
        viewModelScope.launch(exceptionHandler) {
            try {
                repository.showDualSubtitlesFlow.collect { show ->
                    _showDualSubtitles.value = show
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("SettingsViewModel", "Failed to observe showDualSubtitlesFlow", e)
            }
        }
    }

    fun updateThemeMode(mode: String) {
        _themeMode.value = mode
        viewModelScope.launch(exceptionHandler) { repository.updateThemeMode(mode) }
    }

    fun updateCaptureMode(mode: String) {
        _captureMode.value = mode
        viewModelScope.launch(exceptionHandler) { repository.updateCaptureMode(mode) }
    }

    fun updateAutoCheckUpdates(enabled: Boolean) {
        _autoCheckUpdates.value = enabled
        viewModelScope.launch(exceptionHandler) { repository.updateAutoCheckUpdates(enabled) }
    }

    fun updateShowDualSubtitles(show: Boolean) {
        _showDualSubtitles.value = show
        viewModelScope.launch(exceptionHandler) {
            repository.updateShowDualSubtitles(show)
            DubbingSessionRepository.setShowDualSubtitles(show)
        }
    }

    fun updateSubtitleFontSize(sizeSp: Float) {
        val clamped = sizeSp.coerceIn(12f, 24f)
        _subtitleFontSize.value = clamped
        DubbingSessionRepository.setSubtitleFontSize(clamped)
        scheduleSubtitleStyleSave(immediate = false)
    }

    fun updateSubtitleBgAlpha(alpha: Float) {
        val clamped = alpha.coerceIn(0.0f, 0.95f)
        _subtitleBgAlpha.value = clamped
        DubbingSessionRepository.setSubtitleBgAlpha(clamped)
        scheduleSubtitleStyleSave(immediate = false)
    }

    fun updateSubtitleWidthDp(widthDp: Int) {
        val clamped = widthDp.coerceIn(240, 420)
        _subtitleWidthDp.value = clamped
        DubbingSessionRepository.setSubtitleWidthDp(clamped)
        scheduleSubtitleStyleSave(immediate = false)
    }

    fun resetSubtitleStyle() {
        val defaultSize = UserPreferencesRepository.DEFAULT_SUBTITLE_FONT_SIZE
        val defaultAlpha = UserPreferencesRepository.DEFAULT_SUBTITLE_BG_ALPHA
        val defaultWidth = UserPreferencesRepository.DEFAULT_SUBTITLE_WIDTH_DP

        _subtitleFontSize.value = defaultSize
        _subtitleBgAlpha.value = defaultAlpha
        _subtitleWidthDp.value = defaultWidth
        DubbingSessionRepository.setSubtitleFontSize(defaultSize)
        DubbingSessionRepository.setSubtitleBgAlpha(defaultAlpha)
        DubbingSessionRepository.setSubtitleWidthDp(defaultWidth)
        scheduleSubtitleStyleSave(immediate = true)
    }

    private fun scheduleSubtitleStyleSave(immediate: Boolean) {
        val seq = ++subtitleStyleSaveSeq
        hasPendingSubtitleStyleSave = true
        saveSubtitleStyleJob?.cancel()
        saveSubtitleStyleJob = viewModelScope.launch(exceptionHandler) {
            if (!immediate) {
                delay(200L)
            }
            repository.updateSubtitleStyle(
                _subtitleFontSize.value,
                _subtitleBgAlpha.value,
                _subtitleWidthDp.value
            )
            if (subtitleStyleSaveSeq == seq) {
                hasPendingSubtitleStyleSave = false
            }
        }
    }

    override fun onCleared() {
        if (hasPendingSubtitleStyleSave) {
            hasPendingSubtitleStyleSave = false
            val fontSize = _subtitleFontSize.value
            val bgAlpha = _subtitleBgAlpha.value
            val widthDp = _subtitleWidthDp.value
            CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler).launch {
                try {
                    repository.updateSubtitleStyle(fontSize, bgAlpha, widthDp)
                } catch (e: Exception) {
                    Log.e("SettingsViewModel", "Failed to flush pending subtitle style settings", e)
                }
            }
        }
        super.onCleared()
    }

    /**
     * Explicit commit for custom prompt / glossary to avoid per-keystroke WebSocket reconnect storms.
     */
    fun saveCustomPrompt(prompt: String) {
        val trimmed = prompt.trim()
        _customPrompt.value = trimmed
        viewModelScope.launch(exceptionHandler) {
            repository.updateCustomPrompt(trimmed)
        }
    }

    /**
     * Explicitly commits API Key, Model, and WSS Proxy (no per-keystroke reconnects) and runs
     * a lightweight Gemini Live setup handshake to verify latency & credentials immediately.
     */
    fun applyConnectionAndTest(apiKey: String, model: String, wsUrl: String) {
        val cleanKey = apiKey.trim()
        val cleanModel = model.trim().ifEmpty { ALADWebSocketManager.DEFAULT_MODEL }
        val cleanWs = wsUrl.trim()

        _userApiKey.value = cleanKey
        _modelName.value = cleanModel
        _customWsUrl.value = cleanWs

        viewModelScope.launch(Dispatchers.IO + exceptionHandler) {
            repository.updateApiKey(cleanKey)
            repository.updateModelName(cleanModel)
            repository.updateWsUrl(cleanWs)

            if (cleanKey.isEmpty()) {
                _connectionTestState.value = ConnectionTestState.Error("Missing API Key")
                return@launch
            }

            _connectionTestState.value = ConnectionTestState.Testing
            val startTime = System.currentTimeMillis()
            val resultDeferred = CompletableDeferred<ConnectionTestState>()

            val testClient = OkHttpClient.Builder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(8, TimeUnit.SECONDS)
                .build()

            val targetUrl = ALADWebSocketManager.buildWebSocketUrl(cleanWs, cleanKey)
            val request = Request.Builder()
                .url(targetUrl)
                .header("x-goog-api-key", cleanKey)
                .build()

            val latestVoicePersona = try {
                repository.voicePersonaFlow.first().also { _voicePersona.value = it }
            } catch (_: Exception) {
                _voicePersona.value
            }

            val setupJson = ALADWebSocketManager.buildSetupPayload(
                modelName = cleanModel,
                sourceLang = "auto",
                targetLang = "en",
                voicePersona = latestVoicePersona,
                targetDialect = "",
                customPrompt = "",
                resumptionHandle = null
            ).toString()

            var testSocket: WebSocket? = null
            try {
                testSocket = testClient.newWebSocket(request, object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        webSocket.send(setupJson)
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        handleTestReply(text, startTime, resultDeferred, webSocket)
                    }

                    override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                        handleTestReply(bytes.utf8(), startTime, resultDeferred, webSocket)
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        val codePart = response?.code?.let { "HTTP $it " } ?: ""
                        resultDeferred.complete(
                            ConnectionTestState.Error("$codePart${t.message ?: "Connection failed"}")
                        )
                    }

                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                        if (!resultDeferred.isCompleted) {
                            resultDeferred.complete(
                                ConnectionTestState.Error("Closed ($code): ${reason.ifBlank { "Check model/key" }}")
                            )
                        }
                    }
                })

                val outcome = withTimeoutOrNull(9000L) { resultDeferred.await() }
                    ?: ConnectionTestState.Error("Handshake timeout (9s)")
                _connectionTestState.value = outcome
            } catch (e: Exception) {
                _connectionTestState.value = ConnectionTestState.Error(e.message ?: "Test failed")
            } finally {
                try { testSocket?.close(1000, "Test complete") } catch (_: Exception) {}
                try { testClient.dispatcher.executorService.shutdown() } catch (_: Exception) {}
            }
        }
    }

    private fun handleTestReply(
        payload: String,
        startTime: Long,
        deferred: CompletableDeferred<ConnectionTestState>,
        ws: WebSocket
    ) {
        if (payload.contains("setupComplete", ignoreCase = true) || payload.contains("setup_complete", ignoreCase = true)) {
            val latency = (System.currentTimeMillis() - startTime).coerceAtLeast(1L)
            deferred.complete(ConnectionTestState.Success(latency))
            ws.close(1000, "OK")
        } else if (payload.contains("\"error\"", ignoreCase = true)) {
            deferred.complete(ConnectionTestState.Error("API rejected setup (check key/model)"))
            ws.close(1000, "Error")
        }
    }

    fun resetTestState() {
        _connectionTestState.value = ConnectionTestState.Idle
    }
}

class SettingsViewModelFactory(private val repository: UserPreferencesRepository) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(SettingsViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return SettingsViewModel(repository) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}
