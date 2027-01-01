package com.alad.app.core.audio

import kotlin.math.pow

/**
 * Thread-safe pure policy for non-Shizuku (MediaProjection) STREAM_MUSIC ducking & restore.
 *
 * Separates [restoreVolume] (the user's true pre-session volume, including 0) from
 * [scaleBaseVolume] (non-zero reference for scaling slider ratios > 0%) so stopping a session
 * never blasts the speaker to 50% when the device started at volume 0.
 */
internal class MediaProjectionVolumePolicy {
    companion object {
        const val MIN_VOLUME_RATIO = 0.01f
        private const val MIN_ACTIVE_STREAM_VOLUME = 1
    }

    private val lock = Any()
    private var maxVolume: Int = 15
    private var restoreVolume: Int = -1
    private var scaleBaseVolume: Int = -1
    private var lastAppliedVolume: Int = -1
    private var hasModifiedSystemVolume: Boolean = false

    fun captureBaseline(currentSysVol: Int, maxSysVol: Int): Pair<Int, Int> = synchronized(lock) {
        maxVolume = maxSysVol.coerceAtLeast(1)
        val clampedCurrent = currentSysVol.coerceIn(0, maxVolume)
        restoreVolume = clampedCurrent
        scaleBaseVolume = if (clampedCurrent > 0) {
            clampedCurrent
        } else {
            (maxVolume * 0.35f).toInt().coerceAtLeast(1)
        }
        lastAppliedVolume = clampedCurrent
        hasModifiedSystemVolume = false
        restoreVolume to maxVolume
    }

    /**
     * Computes the target STREAM_MUSIC index for [ratio]/[isMuted], incorporating any external
     * hardware volume adjustment since [lastAppliedVolume].
     * Clamps active sessions to at least [MIN_ACTIVE_STREAM_VOLUME] (1%) so OEM AudioPlaybackCapture
     * is never silenced by STREAM_MUSIC hitting 0.
     * Returns null when the system volume already matches the target (or started at 0 and remains unadjusted).
     */
    fun computeTargetVolume(
        currentSysVol: Int,
        maxSysVol: Int,
        ratio: Float,
        isMuted: Boolean
    ): Int? = synchronized(lock) {
        if (restoreVolume < 0) {
            captureBaseline(currentSysVol, maxSysVol)
        }
        val safeMax = maxSysVol.coerceAtLeast(1)
        maxVolume = safeMax
        val clampedSys = currentSysVol.coerceIn(0, safeMax)

        // If hardware volume keys changed STREAM_MUSIC externally, apply an additive delta
        // instead of dividing by small ratios (which would explode baseline on stop/restore).
        if (lastAppliedVolume >= 0 && clampedSys != lastAppliedVolume) {
            val delta = clampedSys - lastAppliedVolume
            restoreVolume = (restoreVolume + delta).coerceIn(0, safeMax)
            scaleBaseVolume = if (restoreVolume > 0) {
                restoreVolume
            } else {
                (scaleBaseVolume + delta).coerceIn(1, safeMax)
            }
        }

        val clampedRatio = ratio.coerceIn(0f, 1f)
        val wantsMinimum = isMuted || clampedRatio <= MIN_VOLUME_RATIO
        if (wantsMinimum && restoreVolume == 0 && clampedSys == 0 && !hasModifiedSystemVolume) {
            lastAppliedVolume = clampedSys
            return null
        }

        val targetVol = if (wantsMinimum) {
            MIN_ACTIVE_STREAM_VOLUME
        } else {
            // Mild perceptual curve (ratio^0.65) prevents 25%-35% slider positions from
            // dropping into the -60dB near-silent zone on OEM 160-step log volume scales.
            val mapped = clampedRatio.toDouble().pow(0.65).toFloat()
            (scaleBaseVolume * mapped).toInt().coerceIn(MIN_ACTIVE_STREAM_VOLUME, safeMax)
        }

        if (targetVol != clampedSys) {
            targetVol
        } else {
            lastAppliedVolume = clampedSys
            null
        }
    }

    /**
     * Records the actual STREAM_MUSIC volume read back from AudioManager after setStreamVolume().
     * Prevents phantom hardware-volume deltas when an OEM silently ignores background setStreamVolume().
     */
    fun recordAppliedVolume(actualSysVol: Int, previousSysVol: Int) = synchronized(lock) {
        val clampedActual = actualSysVol.coerceIn(0, maxVolume)
        val clampedPrevious = previousSysVol.coerceIn(0, maxVolume)
        lastAppliedVolume = clampedActual
        if (clampedActual != clampedPrevious) {
            hasModifiedSystemVolume = true
        }
    }

    /**
     * Returns the baseline volume that should be persisted for crash/kill recovery,
     * or null when this session has not modified system STREAM_MUSIC.
     */
    fun pendingRestoreVolume(): Int? = synchronized(lock) {
        if (hasModifiedSystemVolume && restoreVolume >= 0) restoreVolume else null
    }

    /**
     * Computes the volume index to restore on session stop and clears session state.
     * Returns null when no system volume write is needed.
     */
    fun computeRestoreVolumeAndReset(currentSysVol: Int): Int? = synchronized(lock) {
        val target = restoreVolume
        val modified = hasModifiedSystemVolume
        val lastApplied = lastAppliedVolume
        val safeMax = maxVolume
        restoreVolume = -1
        scaleBaseVolume = -1
        lastAppliedVolume = -1
        hasModifiedSystemVolume = false

        if (target < 0 || !modified) return null
        val clampedSys = currentSysVol.coerceIn(0, safeMax)
        val finalTarget = if (lastApplied >= 0 && clampedSys != lastApplied) {
            (target + (clampedSys - lastApplied)).coerceIn(0, safeMax)
        } else {
            target
        }
        if (finalTarget != clampedSys) finalTarget else null
    }
}
