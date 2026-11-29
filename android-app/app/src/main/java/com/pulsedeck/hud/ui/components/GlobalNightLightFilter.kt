package com.pulsedeck.hud.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import com.pulsedeck.hud.data.model.NightLightData

/**
 * Global color temperature filter synchronized with host Night Light.
 * Uses an offscreen compositing layer with BlendMode.Multiply so pure #000000 OLED pixels
 * remain strictly #000000 while lit UI pixels are warmed proportionally.
 */
@Composable
fun GlobalNightLightFilter(
    nightLight: NightLightData,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val targetIntensity = if (nightLight.enabled) {
        nightLight.intensity.coerceIn(0f, 1f)
    } else {
        0f
    }

    val animatedIntensity by animateFloatAsState(
        targetValue = targetIntensity,
        animationSpec = tween(durationMillis = 1400, easing = FastOutSlowInEasing),
        label = "NightLightIntensity"
    )

    val applyFilter = animatedIntensity > 0.001f

    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer {
                compositingStrategy = if (applyFilter) {
                    CompositingStrategy.Offscreen
                } else {
                    CompositingStrategy.Auto
                }
            }
            .drawWithContent {
                drawContent()
                if (applyFilter) {
                    val greenScale = (1f - animatedIntensity * 0.35f).coerceIn(0.55f, 1f)
                    val blueScale = (1f - animatedIntensity * 0.70f).coerceIn(0.20f, 1f)
                    drawRect(
                        color = Color(red = 1f, green = greenScale, blue = blueScale, alpha = 1f),
                        blendMode = BlendMode.Multiply
                    )
                }
            }
    ) {
        content()
    }
}
