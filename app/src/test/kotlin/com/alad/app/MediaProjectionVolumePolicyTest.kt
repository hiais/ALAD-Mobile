package com.alad.app

import com.alad.app.core.audio.MediaProjectionVolumePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaProjectionVolumePolicyTest {

    @Test
    fun normalSessionDucksAndRestoresOriginalVolume() {
        val policy = MediaProjectionVolumePolicy()
        assertEquals(38 to 160, policy.captureBaseline(currentSysVol = 38, maxSysVol = 160))

        // 0% original volume is clamped to 1 (minimum non-zero STREAM_MUSIC) to avoid muting capture
        assertEquals(1, policy.computeTargetVolume(currentSysVol = 38, maxSysVol = 160, ratio = 0f, isMuted = false))
        policy.recordAppliedVolume(actualSysVol = 1, previousSysVol = 38)
        assertEquals(38, policy.pendingRestoreVolume())
        // Repeated call at same state is a no-op
        assertNull(policy.computeTargetVolume(currentSysVol = 1, maxSysVol = 160, ratio = 0f, isMuted = false))
        // Stop restores exact pre-session volume (38)
        assertEquals(38, policy.computeRestoreVolumeAndReset(currentSysVol = 1))
        assertNull(policy.pendingRestoreVolume())
        // Subsequent restore after reset is a no-op
        assertNull(policy.computeRestoreVolumeAndReset(currentSysVol = 38))
    }

    @Test
    fun zeroStartVolumeNeverBlastsSpeakerOnStop() {
        val policy = MediaProjectionVolumePolicy()
        assertEquals(0 to 160, policy.captureBaseline(currentSysVol = 0, maxSysVol = 160))

        // Keeping original volume at 0% does not modify system volume
        assertNull(policy.computeTargetVolume(currentSysVol = 0, maxSysVol = 160, ratio = 0f, isMuted = false))
        // Stopping must NOT jump to 50% (80/160)
        assertNull(policy.computeRestoreVolumeAndReset(currentSysVol = 0))
    }

    @Test
    fun zeroStartAllowsRaisingSliderAndStillRestoresZeroOnStop() {
        val policy = MediaProjectionVolumePolicy()
        policy.captureBaseline(currentSysVol = 0, maxSysVol = 160)

        val raised = policy.computeTargetVolume(currentSysVol = 0, maxSysVol = 160, ratio = 0.5f, isMuted = false)
        assertNotNull(raised)
        assertTrue("Expected positive scaled volume when raising slider from 0 baseline, got $raised", raised!! in 20..56)
        policy.recordAppliedVolume(actualSysVol = raised, previousSysVol = 0)

        // Stop returns device to its true pre-session volume (0)
        assertEquals(0, policy.computeRestoreVolumeAndReset(currentSysVol = raised))
    }

    @Test
    fun externalHardwareVolumeDeltaIsPreservedOnSliderAndRestore() {
        val policy = MediaProjectionVolumePolicy()
        policy.captureBaseline(currentSysVol = 40, maxSysVol = 160)

        val ducked = policy.computeTargetVolume(currentSysVol = 40, maxSysVol = 160, ratio = 0.30f, isMuted = false)
        assertNotNull(ducked)
        assertTrue(ducked!! in 10..30)
        policy.recordAppliedVolume(actualSysVol = ducked, previousSysVol = 40)

        // User presses hardware volume up by +10 externally before stopping
        val restored = policy.computeRestoreVolumeAndReset(currentSysVol = ducked + 10)
        assertEquals(50, restored)
    }

    @Test
    fun osIgnoredSetStreamVolumeDoesNotCreatePhantomDelta() {
        val policy = MediaProjectionVolumePolicy()
        policy.captureBaseline(currentSysVol = 38, maxSysVol = 160)

        // App attempts to duck 38 -> 1, but OEM AudioService silently ignores the write (stays 38)
        assertEquals(1, policy.computeTargetVolume(currentSysVol = 38, maxSysVol = 160, ratio = 0f, isMuted = false))
        policy.recordAppliedVolume(actualSysVol = 38, previousSysVol = 38)
        assertNull(policy.pendingRestoreVolume())

        // Next slider move must NOT treat 38 - 0 as a +38 hardware delta (which would explode baseline to 76)
        val target = policy.computeTargetVolume(currentSysVol = 38, maxSysVol = 160, ratio = 0.5f, isMuted = false)
        assertNotNull(target)
        assertTrue("Expected volume scaled from 38 (~24), got $target", target!! in 20..28)
        policy.recordAppliedVolume(actualSysVol = target, previousSysVol = 38)

        // Restoring returns to 38, not 76
        assertEquals(38, policy.computeRestoreVolumeAndReset(currentSysVol = target))
    }
}
