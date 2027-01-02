package com.sephloop.app.ui

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

/** The single locked SephLoop colour palette. */
object SephLoopColors {
    val SephPurple = Color(0xFF9B2CFC)
    val SephPink = Color(0xFFFE2E86)
    val SephDark = Color(0xFF000000)
    val SephDarkSoft = Color(0xFF121218)
    val SephWhite = Color(0xFFFFFFFF)
    val SephGrey = Color(0xFF8A8A93)
    val SephGradient = Brush.horizontalGradient(
        colors = listOf(SephPink, SephPurple)
    )

    // Compatibility aliases keep existing screens on the same locked palette.
    val Primary = SephPurple
    val PrimaryPressed = SephPurple
    val PrimarySoft = SephPink
    val Secondary = SephPink
    val Pink = SephPink
    val Purple = SephPurple
    val DeepBlue = SephDarkSoft
    val VideoBackground = SephDark
    val Black = SephDark
    val DarkSurface = SephDarkSoft
    val ElevatedSurface = SephDarkSoft
    val SurfaceBlue = SephDarkSoft
    val Border = SephGrey
    val OnMedia = SephWhite
    val OnMediaMuted = SephGrey
    val LightBackground = SephWhite
    val LightForeground = SephDark
    val LightMuted = SephGrey
    val LightBorder = SephGrey
    val LightInput = SephDarkSoft
}
