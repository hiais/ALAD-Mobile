package com.alad.app.core.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.util.concurrent.Executors
import kotlin.math.pow
import kotlin.math.tanh

/**
 * Low-latency PCM playback engine for AI dubbed speech.
 *
 * Intentionally does NOT request AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK:
 * - Original media volume is managed explicitly by the Dual Audio Mixer in AudioDubbingForegroundService.
 * - Requesting MAY_DUCK causes double-ducking followed by sudden 2x volume spikes whenever YouTube
 *   reclaims focus on video change, and causes podcast apps to auto-pause.
 */
class AudioPlayerManager(private val context: Context) {
    private val trackLock = Any()
    @Volatile
    private var audioTrack: AudioTrack? = null
    private var playerDispatcher: ExecutorCoroutineDispatcher? = null
    private var playerScope: CoroutineScope? = null
    private var audioChannel: Channel<ByteArray>? = null
    private var playbackJob: Job? = null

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
        private const val MAX_CONSECUTIVE_REBUILDS = 3
        private const val REBUILD_COOLDOWN_MS = 500L
    }

    private fun createAndPlayTrack(): AudioTrack {
        // USAGE_ASSISTANT routes dubbed voice to STREAM_ASSISTANT, keeping it isolated from
        // STREAM_MUSIC so Dual Audio Mixer attenuation of original media never lowers AI speech.
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        val minBufferSize = AudioTrack.getMinBufferSize(SAMPLE_RATE, CHANNEL_CONFIG, AUDIO_FORMAT)
        val bufferSize = maxOf(minBufferSize, 4096 * 2)

        val audioFormat = AudioFormat.Builder()
            .setSampleRate(SAMPLE_RATE)
            .setChannelMask(CHANNEL_CONFIG)
            .setEncoding(AUDIO_FORMAT)
            .build()

        return AudioTrack.Builder()
            .setAudioAttributes(audioAttributes)
            .setAudioFormat(audioFormat)
            .setBufferSizeInBytes(bufferSize)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build().also { track ->
                track.setVolume(if (isDubbingMuted) 0f else 1f)
                track.play()
            }
    }

    private fun rebuildTrackIfAlive(): AudioTrack? {
        if (!isStarted) return null
        return synchronized(trackLock) {
            if (!isStarted) return@synchronized null
            val old = audioTrack
            audioTrack = null
            try { old?.stop() } catch (_: Exception) {}
            try { old?.release() } catch (_: Exception) {}
            try {
                createAndPlayTrack().also { audioTrack = it }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to rebuild AudioTrack after route/dead-object error", e)
                null
            }
        }
    }

    fun start() {
        if (isStarted) return
        isStarted = true

        synchronized(trackLock) {
            audioTrack = createAndPlayTrack()
        }

        val dispatcher = Executors.newSingleThreadExecutor { runnable ->
            Thread({
                try {
                    Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
                } catch (_: Throwable) {}
                runnable.run()
            }, "ALADAudioPlayback")
        }.asCoroutineDispatcher()
        val scope = CoroutineScope(dispatcher + SupervisorJob())
        val channel = Channel<ByteArray>(
            capacity = MAX_BUFFERED_CHUNKS,
            onBufferOverflow = BufferOverflow.DROP_OLDEST
        )
        playerDispatcher = dispatcher
        playerScope = scope
        audioChannel = channel

        playbackJob = scope.launch {
            var scratchBuffer = ByteArray(0)
            var consecutiveRebuilds = 0
            var lastRebuildMs = 0L
            for (chunk in channel) {
                if (!isStarted) break
                if (isDubbingMuted || currentVolume <= 0.01f) {
                    continue
                }

                try {
                    // Perceptual gain curve (vol^1.35 * 1.65) keeps 50%-100% slider range clear and audible
                    // even when OEM STREAM_ASSISTANT speaker index is low, with soft tanh peak protection.
                    val vol = currentVolume.coerceIn(0f, 1f)
                    val gain = vol.toDouble().pow(1.35).toFloat() * 1.65f
                    val evenSize = chunk.size and 0xFFFFFFFE.toInt()
                    if (evenSize <= 0) continue

                    if (scratchBuffer.size < evenSize) {
                        scratchBuffer = ByteArray(evenSize)
                    }
                    val numSamples = evenSize / 2

                    for (i in 0 until numSamples) {
                        val byteIndex = i * 2
                        val low = chunk[byteIndex].toInt() and 0xFF
                        val high = chunk[byteIndex + 1].toInt()
                        val sample = ((high shl 8) or low).toShort().toFloat()

                        val boosted = sample * gain
                        val limited = if (boosted > 28000f || boosted < -28000f) {
                            (tanh((boosted / 32767.0)) * 32767.0).toInt()
                        } else {
                            boosted.toInt()
                        }.coerceIn(-32767, 32767)

                        scratchBuffer[byteIndex] = (limited and 0xFF).toByte()
                        scratchBuffer[byteIndex + 1] = ((limited shr 8) and 0xFF).toByte()
                    }

                    val track = audioTrack
                    val written = track?.write(scratchBuffer, 0, evenSize) ?: AudioTrack.ERROR_DEAD_OBJECT
                    if (written >= 0) {
                        consecutiveRebuilds = 0
                    } else if (written == AudioTrack.ERROR_DEAD_OBJECT && isStarted) {
                        val now = System.currentTimeMillis()
                        if (consecutiveRebuilds < MAX_CONSECUTIVE_REBUILDS &&
                            now - lastRebuildMs >= REBUILD_COOLDOWN_MS
                        ) {
                            consecutiveRebuilds++
                            lastRebuildMs = now
                            Log.w(TAG, "AudioTrack returned ERROR_DEAD_OBJECT (e.g. Bluetooth/route change); rebuilding ($consecutiveRebuilds/$MAX_CONSECUTIVE_REBUILDS)")
                            rebuildTrackIfAlive()?.write(scratchBuffer, 0, evenSize)
                        }
                    }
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
        synchronized(trackLock) {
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
    }

    fun setDubbingAudio(volume: Float, isMuted: Boolean) {
        currentVolume = volume.coerceIn(0f, 1f)
        isDubbingMuted = isMuted
        synchronized(trackLock) {
            try {
                audioTrack?.setVolume(if (isMuted) 0f else 1f)
            } catch (e: Exception) {
                Log.e(TAG, "Error setting dubbing mute state", e)
            }
        }
    }

    fun stop() {
        if (!isStarted) return
        isStarted = false

        val track = synchronized(trackLock) {
            audioTrack.also { audioTrack = null }
        }
        try {
            // Stop first to unblock any in-flight AudioTrack.write() on the playback thread
            track?.stop()
        } catch (e: Exception) {
            Log.w(TAG, "Error stopping audioTrack", e)
        }

        playbackJob?.cancel()
        playbackJob = null
        audioChannel?.close()
        audioChannel = null
        playerScope?.cancel()
        playerScope = null
        try {
            playerDispatcher?.close()
        } catch (_: Exception) {}
        playerDispatcher = null

        try {
            track?.release()
        } catch (e: Exception) {
            Log.w(TAG, "Error releasing audioTrack", e)
        }
    }
}
