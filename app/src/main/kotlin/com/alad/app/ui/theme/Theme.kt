package com.alad.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

@Immutable
data class ALADExtendedColors(
    val isDark: Boolean,
    val canvasTop: Color,
    val canvasMid: Color,
    val canvasBottom: Color,
    val auraPrimary: Color,
    val auraSecondary: Color,
    val glassSurfaceTop: Color,
    val glassSurfaceBottom: Color,
    val sheetSurface: Color,
    val subtleFill: Color,
    val glassBorder: Color,
    val divider: Color,
    val specularLine: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val ctaStart: Color,
    val ctaMid: Color,
    val ctaEnd: Color,
    val ctaStopStart: Color,
    val ctaStopEnd: Color,
    val mixerDubbing: Color,
    val mixerDubbingEnd: Color,
    val mixerOriginal: Color,
    val mixerOriginalEnd: Color,
    val mixerMutedTrack: Color,
    val statusLive: Color,
    val statusLiveBg: Color,
    val statusWarn: Color,
    val statusWarnBg: Color,
    val statusError: Color,
    val scrim: Color
)

private val DarkExtendedColors = ALADExtendedColors(
    isDark = true,
    canvasTop = DarkCanvasTop,
    canvasMid = DarkCanvasMid,
    canvasBottom = DarkCanvasBottom,
    auraPrimary = Color(0x2E0EA5E9),
    auraSecondary = Color(0x298B5CF6),
    glassSurfaceTop = DarkGlassSurfaceTop,
    glassSurfaceBottom = DarkGlassSurfaceBottom,
    sheetSurface = DarkSheetSurface,
    subtleFill = DarkSubtleFill,
    glassBorder = DarkGlassBorder,
    divider = DarkDivider,
    specularLine = DarkSpecularLine,
    textPrimary = DarkTextPrimary,
    textSecondary = DarkTextSecondary,
    textMuted = DarkTextMuted,
    ctaStart = Color(0xFF0284C7),
    ctaMid = GlacierBlue,
    ctaEnd = GlacierIndigoSoft,
    ctaStopStart = Color(0xFFE11D48),
    ctaStopEnd = NeonRose,
    mixerDubbing = Color(0xFF22D3EE),
    mixerDubbingEnd = GlacierCyanDark,
    mixerOriginal = Color(0xFFC084FC),
    mixerOriginalEnd = Color(0xFF818CF8),
    mixerMutedTrack = DarkMutedTrack,
    statusLive = DarkStatusLive,
    statusLiveBg = DarkStatusLiveBg,
    statusWarn = DarkStatusWarn,
    statusWarnBg = DarkStatusWarnBg,
    statusError = DarkStatusError,
    scrim = DarkScrim
)

private val LightExtendedColors = ALADExtendedColors(
    isDark = false,
    canvasTop = LightCanvasTop,
    canvasMid = LightCanvasMid,
    canvasBottom = LightCanvasBottom,
    auraPrimary = Color(0x260EA5E9),
    auraSecondary = Color(0x216366F1),
    glassSurfaceTop = LightGlassSurfaceTop,
    glassSurfaceBottom = LightGlassSurfaceBottom,
    sheetSurface = LightSheetSurface,
    subtleFill = LightSubtleFill,
    glassBorder = LightGlassBorder,
    divider = LightDivider,
    specularLine = LightSpecularLine,
    textPrimary = LightTextPrimary,
    textSecondary = LightTextSecondary,
    textMuted = LightTextMuted,
    ctaStart = GlacierCyanLight,
    ctaMid = GlacierBlue,
    ctaEnd = GlacierIndigo,
    ctaStopStart = Color(0xFFE11D48),
    ctaStopEnd = Color(0xFFDC2626),
    mixerDubbing = GlacierCyanLight,
    mixerDubbingEnd = Color(0xFF06B6D4),
    mixerOriginal = GlacierIndigoSoft,
    mixerOriginalEnd = GlacierVioletLight,
    mixerMutedTrack = LightMutedTrack,
    statusLive = LightStatusLive,
    statusLiveBg = LightStatusLiveBg,
    statusWarn = LightStatusWarn,
    statusWarnBg = LightStatusWarnBg,
    statusError = LightStatusError,
    scrim = LightScrim
)

val LocalALADColors = staticCompositionLocalOf { DarkExtendedColors }

private val DarkColorScheme = darkColorScheme(
    primary = GlacierCyanDark,
    onPrimary = Color(0xFF082032),
    secondary = GlacierLavender,
    onSecondary = DarkTextPrimary,
    tertiary = DarkStatusLive,
    onTertiary = Color(0xFF052E16),
    background = DarkCanvasTop,
    onBackground = DarkTextPrimary,
    surface = DarkSheetSurface,
    onSurface = DarkTextPrimary,
    surfaceVariant = Color(0xFF1A243A),
    onSurfaceVariant = DarkTextSecondary,
    outline = DarkGlassBorder,
    error = DarkStatusError,
    onError = Color.White
)

private val LightColorScheme = lightColorScheme(
    primary = GlacierCyanLight,
    onPrimary = Color.White,
    secondary = GlacierIndigoSoft,
    onSecondary = Color.White,
    tertiary = LightStatusLive,
    onTertiary = Color.White,
    background = LightCanvasTop,
    onBackground = LightTextPrimary,
    surface = LightSheetSurface,
    onSurface = LightTextPrimary,
    surfaceVariant = Color(0xFFE5EDF8),
    onSurfaceVariant = LightTextSecondary,
    outline = LightGlassBorder,
    error = LightStatusError,
    onError = Color.White
)

private val ALADTypography = Typography(
    titleLarge = TextStyle(
        fontSize = 20.sp,
        lineHeight = 26.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.2).sp
    ),
    titleMedium = TextStyle(
        fontSize = 15.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.SemiBold
    ),
    titleSmall = TextStyle(
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.SemiBold
    ),
    bodyLarge = TextStyle(
        fontSize = 15.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.Normal
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.Normal
    ),
    bodySmall = TextStyle(
        fontSize = 12.sp,
        lineHeight = 17.sp,
        fontWeight = FontWeight.Normal
    ),
    labelMedium = TextStyle(
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.Medium
    ),
    labelSmall = TextStyle(
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.4.sp
    )
)

object ALADThemeTokens {
    val colors: ALADExtendedColors
        @Composable
        @ReadOnlyComposable
        get() = LocalALADColors.current
}

@Composable
fun ALADTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val extendedColors = if (darkTheme) DarkExtendedColors else LightExtendedColors

    CompositionLocalProvider(LocalALADColors provides extendedColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = ALADTypography,
            content = content
        )
    }
}
