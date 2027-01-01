package com.alad.app

import com.alad.app.core.audio.AudioUtils
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class AudioUtilsTest {

    @Test
    fun silenceReturnsZeroRms() {
        val silence = ByteArray(1280)
        assertEquals(0f, AudioUtils.calculateRms(silence), 0.001f)
        assertTrue(AudioUtils.isDigitalSilence(silence))
    }

    @Test
    fun isDigitalSilenceDetectsQuietSpeechWithoutClipping() {
        assertTrue(AudioUtils.isDigitalSilence(ByteArray(0)))

        val subThreshold = ByteArray(1280)
        subThreshold[100] = 10
        assertTrue(AudioUtils.isDigitalSilence(subThreshold))

        val quietPositiveSpeech = ByteArray(1280)
        quietPositiveSpeech[600] = 24
        assertFalse(AudioUtils.isDigitalSilence(quietPositiveSpeech))

        // Negative 16-bit PCM sample (-20)
        val quietNegativeSpeech = ByteArray(1280)
        val negSample = (-20).toShort().toInt()
        quietNegativeSpeech[600] = (negSample and 0xFF).toByte()
        quietNegativeSpeech[601] = ((negSample shr 8) and 0xFF).toByte()
        assertFalse(AudioUtils.isDigitalSilence(quietNegativeSpeech))
    }

    @Test
    fun constantAmplitudePcmComputesExpectedRms() {
        val pcm = ByteArray(200)
        val sampleVal = 10000
        for (i in 0 until 100) {
            pcm[i * 2] = (sampleVal and 0xFF).toByte()
            pcm[i * 2 + 1] = ((sampleVal shr 8) and 0xFF).toByte()
        }
        val rms = AudioUtils.calculateRms(pcm)
        assertEquals(10000f, rms, 1.0f)
        val normalized = AudioUtils.normalizeRms(rms)
        assertTrue(normalized in 0.8f..1.0f)
    }

    @Test
    fun softLimiterIsLinearBelowThresholdAndContinuousAbove() {
        // Linear unity region
        assertEquals(0, AudioUtils.softLimitPcmSample(0f))
        assertEquals(15000, AudioUtils.softLimitPcmSample(15000f))
        assertEquals(-15000, AudioUtils.softLimitPcmSample(-15000f))
        assertEquals(26000, AudioUtils.softLimitPcmSample(26000f))
        assertEquals(-26000, AudioUtils.softLimitPcmSample(-26000f))

        // Zero jump discontinuity across threshold (regression test for old 28000 -> 22721 drop bug)
        var prev = 0
        for (x in 0..60000 step 500) {
            val out = AudioUtils.softLimitPcmSample(x.toFloat())
            assertTrue("Expected monotonic output at x=$x: $out < $prev", out >= prev)
            assertTrue("Expected output within 16-bit max at x=$x: $out", out <= 32767)
            prev = out
        }

        // Continuity specifically across 26000 -> 26010 and 27999 -> 28001
        val at26000 = AudioUtils.softLimitPcmSample(26000f)
        val at26010 = AudioUtils.softLimitPcmSample(26010f)
        assertTrue(at26010 in at26000..(at26000 + 12))
        val at27999 = AudioUtils.softLimitPcmSample(27999f)
        val at28001 = AudioUtils.softLimitPcmSample(28001f)
        assertTrue(at28001 >= at27999 && at28001 - at27999 <= 5)

        // Symmetric negative clipping
        assertEquals(-AudioUtils.softLimitPcmSample(45000f), AudioUtils.softLimitPcmSample(-45000f))
        assertTrue(AudioUtils.softLimitPcmSample(-100000f) >= -32767)
    }

    @Test
    fun downsample48kStereoTo16kMonoPreservesDcAndMixesChannels() {
        // 20ms @ 48kHz stereo = 960 frames * 4 bytes = 3840 bytes -> 320 mono samples = 640 bytes
        val stereo = ByteArray(3840)
        val leftVal = 6000
        val rightVal = -2000
        // Average of (6000, -2000) across 3 frames = (6000 - 2000) / 2 = 2000
        for (frame in 0 until 960) {
            val base = frame * 4
            stereo[base] = (leftVal and 0xFF).toByte()
            stereo[base + 1] = ((leftVal shr 8) and 0xFF).toByte()
            stereo[base + 2] = (rightVal and 0xFF).toByte()
            stereo[base + 3] = ((rightVal shr 8) and 0xFF).toByte()
        }

        val monoOut = ByteArray(1280)
        val written1 = AudioUtils.downsample48kStereoTo16kMono(stereo, stereo.size, monoOut, outOffset = 0)
        val written2 = AudioUtils.downsample48kStereoTo16kMono(stereo, stereo.size, monoOut, outOffset = written1)
        assertEquals(640, written1)
        assertEquals(640, written2)

        for (i in 0 until 640) {
            val lo = monoOut[i * 2].toInt() and 0xFF
            val hi = monoOut[i * 2 + 1].toInt() shl 8
            val sample = (lo or hi).toShort().toInt()
            assertEquals(2000, sample)
        }
    }

    @Test
    fun firDecimatorPreservesVocalPassbandRejectsAliasingAndIsChunkContinuous() {
        fun synthStereo48k(freqHz: Double, frames: Int, amplitude: Double = 12000.0): ByteArray {
            val out = ByteArray(frames * 4)
            for (f in 0 until frames) {
                val s = (sin(2.0 * PI * freqHz * f / 48000.0) * amplitude).toInt().coerceIn(-32768, 32767)
                val lo = (s and 0xFF).toByte()
                val hi = ((s shr 8) and 0xFF).toByte()
                val base = f * 4
                out[base] = lo
                out[base + 1] = hi
                out[base + 2] = lo
                out[base + 3] = hi
            }
            return out
        }

        // 1. Passband preservation at 1 kHz & 4 kHz (human voice core & upper formants)
        val pass1kIn = synthStereo48k(1000.0, frames = 1920)
        val pass1kOut = ByteArray(1280)
        val dec1 = AudioUtils.Stereo48kToMono16kDecimator()
        assertEquals(1280, dec1.process(pass1kIn, pass1kIn.size, pass1kOut))
        val rms1k = AudioUtils.calculateRms(pass1kOut.copyOfRange(64, 1280))
        val expectedSineRms = 12000.0 / kotlin.math.sqrt(2.0)
        assertTrue("1kHz passband RMS should stay near unity: $rms1k", rms1k > expectedSineRms * 0.95)

        // 2. Strong stopband rejection at 14 kHz (would alias to 2 kHz without anti-aliasing filter)
        val stop14kIn = synthStereo48k(14000.0, frames = 1920)
        val stop14kOut = ByteArray(1280)
        val dec2 = AudioUtils.Stereo48kToMono16kDecimator()
        assertEquals(1280, dec2.process(stop14kIn, stop14kIn.size, stop14kOut))
        val rms14k = AudioUtils.calculateRms(stop14kOut.copyOfRange(64, 1280))
        assertTrue("14kHz stopband should be attenuated by >40dB (RMS=$rms14k)", rms14k < expectedSineRms * 0.01)

        // 3. Exact chunk boundary continuity: 2x20ms chunks == 1x40ms chunk bit-for-bit
        val full40ms = synthStereo48k(2300.0, frames = 1920)
        val singleShot = ByteArray(1280)
        AudioUtils.Stereo48kToMono16kDecimator().process(full40ms, full40ms.size, singleShot)

        val splitOut = ByteArray(1280)
        val streamingDec = AudioUtils.Stereo48kToMono16kDecimator()
        val w1 = streamingDec.process(full40ms.copyOfRange(0, 3840), 3840, splitOut, outOffset = 0)
        val w2 = streamingDec.process(full40ms.copyOfRange(3840, 7680), 3840, splitOut, outOffset = w1)
        assertEquals(640, w1)
        assertEquals(640, w2)
        assertArrayEquals(singleShot, splitOut)

        // 4. Safe bounds handling on short output buffer or invalid offset
        val tinyOut = ByteArray(10)
        assertEquals(10, AudioUtils.Stereo48kToMono16kDecimator().process(full40ms, full40ms.size, tinyOut))
        assertEquals(0, AudioUtils.Stereo48kToMono16kDecimator().process(full40ms, full40ms.size, tinyOut, outOffset = 10))
    }

    @Test
    fun perceptualVolumeCurvesAreBoundedAndMonotonic() {
        assertEquals(0f, AudioUtils.perceptualOriginalGain(0f), 0.0001f)
        assertEquals(1f, AudioUtils.perceptualOriginalGain(1f), 0.0001f)
        assertTrue(AudioUtils.perceptualOriginalGain(0.30f) in 0.10f..0.20f)
        assertTrue(AudioUtils.perceptualOriginalGain(0.50f) > AudioUtils.perceptualOriginalGain(0.30f))

        assertEquals(0f, AudioUtils.perceptualDubbingGain(0f, unifiedMediaBus = true), 0.0001f)
        assertEquals(1.08f, AudioUtils.perceptualDubbingGain(1f, unifiedMediaBus = true), 0.001f)
        assertEquals(1.15f, AudioUtils.perceptualDubbingGain(1f, unifiedMediaBus = false), 0.001f)
        assertTrue(AudioUtils.perceptualDubbingGain(0.50f, unifiedMediaBus = true) in 0.35f..0.44f)
    }
}
