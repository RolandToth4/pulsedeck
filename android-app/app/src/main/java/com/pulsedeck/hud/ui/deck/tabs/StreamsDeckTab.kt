package com.pulsedeck.hud.ui.deck.tabs

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.StopScreenShare
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pulsedeck.hud.data.model.DiscordStream
import com.pulsedeck.hud.engine.OledMode
import com.pulsedeck.hud.ui.theme.DefaultPulseAccent
import com.pulsedeck.hud.ui.theme.PulseSurfaceLight
import com.pulsedeck.hud.ui.theme.TextActiveDim
import com.pulsedeck.hud.ui.theme.TextActiveHigh
import com.pulsedeck.hud.ui.theme.TextPassiveDim
import com.pulsedeck.hud.ui.theme.TextPassiveHigh
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.withContext

private val StreamDangerRed = Color(0xFFED4245)

@Composable
fun StreamsDeckTab(
    streams: List<DiscordStream>,
    watchingStreamKey: String?,
    streamFrameFlow: StateFlow<ByteArray?>?,
    oledMode: OledMode = OledMode.ACTIVE,
    accentColor: Color = DefaultPulseAccent,
    fontFamily: FontFamily = FontFamily.SansSerif,
    onStartWatching: (DiscordStream) -> Unit,
    onStopWatching: () -> Unit
) {
    val isPassive = oledMode == OledMode.PASSIVE
    val sortedStreams = remember(streams) {
        streams.sortedBy { it.ownerName.lowercase() }
    }

    if (watchingStreamKey != null) {
        val activeStreamName = sortedStreams
            .firstOrNull { it.streamKey == watchingStreamKey }
            ?.ownerName
            ?: "User"

        var currentBitmap by remember(watchingStreamKey) { mutableStateOf<ImageBitmap?>(null) }
        var showStopOverlay by remember(watchingStreamKey) { mutableStateOf(false) }

        LaunchedEffect(watchingStreamKey, streamFrameFlow) {
            streamFrameFlow
                ?.filterNotNull()
                ?.conflate()
                ?.collect { bytes ->
                    if (bytes.isNotEmpty()) {
                        val decoded = withContext(Dispatchers.Default) {
                            try {
                                val opts = BitmapFactory.Options().apply {
                                    inPreferredConfig = Bitmap.Config.RGB_565
                                }
                                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.asImageBitmap()
                            } catch (_: Exception) {
                                null
                            }
                        }
                        if (decoded != null) {
                            currentBitmap = decoded
                        }
                    }
                }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .pointerInput(watchingStreamKey) {
                    detectTapGestures(onTap = {
                        showStopOverlay = !showStopOverlay
                    })
                },
            contentAlignment = Alignment.Center
        ) {
            val bmp = currentBitmap
            if (bmp != null) {
                Image(
                    bitmap = bmp,
                    contentDescription = "$activeStreamName's Stream",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .then(if (showStopOverlay) Modifier.blur(14.dp) else Modifier)
                )
            } else {
                Text(
                    text = "Connecting to $activeStreamName's stream...",
                    color = TextActiveDim,
                    fontSize = 13.sp,
                    fontFamily = fontFamily
                )
            }

            AnimatedVisibility(
                visible = showStopOverlay,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xA6000000))
                        .pointerInput(Unit) {
                            detectTapGestures(onTap = { showStopOverlay = false })
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(24.dp))
                            .background(StreamDangerRed)
                            .clickable {
                                showStopOverlay = false
                                onStopWatching()
                            }
                            .padding(horizontal = 24.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.StopScreenShare,
                            contentDescription = "Stop Watching",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "Stop Watching",
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = fontFamily
                        )
                    }
                }
            }
        }
        return
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp, vertical = 20.dp),
        contentAlignment = Alignment.Center
    ) {
        if (sortedStreams.isEmpty()) {
            Text(
                text = "No active streams",
                color = if (isPassive) TextPassiveDim else TextActiveDim,
                fontSize = 13.sp,
                fontFamily = fontFamily
            )
        } else {
            Column(
                modifier = Modifier
                    .widthIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                sortedStreams.forEach { stream ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (isPassive) Color(0xFF0A0A0A) else PulseSurfaceLight)
                            .border(
                                width = 1.dp,
                                color = if (isPassive) Color(0xFF1F1F24) else accentColor.copy(alpha = 0.45f),
                                shape = RoundedCornerShape(16.dp)
                            )
                            .clickable { onStartWatching(stream) }
                            .padding(horizontal = 18.dp, vertical = 15.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.LiveTv,
                            contentDescription = null,
                            tint = if (isPassive) TextPassiveHigh else accentColor,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = "Watch ${stream.ownerName}'s Stream",
                            color = if (isPassive) TextPassiveHigh else TextActiveHigh,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = fontFamily,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

