package com.sephloop.app.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

/** App-wide theme palette. Media overlays deliberately keep their own white-on-video colours. */
object SephLoopColors {
    const val DARK = "SephLoop Dark"
    const val WHITE = "SephLoop White"
    const val PEARL = "Holographic Pearl"
    const val ZAMBEZI = "Zambezi Light"

    @Volatile
    private var activeTheme: String = DARK

    fun setTheme(name: String) {
        activeTheme = when (name) {
            WHITE -> WHITE
            PEARL -> PEARL
            ZAMBEZI -> ZAMBEZI
            else -> DARK
        }
    }

    fun currentTheme(): String = activeTheme
    val isDark: Boolean get() = activeTheme == DARK
    val isZambezi: Boolean get() = activeTheme == ZAMBEZI

    private val pearl: Boolean get() = activeTheme == PEARL
    private val zambezi: Boolean get() = activeTheme == ZAMBEZI

    val SephPurple: Color get() = when {
        zambezi -> Color(0xFF198A00)
        else -> Color(0xFF8B2EFF)
    }
    val SephPink: Color get() = when {
        zambezi -> Color(0xFFF57C00)
        else -> Color(0xFFFF2E88)
    }
    val SephBlue: Color get() = Color(0xFF2EC5FF)
    val MediaAccent: Color get() = Color(0xFF8B2EFF)
    val MediaPink: Color get() = Color(0xFFFF2E88)
    val SephDark: Color get() = Color(0xFF000000)
    val SephDarkSoft: Color get() = when {
        isDark -> Color(0xFF16161C)
        pearl -> Color(0xF2FFFFFF)
        zambezi -> Color(0xFFF6F7F4)
        else -> Color(0xFFF5F5F7)
    }
    val SephWhite: Color get() = when { isDark -> Color(0xFFFFFFFF); pearl -> Color(0xFF17131F); zambezi -> Color(0xFF111111); else -> Color(0xFF111116) }
    val SephGrey: Color get() = when {
        isDark -> Color(0xFF9A9AA3)
        pearl -> Color(0xFF6F6A7D)
        zambezi -> Color(0xFF737373)
        else -> Color(0xFF7A7A85)
    }
    val Divider: Color get() = when {
        isDark -> Color(0xFF2A2A32)
        pearl -> Color(0xFFE9E2F2)
        zambezi -> Color(0xFFE7E7E2)
        else -> Color(0xFFE6E6EB)
    }
    val SephGradient: Brush get() = when {
        zambezi -> Brush.horizontalGradient(listOf(Color(0xFF0B8A3E), Color(0xFFF57C00)))
        pearl -> Brush.horizontalGradient(listOf(Color(0xFF8B2EFF), Color(0xFFFF2E88), Color(0xFF2EC5FF)))
        else -> Brush.horizontalGradient(listOf(Color(0xFF8B2EFF), Color(0xFFFF2E88)))
    }
    val BackgroundBrush: Brush get() = if (pearl) Brush.linearGradient(
        listOf(Color(0xFFFFF7FB), Color(0xFFFFE3F1), Color(0xFFE7E0FF), Color(0xFFDFF2FF), Color(0xFFE2FFF4))
    ) else Brush.linearGradient(listOf(Black, Black))

    fun colorScheme(): ColorScheme = if (isDark) darkColorScheme(
        primary = SephPurple, onPrimary = Color.White, secondary = SephPink,
        background = Black, surface = SephDarkSoft, onSurface = SephWhite,
        onBackground = SephWhite, error = SephPink
    ) else lightColorScheme(
        primary = SephPurple, onPrimary = Color.White, secondary = SephPink,
        background = Black, surface = SephDarkSoft, onSurface = SephWhite,
        onBackground = SephWhite, error = if (isZambezi) Color(0xFFDE2010) else SephPink
    )

    // Compatibility aliases keep older screens connected to the active theme.
    val Primary: Color get() = SephPurple
    val PrimaryPressed: Color get() = SephPurple
    val PrimarySoft: Color get() = SephPink
    val Secondary: Color get() = SephPink
    val Pink: Color get() = SephPink
    val Purple: Color get() = SephPurple
    val DeepBlue: Color get() = SephDarkSoft
    val VideoBackground: Color get() = Color.Black
    val Black: Color get() = when {
        isDark -> Color(0xFF000000)
        pearl -> Color(0xFFFFF7FB)
        else -> Color(0xFFFFFFFF)
    }
    val DarkSurface: Color get() = SephDarkSoft
    val ElevatedSurface: Color get() = SephDarkSoft
    val SurfaceBlue: Color get() = SephDarkSoft
    val Border: Color get() = Divider
    val OnMedia: Color get() = Color.White
    val OnMediaMuted: Color get() = Color.White.copy(alpha = 0.78f)
    val LightBackground: Color get() = Color.White
    val LightForeground: Color get() = Color(0xFF111116)
    val LightMuted: Color get() = SephGrey
    val LightBorder: Color get() = Divider
    val LightInput: Color get() = SephDarkSoft
}
