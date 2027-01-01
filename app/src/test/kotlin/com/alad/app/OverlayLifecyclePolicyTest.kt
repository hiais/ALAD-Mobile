package com.alad.app

import com.alad.app.core.service.OverlayDockSide
import com.alad.app.core.service.OverlayPolicy
import com.alad.app.core.service.OverlayWidgetService
import com.alad.app.data.repository.UserPreferencesRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayLifecyclePolicyTest {

    @Test
    fun shouldKeepServiceAlive_keepsSubtitlesRunningWhenControllerClosed() {
        assertTrue(
            OverlayWidgetService.shouldKeepServiceAlive(
                controllerEnabled = false,
                isDubbingRunning = true,
                dubbingMode = UserPreferencesRepository.MODE_HYBRID,
                isSubtitleOverlayVisible = true
            )
        )
        assertTrue(
            OverlayWidgetService.shouldKeepServiceAlive(
                controllerEnabled = false,
                isDubbingRunning = true,
                dubbingMode = UserPreferencesRepository.MODE_SUBTITLE_ONLY,
                isSubtitleOverlayVisible = true
            )
        )
    }

    @Test
    fun shouldKeepServiceAlive_stopsWhenControllerClosedAndNoSubtitlesNeeded() {
        // Dubbing stopped
        assertFalse(
            OverlayWidgetService.shouldKeepServiceAlive(
                controllerEnabled = false,
                isDubbingRunning = false,
                dubbingMode = UserPreferencesRepository.MODE_HYBRID,
                isSubtitleOverlayVisible = true
            )
        )
        // Audio-only mode
        assertFalse(
            OverlayWidgetService.shouldKeepServiceAlive(
                controllerEnabled = false,
                isDubbingRunning = true,
                dubbingMode = UserPreferencesRepository.MODE_AUDIO_ONLY,
                isSubtitleOverlayVisible = true
            )
        )
        // Subtitles explicitly hidden
        assertFalse(
            OverlayWidgetService.shouldKeepServiceAlive(
                controllerEnabled = false,
                isDubbingRunning = true,
                dubbingMode = UserPreferencesRepository.MODE_HYBRID,
                isSubtitleOverlayVisible = false
            )
        )
    }

    @Test
    fun shouldKeepServiceAlive_staysAliveWhenControllerEnabledEvenIfIdle() {
        assertTrue(
            OverlayWidgetService.shouldKeepServiceAlive(
                controllerEnabled = true,
                isDubbingRunning = false,
                dubbingMode = UserPreferencesRepository.MODE_AUDIO_ONLY,
                isSubtitleOverlayVisible = false
            )
        )
    }

    @Test
    fun shouldShowController_onlyWhenEnabledAndBackgrounded() {
        assertTrue(OverlayWidgetService.shouldShowController(controllerEnabled = true, inForeground = false))
        assertFalse(OverlayWidgetService.shouldShowController(controllerEnabled = true, inForeground = true))
        assertFalse(OverlayWidgetService.shouldShowController(controllerEnabled = false, inForeground = false))
        assertFalse(OverlayWidgetService.shouldShowController(controllerEnabled = false, inForeground = true))
        assertFalse(
            OverlayWidgetService.shouldShowController(
                controllerEnabled = true,
                inForeground = false,
                captureConsentActive = true
            )
        )
    }

    @Test
    fun resolveNearestDockSide_picksLeftOrRightBasedOnCapsuleCenter() {
        // 1080px screen, 200px capsule -> center at 540 when x = 440
        assertEquals(
            OverlayDockSide.LEFT,
            OverlayPolicy.resolveNearestDockSide(currentX = 24, viewWidth = 200, screenWidth = 1080)
        )
        assertEquals(
            OverlayDockSide.LEFT,
            OverlayPolicy.resolveNearestDockSide(currentX = 439, viewWidth = 200, screenWidth = 1080)
        )
        assertEquals(
            OverlayDockSide.RIGHT,
            OverlayPolicy.resolveNearestDockSide(currentX = 440, viewWidth = 200, screenWidth = 1080)
        )
        assertEquals(
            OverlayDockSide.RIGHT,
            OverlayPolicy.resolveNearestDockSide(currentX = 860, viewWidth = 200, screenWidth = 1080)
        )
    }

    @Test
    fun computeSnapTargetX_clampsCleanlyToScreenEdges() {
        assertEquals(0, OverlayPolicy.computeSnapTargetX(OverlayDockSide.LEFT, viewWidth = 220, screenWidth = 1080))
        assertEquals(860, OverlayPolicy.computeSnapTargetX(OverlayDockSide.RIGHT, viewWidth = 220, screenWidth = 1080))
        assertEquals(0, OverlayPolicy.computeSnapTargetX(OverlayDockSide.RIGHT, viewWidth = 1200, screenWidth = 1080))
    }

    @Test
    fun toggleSubtitleVisibility_togglesOnOffAndExitsAudioOnly() {
        // Visible in HYBRID -> Hidden
        val hideFromHybrid = OverlayPolicy.toggleSubtitleVisibility(
            dubbingMode = UserPreferencesRepository.MODE_HYBRID,
            isSubtitleVisible = true
        )
        assertFalse(hideFromHybrid.isSubtitleVisible)
        assertFalse(hideFromHybrid.switchModeToHybrid)

        // Hidden in HYBRID -> Visible (stays HYBRID)
        val showFromHidden = OverlayPolicy.toggleSubtitleVisibility(
            dubbingMode = UserPreferencesRepository.MODE_HYBRID,
            isSubtitleVisible = false
        )
        assertTrue(showFromHidden.isSubtitleVisible)
        assertFalse(showFromHidden.switchModeToHybrid)

        // AUDIO_ONLY -> Visible + switches mode back to HYBRID
        val showFromAudioOnly = OverlayPolicy.toggleSubtitleVisibility(
            dubbingMode = UserPreferencesRepository.MODE_AUDIO_ONLY,
            isSubtitleVisible = true
        )
        assertTrue(showFromAudioOnly.isSubtitleVisible)
        assertTrue(showFromAudioOnly.switchModeToHybrid)

        // SUBTITLE_ONLY -> Hidden (stays SUBTITLE_ONLY)
        val hideFromSubtitleOnly = OverlayPolicy.toggleSubtitleVisibility(
            dubbingMode = UserPreferencesRepository.MODE_SUBTITLE_ONLY,
            isSubtitleVisible = true
        )
        assertFalse(hideFromSubtitleOnly.isSubtitleVisible)
        assertFalse(hideFromSubtitleOnly.switchModeToHybrid)
    }
}
