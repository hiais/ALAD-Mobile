package com.alad.app.core.audio.shizuku

import android.annotation.SuppressLint
import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.os.Binder
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.Process
import android.util.Log
import androidx.annotation.Keep
import java.io.FileOutputStream

/**
 * Runs inside Shizuku's privileged UserService process (UID 2000 shell).
 * Registers a non-hijacking AudioPolicy (ROUTE_FLAG_LOOP_BACK_RENDER) with
 * allowPrivilegedPlaybackCapture(true) and UID echo exclusion, then streams 16kHz PCM
 * back to the app process via a ParcelFileDescriptor pipe.
 */
@Keep
class ShizukuAudioCaptureService : IShizukuAudioCapture.Stub {

    private val injectedContext: Context?

    @Keep
    constructor() {
        this.injectedContext = null
    }

    @Keep
    constructor(context: Context) {
        this.injectedContext = context
    }

    companion object {
        private const val TAG = "ShizukuAudioCaptureSvc"
        private const val CHUNK_SIZE = 1280
        private const val SHELL_PACKAGE = "com.android.shell"
    }

    private val cleanupLock = Any()
    @Volatile
    private var isRunning = false
    @Volatile
    private var pumpThread: Thread? = null
    @Volatile
    private var audioRecord: AudioRecord? = null
    @Volatile
    private var audioPolicy: Any? = null
    @Volatile
    private var audioManager: AudioManager? = null
    @Volatile
    private var writeFd: ParcelFileDescriptor? = null

    @Synchronized
    @SuppressLint("MissingPermission")
    override fun startCapture(excludeUid: Int, sampleRate: Int): ParcelFileDescriptor? {
        return startCaptureEx(excludeUid, sampleRate, 1, false)
    }

    @Synchronized
    @SuppressLint("MissingPermission")
    override fun startCaptureEx(
        excludeUid: Int,
        sampleRate: Int,
        channelCount: Int,
        loopBackOnly: Boolean
    ): ParcelFileDescriptor? {
        val identity = Binder.clearCallingIdentity()
        try {
            return startCaptureAsShell(excludeUid, sampleRate, channelCount, loopBackOnly)
        } finally {
            Binder.restoreCallingIdentity(identity)
        }
    }

    @SuppressLint("MissingPermission")
    private fun startCaptureAsShell(
        excludeUid: Int,
        sampleRate: Int,
        channelCount: Int,
        loopBackOnly: Boolean
    ): ParcelFileDescriptor? {
        stopCaptureInternal()

        val rate = if (sampleRate > 0) sampleRate else 16000
        val channels = if (channelCount == 2) 2 else 1
        val channelMask = if (channels == 2) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
        // 20ms stereo @ 48kHz = 3840 bytes; 40ms mono @ 16kHz = 1280 bytes
        val chunkBytes = if (rate == 48000 && channels == 2) 3840 else CHUNK_SIZE
        try {
            val ctx = buildShellContext()
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            audioManager = am

            val policyCls = Class.forName("android.media.audiopolicy.AudioPolicy")
            val policyBuilderCls = Class.forName("android.media.audiopolicy.AudioPolicy\$Builder")
            val mixCls = Class.forName("android.media.audiopolicy.AudioMix")
            val mixBuilderCls = Class.forName("android.media.audiopolicy.AudioMix\$Builder")
            val ruleCls = Class.forName("android.media.audiopolicy.AudioMixingRule")
            val ruleBuilderCls = Class.forName("android.media.audiopolicy.AudioMixingRule\$Builder")

            val routeFlag = if (loopBackOnly) {
                getStaticInt(mixCls, "ROUTE_FLAG_LOOP_BACK", 0x2)
            } else {
                getStaticInt(mixCls, "ROUTE_FLAG_LOOP_BACK_RENDER", 0x3)
            }
            val ruleMatchUsage = getStaticInt(ruleCls, "RULE_MATCH_ATTRIBUTE_USAGE", 0x1)
            val ruleMatchUid = getStaticInt(ruleCls, "RULE_MATCH_UID", 0x4)

            val ruleBuilder = ruleBuilderCls.getConstructor().newInstance()
            val addRuleMethod = ruleBuilderCls.getMethod("addRule", AudioAttributes::class.java, Int::class.javaPrimitiveType)
            for (usage in intArrayOf(
                AudioAttributes.USAGE_MEDIA,
                AudioAttributes.USAGE_GAME,
                AudioAttributes.USAGE_UNKNOWN
            )) {
                val attr = AudioAttributes.Builder().setUsage(usage).build()
                addRuleMethod.invoke(ruleBuilder, attr, ruleMatchUsage)
            }

            // allowPrivilegedPlaybackCapture(true) is ONLY valid for <=16kHz mono LOOP_BACK_RENDER mixes
            // (AOSP AudioMix.Builder.build() hard-caps privileged capture to 16kHz/1ch).
            // For 48kHz stereo ROUTE_FLAG_LOOP_BACK, UID 2000 (shell) uses MODIFY_AUDIO_ROUTING directly.
            if (!loopBackOnly && rate <= 16000 && channels == 1) {
                try {
                    ruleBuilderCls.getMethod("allowPrivilegedPlaybackCapture", Boolean::class.javaPrimitiveType)
                        .invoke(ruleBuilder, true)
                } catch (e: NoSuchMethodException) {
                    Log.w(TAG, "allowPrivilegedPlaybackCapture not present on SDK ${Build.VERSION.SDK_INT}")
                }
            }

            // Exclude ALAD+ app UID so neither original passthrough nor AI dubbing feeds back into capture
            if (excludeUid > 0) {
                ruleBuilderCls.getMethod("excludeMixRule", Int::class.javaPrimitiveType, Any::class.java)
                    .invoke(ruleBuilder, ruleMatchUid, Integer.valueOf(excludeUid))
            }

            val mixingRule = ruleBuilderCls.getMethod("build").invoke(ruleBuilder)

            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(rate)
                .setChannelMask(channelMask)
                .build()

            val mixBuilder = mixBuilderCls.getConstructor(ruleCls).newInstance(mixingRule)
            mixBuilderCls.getMethod("setFormat", AudioFormat::class.java).invoke(mixBuilder, format)
            mixBuilderCls.getMethod("setRouteFlags", Int::class.javaPrimitiveType).invoke(mixBuilder, routeFlag)
            val audioMix = mixBuilderCls.getMethod("build").invoke(mixBuilder)
                ?: throw IllegalStateException("AudioMix.Builder.build() returned null")

            val policyBuilder = policyBuilderCls.getConstructor(Context::class.java).newInstance(ctx)
            policyBuilderCls.getMethod("addMix", mixCls).invoke(policyBuilder, audioMix)
            val policy = policyBuilderCls.getMethod("build").invoke(policyBuilder)
                ?: throw IllegalStateException("AudioPolicy.Builder.build() returned null")

            val registerStatus = AudioManager::class.java
                .getMethod("registerAudioPolicy", policyCls)
                .invoke(am, policy) as Int

            if (registerStatus != 0) {
                Log.e(TAG, "registerAudioPolicy failed with status=$registerStatus")
                return null
            }
            audioPolicy = policy

            val record = createAudioRecordForMix(
                policyCls, mixCls, policy, audioMix, ctx, format, rate, channelMask, chunkBytes
            )
            if (record == null || record.state != AudioRecord.STATE_INITIALIZED) {
                Log.e(TAG, "Failed to initialize AudioRecord sink (state=${record?.state})")
                record?.release()
                stopCaptureInternal()
                return null
            }
            audioRecord = record

            val pipe = ParcelFileDescriptor.createPipe()
            val readEnd = pipe[0]
            val writeEnd = pipe[1]
            writeFd = writeEnd

            record.startRecording()
            isRunning = true
            Log.i(TAG, "Shizuku AudioPolicy capture started (rate=$rate, ch=$channels, loopBackOnly=$loopBackOnly, excludeUid=$excludeUid)")

            val myPolicy = policy
            pumpThread = Thread({
                try {
                    Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
                } catch (_: Throwable) {}
                val buf = ByteArray(chunkBytes)
                var abnormalExit = false
                try {
                    FileOutputStream(writeEnd.fileDescriptor).use { out ->
                        var consecutiveErrors = 0
                        while (isRunning) {
                            val read = record.read(buf, 0, buf.size)
                            if (read > 0) {
                                consecutiveErrors = 0
                                out.write(buf, 0, read)
                            } else if (read < 0 && isRunning) {
                                consecutiveErrors++
                                if (read == AudioRecord.ERROR_DEAD_OBJECT || consecutiveErrors >= 5) {
                                    Log.e(TAG, "AudioRecord read failed permanently: $read")
                                    abnormalExit = true
                                    break
                                }
                                try { Thread.sleep(15) } catch (_: InterruptedException) { break }
                            }
                        }
                    }
                } catch (e: Exception) {
                    if (isRunning) {
                        Log.w(TAG, "Pipe write ended (client process likely died): ${e.message}")
                        abnormalExit = true
                    }
                } finally {
                    // Only clear/cleanup if this thread still owns the active policy (prevents late thread killing a newer session)
                    if (audioPolicy === myPolicy) {
                        isRunning = false
                        if (abnormalExit || audioPolicy != null) {
                            val identity = Binder.clearCallingIdentity()
                            try {
                                cleanupAudioResources(expectedPolicy = myPolicy)
                            } finally {
                                Binder.restoreCallingIdentity(identity)
                            }
                        }
                    }
                }
            }, "ShizukuAudioPump").also { it.start() }

            return readEnd
        } catch (t: Throwable) {
            Log.e(TAG, "startCapture failed", t)
            stopCaptureInternal()
            return null
        }
    }

    @SuppressLint("MissingPermission")
    private fun createAudioRecordForMix(
        policyCls: Class<*>,
        mixCls: Class<*>,
        policy: Any,
        audioMix: Any,
        ctx: Context,
        format: AudioFormat,
        sampleRate: Int,
        channelMask: Int,
        chunkBytes: Int
    ): AudioRecord? {
        // Android 17+ verified path: 2-arg createAudioRecordSink(AudioMix, AudioRecord.Builder)
        // ensures AttributionSource matches UID 2000 (com.android.shell)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                val createSink2 = policyCls.getMethod("createAudioRecordSink", mixCls, AudioRecord.Builder::class.java)
                val recBuilder = AudioRecord.Builder().setContext(ctx)
                return createSink2.invoke(policy, audioMix, recBuilder) as? AudioRecord
            } catch (_: NoSuchMethodException) {
                // Fall through to older API path
            }

            // Fallback for Android 12-16: extract mix AudioAttributes and build with explicit shell context
            try {
                val getAttrs = policyCls.declaredMethods.firstOrNull {
                    it.name == "getRecordAudioAttributesForMix" && it.parameterCount == 2
                }
                if (getAttrs != null) {
                    getAttrs.isAccessible = true
                    val recAttrs = getAttrs.invoke(policy, audioMix, null) as AudioAttributes
                    val minBuf = AudioRecord.getMinBufferSize(
                        sampleRate,
                        channelMask,
                        AudioFormat.ENCODING_PCM_16BIT
                    ).coerceAtLeast(chunkBytes * 4)
                    val recBuilder = AudioRecord.Builder()
                        .setContext(ctx)
                        .setAudioFormat(format)
                        .setBufferSizeInBytes(maxOf(minBuf, chunkBytes * 4))
                    AudioRecord.Builder::class.java
                        .getMethod("setAudioAttributes", AudioAttributes::class.java)
                        .invoke(recBuilder, recAttrs)
                    return recBuilder.build()
                }
            } catch (e: Throwable) {
                Log.w(TAG, "getRecordAudioAttributesForMix fallback failed: ${e.message}")
            }
        }

        // Legacy 1-arg path
        val createSink1 = policyCls.getMethod("createAudioRecordSink", mixCls)
        return createSink1.invoke(policy, audioMix) as? AudioRecord
    }

    private fun buildShellContext(): Context {
        val base = injectedContext ?: run {
            val atCls = Class.forName("android.app.ActivityThread")
            val at = atCls.getMethod("currentActivityThread").invoke(null)
                ?: atCls.getMethod("systemMain").invoke(null)
            val sysCtx = atCls.getMethod("getSystemContext").invoke(at) as Context
            try {
                sysCtx.createPackageContext(SHELL_PACKAGE, Context.CONTEXT_IGNORE_SECURITY)
            } catch (_: Throwable) {
                sysCtx
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val uid = Process.myUid()
            val pkg = if (uid == Process.SHELL_UID) SHELL_PACKAGE else base.packageName
            val attrSource = AttributionSource.Builder(uid)
                .setPackageName(pkg)
                .build()
            return object : ContextWrapper(base) {
                override fun getPackageName(): String = pkg
                override fun getOpPackageName(): String = pkg
                override fun getAttributionSource(): AttributionSource = attrSource
            }
        }
        return base
    }

    private fun getStaticInt(cls: Class<*>, name: String, fallback: Int): Int {
        return try {
            cls.getField(name).getInt(null)
        } catch (_: Throwable) {
            fallback
        }
    }

    @Synchronized
    override fun stopCapture() {
        val identity = Binder.clearCallingIdentity()
        try {
            stopCaptureInternal()
        } finally {
            Binder.restoreCallingIdentity(identity)
        }
    }

    /**
     * Deadlock-free idempotent resource cleanup (safe to call from pumpThread.finally or stopCapture).
     * Never joins pumpThread while holding cleanupLock.
     */
    private fun cleanupAudioResources(expectedPolicy: Any? = null) {
        synchronized(cleanupLock) {
            if (expectedPolicy != null && audioPolicy !== expectedPolicy) {
                return
            }
            val rec = audioRecord
            audioRecord = null
            val fd = writeFd
            writeFd = null
            val policy = audioPolicy
            audioPolicy = null
            val am = audioManager

            try { rec?.stop() } catch (_: Throwable) {}
            try { fd?.close() } catch (_: Throwable) {}
            try { rec?.release() } catch (_: Throwable) {}

            if (policy != null && am != null) {
                try {
                    val policyCls = Class.forName("android.media.audiopolicy.AudioPolicy")
                    AudioManager::class.java.getMethod("unregisterAudioPolicy", policyCls).invoke(am, policy)
                    Log.i(TAG, "Unregistered Shizuku AudioPolicy cleanly")
                } catch (e: Throwable) {
                    Log.w(TAG, "Error unregistering AudioPolicy: ${e.message}")
                }
            }
        }
    }

    private fun stopCaptureInternal() {
        isRunning = false
        try { audioRecord?.stop() } catch (_: Throwable) {}
        try { writeFd?.close() } catch (_: Throwable) {}

        val thread = pumpThread
        pumpThread = null
        if (thread != null && thread !== Thread.currentThread()) {
            try {
                thread.join(300)
            } catch (_: InterruptedException) {}
        }

        cleanupAudioResources()
    }

    override fun destroy() {
        val identity = Binder.clearCallingIdentity()
        try {
            stopCaptureInternal()
        } finally {
            Binder.restoreCallingIdentity(identity)
        }
        System.exit(0)
    }
}
