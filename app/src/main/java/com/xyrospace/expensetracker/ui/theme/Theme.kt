package com.xyrospace.expensetracker.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

private val LightColors = lightColorScheme(
    primary = ForestGreen,
    onPrimary = Color.White,
    primaryContainer = PaleGreen,
    onPrimaryContainer = DeepGreen,
    secondary = SoftInk,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFCFE6D6),
    onSecondaryContainer = Color(0xFF0E2618),
    // Darker than KenyanSun, because it is also used for text.
    tertiary = Color(0xFF7A5900),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFDF9E),
    onTertiaryContainer = Color(0xFF261A00),
    background = WarmBackground,
    onBackground = Ink,
    surface = WarmBackground,
    onSurface = Ink,
    surfaceVariant = Color(0xFFDCE5DC),
    onSurfaceVariant = SoftInk,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF1F4EE),
    surfaceContainer = Color(0xFFEBEFE8),
    surfaceContainerHigh = Color(0xFFE5EAE2),
    surfaceContainerHighest = Color(0xFFDFE5DC),
    outline = Color(0xFF6F796F),
    outlineVariant = Color(0xFFC1C9C0),
)

private val DarkColors = darkColorScheme(
    primary = LightForestGreen,
    onPrimary = DeepGreen,
    primaryContainer = ForestGreen,
    onPrimaryContainer = Color.White,
    secondary = DarkSoftInk,
    onSecondary = Color(0xFF22332A),
    secondaryContainer = Color(0xFF2F4A3B),
    onSecondaryContainer = Color(0xFFCDEAD7),
    tertiary = KenyanSun,
    onTertiary = Color(0xFF3F2E00),
    tertiaryContainer = Color(0xFF5C4300),
    onTertiaryContainer = Color(0xFFFFDF9E),
    background = DarkBackground,
    onBackground = DarkInk,
    surface = DarkSurface,
    onSurface = DarkInk,
    surfaceVariant = Color(0xFF3F4942),
    onSurfaceVariant = DarkSoftInk,
    surfaceContainerLowest = Color(0xFF0C130F),
    surfaceContainerLow = DarkSurface,
    surfaceContainer = Color(0xFF1D2722),
    surfaceContainerHigh = Color(0xFF243029),
    surfaceContainerHighest = Color(0xFF2E3A33),
    outline = Color(0xFF89938B),
    outlineVariant = Color(0xFF3F4942),
)

/** Whether the app is drawn dark, which the user can choose apart from the phone's own setting. */
val LocalIsDarkTheme = staticCompositionLocalOf { false }

@Composable
fun ExpenseTrackerTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalIsDarkTheme provides darkTheme) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkColors else LightColors,
            typography = Typography(),
            content = content,
        )
    }
}
