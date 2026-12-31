package com.alad.app.core.audio

/**
 * Abstraction for internal system audio capture backends
 * (e.g., Shizuku privileged AudioPolicy loopback vs MediaProjection AudioPlaybackCapture).
 */
interface AudioCaptureSource {
    val backendName: String
    fun start(onAudioData: (ByteArray) -> Unit, onError: (String) -> Unit)
    fun stop()
}
