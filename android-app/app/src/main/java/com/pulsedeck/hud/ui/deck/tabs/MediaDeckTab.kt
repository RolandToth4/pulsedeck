package com.pulsedeck.hud.ui.deck.tabs

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pulsedeck.hud.data.model.MediaData
import com.pulsedeck.hud.engine.OledMode
import com.pulsedeck.hud.ui.components.WavyProgressBar
import com.pulsedeck.hud.ui.theme.DefaultPulseAccent
import com.pulsedeck.hud.ui.theme.PulsePill
import com.pulsedeck.hud.ui.theme.PulseSurfaceLight
import com.pulsedeck.hud.ui.theme.TextActiveDim
import com.pulsedeck.hud.ui.theme.TextActiveHigh
import com.pulsedeck.hud.ui.theme.TextPassiveDim
import com.pulsedeck.hud.ui.theme.TextPassiveHigh

@Composable
fun MediaDeckTab(
    media: MediaData,
    albumArtBase64: String?,
    oledMode: OledMode = OledMode.ACTIVE,
    accentColor: Color = DefaultPulseAccent,
    onTransportCommand: (String, Any?) -> Unit
) {
    val isPassive = oledMode == OledMode.PASSIVE
    val isPlaying = media.status.equals("Playing", ignoreCase = true)

    val albumArtBitmap = remember(albumArtBase64) {
        if (!albumArtBase64.isNullOrEmpty()) {
            try {
                val bytes = Base64.decode(albumArtBase64, Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            } catch (_: Exception) {
                null
            }
        } else {
            null
        }
    }

    val currentPosMs = media.positionMs
    val durationMs = media.durationMs.coerceAtLeast(1L)
    val progressFraction = (currentPosMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)

    val artSize by animateDpAsState(
        targetValue = if (isPassive) 150.dp else 200.dp,
        animationSpec = tween(durationMillis = 1000, easing = FastOutSlowInEasing),
        label = "AlbumArtSize"
    )

    Row(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(28.dp)
    ) {
        Box(
            modifier = Modifier
                .size(artSize)
                .shadow(
                    elevation = if (isPassive) 0.dp else 16.dp,
                    shape = RoundedCornerShape(20.dp),
                    clip = false
                )
                .clip(RoundedCornerShape(20.dp))
                .background(if (isPassive) Color(0xFF0A0A0A) else Color(0xFF141416))
                .border(
                    width = 1.dp,
                    color = if (isPassive) Color(0xFF161616) else Color(0x33FFFFFF),
                    shape = RoundedCornerShape(20.dp)
                ),
            contentAlignment = Alignment.Center
        ) {
            if (albumArtBitmap != null) {
                Image(
                    bitmap = albumArtBitmap,
                    contentDescription = "Cover",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Text(
                    text = "NO COVER",
                    color = if (isPassive) TextPassiveDim else TextActiveDim,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.Start
        ) {
            Text(
                text = if (media.title.isNotEmpty()) media.title else "Standby",
                color = if (isPassive) TextPassiveHigh else TextActiveHigh,
                fontSize = if (isPassive) 22.sp else 25.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = if (media.artist.isNotEmpty()) {
                    if (media.album.isNotEmpty()) "${media.artist} — ${media.album}" else media.artist
                } else {
                    if (media.source.isNotEmpty()) media.source else "Ready"
                },
                color = if (isPassive) TextPassiveDim else TextActiveDim,
                fontSize = if (isPassive) 13.sp else 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            AnimatedVisibility(
                visible = !isPassive,
                enter = fadeIn(tween(600)) + expandVertically(tween(600)),
                exit = fadeOut(tween(600)) + shrinkVertically(tween(600))
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Spacer(modifier = Modifier.height(16.dp))

                    WavyProgressBar(
                        progress = progressFraction,
                        isPlaying = isPlaying,
                        oledMode = oledMode,
                        accentColor = accentColor,
                        onSeek = { frac ->
                            val targetMs = (frac * durationMs).toLong()
                            onTransportCommand("seek", targetMs)
                        }
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = formatRealSeconds(currentPosMs),
                            color = TextActiveDim,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = formatRealSeconds(durationMs),
                            color = TextActiveDim,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = { onTransportCommand("prev", null) },
                            modifier = Modifier
                                .size(56.dp)
                                .clip(CircleShape)
                                .background(PulseSurfaceLight)
                        ) {
                            Icon(
                                imageVector = Icons.Default.SkipPrevious,
                                contentDescription = "Previous",
                                tint = TextActiveHigh,
                                modifier = Modifier.size(28.dp)
                            )
                        }

                        Spacer(modifier = Modifier.width(24.dp))

                        IconButton(
                            onClick = { onTransportCommand("play_pause", null) },
                            modifier = Modifier
                                .size(56.dp)
                                .clip(CircleShape)
                                .background(PulsePill)
                        ) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (isPlaying) "Pause" else "Play",
                                tint = Color.Black,
                                modifier = Modifier.size(30.dp)
                            )
                        }

                        Spacer(modifier = Modifier.width(24.dp))

                        IconButton(
                            onClick = { onTransportCommand("next", null) },
                            modifier = Modifier
                                .size(56.dp)
                                .clip(CircleShape)
                                .background(PulseSurfaceLight)
                        ) {
                            Icon(
                                imageVector = Icons.Default.SkipNext,
                                contentDescription = "Next",
                                tint = TextActiveHigh,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun formatRealSeconds(ms: Long): String {
    val totalSec = (ms / 1000).coerceAtLeast(0)
    val minutes = totalSec / 60
    val seconds = totalSec % 60
    return String.format("%d:%02d", minutes, seconds)
}
