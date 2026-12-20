package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val BandcraftDarkColorScheme = darkColorScheme(
    primary = StudioAmber,
    onPrimary = StudioCanvas,
    primaryContainer = StudioAmberDim,
    onPrimaryContainer = StudioAmberBright,
    secondary = StudioCyan,
    onSecondary = StudioCanvas,
    secondaryContainer = StudioCyanDim,
    onSecondaryContainer = StudioCyanBright,
    tertiary = StudioText,
    onTertiary = StudioCanvas,
    background = StudioCanvas,
    onBackground = StudioText,
    surface = StudioChassis,
    onSurface = StudioText,
    surfaceVariant = StudioSurfaceRaised,
    onSurfaceVariant = StudioTextMuted,
    outline = StudioBorderStrong,
    outlineVariant = StudioBorderSubtle,
    error = StudioDanger,
    onError = StudioTextPrimary,
)

@Composable
fun BandcraftTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = BandcraftDarkColorScheme,
        typography = BandcraftTypography,
        content = content,
    )
}
