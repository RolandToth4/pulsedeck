package com.pulsedeck.hud.ui.gateway

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.OpenInNew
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pulsedeck.hud.data.model.HostProfile
import com.pulsedeck.hud.data.preferences.PulseDeckPreferences
import com.pulsedeck.hud.ui.theme.PulseSurface
import com.pulsedeck.hud.ui.theme.PulseSurfaceLight
import com.pulsedeck.hud.ui.theme.TextActiveDim
import com.pulsedeck.hud.ui.theme.TextActiveHigh
import com.pulsedeck.hud.util.AppUpdater
import kotlinx.coroutines.launch
import java.util.UUID

private data class EditableHostProfile(
    val id: String,
    val name: String,
    val ip: String,
    val portText: String,
    val mac: String
)

private const val GITHUB_REPO_URL = "https://github.com/RolandToth4/pulsedeck"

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
                    mac = it.mac
                )
            }
        )
    }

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

    val presetSwatches = listOf("#DA3E00", "#ED1C24", "#00E5FF", "#FF9100", "#E040FB", "#00E676")

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .imePadding()
            .padding(horizontal = 18.dp, vertical = 16.dp)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "Settings",
            color = TextActiveHigh,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 6.dp)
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

                        OutlinedTextField(
                            value = host.mac,
                            onValueChange = { newMac ->
                                hostList = hostList.map {
                                    if (it.id == host.id) it.copy(mac = newMac) else it
                                }
                            },
                            label = { Text("MAC Address (WOL)") },
                            placeholder = { Text("AA:BB:CC:DD:EE:FF", color = TextActiveDim) },
                            singleLine = true,
                            colors = minimalistTextFieldColors(currentAccentColor),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                Button(
                    onClick = {
                        val nextIdx = hostList.size + 1
                        hostList = hostList + EditableHostProfile(
                            id = UUID.randomUUID().toString(),
                            name = "PC $nextIdx",
                            ip = "192.168.1.100",
                            portText = "4242",
                            mac = ""
                        )
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = PulseSurfaceLight,
                        contentColor = TextActiveHigh
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = "Add PC",
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(text = "Add PC", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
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
                        text = updateStatus ?: "In-place signed APK update",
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
                        mac = h.mac.trim()
                    )
                }
                prefs.hostProfiles = finalizedHosts
                prefs.accentColorHex = accentHex
                prefs.activeCooldownSec = activeCooldown
                prefs.fontFamilyChoice = fontChoice
                prefs.clockStyle = clockStyle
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
