package com.yeah.modelpulse.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/** Material 3 配色之外的扩展色：细边框与徽章。 */
@Immutable
data class ExtendedColors(
    val border: Color,
    val textSecondary: Color,
    val newBadgeBg: Color,
    val newBadgeFg: Color,
    val updatedBadgeBg: Color,
    val updatedBadgeFg: Color,
)

private val LightExtended = ExtendedColors(
    border = BorderLight,
    textSecondary = TextSecondaryLight,
    newBadgeBg = NewBadgeBgLight,
    newBadgeFg = NewBadgeFgLight,
    updatedBadgeBg = UpdatedBadgeBgLight,
    updatedBadgeFg = UpdatedBadgeFgLight,
)

private val DarkExtended = ExtendedColors(
    border = BorderDark,
    textSecondary = TextSecondaryDark,
    newBadgeBg = NewBadgeBgDark,
    newBadgeFg = NewBadgeFgDark,
    updatedBadgeBg = UpdatedBadgeBgDark,
    updatedBadgeFg = UpdatedBadgeFgDark,
)

val LocalExtendedColors = staticCompositionLocalOf { LightExtended }

private val LightScheme = lightColorScheme(
    primary = Indigo,
    onPrimary = Color.White,
    secondaryContainer = Color(0xFFE0E7FF),
    onSecondaryContainer = Color(0xFF312E81),
    background = BgLight,
    onBackground = TextPrimaryLight,
    surface = BgLight,
    onSurface = TextPrimaryLight,
    surfaceContainerLowest = CardLight,
    surfaceContainerLow = CardLight,
    surfaceContainer = CardLight,
    onSurfaceVariant = TextSecondaryLight,
    outline = BorderLight,
    outlineVariant = BorderLight,
)

private val DarkScheme = darkColorScheme(
    primary = IndigoLight,
    onPrimary = Color(0xFF1E1B4B),
    secondaryContainer = Color(0xFF312E81),
    onSecondaryContainer = Color(0xFFE0E7FF),
    background = BgDark,
    onBackground = TextPrimaryDark,
    surface = BgDark,
    onSurface = TextPrimaryDark,
    surfaceContainerLowest = CardDark,
    surfaceContainerLow = CardDark,
    surfaceContainer = CardDark,
    onSurfaceVariant = TextSecondaryDark,
    outline = BorderDark,
    outlineVariant = BorderDark,
)

/** 跟随系统深浅色；不使用动态取色，保证品牌一致。 */
@Composable
fun ModelPulseTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(
        LocalExtendedColors provides if (darkTheme) DarkExtended else LightExtended,
    ) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkScheme else LightScheme,
            typography = AppTypography,
            content = content,
        )
    }
}

object ModelPulseTheme {
    val extendedColors: ExtendedColors
        @Composable get() = LocalExtendedColors.current
}
