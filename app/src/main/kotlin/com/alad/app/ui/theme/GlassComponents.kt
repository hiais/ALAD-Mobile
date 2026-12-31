package com.alad.app.ui.theme

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Native linear-motor haptic wrapper with API 29-safe fallbacks.
 */
@Stable
class ALADHapticController(private val view: View) {
    fun tick() {
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    fun confirm() {
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.CONFIRM
        } else {
            HapticFeedbackConstants.CONTEXT_CLICK
        }
        view.performHapticFeedback(code)
    }

    fun reject() {
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.REJECT
        } else {
            HapticFeedbackConstants.LONG_PRESS
        }
        view.performHapticFeedback(code)
    }
}

@Composable
fun rememberALADHaptic(): ALADHapticController {
    val view = LocalView.current
    return remember(view) { ALADHapticController(view) }
}

/**
 * Restrained GPU-only spring press scale for discrete buttons & compact chips.
 * Reads scale exclusively in graphicsLayer so pressing never triggers recomposition or layout.
 */
@Composable
fun Modifier.tactilePressScale(
    interactionSource: MutableInteractionSource,
    pressedScale: Float = 0.96f
): Modifier {
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale = animateFloatAsState(
        targetValue = if (isPressed) pressedScale else 1f,
        animationSpec = spring(
            dampingRatio = 0.72f,
            stiffness = 520f
        ),
        label = "tactile_press_scale"
    )
    return this.graphicsLayer {
        val s = scale.value
        scaleX = s
        scaleY = s
    }
}

/**
 * Full-screen liquid canvas with soft, diffused ambient cyan & violet acoustic aura.
 * Uses drawWithCache so gradient brushes are only allocated when size or theme tokens change.
 */
@Composable
fun AmbientBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val colors = ALADThemeTokens.colors

    Box(
        modifier = modifier
            .fillMaxSize()
            .drawWithCache {
                val bgBrush = Brush.verticalGradient(
                    colors = listOf(colors.canvasTop, colors.canvasMid, colors.canvasBottom)
                )
                val primaryCenter = Offset(size.width * 0.18f, size.height * 0.04f)
                val primaryRadius = (size.width * 0.85f).coerceAtLeast(1f)
                val primaryAura = Brush.radialGradient(
                    colors = listOf(colors.auraPrimary, Color.Transparent),
                    center = primaryCenter,
                    radius = primaryRadius
                )
                val secondaryCenter = Offset(size.width * 0.88f, size.height * 0.10f)
                val secondaryRadius = (size.width * 0.78f).coerceAtLeast(1f)
                val secondaryAura = Brush.radialGradient(
                    colors = listOf(colors.auraSecondary, Color.Transparent),
                    center = secondaryCenter,
                    radius = secondaryRadius
                )
                onDrawBehind {
                    drawRect(brush = bgBrush)
                    drawCircle(brush = primaryAura, radius = primaryRadius, center = primaryCenter)
                    drawCircle(brush = secondaryAura, radius = secondaryRadius, center = secondaryCenter)
                }
            }
    ) {
        content()
    }
}

/**
 * Refined Liquid Glass Bento Card — preserves ALAD's signature 3-layer physical craft:
 * 1) Translucent vertical-gradient surface
 * 2) Diagonal crystalline specular border
 * 3) Top 1dp inner specular sheen reflection bar
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(24.dp),
    borderAccent: Color? = null,
    isSolidSurface: Boolean = false,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val colors = ALADThemeTokens.colors

    val glassBrush = remember(colors, isSolidSurface) {
        if (isSolidSurface) {
            Brush.verticalGradient(
                colors = listOf(colors.sheetSurface, colors.sheetSurface)
            )
        } else {
            Brush.verticalGradient(
                colors = listOf(colors.glassSurfaceTop, colors.glassSurfaceBottom)
            )
        }
    }

    val borderStroke = remember(colors, borderAccent) {
        val borderBrush = if (borderAccent != null) {
            Brush.linearGradient(
                colors = listOf(
                    borderAccent.copy(alpha = if (colors.isDark) 0.55f else 0.45f),
                    colors.glassBorder,
                    borderAccent.copy(alpha = 0.15f)
                ),
                start = Offset(0f, 0f),
                end = Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY)
            )
        } else {
            Brush.linearGradient(
                colors = listOf(
                    if (colors.isDark) Color.White.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.92f),
                    colors.glassBorder,
                    if (colors.isDark) Color.White.copy(alpha = 0.06f) else colors.glassBorder.copy(alpha = 0.35f)
                ),
                start = Offset(0f, 0f),
                end = Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY)
            )
        }
        BorderStroke(1.dp, borderBrush)
    }

    val specularBrush = remember(colors) {
        Brush.horizontalGradient(
            colors = listOf(
                Color.Transparent,
                colors.specularLine,
                Color.Transparent
            )
        )
    }

    val clickableModifier = if (onClick != null) {
        Modifier.clickable(role = Role.Button, onClick = onClick)
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .clip(shape)
            .then(clickableModifier)
            .background(glassBrush)
            .border(borderStroke, shape = shape)
    ) {
        // Signature 1dp top inner specular highlight sheen
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .height(1.dp)
                .align(Alignment.TopCenter)
                .background(specularBrush)
        )
        content()
    }
}

/**
 * Refined circular frosted glass icon button (44dp+ accessible target) with restrained tactile press scale.
 */
@Composable
fun GlassIconButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = ALADThemeTokens.colors.textPrimary,
    size: Dp = 44.dp
) {
    val colors = ALADThemeTokens.colors
    val interactionSource = remember { MutableInteractionSource() }
    val bgBrush = remember(colors) {
        Brush.verticalGradient(listOf(colors.glassSurfaceTop, colors.glassSurfaceBottom))
    }
    val borderStroke = remember(colors) {
        BorderStroke(
            1.dp,
            Brush.linearGradient(
                listOf(
                    if (colors.isDark) Color.White.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.90f),
                    colors.glassBorder
                )
            )
        )
    }

    Box(
        modifier = modifier
            .size(size)
            .tactilePressScale(interactionSource, pressedScale = 0.92f)
            .clip(CircleShape)
            .background(bgBrush)
            .border(borderStroke, shape = CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(size * 0.46f)
        )
    }
}

/**
 * Adaptive vector acoustic dual-wave logo (cached paths & brushes via drawWithCache).
 */
@Composable
fun ALADVectorLogo(
    modifier: Modifier = Modifier,
    size: Dp = 36.dp
) {
    val colors = ALADThemeTokens.colors
    GlassCard(
        modifier = modifier.size(size),
        shape = RoundedCornerShape(11.dp)
    ) {
        Spacer(
            modifier = Modifier
                .fillMaxSize()
                .padding(7.dp)
                .drawWithCache {
                    val w = this.size.width
                    val h = this.size.height
                    val p1 = androidx.compose.ui.graphics.Path().apply {
                        moveTo(0f, h * 0.50f)
                        cubicTo(w * 0.22f, h * 0.08f, w * 0.40f, h * 0.08f, w * 0.50f, h * 0.50f)
                        cubicTo(w * 0.60f, h * 0.92f, w * 0.78f, h * 0.92f, w, h * 0.50f)
                    }
                    val p2 = androidx.compose.ui.graphics.Path().apply {
                        moveTo(0f, h * 0.65f)
                        cubicTo(w * 0.26f, h * 0.34f, w * 0.42f, h * 0.34f, w * 0.54f, h * 0.56f)
                        cubicTo(w * 0.68f, h * 0.78f, w * 0.84f, h * 0.64f, w, h * 0.42f)
                    }
                    val secondaryColor = colors.mixerOriginal.copy(alpha = 0.85f)
                    val secondaryStroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                    val primaryBrush = Brush.horizontalGradient(listOf(colors.mixerDubbing, colors.ctaMid))
                    val primaryStroke = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round)
                    onDrawBehind {
                        drawPath(path = p2, color = secondaryColor, style = secondaryStroke)
                        drawPath(path = p1, brush = primaryBrush, style = primaryStroke)
                    }
                }
        )
    }
}

/**
 * Compact top-bar live status pill — preserves ALAD's dual-layer pulsing halo animation
 * while avoiding idle animation spin and per-frame layout passes (uses graphicsLayer).
 */
@Composable
fun CompactStatusPill(
    isConnected: Boolean,
    isError: Boolean,
    label: String,
    modifier: Modifier = Modifier
) {
    val colors = ALADThemeTokens.colors
    val isActive = isConnected || isError
    val dotColor = when {
        isError -> colors.statusError
        isConnected -> colors.statusLive
        else -> colors.textMuted
    }
    val bgColor = when {
        isError -> colors.statusError.copy(alpha = 0.14f)
        isConnected -> colors.statusLiveBg
        else -> colors.subtleFill
    }

    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(bgColor)
            .border(
                BorderStroke(
                    1.dp,
                    if (isActive) dotColor.copy(alpha = 0.35f) else colors.glassBorder
                ),
                CircleShape
            )
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(modifier = Modifier.size(14.dp), contentAlignment = Alignment.Center) {
            if (isActive) {
                val infiniteTransition = rememberInfiniteTransition(label = "compact_status_pulse")
                val pulseScale = infiniteTransition.animateFloat(
                    initialValue = 1f,
                    targetValue = 1.8f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(if (isConnected) 900 else 1400, easing = FastOutSlowInEasing),
                        repeatMode = RepeatMode.Reverse
                    ),
                    label = "pulseScale"
                )
                Box(
                    modifier = Modifier
                        .size(7.5.dp)
                        .graphicsLayer {
                            val s = pulseScale.value
                            scaleX = s
                            scaleY = s
                        }
                        .clip(CircleShape)
                        .background(dotColor.copy(alpha = 0.32f))
                )
            }
            Box(
                modifier = Modifier
                    .size(6.5.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
        }
        Text(
            text = label,
            color = if (isActive) dotColor else colors.textSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * RTL-safe spring-sliding segmented control for crisp tactile mode/theme switching.
 */
@Composable
fun <T> SpringSegmentedControl(
    items: List<Pair<T, String>>,
    selectedKey: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    outerCornerRadius: Dp = 14.dp,
    innerCornerRadius: Dp = 11.dp,
    fontSize: TextUnit = 12.sp
) {
    if (items.isEmpty()) return
    val colors = ALADThemeTokens.colors
    val selectedIndex = items.indexOfFirst { it.first == selectedKey }.coerceAtLeast(0)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(outerCornerRadius))
            .background(colors.subtleFill)
            .padding(3.dp)
    ) {
        val segmentWidth = maxWidth / items.size
        val indicatorOffset = animateDpAsState(
            targetValue = segmentWidth * selectedIndex,
            animationSpec = spring(
                dampingRatio = 0.82f,
                stiffness = 420f
            ),
            label = "segment_indicator_offset"
        )

        // Sliding pill indicator: lambda offset defers state read to Placement phase and auto-mirrors in RTL
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
        ) {
            Box(
                modifier = Modifier
                    .offset { IntOffset(indicatorOffset.value.roundToPx(), 0) }
                    .width(segmentWidth)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(innerCornerRadius))
                    .background(colors.sheetSurface)
                    .border(
                        BorderStroke(1.dp, colors.glassBorder),
                        RoundedCornerShape(innerCornerRadius)
                    )
            )

            Row(modifier = Modifier.fillMaxWidth()) {
                items.forEach { (key, label) ->
                    val isSelected = key == selectedKey
                    val textColor by animateColorAsState(
                        targetValue = if (isSelected) colors.textPrimary else colors.textSecondary,
                        animationSpec = tween(160),
                        label = "segment_text_color"
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(innerCornerRadius))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.RadioButton
                            ) {
                                if (!isSelected) onSelect(key)
                            }
                            .padding(vertical = 8.dp, horizontal = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            color = textColor,
                            fontSize = fontSize,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

val CINEMA_SUBTITLE_CORNER_DP = 12.dp

fun cinemaSourceFontSp(targetFontSize: Float): Float =
    (targetFontSize - 2.5f).coerceAtLeast(10f)

/**
 * Shared cinema subtitle text renderer used by both the live floating overlay and
 * the Settings WYSIWYG preview. Switches automatically to a true rounded hard stroke
 * outline when background opacity drops below 25% so bright video scenes stay legible.
 */
@Composable
fun CinemaSubtitleText(
    text: String,
    color: Color,
    fontSize: TextUnit,
    lineHeight: TextUnit,
    fontWeight: FontWeight,
    bgAlpha: Float,
    modifier: Modifier = Modifier,
    textAlign: TextAlign = TextAlign.Center
) {
    val useHardOutline = bgAlpha < 0.25f
    val strokeWidthPx = with(LocalDensity.current) {
        (fontSize.value * 0.17f).coerceIn(2.0f, 3.6f).sp.toPx()
    }
    val fillColor = if (useHardOutline) {
        color.copy(alpha = color.alpha.coerceAtLeast(0.92f))
    } else {
        color
    }
    val shadow = if (useHardOutline) {
        Shadow(
            color = Color.Black.copy(alpha = 0.85f),
            offset = Offset(0f, 1.5f),
            blurRadius = 3f
        )
    } else {
        Shadow(
            color = Color.Black.copy(alpha = 0.82f),
            offset = Offset(0.5f, 1f),
            blurRadius = 2.5f
        )
    }

    if (useHardOutline) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Text(
                text = text,
                color = Color.Black.copy(alpha = 0.94f),
                fontSize = fontSize,
                lineHeight = lineHeight,
                fontWeight = fontWeight,
                textAlign = textAlign,
                style = TextStyle(
                    drawStyle = Stroke(
                        width = strokeWidthPx,
                        join = StrokeJoin.Round
                    ),
                    shadow = shadow
                ),
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                text = text,
                color = fillColor,
                fontSize = fontSize,
                lineHeight = lineHeight,
                fontWeight = fontWeight,
                textAlign = textAlign,
                modifier = Modifier.fillMaxWidth()
            )
        }
    } else {
        Text(
            text = text,
            color = fillColor,
            fontSize = fontSize,
            lineHeight = lineHeight,
            fontWeight = fontWeight,
            textAlign = textAlign,
            style = TextStyle(shadow = shadow),
            modifier = modifier.fillMaxWidth()
        )
    }
}

@Composable
fun CinemaSubtitleDivider(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(0.22f)
                .height(1.dp)
                .background(OverlayCinemaColors.SubtitleDivider)
        )
    }
}
