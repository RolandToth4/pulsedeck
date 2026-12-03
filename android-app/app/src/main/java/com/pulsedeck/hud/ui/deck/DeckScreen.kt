package com.pulsedeck.hud.ui.deck

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pulsedeck.hud.data.model.DiscordData
import com.pulsedeck.hud.data.model.HostProfile
import com.pulsedeck.hud.data.model.MediaData
import com.pulsedeck.hud.data.model.PcTelemetry
import com.pulsedeck.hud.data.model.PingMetrics
import com.pulsedeck.hud.data.network.HostRuntimeState
import com.pulsedeck.hud.engine.OledMode
import com.pulsedeck.hud.engine.OledPreservationEngine
import com.pulsedeck.hud.engine.bottomEdgeBurnInDrift
import com.pulsedeck.hud.engine.burnInDrift
import com.pulsedeck.hud.engine.topEdgeBurnInDrift
import com.pulsedeck.hud.ui.components.AmbientGlowBackground
import com.pulsedeck.hud.ui.components.OsBadgeIcon
import com.pulsedeck.hud.ui.deck.tabs.ChronometerTab
import com.pulsedeck.hud.ui.deck.tabs.DiscordDeckTab
import com.pulsedeck.hud.ui.deck.tabs.MediaDeckTab
import com.pulsedeck.hud.ui.deck.tabs.PcTelemetryTab
import com.pulsedeck.hud.ui.deck.tabs.StreamsDeckTab
import com.pulsedeck.hud.ui.theme.DefaultPulseAccent
import com.pulsedeck.hud.ui.theme.TextActiveDim
import com.pulsedeck.hud.ui.theme.TextActiveHigh
import com.pulsedeck.hud.ui.theme.TextPassiveDim
import com.pulsedeck.hud.ui.theme.TextPassiveHigh
import com.pulsedeck.hud.util.WakeOnLan
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

sealed interface DeckPage {
    val key: String

    data object Clock : DeckPage {
        override val key: String = "clock"
    }

    data class PcTelemetryPage(val hostId: String) : DeckPage {
        override val key: String = "pc_telemetry_$hostId"
    }

    data class PcMedia(val hostId: String) : DeckPage {
        override val key: String = "pc_media_$hostId"
    }

    data class PcDiscord(val hostId: String) : DeckPage {
        override val key: String = "pc_discord_$hostId"
    }

    data class PcStreams(val hostId: String) : DeckPage {
        override val key: String = "pc_streams_$hostId"
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DeckScreen(
    hostProfiles: List<HostProfile>,
    hostStates: Map<String, HostRuntimeState>,
    oledEngine: OledPreservationEngine,
    accentColor: Color = DefaultPulseAccent,
    fontFamily: FontFamily = FontFamily.SansSerif,
    clockStyle: String = "digital",
    showTopBarClock: Boolean = true,
    showTopBarDate: Boolean = true,
    showPassiveMediaPill: Boolean = true,
    floaterScale: Float = 1.0f,
    getStreamFrameFlow: (hostId: String) -> StateFlow<ByteArray?>? = { null },
    onOpenGateway: () -> Unit,
    onMediaCommand: (hostId: String, command: String, value: Any?) -> Unit,
    onDiscordCommand: (hostId: String, command: String, soundId: String?, guildId: String?, streamKey: String?) -> Unit,
    onTriggerWol: (hostId: String) -> Unit
) {
    val oledMode by oledEngine.mode.collectAsState()
    val isPassive = oledMode == OledMode.PASSIVE
    val ambientColor by oledEngine.ambientColor.collectAsState()

    val mediaFlags = hostProfiles.map { profile ->
        profile.id to hasActiveMedia(hostStates[profile.id])
    }
    val discordFlags = hostProfiles.map { profile ->
        profile.id to (hostStates[profile.id]?.isConnected == true &&
            hostStates[profile.id]?.telemetry?.discord?.connected == true)
    }
    val streamFlags = hostProfiles.map { profile ->
        profile.id to hasActiveStreams(hostStates[profile.id])
    }

    val pages = remember(hostProfiles, mediaFlags, discordFlags, streamFlags) {
        buildList {
            add(DeckPage.Clock)
            for (profile in hostProfiles) {
                val state = hostStates[profile.id]
                add(DeckPage.PcTelemetryPage(profile.id))
                if (hasActiveMedia(state)) {
                    add(DeckPage.PcMedia(profile.id))
                }
                if (state?.isConnected == true && state.telemetry.discord.connected) {
                    add(DeckPage.PcDiscord(profile.id))
                    if (hasActiveStreams(state)) {
                        add(DeckPage.PcStreams(profile.id))
                    }
                }
            }
        }
    }

    val pagerState = rememberPagerState(initialPage = 0, pageCount = { pages.size })
    val coroutineScope = rememberCoroutineScope()

    var trackedPage by remember { mutableStateOf<DeckPage>(DeckPage.Clock) }

    LaunchedEffect(pagerState.currentPage, pages) {
        pages.getOrNull(pagerState.currentPage)?.let { current ->
            trackedPage = current
        }
    }

    LaunchedEffect(pages) {
        val exactIdx = pages.indexOf(trackedPage)
        if (exactIdx >= 0 && exactIdx != pagerState.currentPage) {
            pagerState.scrollToPage(exactIdx)
        } else if (exactIdx < 0) {
            val hostId = when (val p = trackedPage) {
                is DeckPage.PcMedia -> p.hostId
                is DeckPage.PcDiscord -> p.hostId
                is DeckPage.PcStreams -> p.hostId
                else -> null
            }
            if (hostId != null) {
                val fallbackPage = if (trackedPage is DeckPage.PcStreams && pages.contains(DeckPage.PcDiscord(hostId))) {
                    DeckPage.PcDiscord(hostId)
                } else {
                    DeckPage.PcTelemetryPage(hostId)
                }
                val fallbackIdx = pages.indexOf(fallbackPage).coerceAtLeast(0)
                pagerState.scrollToPage(fallbackIdx)
            }
        }
    }

    val currentPageObj = pages.getOrNull(pagerState.currentPage) ?: DeckPage.Clock
    val expandedHostId: String? = when (currentPageObj) {
        is DeckPage.PcTelemetryPage -> currentPageObj.hostId
        is DeckPage.PcMedia -> currentPageObj.hostId
        is DeckPage.PcDiscord -> currentPageObj.hostId
        is DeckPage.PcStreams -> currentPageObj.hostId
        DeckPage.Clock -> null
    }

    val focusedOrPlayingState: HostRuntimeState? = remember(expandedHostId, hostProfiles, hostStates) {
        if (expandedHostId != null) {
            hostStates[expandedHostId]
        } else {
            hostProfiles.asSequence()
                .mapNotNull { hostStates[it.id] }
                .firstOrNull { it.isConnected && it.telemetry.media.status.equals("Playing", ignoreCase = true) }
                ?: hostProfiles.asSequence()
                    .mapNotNull { hostStates[it.id] }
                    .firstOrNull { it.isConnected }
        }
    }

    val activeAlbumArt = focusedOrPlayingState?.albumArtBase64
    val isMediaPlaying = focusedOrPlayingState?.let {
        it.isConnected && it.telemetry.media.status.equals("Playing", ignoreCase = true)
    } ?: false

    LaunchedEffect(activeAlbumArt) {
        oledEngine.updateAlbumArt(activeAlbumArt)
    }

    val primaryHostLatency = focusedOrPlayingState?.latencyMs
        ?: hostProfiles.firstOrNull()?.let { hostStates[it.id]?.latencyMs }
        ?: -1L

    val pingMetrics = remember(primaryHostLatency) {
        PingMetrics(pcLatencyMs = primaryHostLatency)
    }

    var nowDate by remember { mutableStateOf(Date()) }
    LaunchedEffect(showTopBarClock, showTopBarDate) {
        if (showTopBarClock || showTopBarDate) {
            while (true) {
                nowDate = Date()
                delay(1000L)
            }
        }
    }

    val isOffClock = currentPageObj !is DeckPage.Clock
    val showMiniClock = isOffClock && (showTopBarClock || showTopBarDate)
    val miniTimeText = if (showTopBarClock) {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(nowDate)
    } else {
        null
    }
    val miniDateText = if (showTopBarDate) {
        SimpleDateFormat("EEE, MMM d", Locale.getDefault()).format(nowDate)
    } else {
        null
    }

    val playingMediaHostPair: Pair<String, HostRuntimeState>? = remember(expandedHostId, hostProfiles, hostStates) {
        val focused = expandedHostId?.let { id ->
            val st = hostStates[id]
            if (isHostActivelyPlaying(st) && st != null) id to st else null
        }
        focused ?: hostProfiles.firstNotNullOfOrNull { profile ->
            val st = hostStates[profile.id]
            if (isHostActivelyPlaying(st) && st != null) profile.id to st else null
        }
    }

    var lastPlayingMediaPair by remember { mutableStateOf<Pair<String, HostRuntimeState>?>(null) }
    LaunchedEffect(playingMediaHostPair) {
        if (playingMediaHostPair != null) {
            lastPlayingMediaPair = playingMediaHostPair
        }
    }

    var watchingStream by remember { mutableStateOf<Pair<String, String>?>(null) }

    fun stopActiveStream() {
        val active = watchingStream ?: return
        watchingStream = null
        oledEngine.setPassiveModeLocked(false)
        onDiscordCommand(active.first, "stop_watch_stream", null, null, active.second)
    }

    LaunchedEffect(currentPageObj, pages, hostStates) {
        val active = watchingStream ?: return@LaunchedEffect
        val (watchHostId, watchKey) = active
        val hostState = hostStates[watchHostId]
        val stillAvailable = hostState?.isConnected == true &&
            hostState.telemetry.discord.activeStreams.any { it.streamKey == watchKey }
        if (currentPageObj != DeckPage.PcStreams(watchHostId) || !stillAvailable) {
            stopActiveStream()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            stopActiveStream()
        }
    }

    val isWatchingFullscreen = watchingStream != null &&
        currentPageObj == DeckPage.PcStreams(watchingStream!!.first)

    val showMediaPill = showPassiveMediaPill &&
        isPassive &&
        !isWatchingFullscreen &&
        currentPageObj !is DeckPage.PcMedia &&
        playingMediaHostPair != null

    fun scrollToPage(target: DeckPage) {
        val idx = pages.indexOf(target)
        if (idx >= 0) {
            oledEngine.onUserInteraction()
            coroutineScope.launch {
                pagerState.animateScrollToPage(idx)
            }
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures(onTap = {
                    oledEngine.onUserInteraction()
                })
            }
    ) {
        val screenWidthPx = constraints.maxWidth
        val screenHeightPx = constraints.maxHeight

        LaunchedEffect(screenWidthPx, screenHeightPx) {
            oledEngine.setDynamicBounds(screenWidthPx, screenHeightPx)
        }

        AmbientGlowBackground(
            oledMode = oledMode,
            albumArtColor = ambientColor,
            isMediaPlaying = isMediaPlaying,
            fallbackAccent = accentColor
        )

        Box(
            modifier = if (isWatchingFullscreen) {
                Modifier.fillMaxSize()
            } else {
                Modifier
                    .fillMaxSize()
                    .burnInDrift(oledEngine)
            }
        ) {
            HorizontalPager(
                state = pagerState,
                key = { idx -> pages.getOrNull(idx)?.key ?: "page_$idx" },
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (isWatchingFullscreen) Modifier
                        else Modifier.padding(top = 24.dp, bottom = 8.dp)
                    )
            ) { pageIndex ->
                when (val page = pages.getOrNull(pageIndex) ?: DeckPage.Clock) {
                    DeckPage.Clock -> ChronometerTab(
                        pingMetrics = pingMetrics,
                        clockStyle = clockStyle,
                        fontFamily = fontFamily,
                        accentColor = accentColor,
                        oledMode = oledMode
                    )

                    is DeckPage.PcTelemetryPage -> {
                        val profile = hostProfiles.firstOrNull { it.id == page.hostId }
                            ?: HostProfile(id = page.hostId)
                        val state = hostStates[page.hostId]
                        PcTelemetryTab(
                            telemetry = state?.telemetry ?: PcTelemetry(),
                            hostName = profile.name,
                            isConnected = state?.isConnected == true,
                            hasMac = WakeOnLan.isValidMac(profile.mac),
                            wolRemainingSec = state?.wolRemainingSec ?: 0,
                            wolMessage = state?.wolMessage,
                            onTriggerWol = {
                                oledEngine.onUserInteraction()
                                onTriggerWol(profile.id)
                            },
                            oledMode = oledMode,
                            accentColor = accentColor,
                            fontFamily = fontFamily
                        )
                    }

                    is DeckPage.PcMedia -> {
                        val state = hostStates[page.hostId]
                        MediaDeckTab(
                            media = state?.telemetry?.media ?: MediaData(),
                            albumArtBase64 = state?.albumArtBase64,
                            oledMode = oledMode,
                            accentColor = accentColor,
                            onTransportCommand = { cmd, valArg ->
                                onMediaCommand(page.hostId, cmd, valArg)
                            }
                        )
                    }

                    is DeckPage.PcDiscord -> {
                        val state = hostStates[page.hostId]
                        DiscordDeckTab(
                            discord = state?.telemetry?.discord ?: DiscordData(),
                            oledMode = oledMode,
                            accentColor = accentColor,
                            fontFamily = fontFamily,
                            onDiscordCommand = { cmd, soundId, guildId ->
                                if (!isPassive) {
                                    oledEngine.onUserInteraction()
                                }
                                onDiscordCommand(page.hostId, cmd, soundId, guildId, null)
                            }
                        )
                    }

                    is DeckPage.PcStreams -> {
                        val state = hostStates[page.hostId]
                        val activeWatchKey = if (watchingStream?.first == page.hostId) {
                            watchingStream?.second
                        } else {
                            null
                        }
                        StreamsDeckTab(
                            streams = state?.telemetry?.discord?.activeStreams ?: emptyList(),
                            watchingStreamKey = activeWatchKey,
                            streamFrameFlow = getStreamFrameFlow(page.hostId),
                            oledMode = oledMode,
                            accentColor = accentColor,
                            fontFamily = fontFamily,
                            onStartWatching = { stream ->
                                watchingStream = page.hostId to stream.streamKey
                                oledEngine.setPassiveModeLocked(true)
                                onDiscordCommand(page.hostId, "watch_stream", null, null, stream.streamKey)
                            },
                            onStopWatching = {
                                stopActiveStream()
                            }
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = !isPassive && !isWatchingFullscreen,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        NavTabText(
                            label = "Clock",
                            selected = currentPageObj is DeckPage.Clock,
                            fontFamily = fontFamily,
                            onClick = { scrollToPage(DeckPage.Clock) }
                        )

                        hostProfiles.forEach { profile ->
                            val isExpanded = expandedHostId == profile.id
                            val state = hostStates[profile.id]
                            val hasMedia = hasActiveMedia(state)
                            val hasDiscord = state?.isConnected == true && state.telemetry.discord.connected
                            val hasStreams = hasActiveStreams(state)
                            val showSubmenu = isExpanded && (hasMedia || hasDiscord || hasStreams)

                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (showSubmenu) Color(0x24FFFFFF) else Color.Transparent)
                                    .padding(horizontal = if (showSubmenu) 10.dp else 2.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                NavTabText(
                                    label = profile.name,
                                    selected = currentPageObj == DeckPage.PcTelemetryPage(profile.id),
                                    fontFamily = fontFamily,
                                    onClick = { scrollToPage(DeckPage.PcTelemetryPage(profile.id)) }
                                )

                                AnimatedVisibility(
                                    visible = showSubmenu,
                                    enter = fadeIn() + expandHorizontally(),
                                    exit = fadeOut() + shrinkHorizontally()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(start = 10.dp),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        if (hasMedia) {
                                            NavTabText(
                                                label = "Media",
                                                selected = currentPageObj == DeckPage.PcMedia(profile.id),
                                                fontFamily = fontFamily,
                                                onClick = { scrollToPage(DeckPage.PcMedia(profile.id)) }
                                            )
                                        }
                                        if (hasDiscord) {
                                            NavTabText(
                                                label = "Discord",
                                                selected = currentPageObj == DeckPage.PcDiscord(profile.id),
                                                fontFamily = fontFamily,
                                                onClick = { scrollToPage(DeckPage.PcDiscord(profile.id)) }
                                            )
                                        }
                                        if (hasStreams) {
                                            NavTabText(
                                                label = "Streams",
                                                selected = currentPageObj == DeckPage.PcStreams(profile.id),
                                                fontFamily = fontFamily,
                                                onClick = { scrollToPage(DeckPage.PcStreams(profile.id)) }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(start = 12.dp)
                    ) {
                        AnimatedVisibility(
                            visible = showMiniClock,
                            enter = fadeIn(tween(350)) + slideInVertically(tween(350)) { -it },
                            exit = fadeOut(tween(250)) + slideOutVertically(tween(250)) { -it }
                        ) {
                            TopBarClockStatus(
                                timeText = miniTimeText,
                                dateText = miniDateText,
                                isPassive = false,
                                scale = floaterScale,
                                fontFamily = fontFamily
                            )
                        }

                        val activeOs = if (focusedOrPlayingState?.isConnected == true) {
                            focusedOrPlayingState.telemetry.os
                        } else {
                            ""
                        }
                        if (activeOs.isNotBlank()) {
                            OsBadgeIcon(
                                os = activeOs,
                                tint = TextActiveDim,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(2.dp))
                        }

                        IconButton(
                            onClick = onOpenGateway,
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(Color(0x33000000))
                        ) {
                            Icon(
                                imageVector = Icons.Default.Settings,
                                contentDescription = "Settings",
                                tint = TextActiveDim,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = isPassive && showMiniClock && !isWatchingFullscreen,
            enter = fadeIn(tween(350)) + slideInVertically(tween(350)) { -it },
            exit = fadeOut(tween(250)) + slideOutVertically(tween(250)) { -it },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .topEdgeBurnInDrift(oledEngine)
                .padding(top = 12.dp)
        ) {
            TopBarClockStatus(
                timeText = miniTimeText,
                dateText = miniDateText,
                isPassive = true,
                scale = floaterScale,
                fontFamily = fontFamily
            )
        }

        AnimatedVisibility(
            visible = showMediaPill,
            enter = fadeIn(tween(400)) + slideInVertically(tween(400)) { it / 2 },
            exit = fadeOut(tween(300)) + slideOutVertically(tween(300)) { it / 2 },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .bottomEdgeBurnInDrift(oledEngine)
                .padding(bottom = 14.dp)
        ) {
            val pillTarget = playingMediaHostPair ?: lastPlayingMediaPair
            if (pillTarget != null) {
                val (mediaHostId, mediaState) = pillTarget
                PassiveMediaNowBar(
                    media = mediaState.telemetry.media,
                    albumArtBase64 = mediaState.albumArtBase64,
                    scale = floaterScale,
                    fontFamily = fontFamily,
                    onClick = { scrollToPage(DeckPage.PcMedia(mediaHostId)) }
                )
            }
        }
    }
}

private fun hasActiveStreams(state: HostRuntimeState?): Boolean {
    if (state == null || !state.isConnected) return false
    val discord = state.telemetry.discord
    return discord.connected && discord.activeStreams.isNotEmpty()
}

private fun isHostActivelyPlaying(state: HostRuntimeState?): Boolean {
    if (state == null || !state.isConnected) return false
    val media = state.telemetry.media
    return media.status.equals("Playing", ignoreCase = true) &&
        (media.active || media.title.isNotBlank())
}

@Composable
private fun TopBarClockStatus(
    timeText: String?,
    dateText: String?,
    isPassive: Boolean,
    scale: Float,
    fontFamily: FontFamily
) {
    if (timeText == null && dateText == null) return
    val clampedScale = scale.coerceIn(1.0f, 1.4f)
    val timeColor = if (isPassive) TextPassiveHigh else TextActiveHigh
    val dateColor = if (isPassive) TextPassiveDim else TextActiveDim

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy((5f * clampedScale).dp)
    ) {
        if (timeText != null) {
            Text(
                text = timeText,
                color = timeColor,
                fontSize = (13f * clampedScale).sp,
                fontWeight = FontWeight.Bold,
                fontFamily = fontFamily
            )
        }
        if (timeText != null && dateText != null) {
            Text(
                text = "·",
                color = dateColor,
                fontSize = (12f * clampedScale).sp,
                fontFamily = fontFamily
            )
        }
        if (dateText != null) {
            Text(
                text = dateText,
                color = dateColor,
                fontSize = (12f * clampedScale).sp,
                fontWeight = FontWeight.Medium,
                fontFamily = fontFamily
            )
        }
    }
}

@Composable
private fun PassiveMediaNowBar(
    media: MediaData,
    albumArtBase64: String?,
    scale: Float,
    fontFamily: FontFamily,
    onClick: () -> Unit
) {
    val clampedScale = scale.coerceIn(1.0f, 1.4f)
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

    Row(
        modifier = Modifier
            .widthIn(max = (280f * clampedScale).dp)
            .clip(RoundedCornerShape(50))
            .background(Color(0xFF0A0A0A))
            .border(1.dp, Color(0xFF1F1F1F), RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(
                start = (6f * clampedScale).dp,
                end = (14f * clampedScale).dp,
                top = (5f * clampedScale).dp,
                bottom = (5f * clampedScale).dp
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy((8f * clampedScale).dp)
    ) {
        Box(
            modifier = Modifier
                .size((26f * clampedScale).dp)
                .clip(CircleShape)
                .background(Color(0xFF141416)),
            contentAlignment = Alignment.Center
        ) {
            if (albumArtBitmap != null) {
                Image(
                    bitmap = albumArtBitmap,
                    contentDescription = "Playing media cover",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    imageVector = Icons.Default.MusicNote,
                    contentDescription = null,
                    tint = TextPassiveDim,
                    modifier = Modifier.size((14f * clampedScale).dp)
                )
            }
        }

        Column(verticalArrangement = Arrangement.Center) {
            Text(
                text = media.title.ifBlank { media.source.ifBlank { "Playing" } },
                color = TextPassiveHigh,
                fontSize = (11f * clampedScale).sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = fontFamily,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (media.artist.isNotBlank()) {
                Text(
                    text = media.artist,
                    color = TextPassiveDim,
                    fontSize = (9.5f * clampedScale).sp,
                    fontFamily = fontFamily,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

private fun hasActiveMedia(state: HostRuntimeState?): Boolean {
    if (state == null || !state.isConnected) return false
    val media = state.telemetry.media
    val isActiveStatus = media.status.equals("Playing", ignoreCase = true) ||
        media.status.equals("Paused", ignoreCase = true)
    return isActiveStatus && (media.active || media.title.isNotBlank())
}

@Composable
private fun NavTabText(
    label: String,
    selected: Boolean,
    fontFamily: FontFamily,
    onClick: () -> Unit
) {
    Text(
        text = label,
        color = if (selected) TextActiveHigh else TextActiveDim,
        fontSize = 13.sp,
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        fontFamily = fontFamily,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp, horizontal = 4.dp)
    )
}
