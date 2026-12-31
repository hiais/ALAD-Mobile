package com.alad.app

import com.alad.app.core.service.OverlayWidgetService
import com.alad.app.data.repository.UserPreferencesRepository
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
    }
}
