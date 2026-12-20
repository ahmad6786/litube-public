package com.hhst.youtubelite.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color

// Specify container roles too: Material defaults otherwise reintroduce purple
// on dialogs, menus and selected controls in the neutral app palette.
private val LightColorScheme = lightColorScheme(
    primary = LightPrimary,
    onPrimary = LightOnPrimary,
    primaryContainer = LightSurfaceVariant,
    onPrimaryContainer = LightOnSurface,
    secondary = LightSecondary,
    onSecondary = LightOnSecondary,
    secondaryContainer = LightSurfaceVariant,
    onSecondaryContainer = LightOnSurface,
    tertiary = LightSecondary,
    onTertiary = LightOnSecondary,
    tertiaryContainer = LightSurfaceVariant,
    onTertiaryContainer = LightOnSurface,
    background = LightBackground,
    onBackground = LightOnBackground,
    surface = LightSurface,
    onSurface = LightOnSurface,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightOnSurfaceVariant,
    surfaceTint = Color.Transparent,
    surfaceDim = LightSurfaceVariant,
    surfaceBright = LightBackground,
    surfaceContainerLowest = LightBackground,
    surfaceContainerLow = LightSurface,
    surfaceContainer = LightSurfaceVariant,
    surfaceContainerHigh = LightSurface,
    surfaceContainerHighest = LightSurfaceVariant,
    inverseSurface = DarkSurface,
    inverseOnSurface = DarkOnSurface,
    inversePrimary = DarkPrimary,
    outline = LightOutline,
    outlineVariant = LightOutline,
    error = YtRed,
)

private val DarkColorScheme = darkColorScheme(
    primary = DarkPrimary,
    onPrimary = DarkOnPrimary,
    primaryContainer = DarkSurfaceVariant,
    onPrimaryContainer = DarkOnSurface,
    secondary = DarkSecondary,
    onSecondary = DarkOnSecondary,
    secondaryContainer = DarkSurfaceVariant,
    onSecondaryContainer = DarkOnSurface,
    tertiary = DarkSecondary,
    onTertiary = DarkOnSecondary,
    tertiaryContainer = DarkSurfaceVariant,
    onTertiaryContainer = DarkOnSurface,
    background = DarkBackground,
    onBackground = DarkOnBackground,
    surface = DarkSurface,
    onSurface = DarkOnSurface,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkOnSurfaceVariant,
    surfaceTint = Color.Transparent,
    surfaceDim = DarkBackground,
    surfaceBright = DarkSurfaceVariant,
    surfaceContainerLowest = DarkBackground,
    surfaceContainerLow = Color(0xFF212121),
    surfaceContainer = Color(0xFF212121),
    // M3 dialog/menu fallback; explicit app overlays use AppStyle.Panel.
    surfaceContainerHigh = DarkSurface,
    surfaceContainerHighest = DarkSurfaceVariant,
    inverseSurface = LightSurface,
    inverseOnSurface = LightOnSurface,
    inversePrimary = LightPrimary,
    outline = DarkOutline,
    outlineVariant = DarkOutline,
    error = YtRed,
)

/**
 * App [MaterialTheme]. [dynamicColor] (API 31+) uses wallpaper colors; default
 * is the fixed brand palette for consistent red accents.
 */
@Composable
fun AppTheme(
    darkTheme: Boolean = AppAppearance.dark ?: isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    // Atlas order #2 (features 16/17): glass translucency, pure-black
    // AMOLED surfaces and the user accent. All default to the stock
    // scheme, so existing callers are unchanged.
    glass: Boolean = false,
    amoled: Boolean = false,
    accent: Color? = null,
    content: @Composable () -> Unit,
) {
    val baseScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) {
                dynamicDarkColorScheme(context)
            } else {
                dynamicLightColorScheme(context)
            }
        }
        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }
    var colorScheme = baseScheme
    if (accent != null) {
        colorScheme = colorScheme.copy(
            tertiary = accent,
            onTertiary = Color.White,
            tertiaryContainer = accent.copy(alpha = 0.16f),
            onTertiaryContainer = accent,
            inversePrimary = accent,
        )
    }
    if (amoled && darkTheme) {
        colorScheme = colorScheme.copy(
            background = Color.Black,
            surface = Color.Black,
            surfaceVariant = Color.Black,
            surfaceDim = Color.Black,
            surfaceBright = Color(0xFF0A0A0A),
            surfaceContainerLowest = Color.Black,
            surfaceContainerLow = Color.Black,
            surfaceContainer = Color.Black,
            surfaceContainerHigh = Color(0xFF0A0A0A),
            surfaceContainerHighest = Color(0xFF0A0A0A),
        )
    }
    if (glass) {
        // Frosted panels: Material surfaces go translucent so sheets,
        // dialogs and menus match the glass cards (the gradient is
        // painted by the design AppTheme behind the content).
        val panel = if (darkTheme) {
            if (amoled) Color.Black.copy(alpha = 0.72f) else Color(0xFF1A1A22).copy(alpha = 0.72f)
        } else Color.White.copy(alpha = 0.78f)
        colorScheme = colorScheme.copy(
            background = Color.Transparent,
            surface = panel,
            surfaceVariant = panel,
            surfaceContainerLowest = panel,
            surfaceContainerLow = panel,
            surfaceContainer = panel,
            surfaceContainerHigh = panel,
            surfaceContainerHighest = panel,
        )
    }

    com.hhst.youtubelite.ui.design.AppHapticFeedback { MaterialTheme(
        colorScheme = colorScheme,
        typography = AppTypography,
        shapes = AppStyle.Shapes,
        content = content,
    ) }
}
