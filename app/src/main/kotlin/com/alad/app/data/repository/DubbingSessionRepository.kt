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
    private val subtitleLock = Any()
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

    private val _isAppInForeground = MutableStateFlow(false)
    val isAppInForeground: StateFlow<Boolean> = _isAppInForeground.asStateFlow()

    private val _isCaptureConsentActive = MutableStateFlow(false)
    val isCaptureConsentActive: StateFlow<Boolean> = _isCaptureConsentActive.asStateFlow()

    /**
     * True only when MainScreen is in foreground rendering live audio amplitude.
     * Allows capture thread to skip 25Hz RMS when the app is backgrounded.
     */
    val isAmplitudeObserved: Boolean
        get() = _isAppInForeground.value

    // Live translated subtitle text
    private val _liveSubtitleText = MutableStateFlow("")
    val liveSubtitleText: StateFlow<String> = _liveSubtitleText.asStateFlow()

    // Live source audio transcript text (for dual subtitle display)
    private val _liveSourceSubtitleText = MutableStateFlow("")
    val liveSourceSubtitleText: StateFlow<String> = _liveSourceSubtitleText.asStateFlow()

    private val _isSubtitleOverlayVisible = MutableStateFlow(true)
    val isSubtitleOverlayVisible: StateFlow<Boolean> = _isSubtitleOverlayVisible.asStateFlow()

    private val _dubbingMode = MutableStateFlow(UserPreferencesRepository.MODE_HYBRID)
    val dubbingMode: StateFlow<String> = _dubbingMode.asStateFlow()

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
    private val _subtitleFontSize = MutableStateFlow(UserPreferencesRepository.DEFAULT_SUBTITLE_FONT_SIZE)
    val subtitleFontSize: StateFlow<Float> = _subtitleFontSize.asStateFlow()

    private val _subtitleBgAlpha = MutableStateFlow(UserPreferencesRepository.DEFAULT_SUBTITLE_BG_ALPHA)
    val subtitleBgAlpha: StateFlow<Float> = _subtitleBgAlpha.asStateFlow()

    private val _subtitleWidthDp = MutableStateFlow(UserPreferencesRepository.DEFAULT_SUBTITLE_WIDTH_DP)
    val subtitleWidthDp: StateFlow<Int> = _subtitleWidthDp.asStateFlow()

    /**
     * Computes visual width units so CJK (~2.3x wider/denser per char) and Latin scripts
     * truncate at the same screen-line budget, preventing tall CJK boxes and bilingual drift.
     */
    internal fun charVisualWeight(ch: Char): Float {
        val code = ch.code
        val isWide = (code in 0x2E80..0x9FFF) ||
            (code in 0xF900..0xFAFF) ||
            (code in 0xFF00..0xFFEF) ||
            (code in 0xAC00..0xD7AF)
        return if (isWide) 2.3f else 1.0f
    }

    internal fun visualWidth(text: String): Float {
        var total = 0f
        for (ch in text) {
            total += charVisualWeight(ch)
        }
        return total
    }

    /**
     * Merges streaming transcription deltas cleanly for both CJK (no artificial spaces)
     * and space-delimited languages (preserves model-provided leading spaces and subword joins),
     * then trims by visual width so both languages stay compact (~2-4 lines) and time-aligned.
     */
    internal fun mergeSubtitleDelta(
        current: String,
        rawChunk: String,
        isNewTurn: Boolean,
        maxVisualUnits: Float = 105f,
        keepVisualUnits: Float = 78f
    ): String {
        if (rawChunk.isEmpty()) return current

        val merged = if (isNewTurn || current.isEmpty()) {
            val cleaned = rawChunk.trimStart()
            if (cleaned.isEmpty()) return current else cleaned
        } else {
            val trimmedChunk = rawChunk.trim()
            when {
                trimmedChunk.isEmpty() -> current
                trimmedChunk.startsWith(current, ignoreCase = true) -> trimmedChunk
                current.endsWith(rawChunk) -> current
                else -> current + rawChunk
            }
        }

        if (visualWidth(merged) <= maxVisualUnits) return merged

        // Walk backwards from tail until we accumulate keepVisualUnits
        var acc = 0f
        var cutStart = merged.length
        while (cutStart > 0 && acc < keepVisualUnits) {
            cutStart--
            acc += charVisualWeight(merged[cutStart])
        }

        // Snap slightly forward to a natural punctuation or space boundary if nearby
        val searchLimit = (cutStart + 18).coerceAtMost(merged.length - 6)
        val boundaries = charArrayOf('。', '！', '？', '，', '.', '!', '?', ',', ' ')
        var snapIndex = -1
        for (i in cutStart until searchLimit) {
            if (merged[i] in boundaries) {
                snapIndex = i + 1
                break
            }
        }

        val startIndex = if (snapIndex != -1 && snapIndex < merged.length) snapIndex else cutStart
        return merged.substring(startIndex).trimStart()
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

    fun setAppInForeground(inForeground: Boolean) {
        _isAppInForeground.value = inForeground
    }

    fun setCaptureConsentActive(active: Boolean) {
        _isCaptureConsentActive.value = active
    }

    fun appendSubtitleText(textChunk: String) {
        if (textChunk.isEmpty()) return
        synchronized(subtitleLock) {
            silenceJob?.cancel()
            silenceJob = null
            val merged = mergeSubtitleDelta(_liveSubtitleText.value, textChunk, isNewTurn)
            if (merged.isNotEmpty()) {
                isNewTurn = false
                _liveSubtitleText.value = merged
            }
        }
    }

    fun appendSourceSubtitleText(textChunk: String) {
        if (textChunk.isEmpty()) return
        synchronized(subtitleLock) {
            silenceJob?.cancel()
            silenceJob = null
            val merged = mergeSubtitleDelta(
                current = _liveSourceSubtitleText.value,
                rawChunk = textChunk,
                isNewTurn = isNewSourceTurn,
                maxVisualUnits = 85f,
                keepVisualUnits = 62f
            )
            if (merged.isNotEmpty()) {
                isNewSourceTurn = false
                _liveSourceSubtitleText.value = merged
            }
        }
    }

    fun onTurnComplete() {
        synchronized(subtitleLock) {
            isNewTurn = true
            isNewSourceTurn = true
            silenceJob?.cancel()
            silenceJob = repositoryScope.launch {
                delay(4500)
                synchronized(subtitleLock) {
                    if (silenceJob === coroutineContext[Job]) {
                        silenceJob = null
                        _liveSubtitleText.value = ""
                        _liveSourceSubtitleText.value = ""
                    }
                }
            }
        }
    }

    fun clearSubtitle() {
        synchronized(subtitleLock) {
            silenceJob?.cancel()
            silenceJob = null
            _liveSubtitleText.value = ""
            _liveSourceSubtitleText.value = ""
            isNewTurn = true
            isNewSourceTurn = true
        }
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

    fun setDubbingMode(mode: String) {
        _dubbingMode.value = mode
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
        _subtitleBgAlpha.value = alpha.coerceIn(0.0f, 0.95f)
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
