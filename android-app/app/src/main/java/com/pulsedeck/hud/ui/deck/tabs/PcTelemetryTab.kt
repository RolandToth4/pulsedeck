package com.pulsedeck.hud.ui.deck.tabs

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pulsedeck.hud.data.model.PcTelemetry
import com.pulsedeck.hud.engine.OledMode
import com.pulsedeck.hud.ui.theme.DefaultPulseAccent
import com.pulsedeck.hud.ui.theme.PulseSurface
import com.pulsedeck.hud.ui.theme.TextActiveDim
import com.pulsedeck.hud.ui.theme.TextActiveHigh
import com.pulsedeck.hud.ui.theme.TextPassiveDim
import com.pulsedeck.hud.ui.theme.TextPassiveHigh

private val PureRed = Color(0xFFFF0000)
private val WarmAmber = Color(0xFFFFB300)
private val PureWhite = Color(0xFFFFFFFF)

@Composable
fun PcTelemetryTab(
    telemetry: PcTelemetry,
    hostName: String = "My PC",
    isConnected: Boolean = true,
    hasMac: Boolean = false,
    wolRemainingSec: Int = 0,
    wolMessage: String? = null,
    onTriggerWol: () -> Unit = {},
    oledMode: OledMode = OledMode.ACTIVE,
    accentColor: Color = DefaultPulseAccent,
    fontFamily: FontFamily = FontFamily.SansSerif
) {
    val isPassive = oledMode == OledMode.PASSIVE

    if (!isConnected) {
        WolPowerScreen(
            hostName = hostName,
            hasMac = hasMac,
            wolRemainingSec = wolRemainingSec,
            wolMessage = wolMessage,
            isPassive = isPassive,
            accentColor = accentColor,
            fontFamily = fontFamily,
            onTriggerWol = onTriggerWol
        )
        return
    }

    val fps = telemetry.fpsData
    val cpu = telemetry.cpu
    val gpu = telemetry.gpu
    val mem = telemetry.memory

    val dimColor = if (isPassive) TextPassiveDim else TextActiveDim

    val horizPadding by animateDpAsState(
        targetValue = if (isPassive) 80.dp else 56.dp,
        animationSpec = tween(1000, easing = FastOutSlowInEasing),
        label = "PcPadding"
    )
    val vertPadding by animateDpAsState(
        targetValue = if (isPassive) 22.dp else 16.dp,
        animationSpec = tween(1000, easing = FastOutSlowInEasing),
        label = "PcVertPadding"
    )

    val cpuTempColor = getTempColor(cpu.packageTemp, isPassive)
    val neutralColor = if (isPassive) TextPassiveHigh else PureWhite
    val cpuUsageColor = getUsageColor(cpu.utilization, isPassive)

    val gpuHotspotColor = getTempColor(if (gpu.hotspotTemp > 0f) gpu.hotspotTemp else gpu.coreTemp, isPassive)
    val gpuUsageColor = getUsageColor(gpu.utilization, isPassive)

    val ramPct = if (mem.ramPercent > 0f) {
        mem.ramPercent
    } else if (mem.ramTotalGb > 0f) {
        (mem.ramUsedGb / mem.ramTotalGb) * 100f
    } else {
        0f
    }
    val vramPct = if (gpu.vramPercent > 0f) {
        gpu.vramPercent
    } else if (gpu.vramTotalGb > 0f) {
        (gpu.vramUsedGb / gpu.vramTotalGb) * 100f
    } else {
        0f
    }

    val ramColor = getMemoryPercentColor(ramPct, isPassive)
    val hasRamTemp = mem.ramTemp.isFinite() && mem.ramTemp > 0f && mem.ramTemp < 120f
    val ramTempColor = getRamTempColor(mem.ramTemp, isPassive)
    val vramTempColor = getTempColor(
        when {
            gpu.vramTemp > 0f -> gpu.vramTemp
            gpu.hotspotTemp > 0f -> gpu.hotspotTemp
            else -> gpu.coreTemp
        },
        isPassive
    )
    val vramUsageColor = getMemoryPercentColor(vramPct, isPassive)
    val shortCpuName = remember(cpu.name) { shortenCpuName(cpu.name) }
    val shortGpuName = remember(gpu.name) { shortenGpuName(gpu.name) }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = horizPadding, vertical = vertPadding),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // LEFT COLUMN: CPU METRICS
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .width(if (isPassive) 92.dp else 108.dp),
            verticalArrangement = Arrangement.SpaceEvenly,
            horizontalAlignment = Alignment.Start
        ) {
            if (!isPassive) {
                Text(
                    text = shortCpuName,
                    color = dimColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = fontFamily,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            MetricValueWithUnit("${cpu.packageTemp.toInt()}", "°C", cpuTempColor, fontFamily, isPassive)
            MetricValueWithUnit("${cpu.packagePowerW.toInt()}", "W", neutralColor, fontFamily, isPassive)
            MetricValueWithUnit("${cpu.clockMhz}", "MHz", neutralColor, fontFamily, isPassive)
            MetricValueWithUnit("${cpu.utilization.toInt()}", "%", cpuUsageColor, fontFamily, isPassive)
        }

        // CENTER COLUMN: FPS & MEMORY
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            val hasValidFps = fps.active && fps.fps.isFinite() && fps.fps > 0.5f && fps.fps <= 1000f
            val hasValid1Pct = hasValidFps &&
                fps.fps1PercentLow.isFinite() &&
                fps.fps1PercentLow > 0.5f &&
                fps.fps1PercentLow <= 1000f
            val low1Pct = if (hasValid1Pct) {
                "${fps.fps1PercentLow.toInt()} FPS 1% LOW"
            } else {
                "— 1% LOW"
            }
            Text(
                text = low1Pct,
                color = dimColor,
                fontSize = if (isPassive) 11.sp else 12.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = fontFamily,
                letterSpacing = 1.sp
            )

            Spacer(modifier = Modifier.height(4.dp))

            CompactFrametimeGraph(
                history = fps.frametimeHistory,
                accentColor = accentColor,
                isPassive = isPassive,
                modifier = Modifier
                    .width(if (isPassive) 150.dp else 180.dp)
                    .height(if (isPassive) 24.dp else 28.dp)
            )

            Spacer(modifier = Modifier.height(8.dp))

            val fpsDisplay = if (hasValidFps) {
                "${fps.fps.toInt()}"
            } else {
                "—"
            }
            Text(
                text = fpsDisplay,
                color = if (isPassive) TextPassiveHigh else PureWhite,
                fontSize = if (isPassive) 64.sp else 76.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = fontFamily,
                letterSpacing = (-2).sp
            )

            Spacer(modifier = Modifier.height(10.dp))

            val vramTempStr = when {
                gpu.vramTemp > 0f -> "${gpu.vramTemp.toInt()}°C"
                gpu.hotspotTemp > 0f -> "${gpu.hotspotTemp.toInt()}°C"
                else -> "${gpu.coreTemp.toInt()}°C"
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Text(text = "RAM ", color = dimColor, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                if (hasRamTemp) {
                    Text(
                        text = "${mem.ramTemp.toInt()}°C",
                        color = ramTempColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                    Text(text = " · ", color = dimColor, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                }
                Text(
                    text = "${mem.ramUsedGb} GB",
                    color = ramColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
                Text(text = "  ·  VRAM ", color = dimColor, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                Text(
                    text = vramTempStr,
                    color = vramTempColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
                Text(text = " · ", color = dimColor, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                Text(
                    text = "${gpu.vramUsedGb} GB",
                    color = vramUsageColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
            }
        }

        // RIGHT COLUMN: GPU METRICS
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .width(if (isPassive) 92.dp else 108.dp),
            verticalArrangement = Arrangement.SpaceEvenly,
            horizontalAlignment = Alignment.End
        ) {
            if (!isPassive) {
                Text(
                    text = shortGpuName,
                    color = dimColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = fontFamily,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            val dispTemp = if (gpu.hotspotTemp > 0f) gpu.hotspotTemp else gpu.coreTemp
            MetricValueWithUnit("${dispTemp.toInt()}", "°C", gpuHotspotColor, fontFamily, isPassive)
            MetricValueWithUnit("${gpu.powerW.toInt()}", "W", neutralColor, fontFamily, isPassive)
            MetricValueWithUnit("${gpu.coreClockMhz}", "MHz", neutralColor, fontFamily, isPassive)
            MetricValueWithUnit("${gpu.utilization.toInt()}", "%", gpuUsageColor, fontFamily, isPassive)
        }
    }
}

@Composable
private fun MetricValueWithUnit(
    value: String,
    unit: String,
    color: Color,
    fontFamily: FontFamily,
    isPassive: Boolean
) {
    Row(verticalAlignment = Alignment.Bottom) {
        Text(
            text = value,
            color = color,
            fontSize = if (isPassive) 20.sp else 21.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = fontFamily
        )
        Spacer(modifier = Modifier.width(2.dp))
        Text(
            text = unit,
            color = color.copy(alpha = 0.90f),
            fontSize = if (isPassive) 11.sp else 12.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = fontFamily,
            modifier = Modifier.padding(bottom = 2.dp)
        )
    }
}

private fun getRamTempColor(tempC: Float, isPassive: Boolean): Color {
    return when {
        tempC > 60f -> PureRed
        tempC > 50f -> WarmAmber
        isPassive -> TextPassiveHigh
        else -> PureWhite
    }
}

private fun shortenCpuName(raw: String): String {
    val clean = raw.trim()
    if (clean.isBlank()) return "CPU"

    Regex("""Ryzen\s+([3579])\s+([A-Za-z0-9]+)""", RegexOption.IGNORE_CASE)
        .find(clean)
        ?.let { m -> return "R${m.groupValues[1]} ${m.groupValues[2]}" }

    Regex("""Ultra\s+([3579])[-\s]?([0-9]+[A-Za-z0-9]*)""", RegexOption.IGNORE_CASE)
        .find(clean)
        ?.let { m -> return "Ultra ${m.groupValues[1]} ${m.groupValues[2]}" }

    Regex("""\b(i[3579])[-\s]?([0-9]+[A-Za-z0-9]*)\b""", RegexOption.IGNORE_CASE)
        .find(clean)
        ?.let { m -> return "${m.groupValues[1].lowercase()} ${m.groupValues[2]}" }

    return clean
        .replace(Regex("""\(R\)|\(TM\)""", RegexOption.IGNORE_CASE), "")
        .replace(Regex("""\b(AMD|Intel|Core|Processor|\d+-Core|Gen)\b""", RegexOption.IGNORE_CASE), "")
        .replace(Regex("""@\s*[0-9.]+\s*GHz""", RegexOption.IGNORE_CASE), "")
        .replace(Regex("""\s+"""), " ")
        .trim()
        .ifBlank { "CPU" }
}

private fun shortenGpuName(raw: String): String {
    val clean = raw.trim()
    if (clean.isBlank()) return "GPU"

    Regex("""\b(RTX|GTX)\s+(\d{3,4}(?:\s+(?:Ti\s+SUPER|Ti|SUPER))?)""", RegexOption.IGNORE_CASE)
        .find(clean)
        ?.let { m ->
            val prefix = m.groupValues[1].uppercase()
            val model = m.groupValues[2].replace(Regex("""\s+"""), " ").trim()
            return "$prefix $model"
        }

    Regex("""\[Radeon\s+([^/\]]+?)\s*/\s*([^\]]+)\]""", RegexOption.IGNORE_CASE)
        .find(clean)
        ?.let { m ->
            val first = m.groupValues[1].trim()
            val second = m.groupValues[2].trim()
            if (first.startsWith("RX", ignoreCase = true) && !second.startsWith("RX", ignoreCase = true)) {
                return "RX $second"
            }
            return second
        }

    Regex("""\b(RX\s+\d{3,4}(?:\s+(?:XTX|XT|GRE|LE|M))?)\b""", RegexOption.IGNORE_CASE)
        .find(clean)
        ?.let { m -> return m.groupValues[1].replace(Regex("""\s+"""), " ").uppercase() }

    Regex("""\bArc\s+([A-Za-z]\d+)\b""", RegexOption.IGNORE_CASE)
        .find(clean)
        ?.let { m -> return "Arc ${m.groupValues[1].uppercase()}" }

    return clean
        .replace(Regex("""\(R\)|\(TM\)|\(rev\s+[^)]+\)""", RegexOption.IGNORE_CASE), "")
        .replace(Regex("""\b(Advanced Micro Devices,? Inc\.?|NVIDIA|GeForce|AMD|Intel|Radeon|Laptop GPU|Graphics)\b""", RegexOption.IGNORE_CASE), "")
        .replace(Regex("""\s+"""), " ")
        .trim()
        .ifBlank { "GPU" }
}

private fun getTempColor(tempC: Float, isPassive: Boolean): Color {
    return when {
        tempC > 75f -> PureRed
        tempC > 70f -> WarmAmber
        isPassive -> TextPassiveHigh
        else -> PureWhite
    }
}

private fun getUsageColor(usagePct: Float, isPassive: Boolean): Color {
    return when {
        usagePct > 98f -> PureRed
        usagePct > 95f -> WarmAmber
        isPassive -> TextPassiveHigh
        else -> PureWhite
    }
}

private fun getMemoryPercentColor(percent: Float, isPassive: Boolean): Color {
    return when {
        percent > 92f -> PureRed
        percent > 85f -> WarmAmber
        isPassive -> TextPassiveHigh
        else -> PureWhite
    }
}

@Composable
private fun WolPowerScreen(
    hostName: String,
    hasMac: Boolean,
    wolRemainingSec: Int,
    wolMessage: String?,
    isPassive: Boolean,
    accentColor: Color,
    fontFamily: FontFamily,
    onTriggerWol: () -> Unit
) {
    val isWaking = wolRemainingSec > 0
    val buttonSize = if (isPassive) 92.dp else 112.dp
    val titleColor = if (isPassive) TextPassiveDim else TextActiveDim
    val statusColor = if (isPassive) TextPassiveHigh else TextActiveHigh

    val infiniteTransition = rememberInfiniteTransition(label = "WolSpinner")
    val spinAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "WolSpinAngle"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = hostName.uppercase(),
            color = titleColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = fontFamily,
            letterSpacing = 2.sp
        )

        Spacer(modifier = Modifier.height(18.dp))

        Box(
            modifier = Modifier
                .size(buttonSize)
                .clip(CircleShape)
                .background(if (isPassive) Color(0xFF070707) else PulseSurface)
                .border(
                    width = 1.dp,
                    color = if (isWaking) accentColor.copy(alpha = 0.45f)
                    else if (isPassive) Color(0xFF1A1A1A)
                    else Color(0x33FFFFFF),
                    shape = CircleShape
                )
                .clickable(enabled = !isWaking && hasMac) { onTriggerWol() },
            contentAlignment = Alignment.Center
        ) {
            if (isWaking) {
                Canvas(modifier = Modifier.fillMaxSize().padding(4.dp)) {
                    val stroke = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
                    drawArc(
                        color = accentColor.copy(alpha = 0.25f),
                        startAngle = -90f,
                        sweepAngle = 360f * (wolRemainingSec / 60f),
                        useCenter = false,
                        style = stroke
                    )
                    drawArc(
                        color = if (isPassive) TextPassiveHigh else accentColor,
                        startAngle = spinAngle,
                        sweepAngle = 90f,
                        useCenter = false,
                        style = stroke
                    )
                }
            }

            Icon(
                imageVector = Icons.Default.PowerSettingsNew,
                contentDescription = "Wake $hostName",
                tint = when {
                    isWaking -> if (isPassive) TextPassiveHigh else accentColor
                    !hasMac -> titleColor
                    isPassive -> TextPassiveHigh
                    else -> PureWhite
                },
                modifier = Modifier.size(if (isPassive) 36.dp else 44.dp)
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        val statusText = when {
            isWaking -> "WAKING... ${wolRemainingSec}s"
            !wolMessage.isNullOrBlank() -> wolMessage.uppercase()
            hasMac -> "OFFLINE · TAP TO WAKE"
            else -> "OFFLINE · SET MAC IN SETTINGS"
        }

        Text(
            text = statusText,
            color = if (isWaking) statusColor else titleColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace,
            letterSpacing = 1.sp
        )
    }
}

@Composable
private fun CompactFrametimeGraph(
    history: List<Float>,
    accentColor: Color,
    isPassive: Boolean,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        if (history.isEmpty()) return@Canvas
        val w = size.width
        val h = size.height

        val samples = history.takeLast(60)
        if (samples.size < 2) return@Canvas

        val maxVal = (samples.maxOrNull() ?: 33.3f).coerceAtLeast(16.6f) * 1.3f
        val stepX = w / (samples.size - 1)

        val path = Path()
        samples.forEachIndexed { i, ft ->
            val x = i * stepX
            val clamped = ft.coerceIn(0f, maxVal)
            val y = h - (clamped / maxVal) * h
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }

        drawPath(
            path = path,
            color = if (isPassive) Color(0xFF3A3A3A) else accentColor.copy(alpha = 0.85f),
            style = Stroke(
                width = 1.5.dp.toPx(),
                cap = StrokeCap.Round,
                join = StrokeJoin.Round
            )
        )
    }
}
