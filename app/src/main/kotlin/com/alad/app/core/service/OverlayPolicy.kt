package com.alad.app.core.service

import com.alad.app.data.repository.UserPreferencesRepository

enum class OverlayDockSide {
    LEFT,
    RIGHT
}

enum class SubtitleDisplayState {
    DUAL,
    SINGLE,
    OFF
}

data class SubtitleCycleResult(
    val nextState: SubtitleDisplayState,
    val isSubtitleVisible: Boolean,
    val showDualSubtitles: Boolean,
    val switchModeToHybrid: Boolean
)

/**
 * Pure, unit-testable policies for floating controller edge docking,
 * service keep-alive lifecycle, and 3-state subtitle cycling.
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
        inForeground: Boolean
    ): Boolean = controllerEnabled && !inForeground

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

    fun currentSubtitleDisplayState(
        dubbingMode: String,
        isSubtitleVisible: Boolean,
        showDualSubtitles: Boolean
    ): SubtitleDisplayState {
        val isEffectivelyVisible = isSubtitleVisible &&
            dubbingMode != UserPreferencesRepository.MODE_AUDIO_ONLY
        return when {
            !isEffectivelyVisible -> SubtitleDisplayState.OFF
            showDualSubtitles -> SubtitleDisplayState.DUAL
            else -> SubtitleDisplayState.SINGLE
        }
    }

    /**
     * 3-state subtitle cycle shared by both the floating capsule and foreground notification:
     * OFF (or AUDIO_ONLY) -> DUAL -> SINGLE -> OFF.
     */
    fun nextSubtitleCycleState(
        dubbingMode: String,
        isSubtitleVisible: Boolean,
        showDualSubtitles: Boolean
    ): SubtitleCycleResult {
        val isAudioOnly = dubbingMode == UserPreferencesRepository.MODE_AUDIO_ONLY
        return when (currentSubtitleDisplayState(dubbingMode, isSubtitleVisible, showDualSubtitles)) {
            SubtitleDisplayState.OFF -> SubtitleCycleResult(
                nextState = SubtitleDisplayState.DUAL,
                isSubtitleVisible = true,
                showDualSubtitles = true,
                switchModeToHybrid = isAudioOnly
            )
            SubtitleDisplayState.DUAL -> SubtitleCycleResult(
                nextState = SubtitleDisplayState.SINGLE,
                isSubtitleVisible = true,
                showDualSubtitles = false,
                switchModeToHybrid = false
            )
            SubtitleDisplayState.SINGLE -> SubtitleCycleResult(
                nextState = SubtitleDisplayState.OFF,
                isSubtitleVisible = false,
                showDualSubtitles = false,
                switchModeToHybrid = false
            )
        }
    }
}
