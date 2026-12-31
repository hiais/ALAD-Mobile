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
}
