package com.alad.app.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * Refined Liquid Glass — Acoustic Slate & Glacier Palette
 * Preserves ALAD's signature Cyan -> Blue -> Indigo acoustic gradient & liquid specular soul
 * while meeting WCAG 2.1 AA/AAA contrast in both Dark and Light modes.
 */

// Shared Signature Gradients & Accents
val GlacierCyanDark = Color(0xFF38BDF8)
val GlacierCyanLight = Color(0xFF0284C7)
val GlacierBlue = Color(0xFF2563EB)
val GlacierIndigo = Color(0xFF4F46E5)
val GlacierIndigoSoft = Color(0xFF6366F1)
val GlacierLavender = Color(0xFFA78BFA)
val GlacierVioletLight = Color(0xFF7C3AED)

// Dark Mode — Deep Obsidian Liquid Glass
val DarkCanvasTop = Color(0xFF070B13)
val DarkCanvasMid = Color(0xFF0B111E)
val DarkCanvasBottom = Color(0xFF070A12)
val DarkGlassSurfaceTop = Color(0xC8162138)
val DarkGlassSurfaceBottom = Color(0xA60D1423)
val DarkSheetSurface = Color(0xF5101829)
val DarkSubtleFill = Color(0x14FFFFFF)
val DarkGlassBorder = Color(0x2E94BBFF)
val DarkDivider = Color(0x14FFFFFF)
val DarkSpecularLine = Color(0x47FFFFFF)
val DarkTextPrimary = Color(0xFFF4F7FC)
val DarkTextSecondary = Color(0xFF94A3B8)
val DarkTextMuted = Color(0xFF7B8CA3)
val DarkMutedTrack = Color(0xFF2A3548)
val DarkStatusLive = Color(0xFF34D399)
val DarkStatusLiveBg = Color(0x2610B981)
val DarkStatusWarn = Color(0xFFFBBF24)
val DarkStatusWarnBg = Color(0x29F59E0B)
val DarkStatusError = Color(0xFFF43F5E)
val DarkScrim = Color(0xAD000000)

// Light Mode — Frosted Porcelain Liquid Glass
val LightCanvasTop = Color(0xFFEEF3FA)
val LightCanvasMid = Color(0xFFF4F7FC)
val LightCanvasBottom = Color(0xFFEDF2F9)
val LightGlassSurfaceTop = Color(0xEBFFFFFF)
val LightGlassSurfaceBottom = Color(0xCCF8FBFF)
val LightSheetSurface = Color(0xFAFFFFFF)
val LightSubtleFill = Color(0xA6E2EAF6)
val LightGlassBorder = Color(0x4794A3B8)
val LightDivider = Color(0x3394A3B8)
val LightSpecularLine = Color(0xF2FFFFFF)
val LightTextPrimary = Color(0xFF0F172A)
val LightTextSecondary = Color(0xFF475569)
val LightTextMuted = Color(0xFF5B6B82)
val LightMutedTrack = Color(0xFFCBD5E1)
val LightStatusLive = Color(0xFF047857)
val LightStatusLiveBg = Color(0x1F10B981)
val LightStatusWarn = Color(0xFFB45309)
val LightStatusWarnBg = Color(0x24F59E0B)
val LightStatusError = Color(0xFFDC2626)
val LightScrim = Color(0x570F172A)

// Legacy compatibility aliases used by overlay & waveform accents
val DeepSpace = DarkCanvasTop
val NeonCyan = Color(0xFF22D3EE)
val NeonBlue = GlacierCyanDark
val NeonPurple = GlacierLavender
val NeonViolet = GlacierIndigoSoft
val NeonCoral = Color(0xFFFF5252)
val NeonRose = Color(0xFFF43F5E)
val TextPrimary = DarkTextPrimary
val TextSecondary = DarkTextSecondary
val LiquidGlassSurface = DarkGlassSurfaceTop

/**
 * Decoupled Cinema Dark tokens for System Floating Overlays (Controller Capsule & Subtitles).
 * Intentionally immune to Light Mode so video viewing never gets glaring white boxes.
 */
object OverlayCinemaColors {
    val CapsuleBgTop = Color(0xEB121826)
    val CapsuleBgBottom = Color(0xF2090D16)
    val CapsuleBorderIdle = Color(0x2EFFFFFF)
    val CapsuleBorderLive = Color(0x70F43F5E)
    val SubtitleBgBase = Color(0xFF0B0E14)
    val SubtitleBorder = Color(0x1FFFFFFF)
    val SubtitleDivider = Color(0x24FFFFFF)
    val SubtitlePrimaryText = Color(0xFFFFFFFF)
    val SubtitleSourceText = Color(0xB3CBD5E1)
    val AccentCyan = Color(0xFF38BDF8)
    val AccentPurple = Color(0xFFA78BFA)
    val LiveGreen = Color(0xFF34D399)
    val StopRedStart = Color(0xFFE11D48)
    val StopRedEnd = Color(0xFFF43F5E)
}
