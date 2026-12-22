package com.example.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

// Shared legacy/fallback references kept for minimal external imports
val StudioBackdrop = Color(0xFF000000)
val StudioCanvas = Color(0xFF010204)
val StudioChassis = Color(0x8A05070B)
val StudioPlot = Color(0x9405070B)
val StudioSurface = Color(0x7A10151E)
val StudioSurfaceRaised = Color(0x8F181F2B)
val StudioTrackRecess = Color(0xCC020305)

val StudioBorderSubtle = Color(0x28FFFFFF)
val StudioBorder = Color(0x36FFFFFF)
val StudioBorderStrong = Color(0x52FFFFFF)

val StudioAmber = Color(0xFFF59E0B)
val StudioAmberBright = Color(0xFFFBBF24)
val StudioAmberDim = Color(0xFF452C07)

val StudioCyan = Color(0xFF38BDF8)
val StudioCyanBright = Color(0xFF7DD3FC)
val StudioCyanDim = Color(0xFF0B2E40)

val StudioTextPrimary = Color(0xFFF8FAFC)
val StudioText = Color(0xFFE2E8F0)
val StudioTextMuted = Color(0xFF94A3B8)
val StudioTextDim = Color(0xFF64748B)

val StudioBypassSlate = Color(0xFF64748B)
val StudioGreenLive = Color(0xFF22C55E)
val StudioGreenBright = Color(0xFF4ADE80)
val StudioDanger = Color(0xFFEF4444)

val FaderCapTop = Color(0xE858657A)
val FaderCapMid = Color(0xE62E3746)
val FaderCapBottom = Color(0xE81C222C)

/**
 * Semantic Liquid Glass palette supporting both Dark Mode and Light Mode seamlessly.
 */
@Immutable
data class StudioColors(
    val isDark: Boolean,
    val backdropTop: Color,
    val backdropMid: Color,
    val backdropBottom: Color,
    val orbPrimary: Color,
    val orbSecondary: Color,
    val orbTertiary: Color,
    val glassFillTop: Color,
    val glassFillBottom: Color,
    val glassRaisedTop: Color,
    val glassRaisedBottom: Color,
    val glassHighlightRim: Color,
    val glassRimMid: Color,
    val glassRimBottom: Color,
    val glassInnerSheen: Color,
    val glassShadow: Color,
    val plotTop: Color,
    val plotMid: Color,
    val plotBottom: Color,
    val gridLine: Color,
    val gridZeroLine: Color,
    val curvePrimary: Color,
    val curveFillTop: Color,
    val curveFillBottom: Color,
    val trackRecess: Color,
    val trackOutline: Color,
    val tickMinor: Color,
    val tickCenter: Color,
    val capTop: Color,
    val capMid: Color,
    val capBottom: Color,
    val capBorderIdle: Color,
    val capGroove: Color,
    val dialogSurface: Color,
    val divider: Color,
    val textPrimary: Color,
    val text: Color,
    val textMuted: Color,
    val textDim: Color,
    val accentGreen: Color,
    val accentGreenBright: Color,
    val accentCyan: Color,
    val accentCyanBright: Color,
    val accentAmber: Color,
    val accentAmberBright: Color,
    val danger: Color,
    val bypassSlate: Color,
    val mutedChipBg: Color,
    val tooltipSurface: Color,
    val nodeOutline: Color,
)

val DarkStudioColors = StudioColors(
    isDark = true,
    backdropTop = Color(0xFF030407),
    backdropMid = Color(0xFF010204),
    backdropBottom = Color(0xFF000000),
    orbPrimary = Color(0xFF10B981),
    orbSecondary = Color(0xFF0EA5E9),
    orbTertiary = Color(0xFFF59E0B),
    glassFillTop = Color(0x7A10151E),
    glassFillBottom = Color(0x8A05070B),
    glassRaisedTop = Color(0x8F181F2B),
    glassRaisedBottom = Color(0x990A0D13),
    glassHighlightRim = Color(0x47FFFFFF),
    glassRimMid = Color(0x14FFFFFF),
    glassRimBottom = Color(0x2494A3B8),
    glassInnerSheen = Color(0x11FFFFFF),
    glassShadow = Color(0x80000000),
    plotTop = Color(0x850A0E16),
    plotMid = Color(0x9405070B),
    plotBottom = Color(0xA6020305),
    gridLine = Color(0x1FE2E8F0),
    gridZeroLine = Color(0x47CBD5E1),
    curvePrimary = Color(0xFFF8FAFC),
    curveFillTop = Color(0x29FFFFFF),
    curveFillBottom = Color(0x03FFFFFF),
    trackRecess = Color(0xCC020305),
    trackOutline = Color(0x22FFFFFF),
    tickMinor = Color(0x30CBD5E1),
    tickCenter = Color(0x66E2E8F0),
    capTop = Color(0xEB3B4657),
    capMid = Color(0xE61E2430),
    capBottom = Color(0xF00F131A),
    capBorderIdle = Color(0x4DFFFFFF),
    capGroove = Color(0x66000000),
    dialogSurface = Color(0xF5080B10),
    divider = Color(0x24FFFFFF),
    textPrimary = Color(0xFFF8FAFC),
    text = Color(0xFFE2E8F0),
    textMuted = Color(0xFF94A3B8),
    textDim = Color(0xFF64748B),
    accentGreen = Color(0xFF22C55E),
    accentGreenBright = Color(0xFF4ADE80),
    accentCyan = Color(0xFF38BDF8),
    accentCyanBright = Color(0xFF7DD3FC),
    accentAmber = Color(0xFFF59E0B),
    accentAmberBright = Color(0xFFFBBF24),
    danger = Color(0xFFEF4444),
    bypassSlate = Color(0xFF64748B),
    mutedChipBg = Color(0x660F141D),
    tooltipSurface = Color(0xF0080B10),
    nodeOutline = Color(0xFF030407),
)

val LightStudioColors = StudioColors(
    isDark = false,
    backdropTop = Color(0xFFEAF2FC),
    backdropMid = Color(0xFFF3F6FB),
    backdropBottom = Color(0xFFE6EDF7),
    orbPrimary = Color(0xFF34D399),
    orbSecondary = Color(0xFF38BDF8),
    orbTertiary = Color(0xFFFBBF24),
    glassFillTop = Color(0xC7FFFFFF),
    glassFillBottom = Color(0x88EBF2FA),
    glassRaisedTop = Color(0xDEFFFFFF),
    glassRaisedBottom = Color(0xA6F1F5FB),
    glassHighlightRim = Color(0xF2FFFFFF),
    glassRimMid = Color(0x80FFFFFF),
    glassRimBottom = Color(0x4564748B),
    glassInnerSheen = Color(0xD1FFFFFF),
    glassShadow = Color(0x1C0F172A),
    plotTop = Color(0x9EFFFFFF),
    plotMid = Color(0x7DEEF4FB),
    plotBottom = Color(0x9EE2EBF5),
    gridLine = Color(0x1F0F172A),
    gridZeroLine = Color(0x47334155),
    curvePrimary = Color(0xFF0F172A),
    curveFillTop = Color(0x240F172A),
    curveFillBottom = Color(0x030F172A),
    trackRecess = Color(0x26334155),
    trackOutline = Color(0xB8FFFFFF),
    tickMinor = Color(0x36334155),
    tickCenter = Color(0x780F172A),
    capTop = Color(0xFAFFFFFF),
    capMid = Color(0xEBECF2F8),
    capBottom = Color(0xF2CBD5E1),
    capBorderIdle = Color(0x8864748B),
    capGroove = Color(0x330F172A),
    dialogSurface = Color(0xF7F8FAFC),
    divider = Color(0x29334155),
    textPrimary = Color(0xFF0F172A),
    text = Color(0xFF1E293B),
    textMuted = Color(0xFF475569),
    textDim = Color(0xFF64748B),
    accentGreen = Color(0xFF059669),
    accentGreenBright = Color(0xFF10B981),
    accentCyan = Color(0xFF0284C7),
    accentCyanBright = Color(0xFF0EA5E9),
    accentAmber = Color(0xFFD97706),
    accentAmberBright = Color(0xFFF59E0B),
    danger = Color(0xFFDC2626),
    bypassSlate = Color(0xFF64748B),
    mutedChipBg = Color(0x220F172A),
    tooltipSurface = Color(0xF2FFFFFF),
    nodeOutline = Color(0xFFFFFFFF),
)
