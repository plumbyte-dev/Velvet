package com.velvet.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Dark-only theme (ADR-005), Deezer-inspired layout language with a Velvet teal palette (ADR-013):
 * deep teal-tinted near-black backgrounds, bright teal primary, cyan secondary for gradients.
 * Fixed scheme (no wallpaper dynamic color, no light scheme) by user direction.
 * Player/library gradients additionally use artwork-dominant colors, keeping Velvet recognizable.
 */
private val VelvetDarkScheme = darkColorScheme(
    primary = Color(0xFF2DD4BF),
    onPrimary = Color(0xFF04211D),
    primaryContainer = Color(0xFF0F766E),
    onPrimaryContainer = Color.White,
    secondary = Color(0xFF22D3EE),
    onSecondary = Color(0xFF04222B),
    secondaryContainer = Color(0xFF134E4A),
    onSecondaryContainer = Color(0xFFCCFBF1),
    tertiary = Color(0xFF34D399),
    background = Color(0xFF070D0C),
    onBackground = Color.White,
    surface = Color(0xFF101A18),
    onSurface = Color.White,
    surfaceVariant = Color(0xFF1C2B28),
    onSurfaceVariant = Color(0xFFA7B8B3),
    surfaceContainerLowest = Color(0xFF050807),
    surfaceContainerLow = Color(0xFF0C1513),
    surfaceContainer = Color(0xFF101A18),
    surfaceContainerHigh = Color(0xFF1A2925),
    surfaceContainerHighest = Color(0xFF24352F),
    surfaceBright = Color(0xFF22332E),
    surfaceDim = Color(0xFF0A100E),
    outline = Color(0xFF3D4F49),
    outlineVariant = Color(0xFF25352F),
    inverseSurface = Color(0xFFE6F2EE),
    inverseOnSurface = Color(0xFF0B1513),
    inversePrimary = Color(0xFF0F766E),
    error = Color(0xFFFF6B81),
    onError = Color.White,
    errorContainer = Color(0xFF7F1D2D),
    onErrorContainer = Color(0xFFFFDAD6),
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
fun VelvetTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = VelvetDarkScheme, typography = VelvetTypography, shapes = VelvetShapes, content = content)
}
