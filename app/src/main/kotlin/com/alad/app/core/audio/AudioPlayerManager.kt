package com.alad.app.core.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

class AudioPlayerManager(private val context: Context) {
    private var audioTrack: AudioTrack? = null
    private var audioManager: AudioManager? = null
    private var focusRequest: AudioFocusRequest? = null

    private var playerScope: CoroutineScope? = null
    private var audioChannel: Channel<ByteArray>? = null
    private var playbackJob: Job? = null

    private var initialMusicVolume: Int = -1
    private var maxMusicVolume: Int = 15

    @Volatile private var isStarted: Boolean = false
    @Volatile private var currentVolume: Float = 1.0f
    @Volatile private var isDubbingMuted: Boolean = false

    companion object {
        private const val TAG = "AudioPlayerManager"
        private const val SAMPLE_RATE = 24000
        private const val CHANNEL_CONFIG = AudioFormat.CHANNEL_OUT_MONO
        private const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT
        // Bounded buffer (~32 chunks) to avoid unbounded latency drift on network hiccups
        private const val MAX_BUFFERED_CHUNKS = 32
    }

    fun start() {
        if (isStarted) return
        isStarted = true

        audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

        try {
            initialMusicVolume = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: -1
            maxMusicVolume = audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 15
            if (initialMusicVolume <= 0) {
                initialMusicVolume = (maxMusicVolume * 0.7f).toInt().coerceAtLeast(1)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not query STREAM_MUSIC volume", e)
        }

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(audioAttributes)
                .setAcceptsDelayedFocusGain(true)
                .setOnAudioFocusChangeListener { }
                .build()
            audioManager?.requestAudioFocus(focusRequest!!)
        } else {
            @Suppress("DEPRECATION")
            audioManager?.requestAudioFocus(
                { },
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
            )
        }

        val minBufferSize = AudioTrack.getMinBufferSize(SAMPLE_RATE, CHANNEL_CONFIG, AUDIO_FORMAT)
        val bufferSize = maxOf(minBufferSize, 4096 * 2)

        val audioFormat = AudioFormat.Builder()
            .setSampleRate(SAMPLE_RATE)
            .setChannelMask(CHANNEL_CONFIG)
            .setEncoding(AUDIO_FORMAT)
            .build()

        val track = AudioTrack.Builder()
            .setAudioAttributes(audioAttributes)
            .setAudioFormat(audioFormat)
            .setBufferSizeInBytes(bufferSize)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()

        // Keep hardware gain fixed at 1.0 when unmuted; use single software gain curve to avoid vol^3 attenuation
        track.setVolume(if (isDubbingMuted) 0f else 1f)
        track.play()
        audioTrack = track

        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val channel = Channel<ByteArray>(
            capacity = MAX_BUFFERED_CHUNKS,
            onBufferOverflow = BufferOverflow.DROP_OLDEST
        )
        playerScope = scope
        audioChannel = channel

        playbackJob = scope.launch {
            for (chunk in channel) {
                if (isDubbingMuted || currentVolume <= 0.01f) {
                    continue
                }

                try {
                    val vol = currentVolume.coerceIn(0f, 1f)
                    val gain = vol * vol * 1.35f
                    val evenSize = chunk.size and 0xFFFFFFFE.toInt()
                    if (evenSize <= 0) continue

                    val processedChunk = ByteArray(evenSize)
                    val numSamples = evenSize / 2

                    for (i in 0 until numSamples) {
                        val byteIndex = i * 2
                        val low = chunk[byteIndex].toInt() and 0xFF
                        val high = chunk[byteIndex + 1].toInt()
                        val sample = ((high shl 8) or low).toShort().toFloat()

                        val scaled = (sample * gain).coerceIn(-32767f, 32767f).toInt()
                        processedChunk[byteIndex] = (scaled and 0xFF).toByte()
                        processedChunk[byteIndex + 1] = ((scaled shr 8) and 0xFF).toByte()
                    }

                    audioTrack?.write(processedChunk, 0, processedChunk.size)
                } catch (e: Exception) {
                    Log.e(TAG, "Error writing audio chunk", e)
                }
            }
        }
    }

    fun playAudioData(data: ByteArray) {
        if (!isStarted) return
        audioChannel?.trySend(data)
    }

    /**
     * Immediately drops queued audio and flushes the AudioTrack on Gemini barge-in/interruption.
     */
    fun flush() {
        val channel = audioChannel
        if (channel != null) {
            while (channel.tryReceive().isSuccess) {
                // Drain stale chunks
            }
        }
        try {
            audioTrack?.let { track ->
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    track.pause()
                    track.flush()
                    track.play()
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error flushing AudioTrack", e)
        }
    }

    fun setDubbingAudio(volume: Float, isMuted: Boolean) {
        currentVolume = volume.coerceIn(0f, 1f)
        isDubbingMuted = isMuted
        try {
            audioTrack?.setVolume(if (isMuted) 0f else 1f)
        } catch (e: Exception) {
            Log.e(TAG, "Error setting dubbing mute state", e)
        }
    }

    fun setOriginalMediaAudio(volumeRatio: Float, isMuted: Boolean) {
        try {
            val baseVol = if (initialMusicVolume > 0) initialMusicVolume else (maxMusicVolume * 0.7f).toInt()
            val targetVolume = if (isMuted) {
                0
            } else {
                (baseVol * volumeRatio.coerceIn(0f, 1f)).toInt().coerceIn(0, maxMusicVolume)
            }
            audioManager?.setStreamVolume(AudioManager.STREAM_MUSIC, targetVolume, 0)
        } catch (e: Exception) {
            Log.w(TAG, "Error adjusting STREAM_MUSIC volume", e)
        }
    }

    fun stop() {
        if (!isStarted) return
        isStarted = false

        if (initialMusicVolume >= 0) {
            try {
                audioManager?.setStreamVolume(AudioManager.STREAM_MUSIC, initialMusicVolume, 0)
            } catch (e: Exception) {
                Log.w(TAG, "Error restoring STREAM_MUSIC volume", e)
            }
        }

        playbackJob?.cancel()
        playbackJob = null
        audioChannel?.close()
        audioChannel = null
        playerScope?.cancel()
        playerScope = null

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { audioManager?.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            audioManager?.abandonAudioFocus { }
        }
        focusRequest = null

        try {
            audioTrack?.stop()
            audioTrack?.release()
        } catch (e: Exception) {
            Log.w(TAG, "Error stopping audioTrack", e)
        }
        audioTrack = null
    }
}
