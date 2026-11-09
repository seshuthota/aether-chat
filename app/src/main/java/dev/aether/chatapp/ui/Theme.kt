package dev.aether.chatapp.ui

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

/*
 * Aether's own palette: warm neutral surfaces, one indigo accent, the same
 * in light and dark. Fixed rather than the wallpaper's dynamic colours, so
 * the chat reads the same on every phone.
 */

private val Indigo = Color(0xFF5B5BD6)
private val IndigoLight = Color(0xFFA9AAF5)

private val Light = lightColorScheme(
    primary = Indigo,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE7E7FB),
    onPrimaryContainer = Color(0xFF26246B),
    secondary = Color(0xFF5F5C57),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFECEAE6),
    onSecondaryContainer = Color(0xFF1D1C1A),
    background = Color(0xFFFBFAF8),
    onBackground = Color(0xFF1D1C1A),
    surface = Color(0xFFFBFAF8),
    onSurface = Color(0xFF1D1C1A),
    surfaceVariant = Color(0xFFEFEDE9),
    onSurfaceVariant = Color(0xFF6B6862),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF5F4F1),
    surfaceContainer = Color(0xFFF0EEEA),
    surfaceContainerHigh = Color(0xFFEAE8E3),
    surfaceContainerHighest = Color(0xFFE3E1DC),
    outline = Color(0xFFD3D0C9),
    outlineVariant = Color(0xFFE6E3DE),
    error = Color(0xFFB42318),
    onError = Color.White,
    errorContainer = Color(0xFFFDECEA),
    onErrorContainer = Color(0xFF7A1A12),
    inverseSurface = Color(0xFF2B2A28),
    inverseOnSurface = Color(0xFFF2F1EE),
)

private val Dark = darkColorScheme(
    primary = IndigoLight,
    onPrimary = Color(0xFF1C1A5C),
    primaryContainer = Color(0xFF2E2C78),
    onPrimaryContainer = Color(0xFFE2E2FC),
    secondary = Color(0xFFBDB9B2),
    onSecondary = Color(0xFF1D1C1A),
    secondaryContainer = Color(0xFF2E2D2B),
    onSecondaryContainer = Color(0xFFECEAE6),
    background = Color(0xFF171716),
    onBackground = Color(0xFFECEBE8),
    surface = Color(0xFF171716),
    onSurface = Color(0xFFECEBE8),
    surfaceVariant = Color(0xFF2A2927),
    onSurfaceVariant = Color(0xFFA8A49D),
    surfaceContainerLowest = Color(0xFF111110),
    surfaceContainerLow = Color(0xFF1C1C1A),
    surfaceContainer = Color(0xFF21201F),
    surfaceContainerHigh = Color(0xFF2A2927),
    surfaceContainerHighest = Color(0xFF33322F),
    outline = Color(0xFF45433F),
    outlineVariant = Color(0xFF34332F),
    error = Color(0xFFF97066),
    onError = Color(0xFF3B0A06),
    errorContainer = Color(0xFF4A1510),
    onErrorContainer = Color(0xFFFDD4CF),
    inverseSurface = Color(0xFFECEBE8),
    inverseOnSurface = Color(0xFF1D1C1A),
)

private val Base = Typography()

/** Reading sizes for a chat: 16 sp body with room between the lines. */
private val AetherTypography = Base.copy(
    bodyLarge = Base.bodyLarge.copy(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = Base.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp),
    titleLarge = Base.titleLarge.copy(fontSize = 20.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = Base.titleMedium.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
    headlineSmall = Base.headlineSmall.copy(fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.SemiBold),
    labelLarge = Base.labelLarge.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium),
)

private val AetherShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/** Small print under a reply or a row: stats, sizes, hints. */
val MetaText: TextStyle
    @Composable get() = MaterialTheme.typography.labelMedium.copy(
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontWeight = FontWeight.Normal,
    )

@Composable
fun AetherChatTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (dark) Dark else Light,
        typography = AetherTypography,
        shapes = AetherShapes,
        content = content,
    )
}
