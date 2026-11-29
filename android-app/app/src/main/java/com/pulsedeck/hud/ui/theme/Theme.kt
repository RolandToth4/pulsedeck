package com.pulsedeck.hud.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily

@Composable
fun PulseDeckTheme(
    accentColor: Color = DefaultPulseAccent,
    fontFamily: FontFamily = FontFamily.SansSerif,
    content: @Composable () -> Unit
) {
    val colorScheme = darkColorScheme(
        primary = accentColor,
        secondary = PulseAccentCyan,
        background = PulseBlack,
        surface = PulseSurface,
        onPrimary = Color.Black,
        onSecondary = Color.Black,
        onBackground = TextActiveHigh,
        onSurface = TextActiveHigh
    )

    MaterialTheme(
        colorScheme = colorScheme,
        typography = getTypography(fontFamily),
        content = content
    )
}
