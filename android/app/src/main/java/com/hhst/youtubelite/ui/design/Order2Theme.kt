package com.hhst.youtubelite.ui.design

import androidx.compose.ui.graphics.Color

/**
 * Atlas order #2 appearance additions (features 16/17): the glass
 * design, the pure-black AMOLED surfaces and the user accent colour.
 * Everything is a transform of the stock palette, so the current
 * design stays byte-for-byte the default and every screen that reads
 * [DesignTokens] follows without its own edit.
 *
 * Glass, like the Windows version: frosted translucent cards over a
 * gradient. The palette background goes transparent so the gradient
 * [AppTheme] paints behind the content shows through, and the card
 * surfaces (surface/ghost) become translucent with a hairline border.
 * There is no backdrop blur (Compose has no cheap cross-version
 * backdrop blur without a new library); translucency over the
 * gradient is the frosted effect.
 */
object Order2Theme {
    /** Accent choices by stored index; 0 = app default (null). */
    val ACCENTS: List<Color?> = listOf(
        null,
        Color(0xFFD32F2F), // red
        Color(0xFFF57C00), // orange
        Color(0xFF2E7D32), // green
        Color(0xFF00838F), // teal
        Color(0xFF1565C0), // blue
        Color(0xFF6A1B9A), // purple
        Color(0xFFC2185B), // pink
        Color(0xFF5D4037), // brown
    )

    fun accent(index: Int): Color? = ACCENTS.getOrNull(index)

    /** Gradient behind the glass design, tinted by the accent. */
    fun glassGradient(dark: Boolean, accent: Color?): List<Color> {
        val tint = accent ?: if (dark) Color(0xFF3EA6FF) else Color(0xFF065FD4)
        return if (dark) listOf(
            Color(0xFF0B1026),
            tint.copy(alpha = 0.35f).compositeOver(Color(0xFF101018)),
            Color(0xFF050508),
        ) else listOf(
            Color(0xFFEAF2FF),
            tint.copy(alpha = 0.18f).compositeOver(Color(0xFFF7F3FF)),
            Color(0xFFFFF4E5),
        )
    }

    private fun Color.compositeOver(base: Color): Color {
        val a = alpha
        return Color(
            red = red * a + base.red * (1f - a),
            green = green * a + base.green * (1f - a),
            blue = blue * a + base.blue * (1f - a),
            alpha = 1f,
        )
    }

    fun palette(base: AppPalette, dark: Boolean, glass: Boolean, amoled: Boolean, accent: Color?): AppPalette {
        var result = base
        if (accent != null) result = result.copy(link = accent)
        if (amoled && dark) {
            // Pure black everywhere a surface paints; ghost (selected
            // rows/skeletons) keeps a whisper of separation.
            result = result.copy(
                background = Color.Black,
                surface = Color.Black,
                ghost = Color(0xFF0A0A0A),
                border = Color.White.copy(alpha = 0.14f),
                navigationDivider = Color.White.copy(alpha = 0.14f),
            )
        }
        if (glass) {
            result = if (dark) result.copy(
                background = Color.Transparent,
                surface = if (amoled) Color.Black.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.10f),
                ghost = Color.White.copy(alpha = 0.16f),
                border = Color.White.copy(alpha = 0.18f),
                navigationDivider = Color.White.copy(alpha = 0.14f),
                stateLayer = Color.White.copy(alpha = 0.10f),
            ) else result.copy(
                background = Color.Transparent,
                surface = Color.White.copy(alpha = 0.55f),
                ghost = Color.White.copy(alpha = 0.38f),
                border = Color.Black.copy(alpha = 0.10f),
                navigationDivider = Color.Black.copy(alpha = 0.10f),
                stateLayer = Color.Black.copy(alpha = 0.06f),
            )
        }
        return result
    }
}
