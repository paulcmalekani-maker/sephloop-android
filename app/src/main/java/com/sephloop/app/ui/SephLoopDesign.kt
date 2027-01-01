package com.sephloop.app.ui

import androidx.compose.ui.graphics.Color

/**
 * Shared visual tokens for SephLoop.
 *
 * Layout follows the familiar short-video interaction model while the accent
 * color remains SephLoop's own purple identity.
 */
object SephLoopColors {
    val Primary = Color(0xFFB65CFF)
    val PrimaryPressed = Color(0xFF9844E8)
    val PrimarySoft = Color(0xFFDBB0FF)
    val Secondary = Color(0xFF25F4EE)

    val VideoBackground = Color(0xFF0F0F12)
    val Black = Color(0xFF000000)
    val DarkSurface = Color(0xFF161823)
    val ElevatedSurface = Color(0xFF252633)

    val OnMedia = Color(0xFFFFFFFF)
    val OnMediaMuted = Color(0xFFBDBDC5)
    val LightBackground = Color(0xFFFFFFFF)
    val LightForeground = Color(0xFF161823)
    val LightMuted = Color(0xFF777777)
    val LightBorder = Color(0xFFE5E5E5)
    val LightInput = Color(0xFFF4F4F4)
}
