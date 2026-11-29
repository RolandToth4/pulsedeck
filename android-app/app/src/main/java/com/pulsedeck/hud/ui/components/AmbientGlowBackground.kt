package com.pulsedeck.hud.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.pulsedeck.hud.engine.OledMode

@Composable
fun AmbientGlowBackground(
    oledMode: OledMode,
    albumArtColor: Color?,
    isMediaPlaying: Boolean,
    fallbackAccent: Color,
    modifier: Modifier = Modifier
) {
    val isPassive = oledMode == OledMode.PASSIVE

    val targetGlowColor = if (isMediaPlaying && albumArtColor != null) {
        albumArtColor
    } else {
        fallbackAccent
    }

    val activeGlowColor by animateColorAsState(
        targetValue = targetGlowColor,
        animationSpec = tween(durationMillis = 1200, easing = FastOutSlowInEasing),
        label = "AmbientGlowColor"
    )

    val glowAlpha by animateFloatAsState(
        targetValue = if (isPassive) 0f else 1f,
        animationSpec = tween(durationMillis = 1200, easing = FastOutSlowInEasing),
        label = "GlowAlpha"
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        if (glowAlpha > 0.001f) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val centerOffset = Offset(size.width / 2f, size.height / 2f)
                val glowRadius = (size.width.coerceAtLeast(size.height) * 0.75f).coerceAtLeast(600f)

                val gradient = Brush.radialGradient(
                    colors = listOf(
                        activeGlowColor.copy(alpha = 0.52f * glowAlpha),
                        activeGlowColor.copy(alpha = 0.30f * glowAlpha),
                        activeGlowColor.copy(alpha = 0.10f * glowAlpha),
                        Color.Black
                    ),
                    center = centerOffset,
                    radius = glowRadius
                )

                drawRect(brush = gradient)
            }
        }
    }
}
