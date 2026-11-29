package com.pulsedeck.hud.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.pulsedeck.hud.engine.OledMode
import kotlin.math.PI
import kotlin.math.sin

@Composable
fun WavyProgressBar(
    progress: Float,
    isPlaying: Boolean,
    oledMode: OledMode,
    accentColor: Color,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val isPassive = oledMode == OledMode.PASSIVE

    val infiniteTransition = rememberInfiniteTransition(label = "WavyProgressTransition")
    val wavePhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = if (isPlaying && !isPassive) (2f * PI.toFloat()) else 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "WavePhase"
    )

    val activeTrackColor = if (isPassive) Color(0xFF555555) else accentColor
    val inactiveTrackColor = if (isPassive) Color(0xFF1C1C1C) else Color(0xFF2C2F33)
    val thumbColor = if (isPassive) Color(0xFF777777) else Color.White

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(28.dp)
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val frac = (offset.x / size.width).coerceIn(0f, 1f)
                    onSeek(frac)
                }
            }
    ) {
        val w = size.width
        val h = size.height
        val centerY = h / 2f
        val clampedProgress = progress.coerceIn(0f, 1f)
        val progressX = clampedProgress * w

        val trackStrokeWidth = 4.dp.toPx()
        val waveAmplitude = if (isPassive) 0f else 3.5.dp.toPx()
        val waveFrequency = 0.045f

        if (progressX < w) {
            drawLine(
                color = inactiveTrackColor,
                start = Offset(progressX, centerY),
                end = Offset(w, centerY),
                strokeWidth = trackStrokeWidth,
                cap = StrokeCap.Round
            )
        }

        if (progressX > 0f) {
            if (isPassive || waveAmplitude == 0f) {
                drawLine(
                    color = activeTrackColor,
                    start = Offset(0f, centerY),
                    end = Offset(progressX, centerY),
                    strokeWidth = trackStrokeWidth,
                    cap = StrokeCap.Round
                )
            } else {
                val path = Path()
                path.moveTo(0f, centerY)

                val stepPx = 2f
                var x = 0f
                while (x <= progressX) {
                    val y = centerY + waveAmplitude * sin(waveFrequency * x - wavePhase)
                    path.lineTo(x, y)
                    x += stepPx
                }
                path.lineTo(progressX, centerY)

                drawPath(
                    path = path,
                    color = activeTrackColor,
                    style = Stroke(
                        width = trackStrokeWidth,
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )
            }
        }

        drawCircle(
            color = thumbColor,
            radius = (if (isPassive) 4.dp else 6.dp).toPx(),
            center = Offset(progressX, centerY)
        )
    }
}
