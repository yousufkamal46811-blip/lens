package com.iqoo.lensdot.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val QuickLensDarkScheme = darkColorScheme(
    primary = CyanPrimary,
    onPrimary = OnCyan,
    primaryContainer = CyanContainer,
    onPrimaryContainer = CyanBright,
    secondary = EmeraldOk,
    onSecondary = OnCyan,
    secondaryContainer = EmeraldContainer,
    onSecondaryContainer = EmeraldOk,
    background = ObsidianBg,
    onBackground = TextPrimary,
    surface = ObsidianSurface,
    onSurface = TextPrimary,
    surfaceVariant = ObsidianSurfaceHigh,
    onSurfaceVariant = TextSecondary,
    outline = ObsidianBorder
)

@Composable
fun QuickLensDotTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = QuickLensDarkScheme,
        typography = QuickLensTypography,
        content = content
    )
}
