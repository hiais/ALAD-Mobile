package com.alad.app

import com.alad.app.core.audio.AudioUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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
    fun perceptualVolumeCurvesAreBoundedAndMonotonic() {
        assertEquals(0f, AudioUtils.perceptualOriginalGain(0f), 0.0001f)
        assertEquals(1f, AudioUtils.perceptualOriginalGain(1f), 0.0001f)
        assertTrue(AudioUtils.perceptualOriginalGain(0.30f) in 0.10f..0.20f)
        assertTrue(AudioUtils.perceptualOriginalGain(0.50f) > AudioUtils.perceptualOriginalGain(0.30f))

        assertEquals(0f, AudioUtils.perceptualDubbingGain(0f, unifiedMediaBus = true), 0.0001f)
        assertEquals(1.15f, AudioUtils.perceptualDubbingGain(1f, unifiedMediaBus = true), 0.001f)
        assertEquals(1.35f, AudioUtils.perceptualDubbingGain(1f, unifiedMediaBus = false), 0.001f)
    }
}
