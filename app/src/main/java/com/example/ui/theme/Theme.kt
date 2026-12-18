package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

private val GripDarkColorScheme = darkColorScheme(
    primary = GripRoyal,
    onPrimary = GripTextPrimary,
    primaryContainer = GripSurfaceVariant,
    onPrimaryContainer = GripLavender,
    secondary = GripLavender,
    onSecondary = GripObsidian,
    tertiary = GripEmerald,
    onTertiary = GripObsidian,
    background = GripObsidian,
    onBackground = GripTextPrimary,
    surface = GripSurface,
    onSurface = GripTextPrimary,
    surfaceVariant = GripSurfaceVariant,
    onSurfaceVariant = GripTextMuted,
    outline = GripOutline,
    error = GripError
)

private val GripLightColorScheme = lightColorScheme(
    primary = GripRoyal,
    onPrimary = GripLightSurface,
    secondary = GripLavender,
    tertiary = GripEmerald,
    background = GripLightBackground,
    onBackground = GripLightOnSurface,
    surface = GripLightSurface,
    onSurface = GripLightOnSurface
)

@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) GripDarkColorScheme else GripLightColorScheme
    MaterialTheme(colorScheme = colorScheme, typography = Typography, content = content)
}
