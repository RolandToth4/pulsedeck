package com.pulsedeck.hud.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pulsedeck.hud.engine.OledMode
import kotlinx.coroutines.delay
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun AnalogueClock(
    modifier: Modifier = Modifier,
    size: Dp = 260.dp,
    accentColor: Color,
    oledMode: OledMode = OledMode.ACTIVE
) {
    val isPassive = oledMode == OledMode.PASSIVE

    var hours by remember { mutableFloatStateOf(0f) }
    var minutes by remember { mutableFloatStateOf(0f) }
    var seconds by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(isPassive) {
        while (true) {
            val cal = Calendar.getInstance()
            val sec = cal.get(Calendar.SECOND) + cal.get(Calendar.MILLISECOND) / 1000f
            val min = cal.get(Calendar.MINUTE) + sec / 60f
            val hr = (cal.get(Calendar.HOUR) % 12) + min / 60f

            seconds = sec
            minutes = min
            hours = hr

            delay(if (isPassive) 1000L else 16L)
        }
    }

    val dialColor = if (isPassive) Color(0xFF222222) else Color(0xFF333333)
    val handColor = if (isPassive) Color(0xFF666666) else Color.White
    val secHandColor = if (isPassive) Color(0xFF444444) else accentColor

    Canvas(modifier = modifier.size(size)) {
        val center = Offset(this.size.width / 2f, this.size.height / 2f)
        val radius = this.size.width / 2f - 12.dp.toPx()

        for (i in 0 until 12) {
            val angle = (i * 30f) * (PI.toFloat() / 180f)
            val isQuarter = (i % 3 == 0)
            val tickLen = (if (isQuarter) 14.dp else 7.dp).toPx()
            val tickWidth = (if (isQuarter) 3.dp else 1.5.dp).toPx()

            val start = Offset(
                center.x + (radius - tickLen) * cos(angle),
                center.y + (radius - tickLen) * sin(angle)
            )
            val end = Offset(
                center.x + radius * cos(angle),
                center.y + radius * sin(angle)
            )

            drawLine(
                color = dialColor,
                start = start,
                end = end,
                strokeWidth = tickWidth,
                cap = StrokeCap.Round
            )
        }

        val hourAngle = (hours * 30f - 90f) * (PI.toFloat() / 180f)
        val hourLen = radius * 0.52f
        drawLine(
            color = handColor,
            start = center,
            end = Offset(
                center.x + hourLen * cos(hourAngle),
                center.y + hourLen * sin(hourAngle)
            ),
            strokeWidth = 4.5.dp.toPx(),
            cap = StrokeCap.Round
        )

        val minAngle = (minutes * 6f - 90f) * (PI.toFloat() / 180f)
        val minLen = radius * 0.78f
        drawLine(
            color = handColor,
            start = center,
            end = Offset(
                center.x + minLen * cos(minAngle),
                center.y + minLen * sin(minAngle)
            ),
            strokeWidth = 3.dp.toPx(),
            cap = StrokeCap.Round
        )

        if (!isPassive) {
            val secAngle = (seconds * 6f - 90f) * (PI.toFloat() / 180f)
            val secLen = radius * 0.88f
            drawLine(
                color = secHandColor,
                start = Offset(
                    center.x - (radius * 0.15f) * cos(secAngle),
                    center.y - (radius * 0.15f) * sin(secAngle)
                ),
                end = Offset(
                    center.x + secLen * cos(secAngle),
                    center.y + secLen * sin(secAngle)
                ),
                strokeWidth = 1.5.dp.toPx(),
                cap = StrokeCap.Round
            )
        }

        drawCircle(
            color = if (isPassive) handColor else secHandColor,
            radius = 4.dp.toPx(),
            center = center
        )
    }
}
