package com.alad.app.data.repository

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Single source of truth for the real-time dubbing session state.
 * Decouples the Android Service lifecycle from UI components (MainScreen, OverlayWidget).
 */
object DubbingSessionRepository {

    private val repositoryScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var silenceJob: Job? = null
    private var isNewTurn = true
    private var isNewSourceTurn = true

    private val _isDubbingRunning = MutableStateFlow(false)
    val isDubbingRunning: StateFlow<Boolean> = _isDubbingRunning.asStateFlow()

    private val _audioAmplitude = MutableStateFlow(0f)
    val audioAmplitude: StateFlow<Float> = _audioAmplitude.asStateFlow()

    private val _connectionStatus = MutableStateFlow("Disconnected")
    val connectionStatus: StateFlow<String> = _connectionStatus.asStateFlow()

    private val _activeCaptureBackend = MutableStateFlow("")
    val activeCaptureBackend: StateFlow<String> = _activeCaptureBackend.asStateFlow()

    // Live translated subtitle text
    private val _liveSubtitleText = MutableStateFlow("")
    val liveSubtitleText: StateFlow<String> = _liveSubtitleText.asStateFlow()

    // Live source audio transcript text (for dual subtitle display)
    private val _liveSourceSubtitleText = MutableStateFlow("")
    val liveSourceSubtitleText: StateFlow<String> = _liveSourceSubtitleText.asStateFlow()

    private val _isSubtitleOverlayVisible = MutableStateFlow(true)
    val isSubtitleOverlayVisible: StateFlow<Boolean> = _isSubtitleOverlayVisible.asStateFlow()

    // Real-time audio mixer session controls
    private val _dubbingVolume = MutableStateFlow(1.0f)
    val dubbingVolume: StateFlow<Float> = _dubbingVolume.asStateFlow()

    private val _isDubbingMuted = MutableStateFlow(false)
    val isDubbingMuted: StateFlow<Boolean> = _isDubbingMuted.asStateFlow()

    private val _originalVolumeRatio = MutableStateFlow(0.30f)
    val originalVolumeRatio: StateFlow<Float> = _originalVolumeRatio.asStateFlow()

    private val _isOriginalMuted = MutableStateFlow(false)
    val isOriginalMuted: StateFlow<Boolean> = _isOriginalMuted.asStateFlow()

    private val _showDualSubtitles = MutableStateFlow(true)
    val showDualSubtitles: StateFlow<Boolean> = _showDualSubtitles.asStateFlow()

    // Live overlay subtitle style
    private val _subtitleFontSize = MutableStateFlow(15f)
    val subtitleFontSize: StateFlow<Float> = _subtitleFontSize.asStateFlow()

    private val _subtitleBgAlpha = MutableStateFlow(0.90f)
    val subtitleBgAlpha: StateFlow<Float> = _subtitleBgAlpha.asStateFlow()

    private val _subtitleWidthDp = MutableStateFlow(330)
    val subtitleWidthDp: StateFlow<Int> = _subtitleWidthDp.asStateFlow()

    /**
     * Merges streaming transcription deltas cleanly for both CJK (no artificial spaces)
     * and space-delimited languages (preserves model-provided leading spaces and subword joins).
     */
    internal fun mergeSubtitleDelta(
        current: String,
        rawChunk: String,
        isNewTurn: Boolean,
        maxChars: Int = 180,
        keepChars: Int = 130
    ): String {
        if (rawChunk.isEmpty()) return current

        if (isNewTurn || current.isEmpty()) {
            val cleaned = rawChunk.trimStart()
            return if (cleaned.isEmpty()) current else cleaned
        }

        val trimmedChunk = rawChunk.trim()
        val updated = when {
            trimmedChunk.isEmpty() -> current
            trimmedChunk.startsWith(current, ignoreCase = true) -> trimmedChunk
            current.endsWith(rawChunk) -> current
            else -> current + rawChunk
        }

        if (updated.length <= maxChars) return updated

        val cutStart = (updated.length - keepChars).coerceAtLeast(0)
        // Prefer natural boundary (space or CJK/Latin punctuation) near the cut point
        val boundaryIndex = updated.indexOfAny(charArrayOf(' ', '，', '。', '！', '？', ',', '.', '!', '?'), cutStart)
        return if (boundaryIndex != -1 && boundaryIndex < updated.length - 10) {
            updated.substring(boundaryIndex + 1).trimStart()
        } else {
            updated.takeLast(keepChars).trimStart()
        }
    }

    fun setDubbingRunning(running: Boolean) {
        _isDubbingRunning.value = running
        if (!running) {
            _audioAmplitude.value = 0f
            _activeCaptureBackend.value = ""
            if (!_connectionStatus.value.startsWith("Error:")) {
                _connectionStatus.value = "Disconnected"
            }
            clearSubtitle()
        }
    }

    fun setAudioAmplitude(amplitude: Float) {
        _audioAmplitude.value = amplitude
    }

    fun setConnectionStatus(status: String) {
        _connectionStatus.value = status
    }

    fun setActiveCaptureBackend(backend: String) {
        _activeCaptureBackend.value = backend
    }

    fun appendSubtitleText(textChunk: String) {
        if (textChunk.isEmpty()) return
        silenceJob?.cancel()
        val merged = mergeSubtitleDelta(_liveSubtitleText.value, textChunk, isNewTurn)
        if (merged.isNotEmpty()) {
            isNewTurn = false
            _liveSubtitleText.value = merged
        }
    }

    fun appendSourceSubtitleText(textChunk: String) {
        if (textChunk.isEmpty()) return
        silenceJob?.cancel()
        val merged = mergeSubtitleDelta(_liveSourceSubtitleText.value, textChunk, isNewSourceTurn)
        if (merged.isNotEmpty()) {
            isNewSourceTurn = false
            _liveSourceSubtitleText.value = merged
        }
    }

    fun onTurnComplete() {
        isNewTurn = true
        isNewSourceTurn = true
        silenceJob?.cancel()
        silenceJob = repositoryScope.launch {
            delay(4500)
            _liveSubtitleText.value = ""
            _liveSourceSubtitleText.value = ""
        }
    }

    fun clearSubtitle() {
        silenceJob?.cancel()
        _liveSubtitleText.value = ""
        _liveSourceSubtitleText.value = ""
        isNewTurn = true
        isNewSourceTurn = true
    }

    fun toggleSubtitleOverlayVisibility() {
        val newVisibility = !_isSubtitleOverlayVisible.value
        _isSubtitleOverlayVisible.value = newVisibility
        if (newVisibility) {
            clearSubtitle()
        }
    }

    fun setSubtitleOverlayVisibility(visible: Boolean) {
        _isSubtitleOverlayVisible.value = visible
        if (visible) {
            clearSubtitle()
        }
    }

    fun setDubbingVolume(volume: Float) {
        _dubbingVolume.value = volume.coerceIn(0f, 1f)
    }

    fun toggleDubbingMute() {
        _isDubbingMuted.value = !_isDubbingMuted.value
    }

    fun setDubbingMuted(muted: Boolean) {
        _isDubbingMuted.value = muted
    }

    fun setOriginalVolumeRatio(ratio: Float) {
        _originalVolumeRatio.value = ratio.coerceIn(0f, 1f)
    }

    fun toggleOriginalMute() {
        _isOriginalMuted.value = !_isOriginalMuted.value
    }

    fun setOriginalMuted(muted: Boolean) {
        _isOriginalMuted.value = muted
    }

    fun setShowDualSubtitles(show: Boolean) {
        _showDualSubtitles.value = show
    }

    fun setSubtitleFontSize(sizeSp: Float) {
        _subtitleFontSize.value = sizeSp.coerceIn(12f, 24f)
    }

    fun setSubtitleBgAlpha(alpha: Float) {
        _subtitleBgAlpha.value = alpha.coerceIn(0.30f, 0.98f)
    }

    fun setSubtitleWidthDp(widthDp: Int) {
        _subtitleWidthDp.value = widthDp.coerceIn(240, 420)
    }

    fun resetSession(preserveError: Boolean = false) {
        _isDubbingRunning.value = false
        _audioAmplitude.value = 0f
        _activeCaptureBackend.value = ""
        if (!preserveError || !_connectionStatus.value.startsWith("Error:")) {
            _connectionStatus.value = "Disconnected"
        }
        clearSubtitle()
    }
}
