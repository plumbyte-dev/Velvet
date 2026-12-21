package com.velvet.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Theme choice stored in Settings (Appearance > Theme).
 * SYSTEM follows the phone's dark mode setting; DARK always uses the dark scheme.
 */
enum class ThemeMode { SYSTEM, DARK }

/**
 * Velvet palette: deep purple-tinted surfaces, teal primary, purple accent
 * (secondary/tertiary) for highlights, gradients and buttons.
 * Two fixed schemes: dark (default) and light (used by SYSTEM on a light phone).
 * No wallpaper dynamic color.
 */
private val VelvetDarkScheme = darkColorScheme(
    primary = Color(0xFF2DD4BF),
    onPrimary = Color(0xFF04211D),
    primaryContainer = Color(0xFF0F766E),
    onPrimaryContainer = Color.White,
    secondary = Color(0xFFA78BFA),
    onSecondary = Color(0xFF1E1040),
    secondaryContainer = Color(0xFF4C1D95),
    onSecondaryContainer = Color(0xFFEDE9FE),
    tertiary = Color(0xFFC084FC),
    onTertiary = Color(0xFF2A0F47),
    tertiaryContainer = Color(0xFF581C87),
    onTertiaryContainer = Color(0xFFF3E8FF),
    background = Color(0xFF0B0714),
    onBackground = Color(0xFFF5F1FA),
    surface = Color(0xFF141020),
    onSurface = Color(0xFFF5F1FA),
    surfaceVariant = Color(0xFF221A33),
    onSurfaceVariant = Color(0xFFB8ADC9),
    surfaceContainerLowest = Color(0xFF070510),
    surfaceContainerLow = Color(0xFF100C1A),
    surfaceContainer = Color(0xFF141020),
    surfaceContainerHigh = Color(0xFF1D1730),
    surfaceContainerHighest = Color(0xFF28203D),
    surfaceBright = Color(0xFF2A2140),
    surfaceDim = Color(0xFF0C0816),
    outline = Color(0xFF4A3F60),
    outlineVariant = Color(0xFF2C2440),
    inverseSurface = Color(0xFFEDE8F5),
    inverseOnSurface = Color(0xFF1A1426),
    inversePrimary = Color(0xFF0F766E),
    error = Color(0xFFFF6B81),
    onError = Color.White,
    errorContainer = Color(0xFF7F1D2D),
    onErrorContainer = Color(0xFFFFDAD6),
)

private val VelvetLightScheme = lightColorScheme(
    primary = Color(0xFF0D9488),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCCFBF1),
    onPrimaryContainer = Color(0xFF042F2E),
    secondary = Color(0xFF7C3AED),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFEDE9FE),
    onSecondaryContainer = Color(0xFF2E1065),
    tertiary = Color(0xFF9333EA),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFF3E8FF),
    onTertiaryContainer = Color(0xFF3B0764),
    background = Color(0xFFFAF8FF),
    onBackground = Color(0xFF1B1526),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1B1526),
    surfaceVariant = Color(0xFFEFEAF7),
    onSurfaceVariant = Color(0xFF5C5370),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF7F4FC),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFF1ECF9),
    surfaceContainerHighest = Color(0xFFEAE4F5),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFDDD6EA),
    outline = Color(0xFF8A80A0),
    outlineVariant = Color(0xFFDCD5E8),
    inverseSurface = Color(0xFF322C40),
    inverseOnSurface = Color(0xFFF5F1FA),
    inversePrimary = Color(0xFF5EEAD4),
    error = Color(0xFFC62841),
    onError = Color.White,
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
)

private val VelvetShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

private val VelvetTypography = Typography(
    headlineLarge = TextStyle(fontWeight = FontWeight.ExtraBold, fontSize = 32.sp, lineHeight = 38.sp),
    headlineMedium = TextStyle(fontWeight = FontWeight.Bold, fontSize = 26.sp, lineHeight = 32.sp),
    headlineSmall = TextStyle(fontWeight = FontWeight.Bold, fontSize = 24.sp, lineHeight = 30.sp),
    titleLarge = TextStyle(fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 28.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp),
    bodyLarge = TextStyle(fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp),
)

@Composable
fun VelvetTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) VelvetDarkScheme else VelvetLightScheme,
        typography = VelvetTypography,
        shapes = VelvetShapes,
        content = content,
    )
}
