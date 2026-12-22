package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

val LocalStudioColors = staticCompositionLocalOf { DarkStudioColors }

object StudioTheme {
    val colors: StudioColors
        @Composable
        @ReadOnlyComposable
        get() = LocalStudioColors.current
}

private val BandcraftDarkColorScheme = darkColorScheme(
    primary = DarkStudioColors.accentAmber,
    onPrimary = DarkStudioColors.backdropBottom,
    primaryContainer = Color(0xFF2B1A04),
    onPrimaryContainer = DarkStudioColors.accentAmberBright,
    secondary = DarkStudioColors.accentCyan,
    onSecondary = DarkStudioColors.backdropBottom,
    secondaryContainer = Color(0xFF061E2B),
    onSecondaryContainer = DarkStudioColors.accentCyanBright,
    tertiary = DarkStudioColors.text,
    onTertiary = DarkStudioColors.backdropBottom,
    background = DarkStudioColors.backdropMid,
    onBackground = DarkStudioColors.text,
    surface = DarkStudioColors.dialogSurface,
    onSurface = DarkStudioColors.text,
    surfaceVariant = DarkStudioColors.glassRaisedTop,
    onSurfaceVariant = DarkStudioColors.textMuted,
    outline = DarkStudioColors.glassHighlightRim,
    outlineVariant = DarkStudioColors.divider,
    error = DarkStudioColors.danger,
    onError = Color.White,
)

private val BandcraftLightColorScheme = lightColorScheme(
    primary = LightStudioColors.accentAmber,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFEF3C7),
    onPrimaryContainer = Color(0xFF92400E),
    secondary = LightStudioColors.accentCyan,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE0F2FE),
    onSecondaryContainer = Color(0xFF075985),
    tertiary = LightStudioColors.text,
    onTertiary = Color.White,
    background = LightStudioColors.backdropMid,
    onBackground = LightStudioColors.text,
    surface = LightStudioColors.dialogSurface,
    onSurface = LightStudioColors.text,
    surfaceVariant = LightStudioColors.glassRaisedTop,
    onSurfaceVariant = LightStudioColors.textMuted,
    outline = LightStudioColors.glassRimBottom,
    outlineVariant = LightStudioColors.divider,
    error = LightStudioColors.danger,
    onError = Color.White,
)

@Composable
fun BandcraftTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val studioColors = if (darkTheme) DarkStudioColors else LightStudioColors
    val colorScheme = if (darkTheme) BandcraftDarkColorScheme else BandcraftLightColorScheme

    CompositionLocalProvider(LocalStudioColors provides studioColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = BandcraftTypography,
            content = content,
        )
    }
}

/**
 * GPU-fast ambient liquid-glass backdrop with soft refracted light pools tinted by the active EQ mode.
 * Cached with [drawWithCache] so steady-state 120 Hz frames incur zero allocations.
 */
fun Modifier.ambientGlassBackdrop(
    colors: StudioColors,
    eqEnabled: Boolean,
    dualMode: Boolean,
): Modifier = drawWithCache {
    val bgBrush = Brush.verticalGradient(
        colors = listOf(colors.backdropTop, colors.backdropMid, colors.backdropBottom),
        startY = 0f,
        endY = size.height,
    )
    val orbAlpha = if (colors.isDark) {
        if (eqEnabled) 0.13f else 0.04f
    } else {
        if (eqEnabled) 0.34f else 0.16f
    }
    val topLeftColor = when {
        !eqEnabled -> colors.bypassSlate
        dualMode -> colors.orbSecondary
        else -> colors.orbPrimary
    }
    val midRightColor = when {
        !eqEnabled -> colors.bypassSlate
        dualMode -> colors.orbTertiary
        else -> colors.orbSecondary
    }
    val bottomColor = when {
        !eqEnabled -> colors.bypassSlate
        dualMode -> colors.orbSecondary
        else -> colors.orbPrimary
    }

    val radiusLarge = maxOf(size.width, size.height) * 0.62f
    val radiusMed = maxOf(size.width, size.height) * 0.52f

    val orb1 = Brush.radialGradient(
        colors = listOf(topLeftColor.copy(alpha = orbAlpha), Color.Transparent),
        center = Offset(size.width * 0.12f, size.height * 0.08f),
        radius = radiusLarge,
    )
    val orb2 = Brush.radialGradient(
        colors = listOf(midRightColor.copy(alpha = orbAlpha * 0.85f), Color.Transparent),
        center = Offset(size.width * 0.92f, size.height * 0.42f),
        radius = radiusMed,
    )
    val orb3 = Brush.radialGradient(
        colors = listOf(bottomColor.copy(alpha = orbAlpha * 0.68f), Color.Transparent),
        center = Offset(size.width * 0.25f, size.height * 0.86f),
        radius = radiusLarge * 0.9f,
    )

    onDrawBehind {
        drawRect(brush = bgBrush)
        drawRect(brush = orb1)
        drawRect(brush = orb2)
        drawRect(brush = orb3)
    }
}

/**
 * Cached Liquid Glass surface: diagonal frosted body, crisp specular edge rim, and subtle top sheen.
 * Runs completely inside [drawWithCache] for zero per-frame allocations at 120 Hz.
 */
fun Modifier.liquidGlassSurface(
    colors: StudioColors,
    cornerRadius: Dp = 20.dp,
    raised: Boolean = false,
    tintOverride: Color? = null,
    borderOverride: Color? = null,
    borderWidth: Dp = 1.dp,
): Modifier = drawWithCache {
    val maxCr = minOf(size.width, size.height) * 0.5f
    val cr = cornerRadius.toPx().coerceAtMost(maxCr)
    val corner = CornerRadius(cr, cr)
    val bw = borderWidth.toPx()
    val halfBw = bw * 0.5f
    val innerCr = (cr - halfBw).coerceAtLeast(0f)
    val innerCorner = CornerRadius(innerCr, innerCr)

    val fillTop = tintOverride?.copy(alpha = if (colors.isDark) 0.13f else 0.16f)
        ?: if (raised) colors.glassRaisedTop else colors.glassFillTop
    val fillBottom = tintOverride?.copy(alpha = if (colors.isDark) 0.05f else 0.08f)
        ?: if (raised) colors.glassRaisedBottom else colors.glassFillBottom

    val bodyBrush = Brush.linearGradient(
        colors = listOf(fillTop, fillBottom),
        start = Offset(0f, 0f),
        end = Offset(size.width * 0.65f, size.height),
    )

    // Draw the sheen over the FULL rounded rect so corners match 100% identically
    // with zero pinched or clipped shelf artifacts at any height or corner radius.
    val sheenEndY = (size.height * 0.48f).coerceIn(18f, 140f).coerceAtMost(size.height)
    val sheenBrush = Brush.verticalGradient(
        colors = listOf(
            if (tintOverride != null) Color.White.copy(alpha = if (colors.isDark) 0.08f else 0.40f)
            else colors.glassInnerSheen,
            Color.Transparent,
        ),
        startY = 0f,
        endY = sheenEndY,
    )

    val rimBrush = if (borderOverride != null) {
        Brush.linearGradient(
            colors = listOf(
                borderOverride.copy(alpha = if (colors.isDark) 0.72f else 0.72f),
                borderOverride.copy(alpha = if (colors.isDark) 0.30f else 0.34f),
                borderOverride.copy(alpha = if (colors.isDark) 0.52f else 0.52f),
            ),
            start = Offset(0f, 0f),
            end = Offset(size.width, size.height),
        )
    } else {
        Brush.linearGradient(
            colors = listOf(
                colors.glassHighlightRim,
                colors.glassRimMid,
                colors.glassRimBottom,
            ),
            start = Offset(0f, 0f),
            end = Offset(size.width, size.height),
        )
    }

    val rimStroke = Stroke(width = bw)
    val innerTopLeft = Offset(halfBw, halfBw)
    val innerSize = Size(
        (size.width - bw).coerceAtLeast(0f),
        (size.height - bw).coerceAtLeast(0f),
    )

    onDrawBehind {
        if (!colors.isDark) {
            drawRoundRect(
                color = colors.glassShadow,
                topLeft = Offset(0f, 2f),
                size = size,
                cornerRadius = corner,
            )
        }
        drawRoundRect(
            brush = bodyBrush,
            topLeft = Offset.Zero,
            size = size,
            cornerRadius = corner,
        )
        drawRoundRect(
            brush = sheenBrush,
            topLeft = Offset.Zero,
            size = size,
            cornerRadius = corner,
        )
        drawRoundRect(
            brush = rimBrush,
            topLeft = innerTopLeft,
            size = innerSize,
            cornerRadius = innerCorner,
            style = rimStroke,
        )
    }
}
