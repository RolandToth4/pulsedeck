package com.pulsedeck.hud.ui.gateway

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.pulsedeck.hud.data.model.HostProfile
import com.pulsedeck.hud.data.preferences.PulseDeckPreferences
import com.pulsedeck.hud.ui.theme.PulseSurface
import com.pulsedeck.hud.ui.theme.PulseSurfaceLight
import com.pulsedeck.hud.ui.theme.TextActiveDim
import com.pulsedeck.hud.ui.theme.TextActiveHigh
import com.pulsedeck.hud.util.AppUpdater
import com.pulsedeck.hud.util.PortraitCaptureActivity
import com.pulsedeck.hud.util.WakeOnLan
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID

private data class EditableHostProfile(
    val id: String,
    val name: String,
    val ip: String,
    val portText: String,
    val macOctets: List<String>
)

private const val GITHUB_REPO_URL = "https://github.com/RolandToth4/pulsedeck"

private fun macToOctets(mac: String): List<String> {
    val hex = WakeOnLan.normalizeMac(mac)
    return List(6) { idx ->
        val start = idx * 2
        if (start + 2 <= hex.length) hex.substring(start, start + 2)
        else if (start < hex.length) hex.substring(start)
        else ""
    }
}

private fun octetsToMac(octets: List<String>): String {
    val hex = octets.joinToString("") { it.trim() }.uppercase()
    return if (hex.length == 12) WakeOnLan.formatMac(hex) else octets.joinToString(":") { it.trim().uppercase() }
}

private fun parsePairingPayload(raw: String): EditableHostProfile? {
    val trimmed = raw.trim()
    if (trimmed.startsWith("pulsedeck://", ignoreCase = true)) {
        val uri = Uri.parse(trimmed)
        val ip = uri.getQueryParameter("ip")?.trim().orEmpty()
        if (ip.isBlank()) return null
        val name = uri.getQueryParameter("n")?.trim().orEmpty().ifBlank { "My PC" }
        val port = uri.getQueryParameter("p")?.toIntOrNull()?.toString() ?: "4242"
        val mac = uri.getQueryParameter("mac")?.trim().orEmpty()
        return EditableHostProfile(
            id = UUID.randomUUID().toString(),
            name = name,
            ip = ip,
            portText = port,
            macOctets = macToOctets(mac)
        )
    }
    return runCatching {
        val obj = JSONObject(trimmed)
        val ip = obj.optString("ip", "").trim()
        if (ip.isBlank()) return@runCatching null
        val name = obj.optString("n", obj.optString("name", "My PC")).trim().ifBlank { "My PC" }
        val port = obj.optInt("p", obj.optInt("port", 4242)).toString()
        val mac = obj.optString("mac", "").trim()
        EditableHostProfile(
            id = UUID.randomUUID().toString(),
            name = name,
            ip = ip,
            portText = port,
            macOctets = macToOctets(mac)
        )
    }.getOrNull()
}

@Composable
fun GatewayScreen(
    prefs: PulseDeckPreferences,
    onSaveAndDismiss: () -> Unit
) {
    var accentHex by remember { mutableStateOf(prefs.accentColorHex) }
    var activeCooldown by remember { mutableIntStateOf(prefs.activeCooldownSec) }
    var noConnectionTimeout by remember { mutableIntStateOf(prefs.noConnectionTimeoutMin) }
    var fontChoice by remember { mutableStateOf(prefs.fontFamilyChoice) }
    var clockStyle by remember { mutableStateOf(prefs.clockStyle) }
    var showTopBarClock by remember { mutableStateOf(prefs.showTopBarClock) }
    var showTopBarDate by remember { mutableStateOf(prefs.showTopBarDate) }
    var showPassiveMediaPill by remember { mutableStateOf(prefs.showPassiveMediaPill) }
    var floaterScale by remember { mutableFloatStateOf(prefs.floaterScale.coerceIn(1.0f, 1.4f)) }

    var oledDriftEnabled by remember { mutableStateOf(prefs.oledDriftEnabled) }
    val driftInterval by remember { mutableIntStateOf(prefs.oledDriftIntervalSec) }
    var driftRadius by remember { mutableFloatStateOf(prefs.oledDriftRadiusPx.coerceIn(16f, 100f)) }
    var force120Hz by remember { mutableStateOf(prefs.targetRefreshRate120) }

    var hostList by remember {
        mutableStateOf(
            prefs.hostProfiles.map {
                EditableHostProfile(
                    id = it.id,
                    name = it.name,
                    ip = it.ip,
                    portText = it.port.toString(),
                    macOctets = macToOctets(it.mac)
                )
            }
        )
    }

    var scanStatus by remember { mutableStateOf<String?>(null) }
    val telemetryRate by remember { mutableIntStateOf(prefs.telemetryRateHz) }

    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val installedVersion = remember {
        try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.0"
        } catch (_: Exception) {
            "1.0"
        }
    }
    var isUpdating by remember { mutableStateOf(false) }
    var updateStatus by remember { mutableStateOf<String?>(null) }

    val currentAccentColor = remember(accentHex) {
        try {
            val clean = accentHex.trim().removePrefix("#")
            Color(clean.toLong(16) or 0x00000000FF000000)
        } catch (_: Exception) {
            Color(0xFFDA3E00)
        }
    }

    val qrLauncher = rememberLauncherForActivityResult(ScanContract()) { result ->
        val raw = result.contents ?: return@rememberLauncherForActivityResult
        val parsed = parsePairingPayload(raw)
        if (parsed == null) {
            scanStatus = "Invalid PulseDeck QR code."
            return@rememberLauncherForActivityResult
        }

        val isDefaultPlaceholder = hostList.size == 1 &&
            hostList[0].ip == "192.168.1.100" &&
            octetsToMac(hostList[0].macOctets).replace(":", "").isBlank()

        val parsedMacHex = WakeOnLan.normalizeMac(octetsToMac(parsed.macOctets))
        val existingIdx = hostList.indexOfFirst {
            it.ip.equals(parsed.ip, ignoreCase = true) ||
                (parsedMacHex.length == 12 && WakeOnLan.normalizeMac(octetsToMac(it.macOctets)) == parsedMacHex)
        }

        hostList = when {
            isDefaultPlaceholder -> listOf(parsed.copy(id = hostList[0].id))
            existingIdx >= 0 -> hostList.mapIndexed { idx, h ->
                if (idx == existingIdx) parsed.copy(id = h.id) else h
            }
            else -> hostList + parsed
        }
        scanStatus = "Paired ${parsed.name} (${parsed.ip})."
    }

    val presetSwatches = listOf("#DA3E00", "#ED1C24", "#00E5FF", "#FF9100", "#E040FB", "#00E676")

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .displayCutoutPadding()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 18.dp, vertical = 20.dp)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "Settings",
            color = TextActiveHigh,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 4.dp)
        )

        // SECTION 1: APPEARANCE
        SettingsSection(title = "Appearance") {
            Text(
                text = "Accent Color",
                color = TextActiveHigh,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(currentAccentColor)
                        .border(1.dp, Color(0x44FFFFFF), CircleShape)
                )
                OutlinedTextField(
                    value = accentHex,
                    onValueChange = { accentHex = it },
                    singleLine = true,
                    colors = minimalistTextFieldColors(currentAccentColor),
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                presetSwatches.forEach { hex ->
                    val color = Color(hex.removePrefix("#").toLong(16) or 0x00000000FF000000)
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(color)
                            .border(
                                width = if (accentHex.equals(hex, ignoreCase = true)) 2.dp else 1.dp,
                                color = if (accentHex.equals(hex, ignoreCase = true)) Color.White else Color(0x33FFFFFF),
                                shape = CircleShape
                            )
                            .clickable { accentHex = hex }
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = "Font", color = TextActiveHigh, fontSize = 14.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("sans" to "Sans", "mono" to "Mono", "serif" to "Serif").forEach { (key, label) ->
                        SelectablePill(
                            selected = fontChoice == key,
                            label = label,
                            accentColor = currentAccentColor,
                            onClick = { fontChoice = key }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = "Clock", color = TextActiveHigh, fontSize = 14.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("digital" to "Digital", "analogue" to "Analogue").forEach { (key, label) ->
                        SelectablePill(
                            selected = clockStyle == key,
                            label = label,
                            accentColor = currentAccentColor,
                            onClick = { clockStyle = key }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = "Status Bar Time", color = TextActiveHigh, fontSize = 14.sp)
                    Text(text = "Show hour & minute in top bar off Clock page", color = TextActiveDim, fontSize = 11.sp)
                }
                Switch(
                    checked = showTopBarClock,
                    onCheckedChange = { showTopBarClock = it },
                    colors = SwitchDefaults.colors(checkedThumbColor = currentAccentColor)
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = "Status Bar Date", color = TextActiveHigh, fontSize = 14.sp)
                    Text(text = "Show date in top bar off Clock page", color = TextActiveDim, fontSize = 11.sp)
                }
                Switch(
                    checked = showTopBarDate,
                    onCheckedChange = { showTopBarDate = it },
                    colors = SwitchDefaults.colors(checkedThumbColor = currentAccentColor)
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = "Passive Media Pill", color = TextActiveHigh, fontSize = 14.sp)
                    Text(text = "Show Now Bar bubble at bottom in Passive mode", color = TextActiveDim, fontSize = 11.sp)
                }
                Switch(
                    checked = showPassiveMediaPill,
                    onCheckedChange = { showPassiveMediaPill = it },
                    colors = SwitchDefaults.colors(checkedThumbColor = currentAccentColor)
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(text = "Floater Size", color = TextActiveHigh, fontSize = 14.sp)
                    Text(
                        text = "${kotlin.math.round(floaterScale * 100f).toInt()}%",
                        color = currentAccentColor,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    text = "Scales top clock and bottom media floaters",
                    color = TextActiveDim,
                    fontSize = 11.sp
                )
                Slider(
                    value = floaterScale,
                    onValueChange = { floaterScale = it.coerceIn(1.0f, 1.4f) },
                    valueRange = 1.0f..1.4f,
                    steps = 7,
                    colors = SliderDefaults.colors(thumbColor = currentAccentColor, activeTrackColor = currentAccentColor)
                )
            }
        }

        // SECTION 2: OLED & DISPLAY
        SettingsSection(title = "OLED & Display") {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(text = "Touch Cooldown", color = TextActiveHigh, fontSize = 14.sp)
                    Text(text = "${activeCooldown}s", color = currentAccentColor, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
                Text(
                    text = "Enters Passive OLED mode after inactivity.",
                    color = TextActiveDim,
                    fontSize = 11.sp
                )
                Slider(
                    value = activeCooldown.toFloat(),
                    onValueChange = { activeCooldown = it.toInt() },
                    valueRange = 10f..120f,
                    steps = 10,
                    colors = SliderDefaults.colors(thumbColor = currentAccentColor, activeTrackColor = currentAccentColor)
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = "Burn-In Wander", color = TextActiveHigh, fontSize = 14.sp)
                    Text(text = "Shifts layout periodically in Passive mode.", color = TextActiveDim, fontSize = 11.sp)
                }
                Switch(
                    checked = oledDriftEnabled,
                    onCheckedChange = { oledDriftEnabled = it },
                    colors = SwitchDefaults.colors(checkedThumbColor = currentAccentColor)
                )
            }

            if (oledDriftEnabled) {
                Spacer(modifier = Modifier.height(6.dp))
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(text = "Wander Distance", color = TextActiveHigh, fontSize = 14.sp)
                        Text(text = "${driftRadius.toInt()}px", color = currentAccentColor, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }
                    Slider(
                        value = driftRadius,
                        onValueChange = { driftRadius = it },
                        valueRange = 16f..100f,
                        steps = 20,
                        colors = SliderDefaults.colors(thumbColor = currentAccentColor, activeTrackColor = currentAccentColor)
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(text = "Sleep Timeout", color = TextActiveHigh, fontSize = 14.sp)
                    Text(text = "${noConnectionTimeout} min", color = currentAccentColor, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
                Text(
                    text = "Allows screen off when no PC is connected.",
                    color = TextActiveDim,
                    fontSize = 11.sp
                )
                Slider(
                    value = noConnectionTimeout.toFloat(),
                    onValueChange = { noConnectionTimeout = it.toInt() },
                    valueRange = 1f..15f,
                    steps = 13,
                    colors = SliderDefaults.colors(thumbColor = currentAccentColor, activeTrackColor = currentAccentColor)
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = "120Hz Refresh Rate", color = TextActiveHigh, fontSize = 14.sp)
                    Text(text = "Forces display mode to 120Hz", color = TextActiveDim, fontSize = 11.sp)
                }
                Switch(
                    checked = force120Hz,
                    onCheckedChange = { force120Hz = it },
                    colors = SwitchDefaults.colors(checkedThumbColor = currentAccentColor)
                )
            }
        }

        // SECTION 3: PCs
        SettingsSection(title = "PCs") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                hostList.forEachIndexed { index, host ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF0C0D0F))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "PC ${index + 1}",
                                color = TextActiveDim,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                            if (hostList.size > 1) {
                                IconButton(
                                    onClick = {
                                        hostList = hostList.filterNot { it.id == host.id }
                                    },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Delete,
                                        contentDescription = "Remove PC",
                                        tint = TextActiveDim,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }

                        OutlinedTextField(
                            value = host.name,
                            onValueChange = { newName ->
                                hostList = hostList.map {
                                    if (it.id == host.id) it.copy(name = newName) else it
                                }
                            },
                            label = { Text("Name") },
                            singleLine = true,
                            colors = minimalistTextFieldColors(currentAccentColor),
                            modifier = Modifier.fillMaxWidth()
                        )

                        OutlinedTextField(
                            value = host.ip,
                            onValueChange = { newIp ->
                                hostList = hostList.map {
                                    if (it.id == host.id) it.copy(ip = newIp) else it
                                }
                            },
                            label = { Text("IP Address") },
                            singleLine = true,
                            colors = minimalistTextFieldColors(currentAccentColor),
                            modifier = Modifier.fillMaxWidth()
                        )

                        OutlinedTextField(
                            value = host.portText,
                            onValueChange = { newPort ->
                                hostList = hostList.map {
                                    if (it.id == host.id) it.copy(portText = newPort) else it
                                }
                            },
                            label = { Text("Port (4242)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            colors = minimalistTextFieldColors(currentAccentColor),
                            modifier = Modifier.fillMaxWidth()
                        )

                        Text(
                            text = "MAC Address (WOL)",
                            color = TextActiveDim,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                        MacAddressOctetInput(
                            octets = host.macOctets,
                            accentColor = currentAccentColor,
                            onOctetsChange = { updatedOctets ->
                                hostList = hostList.map {
                                    if (it.id == host.id) it.copy(macOctets = updatedOctets) else it
                                }
                            }
                        )
                    }
                }

                if (scanStatus != null) {
                    Text(
                        text = scanStatus.orEmpty(),
                        color = currentAccentColor,
                        fontSize = 12.sp
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = {
                            val nextIdx = hostList.size + 1
                            hostList = hostList + EditableHostProfile(
                                id = UUID.randomUUID().toString(),
                                name = "PC $nextIdx",
                                ip = "192.168.1.100",
                                portText = "4242",
                                macOctets = List(6) { "" }
                            )
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = PulseSurfaceLight,
                            contentColor = TextActiveHigh
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = "Add PC",
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(text = "Add PC", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }

                    Button(
                        onClick = {
                            val opts = ScanOptions().apply {
                                setCaptureActivity(PortraitCaptureActivity::class.java)
                                setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                                setPrompt("Scan PulseDeck Pairing QR")
                                setBeepEnabled(false)
                                setOrientationLocked(true)
                            }
                            qrLauncher.launch(opts)
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = PulseSurfaceLight,
                            contentColor = TextActiveHigh
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.QrCodeScanner,
                            contentDescription = "Scan QR",
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(text = "Scan QR", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // SECTION 4: ABOUT & UPDATES
        SettingsSection(title = "About & Updates") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "PulseDeck v$installedVersion",
                        color = TextActiveHigh,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = updateStatus ?: "Downloads & installs latest release in-app",
                        color = TextActiveDim,
                        fontSize = 11.sp
                    )
                }

                Spacer(modifier = Modifier.width(10.dp))

                Button(
                    enabled = !isUpdating,
                    onClick = {
                        isUpdating = true
                        coroutineScope.launch {
                            try {
                                AppUpdater.downloadAndInstall(context) { status ->
                                    updateStatus = status
                                }
                            } finally {
                                isUpdating = false
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = PulseSurfaceLight,
                        contentColor = TextActiveHigh
                    ),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text(
                        text = if (isUpdating) "Updating..." else "Update App",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(PulseSurfaceLight)
                    .clickable {
                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(GITHUB_REPO_URL))
                        context.startActivity(intent)
                    }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "GitHub Repository",
                        color = TextActiveHigh,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "RolandToth4/pulsedeck",
                        color = TextActiveDim,
                        fontSize = 11.sp
                    )
                }
                Icon(
                    imageVector = Icons.Default.OpenInNew,
                    contentDescription = "Open GitHub",
                    tint = TextActiveDim,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        // APPLY BUTTON
        Button(
            onClick = {
                val finalizedHosts = hostList.mapIndexed { idx, h ->
                    HostProfile(
                        id = h.id,
                        name = h.name.trim().ifBlank { "PC ${idx + 1}" },
                        ip = h.ip.trim().ifBlank { "192.168.1.100" },
                        port = h.portText.trim().toIntOrNull() ?: 4242,
                        mac = octetsToMac(h.macOctets)
                    )
                }
                prefs.hostProfiles = finalizedHosts
                prefs.accentColorHex = accentHex
                prefs.activeCooldownSec = activeCooldown
                prefs.fontFamilyChoice = fontChoice
                prefs.clockStyle = clockStyle
                prefs.showTopBarClock = showTopBarClock
                prefs.showTopBarDate = showTopBarDate
                prefs.showPassiveMediaPill = showPassiveMediaPill
                prefs.floaterScale = floaterScale
                prefs.oledDriftEnabled = oledDriftEnabled
                prefs.oledDriftIntervalSec = driftInterval
                prefs.oledDriftRadiusPx = driftRadius
                prefs.targetRefreshRate120 = force120Hz
                prefs.telemetryRateHz = telemetryRate
                prefs.noConnectionTimeoutMin = noConnectionTimeout
                prefs.autoConnect = true
                onSaveAndDismiss()
            },
            colors = ButtonDefaults.buttonColors(containerColor = currentAccentColor),
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
        ) {
            Text(
                text = "Apply",
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun MacAddressOctetInput(
    octets: List<String>,
    accentColor: Color,
    onOctetsChange: (List<String>) -> Unit
) {
    val focusRequesters = remember { List(6) { FocusRequester() } }
    val normalized = List(6) { idx -> octets.getOrElse(idx) { "" } }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        for (i in 0 until 6) {
            val value = normalized[i]
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(42.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(PulseSurfaceLight)
                    .border(
                        width = 1.dp,
                        color = if (value.length == 2) accentColor.copy(alpha = 0.5f) else Color(0x22FFFFFF),
                        shape = RoundedCornerShape(8.dp)
                    ),
                contentAlignment = Alignment.Center
            ) {
                BasicTextField(
                    value = value,
                    onValueChange = { rawInput ->
                        val hexOnly = rawInput.uppercase().filter { it in '0'..'9' || it in 'A'..'F' }
                        if (hexOnly.length > 2) {
                            // Full MAC pasted into any box: split across all 6 boxes
                            val filled = macToOctets(hexOnly)
                            onOctetsChange(filled)
                            val lastFilled = filled.indexOfLast { it.isNotEmpty() }.coerceIn(0, 5)
                            focusRequesters[lastFilled].requestFocus()
                        } else {
                            val next = normalized.toMutableList()
                            next[i] = hexOnly
                            onOctetsChange(next)
                            if (hexOnly.length == 2 && i < 5) {
                                focusRequesters[i + 1].requestFocus()
                            }
                        }
                    },
                    singleLine = true,
                    cursorBrush = SolidColor(accentColor),
                    textStyle = TextStyle(
                        color = TextActiveHigh,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace,
                        textAlign = TextAlign.Center
                    ),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Ascii,
                        capitalization = KeyboardCapitalization.Characters
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequesters[i])
                        .onPreviewKeyEvent { ev ->
                            if (ev.type == KeyEventType.KeyDown && ev.key == Key.Backspace && value.isEmpty() && i > 0) {
                                focusRequesters[i - 1].requestFocus()
                                true
                            } else {
                                false
                            }
                        }
                )
            }
            if (i < 5) {
                Text(
                    text = ":",
                    color = TextActiveDim,
                    fontSize = 13.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun SettingsSection(
    title: String,
    content: @Composable () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(PulseSurface)
            .padding(16.dp)
    ) {
        Text(
            text = title,
            color = TextActiveDim,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.5.sp,
            modifier = Modifier.padding(bottom = 12.dp)
        )
        content()
    }
}

@Composable
private fun SelectablePill(
    selected: Boolean,
    label: String,
    accentColor: Color,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) accentColor else PulseSurfaceLight)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            color = if (selected) Color.White else TextActiveDim,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
        )
    }
}

@Composable
private fun minimalistTextFieldColors(accentColor: Color) = TextFieldDefaults.colors(
    focusedContainerColor = PulseSurfaceLight,
    unfocusedContainerColor = PulseSurfaceLight,
    focusedIndicatorColor = accentColor,
    unfocusedIndicatorColor = Color.Transparent,
    focusedTextColor = TextActiveHigh,
    unfocusedTextColor = TextActiveHigh,
    focusedLabelColor = accentColor,
    unfocusedLabelColor = TextActiveDim
)
