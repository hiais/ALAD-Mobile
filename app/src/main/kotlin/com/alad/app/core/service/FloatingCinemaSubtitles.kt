package com.alad.app.core.service

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alad.app.data.repository.DubbingSessionRepository
import com.alad.app.data.repository.UserPreferencesRepository
import com.alad.app.ui.theme.CINEMA_SUBTITLE_CORNER_DP
import com.alad.app.ui.theme.CinemaSubtitleDivider
import com.alad.app.ui.theme.CinemaSubtitleText
import com.alad.app.ui.theme.OverlayCinemaColors
import com.alad.app.ui.theme.cinemaSourceFontSp
import kotlinx.coroutines.flow.StateFlow

@Composable
fun FloatingCinemaSubtitles(
    viewportDpFlow: StateFlow<Pair<Int, Int>>,
    onDragStart: () -> Unit,
    onDrag: (Float, Float) -> Unit,
    onDragEnd: () -> Unit
) {
    // Gate composition before subscribing to high-frequency subtitle deltas when the overlay window is GONE
    val isRunning by DubbingSessionRepository.isDubbingRunning.collectAsState()
    val isVisible by DubbingSessionRepository.isSubtitleOverlayVisible.collectAsState()
    val inForeground by DubbingSessionRepository.isAppInForeground.collectAsState()
    val dubbingMode by DubbingSessionRepository.dubbingMode.collectAsState()
    if (!isRunning || !isVisible || inForeground || dubbingMode == UserPreferencesRepository.MODE_AUDIO_ONLY) {
        return
    }
    FloatingCinemaSubtitlesContent(
        viewportDpFlow = viewportDpFlow,
        onDragStart = onDragStart,
        onDrag = onDrag,
        onDragEnd = onDragEnd
    )
}

@Composable
private fun FloatingCinemaSubtitlesContent(
    viewportDpFlow: StateFlow<Pair<Int, Int>>,
    onDragStart: () -> Unit,
    onDrag: (Float, Float) -> Unit,
    onDragEnd: () -> Unit
) {
    val liveSubtitleText by DubbingSessionRepository.liveSubtitleText.collectAsState()
    val liveSourceSubtitleText by DubbingSessionRepository.liveSourceSubtitleText.collectAsState()
    val showDualSubtitles by DubbingSessionRepository.showDualSubtitles.collectAsState()
    val connectionStatus by DubbingSessionRepository.connectionStatus.collectAsState()
    val subtitleFontSize by DubbingSessionRepository.subtitleFontSize.collectAsState()
    val subtitleBgAlpha by DubbingSessionRepository.subtitleBgAlpha.collectAsState()
    val subtitleWidthDp by DubbingSessionRepository.subtitleWidthDp.collectAsState()
    val viewportDp by viewportDpFlow.collectAsState()

    val screenWidthDp = viewportDp.first
    val screenHeightDp = viewportDp.second
    val isLandscape = screenWidthDp > screenHeightDp
    val maxScreenWidth = (screenWidthDp * 0.92f).coerceAtLeast(240f)
    val effectiveWidth = if (isLandscape) {
        val widthRatio = ((subtitleWidthDp - 240f) / 180f).coerceIn(0f, 1f)
        val landscapeRatio = 0.74f + widthRatio * 0.14f
        (screenWidthDp * landscapeRatio).coerceIn(460f, 780f).coerceAtMost(maxScreenWidth).dp
    } else {
        subtitleWidthDp.toFloat().coerceAtMost(maxScreenWidth).dp
    }

    val isErrorOrReconnecting = connectionStatus.startsWith("Error:", ignoreCase = true) ||
        connectionStatus.contains("Reconnect", ignoreCase = true)

    val hasSourceText = showDualSubtitles && liveSourceSubtitleText.isNotEmpty()
    val hasTargetText = liveSubtitleText.isNotEmpty()
    val hasAnyText = hasSourceText || hasTargetText
    val shouldRenderCard = hasAnyText || isErrorOrReconnecting

    val borderMod = if (subtitleBgAlpha >= 0.15f) {
        Modifier.border(
            BorderStroke(1.dp, OverlayCinemaColors.SubtitleBorder),
            shape = RoundedCornerShape(CINEMA_SUBTITLE_CORNER_DP)
        )
    } else {
        Modifier
    }

    val dragMod = Modifier.pointerInput(Unit) {
        detectDragGestures(
            onDragStart = { onDragStart() },
            onDragEnd = { onDragEnd() },
            onDragCancel = { onDragEnd() }
        ) { change, dragAmount ->
            change.consume()
            onDrag(dragAmount.x, dragAmount.y)
        }
    }

    AnimatedVisibility(
        visible = shouldRenderCard,
        enter = fadeIn(animationSpec = tween(180)),
        exit = fadeOut(animationSpec = tween(320))
    ) {
        Box(
            modifier = Modifier
                .width(effectiveWidth)
                .clip(RoundedCornerShape(CINEMA_SUBTITLE_CORNER_DP))
                .background(OverlayCinemaColors.SubtitleBgBase.copy(alpha = subtitleBgAlpha))
                .then(borderMod)
                .then(dragMod)
                .padding(horizontal = 14.dp, vertical = 6.dp)
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                // Fixed compact cinema slots + bottom-anchored text (0px vertical jitter across line wraps)
                val density = LocalDensity.current
                val sourceFontValue = cinemaSourceFontSp(subtitleFontSize)
                val sourceFontSp = sourceFontValue.sp
                val sourceLineSp = (sourceFontValue * 1.38f).sp
                val targetFontSp = subtitleFontSize.sp
                val targetLineSp = (subtitleFontSize * 1.42f).sp

                val sourceSlotHeight = with(density) {
                    (sourceLineSp * if (isLandscape) 1.15f else 2.05f).toDp()
                }
                val targetSlotHeight = with(density) { (targetLineSp * 2.08f).toDp() }
                val totalContentHeight = if (showDualSubtitles) {
                    sourceSlotHeight + 7.dp + targetSlotHeight
                } else {
                    targetSlotHeight
                }
                val topFadePx = with(density) { 14.dp.toPx() }

                val sourceScroll = rememberScrollState()
                val targetScroll = rememberScrollState()
                val showSourceTopFade by remember { derivedStateOf { sourceScroll.value > 0 } }
                val showTargetTopFade by remember { derivedStateOf { targetScroll.value > 0 } }
                LaunchedEffect(liveSourceSubtitleText, sourceScroll.maxValue) {
                    if (sourceScroll.value != sourceScroll.maxValue) {
                        sourceScroll.animateScrollTo(sourceScroll.maxValue, tween(90))
                    }
                }
                LaunchedEffect(liveSubtitleText, targetScroll.maxValue) {
                    if (targetScroll.value != targetScroll.maxValue) {
                        targetScroll.animateScrollTo(targetScroll.maxValue, tween(90))
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(totalContentHeight),
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        isErrorOrReconnecting -> {
                            Text(
                                text = connectionStatus,
                                color = OverlayCinemaColors.StopRedEnd,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        hasAnyText -> {
                            Column(
                                modifier = Modifier.fillMaxSize(),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                if (showDualSubtitles) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(sourceSlotHeight),
                                        contentAlignment = Alignment.BottomCenter
                                    ) {
                                        if (hasSourceText) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .topFadeEdge(enabled = showSourceTopFade, fadePx = topFadePx)
                                                    .verticalScroll(sourceScroll, enabled = false)
                                            ) {
                                                CinemaSubtitleText(
                                                    text = liveSourceSubtitleText,
                                                    color = OverlayCinemaColors.SubtitleSourceText,
                                                    fontSize = sourceFontSp,
                                                    lineHeight = sourceLineSp,
                                                    fontWeight = FontWeight.Normal,
                                                    bgAlpha = subtitleBgAlpha
                                                )
                                            }
                                        }
                                    }

                                    CinemaSubtitleDivider()
                                }

                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(targetSlotHeight),
                                    contentAlignment = Alignment.BottomCenter
                                ) {
                                    if (hasTargetText) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .topFadeEdge(enabled = showTargetTopFade, fadePx = topFadePx)
                                                .verticalScroll(targetScroll, enabled = false)
                                        ) {
                                            CinemaSubtitleText(
                                                text = liveSubtitleText,
                                                color = OverlayCinemaColors.SubtitlePrimaryText,
                                                fontSize = targetFontSp,
                                                lineHeight = targetLineSp,
                                                fontWeight = FontWeight.SemiBold,
                                                bgAlpha = subtitleBgAlpha
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        else -> Unit
                    }
                }
            }
        }
    }
}

private fun Modifier.topFadeEdge(enabled: Boolean, fadePx: Float): Modifier {
    if (!enabled || fadePx <= 0f) return this
    return this
        .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
        .drawWithCache {
            val edgeHeight = fadePx.coerceAtMost(size.height * 0.45f)
            val fadeBrush = if (edgeHeight > 0f) {
                Brush.verticalGradient(
                    colors = listOf(Color.Transparent, Color.Black),
                    startY = 0f,
                    endY = edgeHeight
                )
            } else {
                null
            }
            val edgeSize = Size(size.width, edgeHeight)
            onDrawWithContent {
                drawContent()
                if (fadeBrush != null) {
                    drawRect(
                        brush = fadeBrush,
                        topLeft = Offset.Zero,
                        size = edgeSize,
                        blendMode = BlendMode.DstIn
                    )
                }
            }
        }
}
