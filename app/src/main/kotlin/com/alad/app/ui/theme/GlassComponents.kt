package com.alad.app.ui.theme

import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Full-screen liquid canvas with soft, diffused ambient cyan & violet acoustic aura.
 * Adapts smoothly to both Deep Obsidian (Dark) and Frosted Porcelain (Light).
 */
@Composable
fun AmbientBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val colors = ALADThemeTokens.colors
    val bgBrush = Brush.verticalGradient(
        colors = listOf(colors.canvasTop, colors.canvasMid, colors.canvasBottom)
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(bgBrush)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(colors.auraPrimary, Color.Transparent),
                    center = Offset(size.width * 0.18f, size.height * 0.04f),
                    radius = size.width * 0.85f
                ),
                radius = size.width * 0.85f,
                center = Offset(size.width * 0.18f, size.height * 0.04f)
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(colors.auraSecondary, Color.Transparent),
                    center = Offset(size.width * 0.88f, size.height * 0.10f),
                    radius = size.width * 0.78f
                ),
                radius = size.width * 0.78f,
                center = Offset(size.width * 0.88f, size.height * 0.10f)
            )
        }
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

    val glassBrush = if (isSolidSurface) {
        Brush.verticalGradient(
            colors = listOf(colors.sheetSurface, colors.sheetSurface)
        )
    } else {
        Brush.verticalGradient(
            colors = listOf(colors.glassSurfaceTop, colors.glassSurfaceBottom)
        )
    }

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
            .border(BorderStroke(1.dp, borderBrush), shape = shape)
    ) {
        // Signature 1dp top inner specular highlight sheen
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .height(1.dp)
                .align(Alignment.TopCenter)
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(
                            Color.Transparent,
                            colors.specularLine,
                            Color.Transparent
                        )
                    )
                )
        )
        content()
    }
}

/**
 * Refined circular frosted glass icon button (44dp+ accessible target).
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
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(
                Brush.verticalGradient(
                    listOf(colors.glassSurfaceTop, colors.glassSurfaceBottom)
                )
            )
            .border(
                BorderStroke(
                    1.dp,
                    Brush.linearGradient(
                        listOf(
                            if (colors.isDark) Color.White.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.90f),
                            colors.glassBorder
                        )
                    )
                ),
                shape = CircleShape
            )
            .clickable(role = Role.Button, onClick = onClick),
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
 * Adaptive vector acoustic dual-wave logo (replaces white-boxed cartoon icon in TopBar).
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
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .padding(7.dp)
        ) {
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
            drawPath(
                path = p2,
                color = colors.mixerOriginal.copy(alpha = 0.85f),
                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
            )
            drawPath(
                path = p1,
                brush = Brush.horizontalGradient(listOf(colors.mixerDubbing, colors.ctaMid)),
                style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round)
            )
        }
    }
}

/**
 * Compact top-bar live status pill — preserves ALAD's dual-layer pulsing halo animation.
 */
@Composable
fun CompactStatusPill(
    isConnected: Boolean,
    isError: Boolean,
    label: String,
    modifier: Modifier = Modifier
) {
    val colors = ALADThemeTokens.colors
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

    val infiniteTransition = rememberInfiniteTransition(label = "compact_status_pulse")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = if (isConnected || isError) 1.8f else 1.15f,
        animationSpec = infiniteRepeatable(
            animation = tween(if (isConnected) 900 else 1800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseScale"
    )

    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(bgColor)
            .border(
                BorderStroke(
                    1.dp,
                    if (isConnected || isError) dotColor.copy(alpha = 0.35f) else colors.glassBorder
                ),
                CircleShape
            )
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(modifier = Modifier.size(12.dp), contentAlignment = Alignment.Center) {
            Box(
                modifier = Modifier
                    .size((7.5f * pulseScale).dp)
                    .clip(CircleShape)
                    .background(dotColor.copy(alpha = if (isConnected || isError) 0.32f else 0.14f))
            )
            Box(
                modifier = Modifier
                    .size(6.5.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
        }
        Text(
            text = label,
            color = if (isConnected || isError) dotColor else colors.textSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}
