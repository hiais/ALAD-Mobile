package com.alad.app.core.audio

import android.annotation.SuppressLint
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.util.Log

class AudioCaptureManager : AudioCaptureSource {
    private var audioRecord: AudioRecord? = null
    @Volatile
    private var isRecording = false
    private var captureThread: Thread? = null

    private var boundProjection: MediaProjection? = null
    private var boundAppUid: Int = -1

    override val backendName: String = "MediaProjection"

    companion object {
        private const val TAG = "AudioCaptureManager"
        const val SAMPLE_RATE = 16000
        const val CHANNEL_CONFIG = AudioFormat.CHANNEL_IN_MONO
        const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT
        val MIN_BUFFER_SIZE = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL_CONFIG, AUDIO_FORMAT)
        const val CHUNK_SIZE = 1280 // 40ms of 16kHz 16-bit mono PCM for ultra-low latency streaming

        /**
         * On Android 14+ (API 34+), request default display capture directly so the system consent
         * dialog does not default to "A single app" (which breaks system-wide audio capture on app switch).
         */
        fun createScreenCaptureIntent(mediaProjectionManager: MediaProjectionManager): Intent {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                mediaProjectionManager.createScreenCaptureIntent(
                    MediaProjectionConfig.createConfigForDefaultDisplay()
                )
            } else {
                mediaProjectionManager.createScreenCaptureIntent()
            }
        }
    }

    fun bind(mediaProjection: MediaProjection, appUid: Int): AudioCaptureManager {
        this.boundProjection = mediaProjection
        this.boundAppUid = appUid
        return this
    }

    override fun start(onAudioData: (ByteArray) -> Unit, onError: (String) -> Unit) {
        val projection = boundProjection
        if (projection == null) {
            onError("MediaProjection not bound")
            return
        }
        startCapture(projection, boundAppUid, onAudioData, onError)
    }

    @SuppressLint("MissingPermission")
    fun startCapture(
        mediaProjection: MediaProjection,
        appUid: Int,
        onAudioData: (ByteArray) -> Unit,
        onError: (String) -> Unit = {}
    ) {
        if (isRecording) return

        try {
            val configBuilder = AudioPlaybackCaptureConfiguration.Builder(mediaProjection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)

            if (appUid > 0) {
                configBuilder.excludeUid(appUid)
            }

            val config = configBuilder.build()

            val format = AudioFormat.Builder()
                .setEncoding(AUDIO_FORMAT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(CHANNEL_CONFIG)
                .build()

            val minBuf = if (MIN_BUFFER_SIZE > 0) MIN_BUFFER_SIZE else CHUNK_SIZE * 4
            val bufferSize = maxOf(minBuf, CHUNK_SIZE * 4)

            val record = AudioRecord.Builder()
                .setAudioFormat(format)
                .setAudioPlaybackCaptureConfig(config)
                .setBufferSizeInBytes(bufferSize)
                .build()

            if (record.state != AudioRecord.STATE_INITIALIZED) {
                Log.e(TAG, "AudioRecord failed to initialize! State: ${record.state}")
                record.release()
                onError("AudioRecord initialization failed")
                return
            }

            audioRecord = record
            record.startRecording()
            isRecording = true
            Log.d(TAG, "AudioPlaybackCapture started. Recording state: ${record.recordingState}")

            captureThread = Thread({
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
                val buffer = ByteArray(CHUNK_SIZE)
                var consecutiveErrors = 0
                while (isRecording) {
                    val read = try {
                        audioRecord?.read(buffer, 0, buffer.size) ?: AudioRecord.ERROR_INVALID_OPERATION
                    } catch (e: Exception) {
                        Log.e(TAG, "AudioRecord read exception", e)
                        AudioRecord.ERROR_INVALID_OPERATION
                    }

                    if (read > 0) {
                        consecutiveErrors = 0
                        // Reuse buffer directly on full-chunk reads (onAudioData consumes synchronously; avoids 25Hz GC)
                        onAudioData(if (read == buffer.size) buffer else buffer.copyOf(read))
                    } else if (read < 0 && isRecording) {
                        consecutiveErrors++
                        Log.w(TAG, "AudioRecord read error code: $read (count=$consecutiveErrors)")
                        if (read == AudioRecord.ERROR_DEAD_OBJECT || consecutiveErrors >= 5) {
                            isRecording = false
                            onError("Audio capture interrupted (code=$read)")
                            break
                        }
                        try { Thread.sleep(20) } catch (_: InterruptedException) { break }
                    }
                }
            }, "AudioCaptureThread").also { it.start() }
        } catch (e: Exception) {
            Log.e(TAG, "Error starting capture", e)
            isRecording = false
            onError("Capture start failed: ${e.message}")
        }
    }

    override fun stop() {
        stopCapture()
    }

    fun stopCapture() {
        isRecording = false
        try {
            audioRecord?.stop()
        } catch (e: Exception) {
            Log.w(TAG, "Error stopping audioRecord", e)
        }
        try {
            captureThread?.join(300)
        } catch (_: InterruptedException) {}
        captureThread = null
        try {
            audioRecord?.release()
        } catch (e: Exception) {
            Log.w(TAG, "Error releasing audioRecord", e)
        }
        audioRecord = null
    }
}
