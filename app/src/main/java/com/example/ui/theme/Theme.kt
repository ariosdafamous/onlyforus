package com.example.ui.theme

import android.content.Context
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

enum class ThemeStyle(val label: String) {
    CLASSIC("Классика"),
    MONET("Monet"),
    MONET_AMOLED("Monet AMOLED"),
    ;

    companion object {
        fun fromStored(value: String?): ThemeStyle =
            entries.firstOrNull { it.name == value } ?: MONET
    }
}

class ThemePreferences(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getThemeStyle(): ThemeStyle =
        ThemeStyle.fromStored(prefs.getString(KEY_THEME_STYLE, ThemeStyle.MONET.name))

    fun setThemeStyle(style: ThemeStyle) {
        prefs.edit().putString(KEY_THEME_STYLE, style.name).apply()
    }

    private companion object {
        const val PREFS_NAME = "onlyforus_theme_prefs_v1"
        const val KEY_THEME_STYLE = "theme_style"
    }
}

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

private fun ColorScheme.toAmoled(): ColorScheme = copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF0B0B0B),
    surfaceContainer = Color(0xFF121212),
    surfaceVariant = Color(0xFF141414),
    surfaceContainerHigh = Color(0xFF1B1B1B),
    surfaceContainerHighest = Color(0xFF232323),
    outline = Color(0xFF2E2E2E),
    outlineVariant = Color(0xFF3A3A3A),
)

val CoupleShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

@Composable
fun CoupleTheme(
    themeStyle: ThemeStyle = ThemeStyle.MONET,
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val supportsDynamicColor = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    val colorScheme = when (themeStyle) {
        ThemeStyle.CLASSIC -> if (darkTheme) DarkCoupleColors else LightCoupleColors

        ThemeStyle.MONET -> when {
            supportsDynamicColor && darkTheme -> dynamicDarkColorScheme(context)
            supportsDynamicColor && !darkTheme -> dynamicLightColorScheme(context)
            darkTheme -> DarkCoupleColors
            else -> LightCoupleColors
        }

        // Monet AMOLED strictly applies true black ONLY when the system is in dark theme.
        ThemeStyle.MONET_AMOLED -> when {
            darkTheme && supportsDynamicColor -> dynamicDarkColorScheme(context).toAmoled()
            darkTheme -> DarkCoupleColors.toAmoled()
            supportsDynamicColor -> dynamicLightColorScheme(context)
            else -> LightCoupleColors
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = CoupleTypography,
        shapes = CoupleShapes,
        content = content,
    )
}
