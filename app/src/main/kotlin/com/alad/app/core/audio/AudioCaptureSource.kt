package com.alad.app.core.audio

/**
 * Abstraction for internal system audio capture backends
 * (e.g., Shizuku privileged AudioPolicy loopback vs MediaProjection AudioPlaybackCapture).
 */
interface AudioCaptureSource {
    val backendName: String

    /**
     * True when this capture backend intercepts original media audio (ROUTE_FLAG_LOOP_BACK)
     * and re-renders it through an internal USAGE_MEDIA passthrough AudioTrack with software
     * volume control — eliminating any need to mutate global STREAM_MUSIC or use STREAM_ASSISTANT.
     */
    val handlesOriginalAudioPassthrough: Boolean get() = false

    fun setOriginalAudioVolume(ratio: Float, isMuted: Boolean) {}

    fun start(onAudioData: (ByteArray) -> Unit, onError: (String) -> Unit)
    fun stop()
}
