package com.alad.app.core.service

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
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
import androidx.compose.ui.graphics.graphicsLayer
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
    onToggleLock: () -> Unit,
    onToggle: (Boolean) -> Unit
) {
    val controllerEnabled by controllerEnabledFlow.collectAsState()
    val dockSide by dockSideFlow.collectAsState()
    val isRunning by DubbingSessionRepository.isDubbingRunning.collectAsState()
    val inForeground by DubbingSessionRepository.isAppInForeground.collectAsState()
    val isControllerVisible = OverlayPolicy.shouldShowController(controllerEnabled, inForeground)
    val isSubtitleVisible by DubbingSessionRepository.isSubtitleOverlayVisible.collectAsState()
    val showDualSubtitles by DubbingSessionRepository.showDualSubtitles.collectAsState()
    val dubbingMode by DubbingSessionRepository.dubbingMode.collectAsState()
    val isSubtitleLocked by DubbingSessionRepository.isSubtitleLocked.collectAsState()
    val isDubbingMuted by DubbingSessionRepository.isDubbingMuted.collectAsState()
    val isDubbingEffectivelyMuted = isDubbingMuted ||
        dubbingMode == UserPreferencesRepository.MODE_SUBTITLE_ONLY
    val subtitleState = OverlayPolicy.currentSubtitleDisplayState(
        dubbingMode = dubbingMode,
        isSubtitleVisible = isSubtitleVisible,
        showDualSubtitles = showDualSubtitles
    )

    val haptic = rememberALADHaptic()
    var isTucked by remember { mutableStateOf(false) }
    var interactionTick by remember { mutableIntStateOf(0) }

    // Reset edge-tuck when user disables controller so re-enabling opens expanded
    LaunchedEffect(controllerEnabled) {
        if (!controllerEnabled && isTucked) {
            isTucked = false
            onTuckedChanged(false)
        }
    }

    // Tell capture hot-path whether equalizer bars are visibly rendering amplitude
    LaunchedEffect(isRunning, isTucked, isControllerVisible) {
        DubbingSessionRepository.setOverlayCapsuleExpanded(isRunning && !isTucked && isControllerVisible)
    }
    DisposableEffect(Unit) {
        onDispose {
            DubbingSessionRepository.setOverlayCapsuleExpanded(false)
            onTuckedChanged(false)
        }
    }

    // Auto-tuck to nearest screen edge after 5.5s idle ONLY while visibly outside the app
    LaunchedEffect(isRunning, isTucked, isControllerVisible, interactionTick) {
        if (isRunning && !isTucked && isControllerVisible) {
            delay(5500L)
            onSnapToEdge {
                isTucked = true
                onTuckedChanged(true)
            }
        }
    }

    // Suspend hidden overlay UI composition while in foreground or controller disabled
    if (!isControllerVisible) return

    if (isTucked) {
        val handleShape = if (dockSide == OverlayDockSide.RIGHT) {
            RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp)
        } else {
            RoundedCornerShape(topEnd = 12.dp, bottomEnd = 12.dp)
        }
        // Subtle cinema-friendly edge handle with system back-gesture exclusion
        Box(
            modifier = Modifier
                .width(15.dp)
                .height(54.dp)
                .systemGestureExclusion()
                .clip(handleShape)
                .background(Color(0x660B0E14))
                .border(
                    BorderStroke(
                        1.dp,
                        if (isRunning) OverlayCinemaColors.AccentCyan.copy(alpha = 0.44f)
                        else Color.White.copy(alpha = 0.24f)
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
                    .height(20.dp)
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
                BorderStroke(
                    1.dp,
                    if (isRunning) OverlayCinemaColors.CapsuleBorderLive else OverlayCinemaColors.CapsuleBorderIdle
                ),
                shape = CircleShape
            )
            .padding(horizontal = 6.dp, vertical = 5.dp)
            .pointerInput(isRunning) {
                detectTapGestures(
                    onDoubleTap = {
                        interactionTick++
                        haptic.confirm()
                        onToggle(isRunning)
                    }
                )
            }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = {
                        interactionTick++
                        onDragStart()
                    },
                    onDragEnd = { onDragEnd() },
                    onDragCancel = { onDragEnd() }
                ) { change, dragAmount ->
                    change.consume()
                    onDrag(dragAmount.x, dragAmount.y)
                }
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        // 1. Play / Stop Button with GPU-only pulsing halo (zero idle spin, zero layout pass)
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(42.dp)
        ) {
            if (isRunning) {
                LivePulsingHalo()
            }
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
        }

        // 2. When running: isolated GPU-only 3-Bar Equalizer + Mute + Subtitle + Click-Through Lock
        if (isRunning) {
            LiveEqualizerBars()

            // Mute AI Voice
            CapsuleActionIcon(
                icon = if (isDubbingEffectivelyMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                contentDescription = stringResource(R.string.mute_dubbing),
                tint = if (isDubbingEffectivelyMuted) OverlayCinemaColors.StopRedEnd else Color.White.copy(alpha = 0.9f),
                bg = if (isDubbingEffectivelyMuted) OverlayCinemaColors.StopRedEnd.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.09f),
                onClick = {
                    interactionTick++
                    haptic.tick()
                    onToggleMute()
                }
            )

            // Subtitle 3-State Cycle: Dual (Cyan) -> Translation Only (Purple) -> Off (Dimmed)
            val subIcon = when (subtitleState) {
                SubtitleDisplayState.OFF -> Icons.Default.VisibilityOff
                SubtitleDisplayState.DUAL -> Icons.Default.Subtitles
                SubtitleDisplayState.SINGLE -> Icons.Default.ClosedCaption
            }
            val subTint = when (subtitleState) {
                SubtitleDisplayState.OFF -> Color.White.copy(alpha = 0.55f)
                SubtitleDisplayState.DUAL -> OverlayCinemaColors.AccentCyan
                SubtitleDisplayState.SINGLE -> OverlayCinemaColors.AccentPurple
            }
            val subBg = when (subtitleState) {
                SubtitleDisplayState.OFF -> Color.White.copy(alpha = 0.09f)
                SubtitleDisplayState.DUAL -> OverlayCinemaColors.AccentCyan.copy(alpha = 0.22f)
                SubtitleDisplayState.SINGLE -> OverlayCinemaColors.AccentPurple.copy(alpha = 0.22f)
            }
            val subDesc = when (subtitleState) {
                SubtitleDisplayState.OFF -> stringResource(R.string.overlay_subtitle_off)
                SubtitleDisplayState.DUAL -> stringResource(R.string.overlay_subtitle_dual)
                SubtitleDisplayState.SINGLE -> stringResource(R.string.overlay_subtitle_single)
            }
            CapsuleActionIcon(
                icon = subIcon,
                contentDescription = subDesc,
                tint = subTint,
                bg = subBg,
                onClick = {
                    interactionTick++
                    haptic.tick()
                    onToggleSubtitle()
                }
            )

            // Click-Through Subtitle Lock
            CapsuleActionIcon(
                icon = if (isSubtitleLocked) Icons.Default.Lock else Icons.Default.LockOpen,
                contentDescription = stringResource(R.string.overlay_locked_hint),
                tint = if (isSubtitleLocked) OverlayCinemaColors.AccentCyan else Color.White.copy(alpha = 0.85f),
                bg = if (isSubtitleLocked) OverlayCinemaColors.AccentCyan.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.09f),
                onClick = {
                    interactionTick++
                    haptic.tick()
                    onToggleLock()
                }
            )

            // Manual Tuck-to-Nearest-Edge chevron
            CapsuleActionIcon(
                icon = if (dockSide == OverlayDockSide.RIGHT) Icons.Default.ChevronRight else Icons.Default.ChevronLeft,
                contentDescription = stringResource(R.string.hide),
                tint = Color.White.copy(alpha = 0.72f),
                bg = Color.Transparent,
                onClick = {
                    haptic.tick()
                    onSnapToEdge {
                        isTucked = true
                        onTuckedChanged(true)
                    }
                }
            )
        } else {
            // Only show Close button when idle (prevents accidental stop/close while watching video)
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
private fun LivePulsingHalo() {
    val infiniteTransition = rememberInfiniteTransition(label = "capsule_halo_pulse")
    val pulseScale = infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = 1.24f,
        animationSpec = infiniteRepeatable(
            animation = tween(750, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "halo_scale"
    )
    Box(
        modifier = Modifier
            .size(34.dp)
            .graphicsLayer {
                val s = pulseScale.value
                scaleX = s
                scaleY = s
            }
            .clip(CircleShape)
            .background(OverlayCinemaColors.StopRedEnd.copy(alpha = 0.26f))
    )
}

/**
 * Isolated 3-Bar equalizer using graphicsLayer { scaleY } so 25Hz amplitude updates
 * never trigger WindowManager measure/layout passes or recompose the outer capsule.
 */
@Composable
private fun LiveEqualizerBars() {
    val amplitude by DubbingSessionRepository.audioAmplitude.collectAsState()
    val smoothAmp = animateFloatAsState(
        targetValue = (amplitude * 1.5f).coerceIn(0.2f, 1f),
        animationSpec = tween(70, easing = LinearEasing),
        label = "eq_amp"
    )
    val infiniteTransition = rememberInfiniteTransition(label = "capsule_eq_pulse")
    val pulse = infiniteTransition.animateFloat(
        initialValue = 0.85f,
        targetValue = 1.15f,
        animationSpec = infiniteRepeatable(
            animation = tween(720, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "eq_pulse"
    )

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.5.dp),
        modifier = Modifier
            .height(22.dp)
            .padding(horizontal = 3.dp)
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(18.dp)
                .graphicsLayer {
                    scaleY = ((0.32f + 0.56f * smoothAmp.value) * pulse.value).coerceIn(0.25f, 1f)
                }
                .clip(RoundedCornerShape(1.5.dp))
                .background(OverlayCinemaColors.AccentCyan)
        )
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(22.dp)
                .graphicsLayer {
                    scaleY = ((0.36f + 0.58f * smoothAmp.value) * (2f - pulse.value)).coerceIn(0.25f, 1f)
                }
                .clip(RoundedCornerShape(1.5.dp))
                .background(OverlayCinemaColors.AccentPurple)
        )
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(16.dp)
                .graphicsLayer {
                    scaleY = ((0.30f + 0.54f * smoothAmp.value) * pulse.value).coerceIn(0.25f, 1f)
                }
                .clip(RoundedCornerShape(1.5.dp))
                .background(OverlayCinemaColors.AccentCyan)
        )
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
