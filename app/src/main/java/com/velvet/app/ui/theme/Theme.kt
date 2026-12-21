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
 * Velvet palette: calm neutral ink surfaces with one restrained violet accent.
 * The accent is used only for actions, selection and highlights so the artwork
 * stays the loudest colour on screen. Two fixed schemes: dark (default) and
 * light (used by SYSTEM on a light phone). No wallpaper dynamic color.
 */
private val VelvetDarkScheme = darkColorScheme(
    primary = Color(0xFF8B7CF6),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF2A2350),
    onPrimaryContainer = Color(0xFFE7E3FF),
    secondary = Color(0xFFB4A5FF),
    onSecondary = Color(0xFF1B1640),
    secondaryContainer = Color(0xFF2B2452),
    onSecondaryContainer = Color(0xFFEAE6FF),
    tertiary = Color(0xFF7C6CE0),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFF332A66),
    onTertiaryContainer = Color(0xFFEDEAFF),
    background = Color(0xFF0A0A0F),
    onBackground = Color(0xFFF5F5F8),
    surface = Color(0xFF121218),
    onSurface = Color(0xFFF5F5F8),
    surfaceVariant = Color(0xFF1C1C26),
    onSurfaceVariant = Color(0xFFA4A4B5),
    surfaceContainerLowest = Color(0xFF08080C),
    surfaceContainerLow = Color(0xFF0F0F15),
    surfaceContainer = Color(0xFF14141B),
    surfaceContainerHigh = Color(0xFF1B1B24),
    surfaceContainerHighest = Color(0xFF24242F),
    surfaceBright = Color(0xFF2A2A36),
    surfaceDim = Color(0xFF0C0C11),
    outline = Color(0xFF3E3E4E),
    outlineVariant = Color(0xFF262631),
    inverseSurface = Color(0xFFEDEDF2),
    inverseOnSurface = Color(0xFF1A1A22),
    inversePrimary = Color(0xFF5B4BD6),
    error = Color(0xFFF87171),
    onError = Color(0xFF2A0A0A),
    errorContainer = Color(0xFF5B1E1E),
    onErrorContainer = Color(0xFFFFD9D9),
)

private val VelvetLightScheme = lightColorScheme(
    primary = Color(0xFF5B4BD6),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE6E2FF),
    onPrimaryContainer = Color(0xFF1C1647),
    secondary = Color(0xFF6D5BD0),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFECE9FF),
    onSecondaryContainer = Color(0xFF221B52),
    tertiary = Color(0xFF4F46E5),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFE8E7FF),
    onTertiaryContainer = Color(0xFF1B1A4A),
    background = Color(0xFFFAFAFC),
    onBackground = Color(0xFF14141B),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF14141B),
    surfaceVariant = Color(0xFFECECF2),
    onSurfaceVariant = Color(0xFF5E5E70),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF5F5F9),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFEEEFF4),
    surfaceContainerHighest = Color(0xFFE5E6ED),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFDFDFE7),
    outline = Color(0xFF9A9AAB),
    outlineVariant = Color(0xFFE0E0E8),
    inverseSurface = Color(0xFF2B2B36),
    inverseOnSurface = Color(0xFFF5F5F8),
    inversePrimary = Color(0xFFB4A5FF),
    error = Color(0xFFC62841),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
)

private val VelvetShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

private val VelvetTypography = Typography(
    headlineLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 28.sp, lineHeight = 34.sp, letterSpacing = (-0.3).sp),
    headlineMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 23.sp, lineHeight = 29.sp, letterSpacing = (-0.2).sp),
    headlineSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 19.sp, lineHeight = 25.sp, letterSpacing = (-0.1).sp),
    titleLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 26.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 21.sp),
    titleSmall = TextStyle(fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 18.sp),
    bodyLarge = TextStyle(fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 17.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 13.sp, lineHeight = 18.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp),
    labelSmall = TextStyle(fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 14.sp, letterSpacing = 0.4.sp),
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
