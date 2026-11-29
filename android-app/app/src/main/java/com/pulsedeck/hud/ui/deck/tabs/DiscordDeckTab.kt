package com.pulsedeck.hud.ui.deck.tabs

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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pulsedeck.hud.data.model.DiscordData
import com.pulsedeck.hud.engine.OledMode
import com.pulsedeck.hud.ui.theme.DefaultPulseAccent
import com.pulsedeck.hud.ui.theme.PulseAccentGreen
import com.pulsedeck.hud.ui.theme.PulseSurface
import com.pulsedeck.hud.ui.theme.PulseSurfaceLight
import com.pulsedeck.hud.ui.theme.TextActiveDim
import com.pulsedeck.hud.ui.theme.TextActiveHigh
import com.pulsedeck.hud.ui.theme.TextPassiveDim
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

    if (isPassive) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = if (discord.inVoice) discord.channelName.ifBlank { "VOICE ACTIVE" } else "DISCORD STANDBY",
                color = TextPassiveHigh,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = fontFamily
            )
            Spacer(modifier = Modifier.height(6.dp))
            val statusLine = buildList {
                if (discord.selfMute) add("MUTED")
                if (discord.selfDeaf) add("DEAFENED")
                if (discord.videoEnabled) add("CAM ON")
                if (discord.streaming) add("LIVE")
            }.joinToString(" · ").ifBlank { if (discord.inVoice) "CONNECTED" else "NOT IN VOICE" }
            Text(
                text = statusLine,
                color = TextPassiveDim,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                letterSpacing = 1.sp
            )
        }
        return
    }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp, vertical = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(0.46f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.Center
        ) {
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

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                DiscordControlTile(
                    label = if (discord.selfMute) "Muted" else "Mic",
                    icon = if (discord.selfMute) Icons.Default.MicOff else Icons.Default.Mic,
                    active = discord.selfMute,
                    activeColor = DiscordDangerRed,
                    modifier = Modifier.weight(1f),
                    onClick = { onDiscordCommand("toggle_mute", null, null) }
                )
                DiscordControlTile(
                    label = if (discord.selfDeaf) "Deafened" else "Audio",
                    icon = if (discord.selfDeaf) Icons.Default.HeadsetOff else Icons.Default.Headset,
                    active = discord.selfDeaf,
                    activeColor = DiscordDangerRed,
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
                    modifier = Modifier.weight(1f),
                    onClick = { onDiscordCommand("toggle_video", null, null) }
                )
                DiscordControlTile(
                    label = if (discord.streaming) "Stop Stream" else "Share",
                    icon = if (discord.streaming) Icons.Default.StopScreenShare else Icons.Default.ScreenShare,
                    active = discord.streaming,
                    activeColor = accentColor,
                    modifier = Modifier.weight(1f),
                    onClick = { onDiscordCommand("toggle_stream", null, null) }
                )
            }

            if (discord.inVoice) {
                Spacer(modifier = Modifier.height(10.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(42.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(DiscordDangerRed.copy(alpha = 0.18f))
                        .border(1.dp, DiscordDangerRed.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                        .clickable { onDiscordCommand("disconnect", null, null) },
                    contentAlignment = Alignment.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.CallEnd,
                            contentDescription = "Disconnect",
                            tint = DiscordDangerRed,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Disconnect",
                            color = DiscordDangerRed,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .weight(0.54f)
                .fillMaxHeight()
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
                                .clickable {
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

@Composable
private fun DiscordControlTile(
    label: String,
    icon: ImageVector,
    active: Boolean,
    activeColor: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val bgColor = if (active) activeColor.copy(alpha = 0.22f) else PulseSurfaceLight
    val borderColor = if (active) activeColor.copy(alpha = 0.65f) else Color(0x22FFFFFF)
    val contentTint = if (active) activeColor else TextActiveHigh

    Row(
        modifier = modifier
            .height(54.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(bgColor)
            .border(1.dp, borderColor, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = contentTint,
            modifier = Modifier.size(20.dp)
        )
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
