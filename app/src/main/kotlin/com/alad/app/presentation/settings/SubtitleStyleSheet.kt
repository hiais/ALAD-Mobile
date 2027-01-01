package com.alad.app.presentation.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alad.app.R
import com.alad.app.data.repository.UserPreferencesRepository
import com.alad.app.ui.theme.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SubtitleStyleSheet(
    viewModel: SettingsViewModel,
    onDismiss: () -> Unit
) {
    val showDualSubtitles by viewModel.showDualSubtitles.collectAsState()
    val fontSize by viewModel.subtitleFontSize.collectAsState()
    val bgAlpha by viewModel.subtitleBgAlpha.collectAsState()
    val widthDp by viewModel.subtitleWidthDp.collectAsState()
    val onToggleDual: (Boolean) -> Unit = viewModel::updateShowDualSubtitles
    val onFontSizeChange: (Float) -> Unit = viewModel::updateSubtitleFontSize
    val onBgAlphaChange: (Float) -> Unit = viewModel::updateSubtitleBgAlpha
    val onWidthChange: (Int) -> Unit = viewModel::updateSubtitleWidthDp
    val isStyleModified = !UserPreferencesRepository.isDefaultSubtitleStyle(fontSize, bgAlpha, widthDp)
    val colors = ALADThemeTokens.colors
    val haptic = rememberALADHaptic()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.sheetSurface,
        scrimColor = colors.scrim,
        shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.subtitle_style_title),
                    color = colors.textPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    AnimatedVisibility(
                        visible = isStyleModified,
                        enter = fadeIn(animationSpec = tween(150)),
                        exit = fadeOut(animationSpec = tween(150))
                    ) {
                        TextButton(
                            onClick = {
                                haptic.tick()
                                viewModel.resetSubtitleStyle()
                            }
                        ) {
                            Text(
                                text = stringResource(R.string.reset),
                                color = colors.textSecondary,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                    TextButton(onClick = onDismiss) {
                        Text(
                            text = stringResource(R.string.done),
                            color = colors.mixerDubbing,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // WYSIWYG Split Bright / Dark Simulated Video Backdrop
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(112.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .border(BorderStroke(1.dp, colors.glassBorder), RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center
            ) {
                Row(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .background(Brush.verticalGradient(listOf(Color(0xFFCBD5E1), Color(0xFF94A3B8))))
                            .padding(8.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.preview_bright_scene),
                            color = Color(0xFF1E293B).copy(alpha = 0.7f),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .background(Brush.verticalGradient(listOf(Color(0xFF1E293B), Color(0xFF0B0E14))))
                            .padding(8.dp),
                        contentAlignment = Alignment.TopEnd
                    ) {
                        Text(
                            text = stringResource(R.string.preview_dark_scene),
                            color = Color(0xFFE2E8F0).copy(alpha = 0.7f),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                // Live Preview Subtitle (Always Cinema Dark tokens — 100% parity with live overlay)
                val widthFraction = ((widthDp - 240f) / 180f).coerceIn(0f, 1f) * 0.32f + 0.62f
                val sourceFontSp = cinemaSourceFontSp(fontSize)
                Box(
                    modifier = Modifier
                        .fillMaxWidth(widthFraction)
                        .clip(RoundedCornerShape(CINEMA_SUBTITLE_CORNER_DP))
                        .background(OverlayCinemaColors.SubtitleBgBase.copy(alpha = bgAlpha))
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        if (showDualSubtitles) {
                            CinemaSubtitleText(
                                text = "Real-time AI dubbing preview",
                                color = OverlayCinemaColors.SubtitleSourceText,
                                fontSize = sourceFontSp.sp,
                                lineHeight = (sourceFontSp * 1.38f).sp,
                                fontWeight = FontWeight.Normal,
                                bgAlpha = bgAlpha
                            )
                            Spacer(modifier = Modifier.height(CINEMA_SUBTITLE_GAP_DP))
                        }
                        CinemaSubtitleText(
                            text = stringResource(R.string.subtitles_preview),
                            color = OverlayCinemaColors.SubtitlePrimaryText,
                            fontSize = fontSize.sp,
                            lineHeight = (fontSize * 1.42f).sp,
                            fontWeight = FontWeight.SemiBold,
                            bgAlpha = bgAlpha
                        )
                    }
                }
            }

            // Dual Subtitles Toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.dual_subtitles),
                        color = colors.textPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = stringResource(R.string.dual_subtitles_desc),
                        color = colors.textMuted,
                        fontSize = 11.5.sp
                    )
                }
                Switch(
                    checked = showDualSubtitles,
                    onCheckedChange = onToggleDual,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = colors.mixerDubbing
                    )
                )
            }

            // Font Size Slider
            StyleSliderRow(
                label = stringResource(R.string.subtitle_font_size),
                valueText = "${fontSize.toInt()}sp",
                value = fontSize,
                range = 12f..24f,
                onChange = onFontSizeChange
            )

            // Background Opacity Slider (0% - 95%, supporting pure borderless cinema outline)
            StyleSliderRow(
                label = stringResource(R.string.subtitle_bg_opacity),
                valueText = "${(bgAlpha * 100).toInt()}%",
                value = bgAlpha,
                range = 0f..0.95f,
                onChange = onBgAlphaChange
            )

            // Box Width Slider
            StyleSliderRow(
                label = stringResource(R.string.subtitle_box_width),
                valueText = "${widthDp}dp",
                value = widthDp.toFloat(),
                range = 240f..420f,
                onChange = { onWidthChange(it.toInt()) }
            )

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun StyleSliderRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit
) {
    val colors = ALADThemeTokens.colors
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(text = label, color = colors.textSecondary, fontSize = 12.5.sp)
            Text(
                text = valueText,
                color = colors.mixerDubbing,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum")
            )
        }
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = colors.mixerDubbing,
                activeTrackColor = colors.mixerDubbing,
                inactiveTrackColor = colors.mixerMutedTrack.copy(alpha = 0.45f)
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(30.dp)
        )
    }
}
