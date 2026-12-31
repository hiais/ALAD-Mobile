package com.alad.app.core.audio.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.Process
import android.util.Log
import com.alad.app.core.audio.AudioCaptureManager
import com.alad.app.core.audio.AudioCaptureSource
import com.alad.app.core.audio.AudioUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku
import java.io.IOException
import java.util.concurrent.Executors

/**
 * AudioCaptureSource backed by Shizuku UserService (AudioPolicy ROUTE_FLAG_LOOP_BACK + 48kHz stereo pipe).
 *
 * Architecture (True Dual-Track USAGE_MEDIA Mixer):
 * 1. Intercepts original media audio at 48kHz stereo (0 dB pristine PCM, zero speaker attenuation).
 * 2. Re-renders original media through an internal low-latency USAGE_MEDIA AudioTrack with smooth
 *    perceptual software volume control (0% mute still feeds 100% lossless audio to Gemini).
 * 3. Downsamples 48kHz stereo -> 16kHz mono (exact 3:1 boxcar low-pass) in 40ms chunks for Gemini.
 * 4. Because ALAD+'s own UID is excluded from the AudioPolicy mix, both original passthrough and
 *    AI dubbing share STREAM_MUSIC natively with zero echo loop and unified hardware volume control.
 */
class ShizukuAudioCaptureSource(
    private val context: Context,
    private val excludeUid: Int
) : AudioCaptureSource {

    override val backendName: String = "Shizuku"
    override val handlesOriginalAudioPassthrough: Boolean = true

    companion object {
        private const val TAG = "ShizukuCaptureSource"
        private const val SERVICE_VERSION = 5
        private const val CAPTURE_SAMPLE_RATE = 48000
        private const val CAPTURE_CHANNELS = 2
        // 20ms of 48kHz 16-bit stereo PCM = 960 frames * 4 bytes/frame = 3840 bytes
        private const val STEREO_CHUNK_BYTES = 3840
        private const val MAX_PASSTHROUGH_CHUNKS = 6
        private const val MAX_CONSECUTIVE_REBUILDS = 3
        private const val REBUILD_COOLDOWN_MS = 500L
    }

    @Volatile private var isActive = false
    @Volatile private var remoteService: IShizukuAudioCapture? = null
    @Volatile private var readFd: ParcelFileDescriptor? = null
    private var readerThread: Thread? = null
    private var boundArgs: Shizuku.UserServiceArgs? = null
    private var activeConnection: ServiceConnection? = null

    // Original media passthrough AudioTrack (USAGE_MEDIA, 48kHz stereo)
    private val passthroughLock = Any()
    @Volatile private var passthroughTrack: AudioTrack? = null
    private var passthroughDispatcher: ExecutorCoroutineDispatcher? = null
    private var passthroughScope: CoroutineScope? = null
    private var passthroughChannel: Channel<ByteArray>? = null
    private var passthroughJob: Job? = null

    @Volatile private var originalVolumeRatio: Float = 0.30f
    @Volatile private var isOriginalMuted: Boolean = false
    @Volatile private var effectiveOriginalGain: Float = AudioUtils.perceptualOriginalGain(0.30f)

    override fun setOriginalAudioVolume(ratio: Float, isMuted: Boolean) {
        originalVolumeRatio = ratio.coerceIn(0f, 1f)
        isOriginalMuted = isMuted
        val gain = if (isMuted) 0f else AudioUtils.perceptualOriginalGain(originalVolumeRatio)
        effectiveOriginalGain = gain
        if (gain <= 0f) {
            val ch = passthroughChannel
            if (ch != null) {
                while (ch.tryReceive().isSuccess) {
                    // Drop stale pre-mute frames
                }
            }
        }
        synchronized(passthroughLock) {
            try {
                passthroughTrack?.let { track ->
                    track.setVolume(gain)
                    if (gain <= 0f) {
                        if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                            track.pause()
                            track.flush()
                        }
                    } else if (track.playState != AudioTrack.PLAYSTATE_PLAYING) {
                        track.play()
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Error setting passthrough original volume", e)
            }
        }
    }

    private fun createAndPlayPassthroughTrack(): AudioTrack {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()

        val format = AudioFormat.Builder()
            .setSampleRate(CAPTURE_SAMPLE_RATE)
            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .build()

        val minBuf = AudioTrack.getMinBufferSize(
            CAPTURE_SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        // ~60ms buffer (3 * 20ms chunks) balances low latency with glitch-free background playback
        val bufferSize = maxOf(minBuf, STEREO_CHUNK_BYTES * 3)

        return AudioTrack.Builder()
            .setAudioAttributes(attrs)
            .setAudioFormat(format)
            .setBufferSizeInBytes(bufferSize)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build().also { track ->
                val gain = effectiveOriginalGain
                track.setVolume(gain)
                if (gain > 0f) {
                    track.play()
                }
            }
    }

    private fun rebuildPassthroughTrackIfAlive(): AudioTrack? {
        if (!isActive) return null
        return synchronized(passthroughLock) {
            if (!isActive) return@synchronized null
            val old = passthroughTrack
            passthroughTrack = null
            try { old?.stop() } catch (_: Exception) {}
            try { old?.release() } catch (_: Exception) {}
            try {
                createAndPlayPassthroughTrack().also { passthroughTrack = it }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to rebuild passthrough AudioTrack", e)
                null
            }
        }
    }

    private fun startPassthroughPlayer() {
        stopPassthroughPlayer()
        synchronized(passthroughLock) {
            passthroughTrack = createAndPlayPassthroughTrack()
        }
        val dispatcher = Executors.newSingleThreadExecutor { runnable ->
            Thread({
                try {
                    Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
                } catch (_: Throwable) {}
                runnable.run()
            }, "ALADOriginalPassthrough")
        }.asCoroutineDispatcher()
        val scope = CoroutineScope(dispatcher + SupervisorJob())
        val channel = Channel<ByteArray>(
            capacity = MAX_PASSTHROUGH_CHUNKS,
            onBufferOverflow = BufferOverflow.DROP_OLDEST
        )
        passthroughDispatcher = dispatcher
        passthroughScope = scope
        passthroughChannel = channel

        passthroughJob = scope.launch {
            var consecutiveRebuilds = 0
            var lastRebuildMs = 0L
            for (stereoChunk in channel) {
                if (!isActive) break
                val track = passthroughTrack
                val written = try {
                    track?.write(stereoChunk, 0, stereoChunk.size) ?: AudioTrack.ERROR_DEAD_OBJECT
                } catch (e: Exception) {
                    Log.w(TAG, "Passthrough write error: ${e.message}")
                    AudioTrack.ERROR_INVALID_OPERATION
                }
                if (written >= 0) {
                    consecutiveRebuilds = 0
                } else if (written == AudioTrack.ERROR_DEAD_OBJECT && isActive) {
                    val now = System.currentTimeMillis()
                    if (consecutiveRebuilds < MAX_CONSECUTIVE_REBUILDS &&
                        now - lastRebuildMs >= REBUILD_COOLDOWN_MS
                    ) {
                        consecutiveRebuilds++
                        lastRebuildMs = now
                        Log.w(TAG, "Passthrough AudioTrack ERROR_DEAD_OBJECT (route change); rebuilding ($consecutiveRebuilds/$MAX_CONSECUTIVE_REBUILDS)")
                        try {
                            rebuildPassthroughTrackIfAlive()?.write(stereoChunk, 0, stereoChunk.size)
                        } catch (_: Exception) {}
                    }
                }
            }
        }
    }

    private fun stopPassthroughPlayer() {
        val track = synchronized(passthroughLock) {
            passthroughTrack.also { passthroughTrack = null }
        }
        try {
            track?.stop()
        } catch (_: Exception) {}
        passthroughJob?.cancel()
        passthroughJob = null
        passthroughChannel?.close()
        passthroughChannel = null
        passthroughScope?.cancel()
        passthroughScope = null
        try {
            passthroughDispatcher?.close()
        } catch (_: Exception) {}
        passthroughDispatcher = null
        try {
            track?.release()
        } catch (_: Exception) {}
    }

    override fun start(onAudioData: (ByteArray) -> Unit, onError: (String) -> Unit) {
        if (isActive) return
        if (!ShizukuHelper.hasPermission()) {
            onError("Shizuku permission not granted")
            return
        }

        isActive = true
        val args = Shizuku.UserServiceArgs(
            ComponentName(context.packageName, ShizukuAudioCaptureService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("shizuku_audio")
            .debuggable(false)
            .version(SERVICE_VERSION)
        boundArgs = args

        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                if (!isActive || binder == null || !binder.pingBinder()) {
                    if (isActive) {
                        isActive = false
                        onError("Shizuku audio service binder dead")
                    }
                    return
                }

                val service = IShizukuAudioCapture.Stub.asInterface(binder)
                remoteService = service

                readerThread = Thread({
                    try {
                        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
                    } catch (_: Throwable) {}
                    try {
                        val fd = service.startCaptureEx(
                            excludeUid,
                            CAPTURE_SAMPLE_RATE,
                            CAPTURE_CHANNELS,
                            true
                        )
                        if (fd == null) {
                            if (isActive) {
                                isActive = false
                                onError("Shizuku AudioPolicy capture failed to initialize")
                            }
                            return@Thread
                        }
                        readFd = fd
                        startPassthroughPlayer()
                        Log.i(TAG, "Shizuku LOOP_BACK 48kHz stereo pipe opened (dual USAGE_MEDIA software mixer active)")

                        ParcelFileDescriptor.AutoCloseInputStream(fd).use { input ->
                            val stereoChunk = ByteArray(STEREO_CHUNK_BYTES)
                            val geminiChunk = ByteArray(AudioCaptureManager.CHUNK_SIZE) // 1280 bytes = 40ms @ 16kHz mono
                            var stereoOffset = 0
                            var geminiOffset = 0

                            while (isActive) {
                                val bytesRead = input.read(
                                    stereoChunk,
                                    stereoOffset,
                                    stereoChunk.size - stereoOffset
                                )
                                if (bytesRead < 0) {
                                    if (isActive) {
                                        Log.w(TAG, "Shizuku PCM pipe reached EOF")
                                        isActive = false
                                        onError("Shizuku audio stream ended unexpectedly")
                                    }
                                    break
                                }
                                stereoOffset += bytesRead
                                if (stereoOffset == stereoChunk.size) {
                                    // 1. Feed original 48kHz stereo audio to internal USAGE_MEDIA passthrough track
                                    if (!isOriginalMuted && effectiveOriginalGain > 0f) {
                                        passthroughChannel?.trySend(stereoChunk.copyOf())
                                    }

                                    // 2. Downsample 20ms 48kHz stereo -> 20ms 16kHz mono (640 bytes); emit every 40ms (1280 bytes)
                                    val written = AudioUtils.downsample48kStereoTo16kMono(
                                        stereo48k = stereoChunk,
                                        inputBytes = stereoChunk.size,
                                        mono16kOut = geminiChunk,
                                        outOffset = geminiOffset
                                    )
                                    geminiOffset += written
                                    if (geminiOffset >= geminiChunk.size) {
                                        onAudioData(geminiChunk)
                                        geminiOffset = 0
                                    }
                                    stereoOffset = 0
                                }
                            }
                        }
                    } catch (e: IOException) {
                        if (isActive) {
                            Log.e(TAG, "Shizuku PCM pipe read error", e)
                            isActive = false
                            onError("Shizuku audio pipe error: ${e.message}")
                        }
                    } catch (t: Throwable) {
                        if (isActive) {
                            Log.e(TAG, "Shizuku audio service error", t)
                            isActive = false
                            onError("Shizuku capture error: ${t.message}")
                        }
                    } finally {
                        stopPassthroughPlayer()
                    }
                }, "ShizukuAudioReader").also { it.start() }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                remoteService = null
                if (isActive) {
                    isActive = false
                    stopPassthroughPlayer()
                    onError("Shizuku audio service disconnected")
                }
            }
        }
        activeConnection = connection

        try {
            Shizuku.bindUserService(args, connection)
        } catch (t: Throwable) {
            isActive = false
            boundArgs = null
            activeConnection = null
            Log.e(TAG, "Failed to bind Shizuku UserService", t)
            onError("Failed to bind Shizuku service: ${t.message}")
        }
    }

    override fun stop() {
        isActive = false
        stopPassthroughPlayer()
        try {
            remoteService?.stopCapture()
        } catch (_: Throwable) {}
        try {
            remoteService?.destroy()
        } catch (_: Throwable) {}
        try {
            readFd?.close()
        } catch (_: Throwable) {}
        readFd = null

        try {
            readerThread?.join(300)
        } catch (_: InterruptedException) {}
        readerThread = null

        val args = boundArgs
        val conn = activeConnection
        boundArgs = null
        activeConnection = null
        remoteService = null

        if (args != null && conn != null) {
            try {
                Shizuku.unbindUserService(args, conn, true)
            } catch (t: Throwable) {
                Log.w(TAG, "Error unbinding Shizuku UserService: ${t.message}")
            }
        }
    }
}
