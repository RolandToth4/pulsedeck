package com.pulsedeck.hud.ui.deck.tabs

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pulsedeck.hud.data.model.PingMetrics
import com.pulsedeck.hud.engine.OledMode
import com.pulsedeck.hud.ui.components.AnalogueClock
import com.pulsedeck.hud.ui.theme.DefaultPulseAccent
import com.pulsedeck.hud.ui.theme.PulseAccentGreen
import com.pulsedeck.hud.ui.theme.PulseAccentOrange
import com.pulsedeck.hud.ui.theme.TextActiveDim
import com.pulsedeck.hud.ui.theme.TextActiveHigh
import com.pulsedeck.hud.ui.theme.TextPassiveDim
import com.pulsedeck.hud.ui.theme.TextPassiveHigh
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ChronometerTab(
    pingMetrics: PingMetrics,
    clockStyle: String = "digital",
    fontFamily: FontFamily = FontFamily.SansSerif,
    accentColor: Color = DefaultPulseAccent,
    oledMode: OledMode = OledMode.ACTIVE
) {
    val isPassive = oledMode == OledMode.PASSIVE
    var currentTime by remember { mutableStateOf(Date()) }

    LaunchedEffect(isPassive) {
        while (true) {
            currentTime = Date()
            delay(if (isPassive) 1000L else 500L)
        }
    }

    val dateFormat = SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.getDefault())
    val textColor = if (isPassive) TextPassiveHigh else TextActiveHigh
    val dimColor = if (isPassive) TextPassiveDim else TextActiveDim

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        if (clockStyle.equals("analogue", ignoreCase = true)) {
            AnalogueClock(
                size = 240.dp,
                accentColor = accentColor,
                oledMode = oledMode
            )
            Spacer(modifier = Modifier.height(18.dp))
            Text(
                text = dateFormat.format(currentTime).uppercase(),
                color = dimColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = fontFamily,
                letterSpacing = 2.sp
            )
        } else {
            val hh = SimpleDateFormat("HH", Locale.getDefault()).format(currentTime)
            val mm = SimpleDateFormat("mm", Locale.getDefault()).format(currentTime)
            val ss = SimpleDateFormat("ss", Locale.getDefault()).format(currentTime)

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Text(
                    text = hh,
                    color = textColor,
                    fontSize = 76.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = fontFamily,
                    letterSpacing = (-1).sp
                )
                Text(
                    text = ":",
                    color = textColor.copy(alpha = 0.80f),
                    fontSize = 68.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = fontFamily,
                    modifier = Modifier
                        .offset(y = (-5).dp)
                        .padding(horizontal = 3.dp)
                )
                Text(
                    text = mm,
                    color = textColor,
                    fontSize = 76.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = fontFamily,
                    letterSpacing = (-1).sp
                )
                AnimatedVisibility(
                    visible = !isPassive,
                    enter = fadeIn(tween(600)) + expandHorizontally(tween(600)),
                    exit = fadeOut(tween(600)) + shrinkHorizontally(tween(600))
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = ":",
                            color = textColor.copy(alpha = 0.80f),
                            fontSize = 68.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = fontFamily,
                            modifier = Modifier
                                .offset(y = (-5).dp)
                                .padding(horizontal = 3.dp)
                        )
                        Text(
                            text = ss,
                            color = textColor,
                            fontSize = 76.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = fontFamily,
                            letterSpacing = (-1).sp
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = dateFormat.format(currentTime).uppercase(),
                color = dimColor,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = fontFamily,
                letterSpacing = 2.sp
            )
        }

        if (!isPassive) {
            Spacer(modifier = Modifier.height(24.dp))
            val dotColor = when {
                pingMetrics.pcLatencyMs < 0 -> Color(0xFF444444)
                pingMetrics.pcLatencyMs < 40 -> PulseAccentGreen
                pingMetrics.pcLatencyMs < 100 -> PulseAccentOrange
                else -> accentColor
            }
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
        }
    }
}
