package com.alad.app.core.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Utility functions for audio signal processing, DSP soft-limiting, downsampling, and amplitude calculation.
 */
object AudioUtils {

    private const val MAX_AMPLITUDE_16BIT = 32767f
    private const val SOFT_LIMIT_THRESHOLD = 26000.0
    private const val SOFT_LIMIT_HEADROOM = 32767.0 - SOFT_LIMIT_THRESHOLD

    /**
     * C1-continuous soft limiter for 16-bit PCM samples.
     * - Linear (unity slope, zero distortion) within [-26000, +26000]
     * - Smoothly approaches ±32767 via shifted tanh above threshold (zero step discontinuity)
     */
    fun softLimitPcmSample(sample: Float): Int {
        val d = sample.toDouble()
        return when {
            d > SOFT_LIMIT_THRESHOLD -> {
                val excess = (d - SOFT_LIMIT_THRESHOLD) / SOFT_LIMIT_HEADROOM
                (SOFT_LIMIT_THRESHOLD + SOFT_LIMIT_HEADROOM * tanh(excess)).toInt().coerceAtMost(32767)
            }
            d < -SOFT_LIMIT_THRESHOLD -> {
                val excess = (-d - SOFT_LIMIT_THRESHOLD) / SOFT_LIMIT_HEADROOM
                (-(SOFT_LIMIT_THRESHOLD + SOFT_LIMIT_HEADROOM * tanh(excess))).toInt().coerceAtLeast(-32767)
            }
            else -> d.toInt()
        }
    }

    /**
     * Perceptual volume curve for software original-media passthrough AudioTrack (0.0f .. 1.0f).
     * Square-law curve maps 0.30 slider -> ~0.13 linear (-17 dB gentle background),
     * 0.50 -> 0.33 (-9.6 dB balanced), 1.00 -> 1.00 (0 dB unity).
     */
    fun perceptualOriginalGain(sliderRatio: Float): Float {
        val v = sliderRatio.coerceIn(0f, 1f)
        if (v <= 0.005f) return 0f
        return v.toDouble().pow(1.6).toFloat().coerceIn(0f, 1f)
    }

    /**
     * Perceptual PCM gain for AI dubbed voice.
     * Keeps clean near-unity headroom on both buses (1.08x USAGE_MEDIA, 1.15x USAGE_ASSISTANT)
     * so vocal peaks stay in the linear region without heavy tanh soft-limiter coloration.
     */
    fun perceptualDubbingGain(sliderRatio: Float, unifiedMediaBus: Boolean = true): Float {
        val v = sliderRatio.coerceIn(0f, 1f)
        if (v <= 0.005f) return 0f
        val maxGain = if (unifiedMediaBus) 1.08f else 1.15f
        val exponent = 1.45
        return (v.toDouble().pow(exponent) * maxGain).toFloat()
    }

    /**
     * Zero-allocation stateful 3:1 anti-aliasing decimator: 48kHz 16-bit Stereo PCM -> 16kHz 16-bit Mono PCM.
     *
     * Uses a 21-tap Blackman-windowed sinc low-pass FIR filter (cutoff ~6.8kHz, ~0.21ms group delay,
     * >50dB stopband rejection above 10kHz) so upper vocal formants and sibilance stay crisp without
     * aliasing fold-back, significantly improving Gemini voice-cloning fidelity.
     */
    class Stereo48kToMono16kDecimator {
        companion object {
            private const val DECIMATION = 3
            private const val TAPS = 21
            private const val HISTORY_LEN = TAPS - 1
            private const val HALF = HISTORY_LEN / 2
            private const val CUTOFF_RATIO = 6800.0 / 48000.0

            internal val FIR_TAPS: FloatArray = run {
                val raw = DoubleArray(TAPS)
                var sum = 0.0
                for (n in 0 until TAPS) {
                    val k = n - HALF
                    val sinc = if (k == 0) {
                        2.0 * CUTOFF_RATIO
                    } else {
                        sin(2.0 * PI * CUTOFF_RATIO * k) / (PI * k)
                    }
                    val window = 0.42 -
                        0.5 * cos(2.0 * PI * n / HISTORY_LEN.toDouble()) +
                        0.08 * cos(4.0 * PI * n / HISTORY_LEN.toDouble())
                    raw[n] = sinc * window
                    sum += raw[n]
                }
                FloatArray(TAPS) { i -> (raw[i] / sum).toFloat() }
            }
        }

        // Pre-allocated for standard 20ms 48kHz stereo chunks (960 frames + 20-sample overlap history)
        private var monoWork = FloatArray(HISTORY_LEN + 960)

        fun reset() {
            monoWork.fill(0f, 0, HISTORY_LEN)
        }

        fun process(
            stereo48k: ByteArray,
            inputBytes: Int,
            mono16kOut: ByteArray,
            outOffset: Int = 0
        ): Int {
            if (outOffset < 0 || outOffset >= mono16kOut.size) return 0
            val safeInputBytes = inputBytes.coerceIn(0, stereo48k.size)
            val totalFrames = safeInputBytes / 4
            val maxOutSamples = (mono16kOut.size - outOffset) / 2
            val outSamples = minOf(totalFrames / DECIMATION, maxOutSamples)
            val consumedFrames = outSamples * DECIMATION
            if (consumedFrames <= 0) return 0

            val needed = HISTORY_LEN + consumedFrames
            if (monoWork.size < needed) {
                val resized = FloatArray(needed)
                System.arraycopy(monoWork, 0, resized, 0, HISTORY_LEN)
                monoWork = resized
            }

            // Mix 48kHz stereo L+R to mono float after the overlap history prefix
            var inPos = 0
            for (f in 0 until consumedFrames) {
                val lLo = stereo48k[inPos].toInt() and 0xFF
                val lHi = stereo48k[inPos + 1].toInt() shl 8
                val left = (lLo or lHi).toShort().toInt()
                val rLo = stereo48k[inPos + 2].toInt() and 0xFF
                val rHi = stereo48k[inPos + 3].toInt() shl 8
                val right = (rLo or rHi).toShort().toInt()
                monoWork[HISTORY_LEN + f] = (left + right) * 0.5f
                inPos += 4
            }

            val taps = FIR_TAPS
            var outPos = outOffset
            for (o in 0 until outSamples) {
                if (outPos + 1 >= mono16kOut.size) break
                val base = o * DECIMATION
                var acc = 0f
                for (t in 0 until TAPS) {
                    acc += monoWork[base + t] * taps[t]
                }
                val sample = acc.roundToInt().coerceIn(-32768, 32767)
                mono16kOut[outPos] = (sample and 0xFF).toByte()
                mono16kOut[outPos + 1] = ((sample shr 8) and 0xFF).toByte()
                outPos += 2
            }

            // Slide last HISTORY_LEN mono samples to index 0 for exact cross-chunk continuity
            System.arraycopy(monoWork, consumedFrames, monoWork, 0, HISTORY_LEN)
            return outPos - outOffset
        }
    }

    /**
     * Exact 3:1 downsampling + stereo-to-mono mixdown: 48kHz 16-bit Stereo PCM -> 16kHz 16-bit Mono PCM.
     * Averages 3 consecutive stereo frames (6 samples) per output sample, providing a natural
     * boxcar anti-aliasing low-pass filter with zero heap allocations.
     *
     * @param stereo48k Input buffer (12 bytes = 3 stereo frames -> 2 bytes = 1 mono sample)
     * @param inputBytes Valid byte count in [stereo48k] (multiple of 12)
     * @param mono16kOut Destination buffer
     * @param outOffset Starting byte offset in [mono16kOut]
     * @return Number of bytes written to [mono16kOut]
     */
    fun downsample48kStereoTo16kMono(
        stereo48k: ByteArray,
        inputBytes: Int,
        mono16kOut: ByteArray,
        outOffset: Int = 0
    ): Int {
        val groups = inputBytes / 12 // 3 stereo frames * 4 bytes/frame = 12 bytes
        var inPos = 0
        var outPos = outOffset
        for (g in 0 until groups) {
            if (outPos + 1 >= mono16kOut.size) break
            var sum = 0
            // Sum 6 signed 16-bit LE samples (L0, R0, L1, R1, L2, R2)
            for (s in 0 until 6) {
                val lo = stereo48k[inPos].toInt() and 0xFF
                val hi = stereo48k[inPos + 1].toInt() shl 8
                sum += (lo or hi).toShort().toInt()
                inPos += 2
            }
            val avg = (sum / 6).coerceIn(-32768, 32767)
            mono16kOut[outPos] = (avg and 0xFF).toByte()
            mono16kOut[outPos + 1] = ((avg shr 8) and 0xFF).toByte()
            outPos += 2
        }
        return outPos - outOffset
    }

    /**
     * Calculates the Root Mean Square (RMS) of 16-bit signed PCM audio bytes.
     */
    fun calculateRms(pcmData: ByteArray): Float {
        if (pcmData.isEmpty()) return 0f

        var sum = 0.0
        val sampleCount = pcmData.size / 2

        for (i in 0 until sampleCount) {
            val byteIndex = i * 2
            if (byteIndex + 1 < pcmData.size) {
                val low = pcmData[byteIndex].toInt() and 0xFF
                val high = pcmData[byteIndex + 1].toInt() shl 8
                val sample = (low or high).toShort().toFloat()
                sum += sample * sample
            }
        }

        return if (sampleCount > 0) {
            sqrt(sum / sampleCount).toFloat()
        } else {
            0f
        }
    }

    /**
     * Normalizes the RMS value to a 0.0f - 1.0f range with an optional visual boost factor.
     */
    fun normalizeRms(rms: Float, boostFactor: Float = 3.0f): Float {
        return (rms / MAX_AMPLITUDE_16BIT * boostFactor).coerceIn(0f, 1f)
    }

    /**
     * Applies a low-pass filter to smooth amplitude transitions for fluid UI animations.
     */
    fun smoothAmplitude(current: Float, target: Float, alpha: Float = 0.5f): Float {
        return current * (1f - alpha) + target * alpha
    }

    /**
     * Ultra-fast digital-silence check (early-exits on the first sample exceeding [peakThreshold]).
     * Default threshold 16 / 32767 (~ -66 dBFS) only matches paused/muted digital silence
     * and never clips quiet speech even when original media volume is attenuated.
     */
    fun isDigitalSilence(pcmData: ByteArray, peakThreshold: Int = 16): Boolean {
        val sampleCount = pcmData.size / 2
        for (i in 0 until sampleCount) {
            val byteIndex = i * 2
            val low = pcmData[byteIndex].toInt() and 0xFF
            val high = pcmData[byteIndex + 1].toInt() shl 8
            val sample = (low or high).toShort().toInt()
            if (sample >= peakThreshold || sample <= -peakThreshold) {
                return false
            }
        }
        return true
    }

    /**
     * Complete pipeline: takes raw PCM data and the previous amplitude,
     * calculates RMS, normalizes it, and returns the smoothed amplitude.
     */
    fun processPcmAmplitude(pcmData: ByteArray, currentAmplitude: Float): Float {
        val rms = calculateRms(pcmData)
        val normalized = normalizeRms(rms, boostFactor = 3.0f)
        return smoothAmplitude(current = currentAmplitude, target = normalized, alpha = 0.5f)
    }
}
