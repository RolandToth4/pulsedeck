package com.pulsedeck.hud.data.network

import com.pulsedeck.hud.data.model.HostProfile
import com.pulsedeck.hud.data.model.PcTelemetry
import com.pulsedeck.hud.util.WakeOnLan
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

data class HostRuntimeState(
    val profile: HostProfile,
    val telemetry: PcTelemetry = PcTelemetry(),
    val isConnected: Boolean = false,
    val latencyMs: Long = -1L,
    val albumArtBase64: String? = null,
    val wolRemainingSec: Int = 0,
    val wolMessage: String? = null
)

class HostConnectionManager(
    private val scope: CoroutineScope
) {
    private val clients = mutableMapOf<String, PcWebSocketClient>()
    private val observerJobs = mutableMapOf<String, Job>()
    private val wolJobs = mutableMapOf<String, Job>()
    private val profilesMap = mutableMapOf<String, HostProfile>()
    private val wolStateMap = mutableMapOf<String, Pair<Int, String?>>()

    private val _hostStates = MutableStateFlow<Map<String, HostRuntimeState>>(emptyMap())
    val hostStates: StateFlow<Map<String, HostRuntimeState>> = _hostStates.asStateFlow()

    fun syncHosts(profiles: List<HostProfile>, rateHz: Int) {
        val targetIds = profiles.map { it.id }.toSet()

        val removedIds = clients.keys.filter { it !in targetIds }
        for (id in removedIds) {
            observerJobs.remove(id)?.cancel()
            wolJobs.remove(id)?.cancel()
            clients.remove(id)?.disconnect()
            profilesMap.remove(id)
            wolStateMap.remove(id)
        }

        for (profile in profiles) {
            profilesMap[profile.id] = profile
            val existingClient = clients[profile.id]
            if (existingClient == null) {
                val client = PcWebSocketClient(scope)
                clients[profile.id] = client
                observeClient(profile.id, client)
                client.connect(profile.ip, profile.port)
                client.setPollingRate(rateHz)
            } else {
                if (!existingClient.isTargeting(profile.ip, profile.port)) {
                    existingClient.connect(profile.ip, profile.port)
                }
                existingClient.setPollingRate(rateHz)
                refreshStateEntry(profile.id)
            }
        }

        val currentMap = _hostStates.value.toMutableMap()
        removedIds.forEach { currentMap.remove(it) }
        _hostStates.value = currentMap
    }

    private fun observeClient(hostId: String, client: PcWebSocketClient) {
        observerJobs[hostId]?.cancel()
        observerJobs[hostId] = scope.launch {
            combine(
                client.telemetry,
                client.isConnected,
                client.latencyMs,
                client.albumArtBase64
            ) { telemetry, connected, latency, art ->
                if (connected && wolJobs[hostId] != null) {
                    wolJobs.remove(hostId)?.cancel()
                    wolStateMap[hostId] = 0 to null
                }
                val profile = profilesMap[hostId] ?: return@combine null
                val (wolSec, wolMsg) = wolStateMap[hostId] ?: (0 to null)
                HostRuntimeState(
                    profile = profile,
                    telemetry = telemetry,
                    isConnected = connected,
                    latencyMs = latency,
                    albumArtBase64 = art,
                    wolRemainingSec = wolSec,
                    wolMessage = wolMsg
                )
            }.collect { state ->
                if (state != null) {
                    val updated = _hostStates.value.toMutableMap()
                    updated[hostId] = state
                    _hostStates.value = updated
                }
            }
        }
    }

    private fun refreshStateEntry(hostId: String) {
        val profile = profilesMap[hostId] ?: return
        val client = clients[hostId] ?: return
        val (wolSec, wolMsg) = wolStateMap[hostId] ?: (0 to null)
        val updated = _hostStates.value.toMutableMap()
        updated[hostId] = HostRuntimeState(
            profile = profile,
            telemetry = client.telemetry.value,
            isConnected = client.isConnected.value,
            latencyMs = client.latencyMs.value,
            albumArtBase64 = client.albumArtBase64.value,
            wolRemainingSec = wolSec,
            wolMessage = wolMsg
        )
        _hostStates.value = updated
    }

    fun setPollingRateAll(hz: Int) {
        clients.values.forEach { it.setPollingRate(hz) }
    }

    fun sendMediaCommand(hostId: String, command: String, value: Any? = null) {
        clients[hostId]?.sendMediaCommand(command, value)
    }

    fun getStreamFrameFlow(hostId: String): StateFlow<ByteArray?>? = clients[hostId]?.streamFrameBytes

    fun sendDiscordCommand(
        hostId: String,
        command: String,
        soundId: String? = null,
        guildId: String? = null,
        streamKey: String? = null
    ) {
        clients[hostId]?.sendDiscordCommand(command, soundId, guildId, streamKey)
    }

    fun triggerWakeOnLan(hostId: String) {
        val profile = profilesMap[hostId] ?: return
        if (!WakeOnLan.isValidMac(profile.mac)) {
            wolStateMap[hostId] = 0 to "Invalid or missing MAC address"
            refreshStateEntry(hostId)
            return
        }

        wolJobs.remove(hostId)?.cancel()
        wolJobs[hostId] = scope.launch {
            wolStateMap[hostId] = 60 to "Sending magic packet..."
            refreshStateEntry(hostId)

            val result = WakeOnLan.sendMagicPacket(profile.mac, profile.ip)
            if (result.isFailure) {
                wolStateMap[hostId] = 0 to "WOL error: ${result.exceptionOrNull()?.message ?: "failed"}"
                refreshStateEntry(hostId)
                wolJobs.remove(hostId)
                return@launch
            }

            for (sec in 60 downTo 1) {
                if (clients[hostId]?.isConnected?.value == true) {
                    wolStateMap[hostId] = 0 to null
                    refreshStateEntry(hostId)
                    wolJobs.remove(hostId)
                    return@launch
                }
                wolStateMap[hostId] = sec to "Waking ${profile.name}..."
                refreshStateEntry(hostId)
                delay(1000L)
            }

            if (clients[hostId]?.isConnected?.value != true) {
                wolStateMap[hostId] = 0 to "No response — tap to retry"
                refreshStateEntry(hostId)
            }
            wolJobs.remove(hostId)
        }
    }

    fun disconnectAll() {
        observerJobs.values.forEach { it.cancel() }
        observerJobs.clear()
        wolJobs.values.forEach { it.cancel() }
        wolJobs.clear()
        clients.values.forEach { it.disconnect() }
        clients.clear()
    }
}
