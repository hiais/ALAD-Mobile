package com.alad.app.presentation.main

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.alad.app.data.repository.DubbingSessionRepository
import com.alad.app.data.repository.UserPreferencesRepository
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class MainViewModel(private val repository: UserPreferencesRepository) : ViewModel() {

    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Log.e("MainViewModel", "Unhandled coroutine error", throwable)
    }

    private var saveDubbingVolJob: Job? = null
    private var saveOriginalVolJob: Job? = null
    @Volatile private var pendingDubbingVol: Float? = null
    @Volatile private var pendingOriginalVol: Float? = null

    // Decoupled session state observed from DubbingSessionRepository
    val isConnected: StateFlow<Boolean> = DubbingSessionRepository.isDubbingRunning
    val audioAmplitude: StateFlow<Float> = DubbingSessionRepository.audioAmplitude
    val statusMessage: StateFlow<String> = DubbingSessionRepository.connectionStatus
    val activeCaptureBackend: StateFlow<String> = DubbingSessionRepository.activeCaptureBackend
    val liveSubtitleText: StateFlow<String> = DubbingSessionRepository.liveSubtitleText
    val liveSourceSubtitleText: StateFlow<String> = DubbingSessionRepository.liveSourceSubtitleText

    // Audio Mixer State
    val dubbingVolume: StateFlow<Float> = DubbingSessionRepository.dubbingVolume
    val isDubbingMuted: StateFlow<Boolean> = DubbingSessionRepository.isDubbingMuted
    val originalVolumeRatio: StateFlow<Float> = DubbingSessionRepository.originalVolumeRatio
    val isOriginalMuted: StateFlow<Boolean> = DubbingSessionRepository.isOriginalMuted
    val showDualSubtitles: StateFlow<Boolean> = DubbingSessionRepository.showDualSubtitles

    val sourceLang: StateFlow<String> = repository.sourceLangFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "en")

    val targetLang: StateFlow<String> = repository.targetLangFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "zh")

    val targetDialect: StateFlow<String> = repository.targetDialectFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")

    val dubbingMode: StateFlow<String> = repository.dubbingModeFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UserPreferencesRepository.MODE_HYBRID)

    val voicePersona: StateFlow<String> = repository.voicePersonaFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UserPreferencesRepository.VOICE_AUTO)

    val overlayEnabled: StateFlow<Boolean> = repository.overlayEnabledFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    init {
        viewModelScope.launch(exceptionHandler) {
            try {
                // Initialize session repository once with saved mixer preferences
                DubbingSessionRepository.setDubbingVolume(repository.volumeRatioFlow.first())
                DubbingSessionRepository.setDubbingMuted(repository.isDubbingMutedFlow.first())
                DubbingSessionRepository.setOriginalVolumeRatio(repository.originalVolumeFlow.first())
                DubbingSessionRepository.setOriginalMuted(repository.isOriginalMutedFlow.first())
            } catch (e: Exception) {
                Log.e("MainViewModel", "Error reading initial mixer settings", e)
            }
        }
        viewModelScope.launch(exceptionHandler) {
            try {
                repository.showDualSubtitlesFlow.collect { show ->
                    DubbingSessionRepository.setShowDualSubtitles(show)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("MainViewModel", "Error reading showDualSubtitles", e)
            }
        }
    }

    fun updateSourceLang(lang: String) {
        viewModelScope.launch(exceptionHandler) {
            try {
                repository.updateSourceLang(lang)
            } catch (e: Exception) {
                Log.e("MainViewModel", "Failed to update source language", e)
            }
        }
    }

    fun updateTargetLang(lang: String) {
        viewModelScope.launch(exceptionHandler) {
            try {
                repository.updateTargetLang(lang)
                // Clear dialect when language changes to standard
                repository.updateTargetDialect("")
            } catch (e: Exception) {
                Log.e("MainViewModel", "Failed to update target language", e)
            }
        }
    }

    fun updateTargetDialect(dialect: String) {
        viewModelScope.launch(exceptionHandler) {
            try {
                repository.updateTargetDialect(dialect)
            } catch (e: Exception) {
                Log.e("MainViewModel", "Failed to update target dialect", e)
            }
        }
    }

    fun setDubbingVolume(vol: Float) {
        DubbingSessionRepository.setDubbingVolume(vol)
        pendingDubbingVol = vol
        saveDubbingVolJob?.cancel()
        saveDubbingVolJob = viewModelScope.launch(exceptionHandler) {
            delay(200L)
            pendingDubbingVol = null
            try {
                repository.updateVolumeRatio(vol)
            } catch (e: Exception) {
                Log.e("MainViewModel", "Failed to save dubbing volume", e)
            }
        }
    }

    fun toggleDubbingMute() {
        DubbingSessionRepository.toggleDubbingMute()
        viewModelScope.launch(exceptionHandler) {
            try {
                repository.updateDubbingMuted(DubbingSessionRepository.isDubbingMuted.value)
            } catch (e: Exception) {
                Log.e("MainViewModel", "Failed to save dubbing mute", e)
            }
        }
    }

    fun setDubbingMuted(muted: Boolean) {
        DubbingSessionRepository.setDubbingMuted(muted)
        viewModelScope.launch(exceptionHandler) {
            try {
                repository.updateDubbingMuted(muted)
            } catch (e: Exception) {
                Log.e("MainViewModel", "Failed to save dubbing mute", e)
            }
        }
    }

    fun setOriginalVolumeRatio(ratio: Float) {
        DubbingSessionRepository.setOriginalVolumeRatio(ratio)
        pendingOriginalVol = ratio
        saveOriginalVolJob?.cancel()
        saveOriginalVolJob = viewModelScope.launch(exceptionHandler) {
            delay(200L)
            pendingOriginalVol = null
            try {
                repository.updateOriginalVolume(ratio)
            } catch (e: Exception) {
                Log.e("MainViewModel", "Failed to save original volume", e)
            }
        }
    }

    fun toggleOriginalMute() {
        DubbingSessionRepository.toggleOriginalMute()
        viewModelScope.launch(exceptionHandler) {
            try {
                repository.updateOriginalMuted(DubbingSessionRepository.isOriginalMuted.value)
            } catch (e: Exception) {
                Log.e("MainViewModel", "Failed to save original mute", e)
            }
        }
    }

    fun setOriginalMuted(muted: Boolean) {
        DubbingSessionRepository.setOriginalMuted(muted)
        viewModelScope.launch(exceptionHandler) {
            try {
                repository.updateOriginalMuted(muted)
            } catch (e: Exception) {
                Log.e("MainViewModel", "Failed to save original mute", e)
            }
        }
    }

    fun updateDubbingMode(mode: String) {
        DubbingSessionRepository.setDubbingMode(mode)
        if (mode != UserPreferencesRepository.MODE_AUDIO_ONLY &&
            !DubbingSessionRepository.isSubtitleOverlayVisible.value
        ) {
            DubbingSessionRepository.setSubtitleOverlayVisibility(true)
        }
        viewModelScope.launch(exceptionHandler) {
            try {
                repository.updateDubbingMode(mode)
            } catch (e: Exception) {
                Log.e("MainViewModel", "Failed to update dubbing mode", e)
            }
        }
    }

    fun updateVoicePersona(voice: String) {
        viewModelScope.launch(exceptionHandler) {
            try {
                repository.updateVoicePersona(voice)
            } catch (e: Exception) {
                Log.e("MainViewModel", "Failed to update voice persona", e)
            }
        }
    }

    fun updateOverlayEnabled(enabled: Boolean) {
        viewModelScope.launch(exceptionHandler) {
            setOverlayEnabledAndAwait(enabled)
        }
    }

    suspend fun setOverlayEnabledAndAwait(enabled: Boolean) {
        try {
            repository.updateOverlayEnabled(enabled)
        } catch (e: Exception) {
            Log.e("MainViewModel", "Failed to update overlay enabled state", e)
        }
    }

    fun updateStatus(status: String) {
        DubbingSessionRepository.setConnectionStatus(status)
    }

    override fun onCleared() {
        val dubVol = pendingDubbingVol
        val origVol = pendingOriginalVol
        pendingDubbingVol = null
        pendingOriginalVol = null
        if (dubVol != null || origVol != null) {
            CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler).launch {
                try {
                    if (dubVol != null) repository.updateVolumeRatio(dubVol)
                    if (origVol != null) repository.updateOriginalVolume(origVol)
                } catch (e: Exception) {
                    Log.e("MainViewModel", "Failed to flush pending mixer volumes", e)
                }
            }
        }
        super.onCleared()
    }
}

class MainViewModelFactory(private val repository: UserPreferencesRepository) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(MainViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return MainViewModel(repository) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}
