package com.alad.app.core.service

import com.alad.app.data.repository.UserPreferencesRepository

enum class OverlayDockSide {
    LEFT,
    RIGHT
}

data class SubtitleToggleResult(
    val isSubtitleVisible: Boolean,
    val switchModeToHybrid: Boolean
)

/**
 * Pure, unit-testable policies for floating controller edge docking,
 * service keep-alive lifecycle, and 2-state subtitle visibility toggling.
 */
object OverlayPolicy {

    fun shouldKeepServiceAlive(
        controllerEnabled: Boolean,
        isDubbingRunning: Boolean,
        dubbingMode: String,
        isSubtitleOverlayVisible: Boolean
    ): Boolean = controllerEnabled ||
        (isDubbingRunning &&
            dubbingMode != UserPreferencesRepository.MODE_AUDIO_ONLY &&
            isSubtitleOverlayVisible)

    fun shouldShowController(
        controllerEnabled: Boolean,
        inForeground: Boolean,
        captureConsentActive: Boolean = false
    ): Boolean = controllerEnabled && !inForeground && !captureConsentActive

    fun resolveNearestDockSide(
        currentX: Int,
        viewWidth: Int,
        screenWidth: Int
    ): OverlayDockSide {
        val safeScreenW = screenWidth.coerceAtLeast(1)
        val safeViewW = viewWidth.coerceAtLeast(0).coerceAtMost(safeScreenW)
        val centerX = currentX + safeViewW / 2f
        return if (centerX >= safeScreenW / 2f) {
            OverlayDockSide.RIGHT
        } else {
            OverlayDockSide.LEFT
        }
    }

    fun computeSnapTargetX(
        side: OverlayDockSide,
        viewWidth: Int,
        screenWidth: Int
    ): Int {
        val safeScreenW = screenWidth.coerceAtLeast(1)
        val safeViewW = viewWidth.coerceAtLeast(0).coerceAtMost(safeScreenW)
        return when (side) {
            OverlayDockSide.LEFT -> 0
            OverlayDockSide.RIGHT -> (safeScreenW - safeViewW).coerceAtLeast(0)
        }
    }

    fun isSubtitleEffectivelyVisible(
        dubbingMode: String,
        isSubtitleVisible: Boolean
    ): Boolean = isSubtitleVisible && dubbingMode != UserPreferencesRepository.MODE_AUDIO_ONLY

    /**
     * Simple 2-state subtitle toggle for the floating capsule:
     * Visible -> Hidden; Hidden (or AUDIO_ONLY) -> Visible (exiting AUDIO_ONLY to HYBRID).
     */
    fun toggleSubtitleVisibility(
        dubbingMode: String,
        isSubtitleVisible: Boolean
    ): SubtitleToggleResult {
        return if (isSubtitleEffectivelyVisible(dubbingMode, isSubtitleVisible)) {
            SubtitleToggleResult(
                isSubtitleVisible = false,
                switchModeToHybrid = false
            )
        } else {
            SubtitleToggleResult(
                isSubtitleVisible = true,
                switchModeToHybrid = dubbingMode == UserPreferencesRepository.MODE_AUDIO_ONLY
            )
        }
    }
}
