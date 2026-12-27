package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val CubeCamDarkColorScheme = darkColorScheme(
    primary = OpticalAmber,
    onPrimary = PureBlack,
    secondary = ShutterWhite,
    onSecondary = PureBlack,
    tertiary = RecordCrimson,
    onTertiary = ShutterWhite,
    background = PureBlack,
    onBackground = TextPrimary,
    surface = ObsidianSurface,
    onSurface = TextPrimary,
    surfaceVariant = ColorTokens.SurfaceVariant,
    onSurfaceVariant = TextSecondary,
    outline = FrostedGlassBorder,
    outlineVariant = DividerSubtle
)

private object ColorTokens {
    val SurfaceVariant = androidx.compose.ui.graphics.Color(0xFF1C1C1E)
}

private val CubeCamShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

@Composable
fun CubeCamTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = CubeCamDarkColorScheme,
        typography = CubeCamTypography,
        shapes = CubeCamShapes,
        content = content
    )
}
