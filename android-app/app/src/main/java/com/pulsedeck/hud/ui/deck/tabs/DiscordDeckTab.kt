package com.pulsedeck.hud.ui.deck.tabs

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Headset
import androidx.compose.material.icons.filled.HeadsetOff
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.ScreenShare
import androidx.compose.material.icons.filled.StopScreenShare
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import com.pulsedeck.hud.data.model.DiscordData
import com.pulsedeck.hud.engine.OledMode
import com.pulsedeck.hud.ui.theme.DefaultPulseAccent
import com.pulsedeck.hud.ui.theme.PulseAccentGreen
import com.pulsedeck.hud.ui.theme.PulseSurface
import com.pulsedeck.hud.ui.theme.PulseSurfaceLight
import com.pulsedeck.hud.ui.theme.TextActiveDim
import com.pulsedeck.hud.ui.theme.TextActiveHigh
import com.pulsedeck.hud.ui.theme.TextPassiveHigh

private val DiscordDangerRed = Color(0xFFED4245)

@Composable
fun DiscordDeckTab(
    discord: DiscordData,
    oledMode: OledMode = OledMode.ACTIVE,
    accentColor: Color = DefaultPulseAccent,
    fontFamily: FontFamily = FontFamily.SansSerif,
    onDiscordCommand: (command: String, soundId: String?, guildId: String?) -> Unit
) {
    val isPassive = oledMode == OledMode.PASSIVE
    val passiveProgress by animateFloatAsState(
        targetValue = if (isPassive) 1f else 0f,
        animationSpec = tween(durationMillis = 650, easing = FastOutSlowInEasing),
        label = "DiscordPassiveProgress"
    )

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp, vertical = 18.dp)
    ) {
        val totalWidth = maxWidth
        val gap = 24.dp
        val leftActiveWidth = ((totalWidth - gap) * 0.46f).coerceAtLeast(180.dp)
        val rightActiveWidth = ((totalWidth - gap) * 0.54f).coerceAtLeast(180.dp)
        val passiveWidth = (totalWidth * 0.30f).coerceIn(168.dp, 216.dp)

        val panelWidth = lerp(leftActiveWidth, passiveWidth, passiveProgress)
        val targetCenterX = ((totalWidth - passiveWidth) / 2f).coerceAtLeast(0.dp)
        val panelOffsetX = lerp(0.dp, targetCenterX, passiveProgress)

        Column(
            modifier = Modifier
                .width(panelWidth)
                .fillMaxHeight()
                .offset(x = panelOffsetX),
            verticalArrangement = Arrangement.Center
        ) {
            AnimatedVisibility(
                visible = !isPassive,
                enter = fadeIn(tween(400)) + expandVertically(tween(450)),
                exit = fadeOut(tween(250)) + shrinkVertically(tween(450))
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = if (discord.inVoice) discord.guildName.ifBlank { "DISCORD VOICE" }.uppercase() else "DISCORD",
                        color = TextActiveDim,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        letterSpacing = 1.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (discord.inVoice) discord.channelName.ifBlank { "Voice Connected" } else "Not in Voice",
                        color = TextActiveHigh,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = fontFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                DiscordControlTile(
                    label = if (discord.selfMute) "Muted" else "Mic",
                    icon = if (discord.selfMute) Icons.Default.MicOff else Icons.Default.Mic,
                    active = discord.selfMute,
                    activeColor = DiscordDangerRed,
                    isPassive = isPassive,
                    modifier = Modifier.weight(1f),
                    onClick = { onDiscordCommand("toggle_mute", null, null) }
                )
                DiscordControlTile(
                    label = if (discord.selfDeaf) "Deafened" else "Audio",
                    icon = if (discord.selfDeaf) Icons.Default.HeadsetOff else Icons.Default.Headset,
                    active = discord.selfDeaf,
                    activeColor = DiscordDangerRed,
                    isPassive = isPassive,
                    modifier = Modifier.weight(1f),
                    onClick = { onDiscordCommand("toggle_deaf", null, null) }
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                DiscordControlTile(
                    label = if (discord.videoEnabled) "Cam On" else "Camera",
                    icon = if (discord.videoEnabled) Icons.Default.Videocam else Icons.Default.VideocamOff,
                    active = discord.videoEnabled,
                    activeColor = PulseAccentGreen,
                    isPassive = isPassive,
                    modifier = Modifier.weight(1f),
                    onClick = { onDiscordCommand("toggle_video", null, null) }
                )
                DiscordControlTile(
                    label = if (discord.streaming) "Stop Stream" else "Share",
                    icon = if (discord.streaming) Icons.Default.StopScreenShare else Icons.Default.ScreenShare,
                    active = discord.streaming,
                    activeColor = accentColor,
                    isPassive = isPassive,
                    modifier = Modifier.weight(1f),
                    onClick = { onDiscordCommand("toggle_stream", null, null) }
                )
            }

            if (discord.inVoice) {
                Spacer(modifier = Modifier.height(10.dp))

                val disconnectBg by animateColorAsState(
                    targetValue = if (isPassive) DiscordDangerRed.copy(alpha = 0.10f) else DiscordDangerRed.copy(alpha = 0.18f),
                    animationSpec = tween(durationMillis = 500),
                    label = "DisconnectBg"
                )
                val disconnectBorder by animateColorAsState(
                    targetValue = if (isPassive) DiscordDangerRed.copy(alpha = 0.35f) else DiscordDangerRed.copy(alpha = 0.50f),
                    animationSpec = tween(durationMillis = 500),
                    label = "DisconnectBorder"
                )
                val disconnectTint by animateColorAsState(
                    targetValue = if (isPassive) DiscordDangerRed.copy(alpha = 0.85f) else DiscordDangerRed,
                    animationSpec = tween(durationMillis = 500),
                    label = "DisconnectTint"
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(42.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(disconnectBg)
                        .border(1.dp, disconnectBorder, RoundedCornerShape(14.dp))
                        .clickable { onDiscordCommand("disconnect", null, null) },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.CallEnd,
                        contentDescription = "Disconnect",
                        tint = disconnectTint,
                        modifier = Modifier.size(18.dp)
                    )
                    AnimatedVisibility(
                        visible = !isPassive,
                        enter = fadeIn(tween(350)) + expandHorizontally(tween(450)),
                        exit = fadeOut(tween(220)) + shrinkHorizontally(tween(450))
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Disconnect",
                                color = disconnectTint,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        if (passiveProgress < 0.98f) {
            val soundboardAlpha = (1f - passiveProgress * 1.6f).coerceIn(0f, 1f)
            Column(
                modifier = Modifier
                    .width(rightActiveWidth)
                    .fillMaxHeight()
                    .offset(x = leftActiveWidth + gap + (24.dp * passiveProgress))
                    .graphicsLayer { alpha = soundboardAlpha }
                    .clip(RoundedCornerShape(18.dp))
                    .background(PulseSurface)
                    .padding(14.dp)
            ) {
                Text(
                    text = "SOUNDBOARD",
                    color = TextActiveDim,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    letterSpacing = 1.sp
                )
                Spacer(modifier = Modifier.height(10.dp))

                if (!discord.inVoice) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = "Join a voice channel to use soundboard",
                            color = TextActiveDim,
                            fontSize = 12.sp
                        )
                    }
                } else if (discord.soundboard.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = "No soundboard clips available",
                            color = TextActiveDim,
                            fontSize = 12.sp
                        )
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(discord.soundboard, key = { it.id }) { sound ->
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(PulseSurfaceLight)
                                    .clickable(enabled = !isPassive) {
                                        onDiscordCommand("play_sound", sound.id, sound.guildId)
                                    }
                                    .padding(horizontal = 10.dp, vertical = 12.dp),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                val label = if (sound.emoji.isNotBlank()) {
                                    "${sound.emoji} ${sound.name}"
                                } else {
                                    sound.name
                                }
                                Text(
                                    text = label,
                                    color = TextActiveHigh,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiscordControlTile(
    label: String,
    icon: ImageVector,
    active: Boolean,
    activeColor: Color,
    isPassive: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val targetBg = when {
        isPassive && active -> activeColor.copy(alpha = 0.14f)
        isPassive -> Color(0xFF0A0A0A)
        active -> activeColor.copy(alpha = 0.22f)
        else -> PulseSurfaceLight
    }
    val targetBorder = when {
        isPassive && active -> activeColor.copy(alpha = 0.45f)
        isPassive -> Color(0xFF1F1F24)
        active -> activeColor.copy(alpha = 0.65f)
        else -> Color(0x22FFFFFF)
    }
    val targetTint = when {
        isPassive && active -> activeColor.copy(alpha = 0.85f)
        isPassive -> TextPassiveHigh
        active -> activeColor
        else -> TextActiveHigh
    }

    val bgColor by animateColorAsState(
        targetValue = targetBg,
        animationSpec = tween(durationMillis = 500),
        label = "TileBg"
    )
    val borderColor by animateColorAsState(
        targetValue = targetBorder,
        animationSpec = tween(durationMillis = 500),
        label = "TileBorder"
    )
    val contentTint by animateColorAsState(
        targetValue = targetTint,
        animationSpec = tween(durationMillis = 500),
        label = "TileTint"
    )

    Row(
        modifier = modifier
            .height(54.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(bgColor)
            .border(1.dp, borderColor, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = contentTint,
            modifier = Modifier.size(20.dp)
        )
        AnimatedVisibility(
            visible = !isPassive,
            enter = fadeIn(tween(350)) + expandHorizontally(tween(450)),
            exit = fadeOut(tween(220)) + shrinkHorizontally(tween(450))
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = label,
                    color = contentTint,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
