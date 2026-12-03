package com.pulsedeck.hud

import android.content.pm.ActivityInfo
import android.os.Bundle
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.pulsedeck.hud.data.model.NightLightData
import com.pulsedeck.hud.data.network.HostConnectionManager
import com.pulsedeck.hud.data.preferences.PulseDeckPreferences
import com.pulsedeck.hud.engine.OledMode
import com.pulsedeck.hud.engine.OledPreservationEngine
import com.pulsedeck.hud.ui.components.GlobalNightLightFilter
import com.pulsedeck.hud.ui.deck.DeckScreen
import com.pulsedeck.hud.ui.gateway.GatewayScreen
import com.pulsedeck.hud.ui.theme.PulseDeckTheme
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {

    private var prefs: PulseDeckPreferences? = null
    private var oledEngine: OledPreservationEngine? = null
    private var hostManager: HostConnectionManager? = null
    private var initError: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        try {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } catch (e: Exception) {
            Log.e("PulseDeck", "Flag KEEP_SCREEN_ON error", e)
        }

        try {
            hideSystemBars()
        } catch (e: Exception) {
            Log.e("PulseDeck", "hideSystemBars error", e)
        }

        try {
            val p = PulseDeckPreferences(this)
            prefs = p

            val engine = OledPreservationEngine(
                scope = lifecycleScope,
                activeCooldownSec = p.activeCooldownSec,
                driftIntervalSec = p.oledDriftIntervalSec,
                driftRadiusPx = p.oledDriftRadiusPx
            )
            oledEngine = engine

            if (p.targetRefreshRate120) {
                try {
                    engine.applyRefreshRateLock(this, force120Hz = true)
                } catch (e: Exception) {
                    Log.w("PulseDeck", "Display refresh lock error", e)
                }
            }

            hostManager = HostConnectionManager(lifecycleScope)
        } catch (t: Throwable) {
            Log.e("PulseDeck", "Fatal init error", t)
            initError = "${t.javaClass.simpleName}: ${t.message}\n${Log.getStackTraceString(t)}"
        }

        setContent {
            val err = initError
            val p = prefs
            val engine = oledEngine
            val hm = hostManager

            if (err != null) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                    ) {
                        Text(
                            text = "PULSEDECK // INITIALIZATION ERROR",
                            color = Color(0xFFED1C24),
                            fontSize = 16.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = err,
                            color = Color(0xFFAAAAAA),
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(top = 12.dp)
                        )
                    }
                }
            } else if (p != null && engine != null && hm != null) {
                PulseDeckRoot(
                    activity = this,
                    prefs = p,
                    oledEngine = engine,
                    hostManager = hm
                )
            }
        }
    }

    fun hideSystemBars() {
        try {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            val controller = WindowInsetsControllerCompat(window, window.decorView)
            controller.hide(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } catch (e: Exception) {
            Log.w("PulseDeck", "Insets controller warning", e)
        }
    }

    fun showSystemBars() {
        try {
            WindowCompat.setDecorFitsSystemWindows(window, true)
            val controller = WindowInsetsControllerCompat(window, window.decorView)
            controller.show(WindowInsetsCompat.Type.systemBars())
        } catch (e: Exception) {
            Log.w("PulseDeck", "Insets controller warning", e)
        }
    }

    override fun onResume() {
        super.onResume()
        if (requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE) {
            hideSystemBars()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        hostManager?.disconnectAll()
    }
}

@Composable
fun PulseDeckRoot(
    activity: MainActivity,
    prefs: PulseDeckPreferences,
    oledEngine: OledPreservationEngine,
    hostManager: HostConnectionManager
) {
    var showGateway by remember { mutableStateOf(!prefs.autoConnect) }
    var hostProfiles by remember { mutableStateOf(prefs.hostProfiles) }
    var accentColor by remember { mutableStateOf(prefs.getParsedAccentColor()) }
    var fontChoice by remember { mutableStateOf(prefs.fontFamilyChoice) }
    var clockStyle by remember { mutableStateOf(prefs.clockStyle) }
    var showTopBarClock by remember { mutableStateOf(prefs.showTopBarClock) }
    var showTopBarDate by remember { mutableStateOf(prefs.showTopBarDate) }
    var showPassiveMediaPill by remember { mutableStateOf(prefs.showPassiveMediaPill) }
    var floaterScale by remember { mutableFloatStateOf(prefs.floaterScale) }

    val fontFamily = remember(fontChoice) {
        when (fontChoice.lowercase()) {
            "mono" -> FontFamily.Monospace
            "serif" -> FontFamily.Serif
            else -> FontFamily.SansSerif
        }
    }

    val oledMode by oledEngine.mode.collectAsState()
    val hostStates by hostManager.hostStates.collectAsState()

    LaunchedEffect(showGateway) {
        if (showGateway) {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            activity.showSystemBars()
        } else {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            activity.hideSystemBars()
        }
    }

    LaunchedEffect(oledMode) {
        if (oledMode == OledMode.PASSIVE) {
            hostManager.setPollingRateAll(1)
        } else {
            hostManager.setPollingRateAll(prefs.telemetryRateHz)
        }
    }

    val anyPcConnected = hostStates.values.any { it.isConnected }
    val anyWolActive = hostStates.values.any { it.wolRemainingSec > 0 }

    LaunchedEffect(anyPcConnected, anyWolActive, prefs.noConnectionTimeoutMin) {
        if (!anyPcConnected && !anyWolActive) {
            val timeoutMs = (prefs.noConnectionTimeoutMin * 60 * 1000L).coerceAtLeast(30_000L)
            delay(timeoutMs)
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    val activeNightLight = remember(hostStates) {
        hostStates.values.firstOrNull { it.isConnected && it.telemetry.nightLight.enabled }?.telemetry?.nightLight
            ?: hostStates.values.firstOrNull { it.isConnected }?.telemetry?.nightLight
            ?: NightLightData()
    }

    fun startDeck() {
        hostManager.syncHosts(hostProfiles, prefs.telemetryRateHz)
    }

    LaunchedEffect(Unit) {
        if (prefs.autoConnect) {
            startDeck()
        }
    }

    PulseDeckTheme(
        accentColor = accentColor,
        fontFamily = fontFamily
    ) {
        GlobalNightLightFilter(nightLight = activeNightLight) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = Color.Black
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    if (showGateway) {
                        GatewayScreen(
                            prefs = prefs,
                            onSaveAndDismiss = {
                                hostProfiles = prefs.hostProfiles
                                accentColor = prefs.getParsedAccentColor()
                                fontChoice = prefs.fontFamilyChoice
                                clockStyle = prefs.clockStyle
                                showTopBarClock = prefs.showTopBarClock
                                showTopBarDate = prefs.showTopBarDate
                                showPassiveMediaPill = prefs.showPassiveMediaPill
                                floaterScale = prefs.floaterScale
                                oledEngine.activeCooldownSec = prefs.activeCooldownSec
                                oledEngine.driftIntervalSec = prefs.oledDriftIntervalSec
                                oledEngine.driftRadiusPx = prefs.oledDriftRadiusPx
                                oledEngine.applyRefreshRateLock(activity, force120Hz = prefs.targetRefreshRate120)
                                startDeck()
                                showGateway = false
                            }
                        )
                    } else {
                        DeckScreen(
                            hostProfiles = hostProfiles,
                            hostStates = hostStates,
                            oledEngine = oledEngine,
                            accentColor = accentColor,
                            fontFamily = fontFamily,
                            clockStyle = clockStyle,
                            showTopBarClock = showTopBarClock,
                            showTopBarDate = showTopBarDate,
                            showPassiveMediaPill = showPassiveMediaPill,
                            floaterScale = floaterScale,
                            getStreamFrameFlow = { hostId -> hostManager.getStreamFrameFlow(hostId) },
                            onOpenGateway = { showGateway = true },
                            onMediaCommand = { hostId, cmd, valArg ->
                                activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                                oledEngine.onUserInteraction()
                                hostManager.sendMediaCommand(hostId, cmd, valArg)
                            },
                            onDiscordCommand = { hostId, cmd, soundId, guildId, streamKey ->
                                activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                                if (oledEngine.mode.value != OledMode.PASSIVE) {
                                    oledEngine.onUserInteraction()
                                }
                                hostManager.sendDiscordCommand(hostId, cmd, soundId, guildId, streamKey)
                            },
                            onTriggerWol = { hostId ->
                                activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                                hostManager.triggerWakeOnLan(hostId)
                            }
                        )
                    }
                }
            }
        }
    }
}
