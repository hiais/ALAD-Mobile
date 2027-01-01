package com.alad.app.core.service

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.alad.app.R
import com.alad.app.data.repository.DubbingSessionRepository
import com.alad.app.data.repository.UserPreferencesRepository
import com.alad.app.ui.theme.OverlayCinemaColors
import com.alad.app.ui.theme.rememberALADHaptic
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

private const val AUTO_TUCK_DELAY_MS = 3500L

@Composable
fun FloatingControllerCapsule(
    controllerEnabledFlow: StateFlow<Boolean>,
    dockSideFlow: StateFlow<OverlayDockSide>,
    onTuckedChanged: (Boolean) -> Unit,
    onDragStart: () -> Unit,
    onDrag: (Float, Float) -> Unit,
    onDragEnd: () -> Unit,
    onSnapToEdge: (onArrived: (OverlayDockSide) -> Unit) -> Unit,
    onCancelSnap: () -> Unit,
    onClose: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleSubtitle: () -> Unit,
    onToggle: (Boolean) -> Unit
) {
    val controllerEnabled by controllerEnabledFlow.collectAsState()
    val dockSide by dockSideFlow.collectAsState()
    val isRunning by DubbingSessionRepository.isDubbingRunning.collectAsState()
    val inForeground by DubbingSessionRepository.isAppInForeground.collectAsState()
    val isCaptureConsentActive by DubbingSessionRepository.isCaptureConsentActive.collectAsState()
    val isControllerVisible = OverlayPolicy.shouldShowController(
        controllerEnabled = controllerEnabled,
        inForeground = inForeground,
        captureConsentActive = isCaptureConsentActive
    )
    val isSubtitleVisible by DubbingSessionRepository.isSubtitleOverlayVisible.collectAsState()
    val dubbingMode by DubbingSessionRepository.dubbingMode.collectAsState()
    val isDubbingMuted by DubbingSessionRepository.isDubbingMuted.collectAsState()
    val isDubbingEffectivelyMuted = isDubbingMuted ||
        dubbingMode == UserPreferencesRepository.MODE_SUBTITLE_ONLY
    val isSubtitleOn = OverlayPolicy.isSubtitleEffectivelyVisible(
        dubbingMode = dubbingMode,
        isSubtitleVisible = isSubtitleVisible
    )

    val haptic = rememberALADHaptic()
    var isTucked by remember { mutableStateOf(false) }
    var isDragging by remember { mutableStateOf(false) }
    var interactionTick by remember { mutableIntStateOf(0) }

    // Reset transient drag state when hidden so auto-tuck never gets stuck if hidden mid-drag
    LaunchedEffect(isControllerVisible) {
        if (!isControllerVisible) {
            isDragging = false
            onCancelSnap()
        }
    }

    // Reset edge-tuck and cancel any in-flight snap when controller is disabled or session stops
    LaunchedEffect(controllerEnabled, isRunning) {
        if (!controllerEnabled || !isRunning) {
            onCancelSnap()
            if (isTucked) {
                isTucked = false
                onTuckedChanged(false)
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            onTuckedChanged(false)
        }
    }

    // Auto-tuck to nearest screen edge after 3.5s idle while visibly outside the app
    LaunchedEffect(isRunning, isTucked, isControllerVisible, isDragging, interactionTick) {
        if (isRunning && !isTucked && isControllerVisible && !isDragging) {
            delay(AUTO_TUCK_DELAY_MS)
            onSnapToEdge {
                if (DubbingSessionRepository.isDubbingRunning.value && controllerEnabledFlow.value) {
                    isTucked = true
                    onTuckedChanged(true)
                }
            }
        }
    }

    // Suspend hidden overlay UI composition while in foreground or controller disabled
    if (!isControllerVisible) return

    if (isTucked) {
        val handleShape = if (dockSide == OverlayDockSide.RIGHT) {
            RoundedCornerShape(topStart = 11.dp, bottomStart = 11.dp)
        } else {
            RoundedCornerShape(topEnd = 11.dp, bottomEnd = 11.dp)
        }
        // Subtle cinema-friendly edge handle with system back-gesture exclusion
        Box(
            modifier = Modifier
                .width(14.dp)
                .height(48.dp)
                .systemGestureExclusion()
                .clip(handleShape)
                .background(Color(0x660B0E14))
                .border(
                    BorderStroke(
                        1.dp,
                        if (isRunning) OverlayCinemaColors.AccentCyan.copy(alpha = 0.40f)
                        else Color.White.copy(alpha = 0.22f)
                    ),
                    handleShape
                )
                .clickable {
                    haptic.tick()
                    onCancelSnap()
                    isTucked = false
                    onTuckedChanged(false)
                    interactionTick++
                },
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .width(2.5.dp)
                    .height(18.dp)
                    .clip(CircleShape)
                    .background(
                        if (isRunning) OverlayCinemaColors.AccentCyan.copy(alpha = 0.72f)
                        else Color.White.copy(alpha = 0.50f)
                    )
            )
        }
        return
    }

    Row(
        modifier = Modifier
            .wrapContentSize()
            .systemGestureExclusion()
            .clip(CircleShape)
            .background(
                Brush.verticalGradient(
                    listOf(OverlayCinemaColors.CapsuleBgTop, OverlayCinemaColors.CapsuleBgBottom)
                )
            )
            .border(
                BorderStroke(1.dp, OverlayCinemaColors.CapsuleBorderIdle),
                shape = CircleShape
            )
            .padding(horizontal = 6.dp, vertical = 5.dp)
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = {
                        isDragging = true
                        onDragStart()
                    },
                    onDragEnd = {
                        isDragging = false
                        interactionTick++
                        onDragEnd()
                    },
                    onDragCancel = {
                        isDragging = false
                        interactionTick++
                        onDragEnd()
                    }
                ) { change, dragAmount ->
                    change.consume()
                    onDrag(dragAmount.x, dragAmount.y)
                }
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // 1. Start / Stop Button (calm solid/gradient circle, zero pulsing halo)
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(
                        if (isRunning) {
                            listOf(OverlayCinemaColors.StopRedStart, OverlayCinemaColors.StopRedEnd)
                        } else {
                            listOf(Color(0xFF0284C7), Color(0xFF4F46E5))
                        }
                    )
                )
                .clickable {
                    onCancelSnap()
                    interactionTick++
                    haptic.confirm()
                    onToggle(isRunning)
                }
        ) {
            if (isRunning) {
                Box(
                    modifier = Modifier
                        .size(11.dp)
                        .background(Color.White, shape = RoundedCornerShape(2.5.dp))
                )
            } else {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = stringResource(R.string.btn_start),
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        // 2. When running: compact 3-button capsule (Stop + Mute + Subtitles On/Off)
        if (isRunning) {
            CapsuleActionIcon(
                icon = if (isDubbingEffectivelyMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                contentDescription = stringResource(R.string.mute_dubbing),
                tint = if (isDubbingEffectivelyMuted) OverlayCinemaColors.StopRedEnd else Color.White.copy(alpha = 0.9f),
                bg = if (isDubbingEffectivelyMuted) OverlayCinemaColors.StopRedEnd.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.09f),
                onClick = {
                    onCancelSnap()
                    interactionTick++
                    haptic.tick()
                    onToggleMute()
                }
            )

            CapsuleActionIcon(
                icon = if (isSubtitleOn) Icons.Default.Subtitles else Icons.Default.VisibilityOff,
                contentDescription = stringResource(
                    if (isSubtitleOn) R.string.overlay_subtitle_on else R.string.overlay_subtitle_off
                ),
                tint = if (isSubtitleOn) OverlayCinemaColors.AccentCyan else Color.White.copy(alpha = 0.55f),
                bg = if (isSubtitleOn) OverlayCinemaColors.AccentCyan.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.09f),
                onClick = {
                    onCancelSnap()
                    interactionTick++
                    haptic.tick()
                    onToggleSubtitle()
                }
            )
        } else {
            // Only show Close button when idle (prevents accidental close while watching video)
            CapsuleActionIcon(
                icon = Icons.Default.Close,
                contentDescription = stringResource(R.string.close),
                tint = Color.White.copy(alpha = 0.8f),
                bg = Color.White.copy(alpha = 0.09f),
                onClick = {
                    haptic.confirm()
                    onClose()
                }
            )
        }
    }
}

@Composable
private fun CapsuleActionIcon(
    icon: ImageVector,
    contentDescription: String,
    tint: Color,
    bg: Color,
    onClick: () -> Unit
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(bg)
            .clickable(onClick = onClick)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(16.dp)
        )
    }
}
