package com.alad.app.presentation.settings

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.alad.app.core.network.ALADWebSocketManager
import com.alad.app.data.repository.DubbingSessionRepository
import com.alad.app.data.repository.UserPreferencesRepository
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class SettingsViewModel(private val repository: UserPreferencesRepository) : ViewModel() {
    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Log.e("SettingsViewModel", "Unhandled coroutine error", throwable)
    }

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

    private val _volumeRatio = MutableStateFlow(1.0f)
    val volumeRatio: StateFlow<Float> = _volumeRatio.asStateFlow()

    private val _originalVolume = MutableStateFlow(0.30f)
    val originalVolume: StateFlow<Float> = _originalVolume.asStateFlow()

    private val _voicePersona = MutableStateFlow("Puck")
    val voicePersona: StateFlow<String> = _voicePersona.asStateFlow()

    private val _dubbingMode = MutableStateFlow(UserPreferencesRepository.MODE_HYBRID)
    val dubbingMode: StateFlow<String> = _dubbingMode.asStateFlow()

    private val _showDualSubtitles = MutableStateFlow(true)
    val showDualSubtitles: StateFlow<Boolean> = _showDualSubtitles.asStateFlow()

    private val _subtitleFontSize = MutableStateFlow(15f)
    val subtitleFontSize: StateFlow<Float> = _subtitleFontSize.asStateFlow()

    private val _subtitleBgAlpha = MutableStateFlow(0.90f)
    val subtitleBgAlpha: StateFlow<Float> = _subtitleBgAlpha.asStateFlow()

    private val _subtitleWidthDp = MutableStateFlow(330)
    val subtitleWidthDp: StateFlow<Int> = _subtitleWidthDp.asStateFlow()

    init {
        viewModelScope.launch(exceptionHandler) {
            try {
                _userApiKey.value = repository.apiKeyFlow.first()
                _customWsUrl.value = repository.wsUrlFlow.first()
                _modelName.value = repository.modelNameFlow.first()
                _customPrompt.value = repository.customPromptFlow.first()
                _captureMode.value = repository.captureModeFlow.first()
                _volumeRatio.value = repository.volumeRatioFlow.first()
                _originalVolume.value = repository.originalVolumeFlow.first()
                _voicePersona.value = repository.voicePersonaFlow.first()
                _dubbingMode.value = repository.dubbingModeFlow.first()
                _showDualSubtitles.value = repository.showDualSubtitlesFlow.first()
                _subtitleFontSize.value = repository.subtitleFontSizeFlow.first()
                _subtitleBgAlpha.value = repository.subtitleBgAlphaFlow.first()
                _subtitleWidthDp.value = repository.subtitleWidthDpFlow.first()
            } catch (e: Exception) {
                Log.e("SettingsViewModel", "Failed to load preferences", e)
            }
        }
    }

    fun updateApiKey(key: String) {
        _userApiKey.value = key
        viewModelScope.launch(exceptionHandler) { repository.updateApiKey(key) }
    }

    fun updateCustomWsUrl(url: String) {
        _customWsUrl.value = url
        viewModelScope.launch(exceptionHandler) { repository.updateWsUrl(url) }
    }

    fun updateModelName(model: String) {
        _modelName.value = model
        viewModelScope.launch(exceptionHandler) { repository.updateModelName(model) }
    }

    fun updateCustomPrompt(prompt: String) {
        _customPrompt.value = prompt
        viewModelScope.launch(exceptionHandler) { repository.updateCustomPrompt(prompt) }
    }

    fun updateCaptureMode(mode: String) {
        _captureMode.value = mode
        viewModelScope.launch(exceptionHandler) { repository.updateCaptureMode(mode) }
    }

    fun updateVoicePersona(voice: String) {
        _voicePersona.value = voice
        viewModelScope.launch(exceptionHandler) { repository.updateVoicePersona(voice) }
    }

    fun updateDubbingMode(mode: String) {
        _dubbingMode.value = mode
        viewModelScope.launch(exceptionHandler) { repository.updateDubbingMode(mode) }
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
        viewModelScope.launch(exceptionHandler) { repository.updateSubtitleFontSize(clamped) }
    }

    fun updateSubtitleBgAlpha(alpha: Float) {
        val clamped = alpha.coerceIn(0.30f, 0.98f)
        _subtitleBgAlpha.value = clamped
        DubbingSessionRepository.setSubtitleBgAlpha(clamped)
        viewModelScope.launch(exceptionHandler) { repository.updateSubtitleBgAlpha(clamped) }
    }

    fun updateSubtitleWidthDp(widthDp: Int) {
        val clamped = widthDp.coerceIn(240, 420)
        _subtitleWidthDp.value = clamped
        DubbingSessionRepository.setSubtitleWidthDp(clamped)
        viewModelScope.launch(exceptionHandler) { repository.updateSubtitleWidthDp(clamped) }
    }

    fun saveSettings() {
        viewModelScope.launch(exceptionHandler) {
            try {
                repository.updateApiKey(_userApiKey.value)
                repository.updateWsUrl(_customWsUrl.value)
                repository.updateModelName(_modelName.value)
                repository.updateCustomPrompt(_customPrompt.value)
                repository.updateCaptureMode(_captureMode.value)
                repository.updateVoicePersona(_voicePersona.value)
                repository.updateDubbingMode(_dubbingMode.value)
                repository.updateShowDualSubtitles(_showDualSubtitles.value)
            } catch (e: Exception) {
                Log.e("SettingsViewModel", "Failed to save preferences", e)
            }
        }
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
