package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val FlutterStudioDarkColorScheme = darkColorScheme(
    primary = FlutterCyan,
    onPrimary = ObsidianBackground,
    primaryContainer = FlutterCyanDark,
    onPrimaryContainer = TextPrimary,
    secondary = DartTeal,
    onSecondary = ObsidianBackground,
    secondaryContainer = DartTealDark,
    onSecondaryContainer = TextPrimary,
    tertiary = AccentViolet,
    onTertiary = ObsidianBackground,
    background = ObsidianBackground,
    onBackground = TextPrimary,
    surface = SlateSurface,
    onSurface = TextPrimary,
    surfaceVariant = SlateSurfaceElevated,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLowest = ObsidianBackground,
    surfaceContainerLow = SlateSurface,
    surfaceContainer = SlateSurfaceElevated,
    surfaceContainerHigh = SlateSurfaceHighest,
    outline = CrispBorder,
    outlineVariant = SubtleBorder,
    error = AccentCoralError,
    onError = ObsidianBackground,
    errorContainer = AccentCoralContainer,
    onErrorContainer = AccentCoralError
)

private val FlutterStudioShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(6.dp),
    medium = RoundedCornerShape(10.dp),
    large = RoundedCornerShape(14.dp),
    extraLarge = RoundedCornerShape(20.dp)
)

@Composable
fun FlutterStudioTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = FlutterStudioDarkColorScheme,
        typography = FlutterStudioTypography,
        shapes = FlutterStudioShapes,
        content = content
    )
}
