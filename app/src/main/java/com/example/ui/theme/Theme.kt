package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val LightCoupleColors = lightColorScheme(
    primary = Terracotta,
    onPrimary = Color.White,
    primaryContainer = TerracottaContainer,
    onPrimaryContainer = TerracottaDark,
    secondary = Sage,
    onSecondary = Color.White,
    secondaryContainer = SageSoft,
    onSecondaryContainer = SageDark,
    tertiary = Honey,
    onTertiary = Color.White,
    tertiaryContainer = HoneySoft,
    onTertiaryContainer = Color(0xFF5D3C12),
    background = ParchmentBg,
    onBackground = InkPrimary,
    surface = ParchmentBg,
    onSurface = InkPrimary,
    surfaceVariant = SurfaceWarm,
    onSurfaceVariant = InkSecondary,
    surfaceContainerLowest = SurfaceCard,
    surfaceContainerLow = SurfaceLow,
    surfaceContainer = SurfaceWarm,
    surfaceContainerHigh = Color(0xFFF0E3D8),
    surfaceContainerHighest = SurfaceHighest,
    outline = WarmOutline,
    outlineVariant = WarmOutlineStrong,
    error = Color(0xFFB33939),
    onError = Color.White,
)

private val DarkCoupleColors = darkColorScheme(
    primary = DarkTerracotta,
    onPrimary = Color(0xFF3F110D),
    primaryContainer = DarkTerracottaContainer,
    onPrimaryContainer = Color(0xFFFFDAD5),
    secondary = DarkSage,
    onSecondary = Color(0xFF1A2919),
    secondaryContainer = DarkSageContainer,
    onSecondaryContainer = Color(0xFFD5E9D1),
    tertiary = DarkHoney,
    onTertiary = Color(0xFF3B260A),
    tertiaryContainer = DarkHoneyContainer,
    onTertiaryContainer = Color(0xFFFCE0B5),
    background = DarkBg,
    onBackground = DarkInkPrimary,
    surface = DarkBg,
    onSurface = DarkInkPrimary,
    surfaceVariant = DarkSurfaceCard,
    onSurfaceVariant = DarkInkSecondary,
    surfaceContainerLowest = Color(0xFF140F0E),
    surfaceContainerLow = DarkSurfaceLow,
    surfaceContainer = DarkSurfaceCard,
    surfaceContainerHigh = Color(0xFF332724),
    surfaceContainerHighest = DarkSurfaceHighest,
    outline = DarkOutline,
    outlineVariant = Color(0xFF634F49),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
)

val CoupleShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

@Composable
fun CoupleTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DarkCoupleColors else LightCoupleColors
    MaterialTheme(
        colorScheme = colorScheme,
        typography = CoupleTypography,
        shapes = CoupleShapes,
        content = content,
    )
}
