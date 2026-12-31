package com.alad.app.core.audio.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.util.Log
import com.alad.app.core.audio.AudioCaptureManager
import com.alad.app.core.audio.AudioCaptureSource
import rikka.shizuku.Shizuku
import java.io.IOException

/**
 * AudioCaptureSource backed by Shizuku UserService (AudioPolicy LOOP_BACK_RENDER + pipe IPC).
 * Captures internal audio with zero MediaProjection prompt and bypasses ALLOW_CAPTURE_BY_SYSTEM.
 */
class ShizukuAudioCaptureSource(
    private val context: Context,
    private val excludeUid: Int
) : AudioCaptureSource {

    override val backendName: String = "Shizuku"

    companion object {
        private const val TAG = "ShizukuCaptureSource"
        private const val SERVICE_VERSION = 3
    }

    @Volatile private var isActive = false
    @Volatile private var remoteService: IShizukuAudioCapture? = null
    @Volatile private var readFd: ParcelFileDescriptor? = null
    private var readerThread: Thread? = null
    private var boundArgs: Shizuku.UserServiceArgs? = null
    private var activeConnection: ServiceConnection? = null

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
                        val fd = service.startCapture(excludeUid, AudioCaptureManager.SAMPLE_RATE)
                        if (fd == null) {
                            if (isActive) {
                                isActive = false
                                onError("Shizuku AudioPolicy capture failed to initialize")
                            }
                            return@Thread
                        }
                        readFd = fd
                        Log.i(TAG, "Shizuku PCM pipe opened, reading 16kHz stream...")

                        ParcelFileDescriptor.AutoCloseInputStream(fd).use { input ->
                            val chunk = ByteArray(AudioCaptureManager.CHUNK_SIZE)
                            var offset = 0
                            while (isActive) {
                                val bytesRead = input.read(chunk, offset, chunk.size - offset)
                                if (bytesRead < 0) {
                                    if (isActive) {
                                        Log.w(TAG, "Shizuku PCM pipe reached EOF")
                                        isActive = false
                                        onError("Shizuku audio stream ended unexpectedly")
                                    }
                                    break
                                }
                                offset += bytesRead
                                if (offset == chunk.size) {
                                    // onAudioData consumes synchronously (Base64 + RMS), avoiding 25Hz array copies
                                    onAudioData(chunk)
                                    offset = 0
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
                    }
                }, "ShizukuAudioReader").also { it.start() }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                remoteService = null
                if (isActive) {
                    isActive = false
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
