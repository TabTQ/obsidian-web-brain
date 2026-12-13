package dev.brain.core.designsystem

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Colors from the approved mockups: a near-black ground with soft cards and a violet accent. */
object BrainColors {
    val AccentDark = Color(0xFF7C6AF2)
    val AccentLight = Color(0xFF6E5BEA)
    val GroundDark = Color(0xFF0E0E13)
    val CardDark = Color(0xFF16161D)
    val CardDark2 = Color(0xFF1E1E27)
    val GroundLight = Color(0xFFEEF0F5)
    val Teal = Color(0xFF3FC1C9)
    val Warn = Color(0xFFE0A43A)
    val Ok = Color(0xFF45C07A)
}

private val Dark: ColorScheme = darkColorScheme(
    primary = BrainColors.AccentDark,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF2A2547),
    onPrimaryContainer = Color(0xFFDCD6FF),
    secondary = BrainColors.Teal,
    background = BrainColors.GroundDark,
    onBackground = Color(0xFFE4E4EC),
    surface = BrainColors.CardDark,
    onSurface = Color(0xFFE4E4EC),
    surfaceVariant = BrainColors.CardDark2,
    onSurfaceVariant = Color(0xFF9C9CAD),
    surfaceContainerLowest = BrainColors.GroundDark,
    surfaceContainerLow = Color(0xFF13131A),
    surfaceContainer = BrainColors.CardDark,
    surfaceContainerHigh = Color(0xFF1B1B23),
    surfaceContainerHighest = BrainColors.CardDark2,
    outline = Color(0xFF34343D),
    outlineVariant = Color(0xFF26262F),
    error = Color(0xFFF06470),
)

private val Light: ColorScheme = lightColorScheme(
    primary = BrainColors.AccentLight,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE6E1FF),
    onPrimaryContainer = Color(0xFF2B1F7A),
    secondary = Color(0xFF1F9AA2),
    background = BrainColors.GroundLight,
    onBackground = Color(0xFF1D1D27),
    surface = Color.White,
    onSurface = Color(0xFF1D1D27),
    surfaceVariant = Color(0xFFECEEF4),
    onSurfaceVariant = Color(0xFF5F6070),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF7F8FB),
    surfaceContainer = Color.White,
    surfaceContainerHigh = Color(0xFFF3F4F8),
    surfaceContainerHighest = Color(0xFFECEEF4),
    outline = Color(0xFFC4C4CC),
    outlineVariant = Color(0xFFE2E3EA),
    error = Color(0xFFD23F4B),
)

private val Sans = FontFamily.SansSerif

private val BrainType = Typography(
    displaySmall = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Bold, fontSize = 32.sp, lineHeight = 38.sp, letterSpacing = (-0.5).sp),
    headlineMedium = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Bold, fontSize = 26.sp, lineHeight = 32.sp, letterSpacing = (-0.4).sp),
    headlineSmall = TextStyle(fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 28.sp, letterSpacing = (-0.2).sp),
    titleLarge = TextStyle(fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 26.sp),
    titleMedium = TextStyle(fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp),
    titleSmall = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp),
    bodyLarge = TextStyle(fontFamily = Sans, fontSize = 16.sp, lineHeight = 25.sp),
    bodyMedium = TextStyle(fontFamily = Sans, fontSize = 14.sp, lineHeight = 21.sp),
    bodySmall = TextStyle(fontFamily = Sans, fontSize = 12.sp, lineHeight = 17.sp),
    labelLarge = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Medium, fontSize = 14.sp),
    labelMedium = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Medium, fontSize = 12.sp),
    labelSmall = TextStyle(fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 11.sp, letterSpacing = 0.6.sp),
)

private val BrainShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

val MonoFamily: FontFamily = FontFamily.Monospace

@Composable
fun BrainTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) Dark else Light, typography = BrainType, shapes = BrainShapes, content = content)
}
