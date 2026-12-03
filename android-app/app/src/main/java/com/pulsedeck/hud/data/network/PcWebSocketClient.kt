package com.pulsedeck.hud.data.network

import com.google.gson.Gson
import com.pulsedeck.hud.data.model.MediaArtPayload
import com.pulsedeck.hud.data.model.PcTelemetry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.TimeUnit

class PcWebSocketClient(
    private val scope: CoroutineScope
) {
    private val gson = Gson()
    private val client = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .connectTimeout(5, TimeUnit.SECONDS)
        .build()

    private var webSocket: WebSocket? = null
    private var pingJob: Job? = null
    private var reconnectJob: Job? = null

    private var targetHost: String = ""
    private var targetPort: Int = 4242
    private var shouldReconnect: Boolean = false
    private var connectionToken: Long = 0L

    private val _telemetry = MutableStateFlow(PcTelemetry())
    val telemetry: StateFlow<PcTelemetry> = _telemetry.asStateFlow()

    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val _latencyMs = MutableStateFlow(-1L)
    val latencyMs: StateFlow<Long> = _latencyMs.asStateFlow()

    private val _albumArtBase64 = MutableStateFlow<String?>(null)
    val albumArtBase64: StateFlow<String?> = _albumArtBase64.asStateFlow()

    private val _streamFrameBytes = MutableStateFlow<ByteArray?>(null)
    val streamFrameBytes: StateFlow<ByteArray?> = _streamFrameBytes.asStateFlow()

    private var lastArtId: String? = null

    fun isTargeting(host: String, port: Int): Boolean {
        return shouldReconnect && targetHost == host && targetPort == port
    }

    fun connect(host: String, port: Int = 4242) {
        if (isTargeting(host, port) && webSocket != null) return
        pingJob?.cancel()
        reconnectJob?.cancel()
        webSocket?.cancel()
        webSocket = null

        targetHost = host
        targetPort = port
        shouldReconnect = true
        connectionToken++
        initiateConnection(connectionToken)
    }

    fun disconnect() {
        shouldReconnect = false
        connectionToken++
        pingJob?.cancel()
        reconnectJob?.cancel()
        webSocket?.close(1000, "User disconnected")
        webSocket = null
        _isConnected.value = false
        _latencyMs.value = -1L
        _streamFrameBytes.value = null
    }

    private fun initiateConnection(token: Long) {
        if (token != connectionToken || !shouldReconnect || targetHost.isBlank()) return
        val url = "ws://$targetHost:$targetPort"
        val request = Request.Builder().url(url).build()

        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (token != connectionToken) {
                    webSocket.close(1000, "Stale connection")
                    return
                }
                _isConnected.value = true
                startPingLoop()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (token != connectionToken) return
                handleIncomingMessage(text)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                if (token != connectionToken) return
                _streamFrameBytes.value = bytes.toByteArray()
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                if (token != connectionToken) return
                _isConnected.value = false
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (token != connectionToken) return
                _isConnected.value = false
                _streamFrameBytes.value = null
                triggerReconnect(token)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (token != connectionToken) return
                _isConnected.value = false
                _streamFrameBytes.value = null
                triggerReconnect(token)
            }
        })
    }

    private fun handleIncomingMessage(text: String) {
        try {
            if (text.contains("\"type\":\"pong\"") || text.contains("\"type\": \"pong\"")) {
                val obj = gson.fromJson(text, Map::class.java)
                val clientTime = (obj["client_time"] as? Number)?.toLong() ?: 0L
                if (clientTime > 0) {
                    _latencyMs.value = System.currentTimeMillis() - clientTime
                }
            } else if (text.contains("\"type\":\"media_art\"") || text.contains("\"type\": \"media_art\"")) {
                val art = gson.fromJson(text, MediaArtPayload::class.java)
                _albumArtBase64.value = art.artBase64
            } else if (text.contains("\"type\":\"telemetry\"") || text.contains("\"type\": \"telemetry\"")) {
                val telem = gson.fromJson(text, PcTelemetry::class.java)
                _telemetry.value = telem

                val newArtId = telem.media.artId
                if (telem.media.hasArt && newArtId != null) {
                    if (newArtId != lastArtId || _albumArtBase64.value == null) {
                        lastArtId = newArtId
                        requestAlbumArt()
                    }
                } else if (!telem.media.hasArt) {
                    lastArtId = null
                    _albumArtBase64.value = null
                }
            }
        } catch (_: Exception) {
            // Ignore malformed packets
        }
    }

    private fun startPingLoop() {
        pingJob?.cancel()
        pingJob = scope.launch(Dispatchers.IO) {
            while (isActive && _isConnected.value) {
                sendPing()
                delay(2000)
            }
        }
    }

    fun sendPing() {
        val pingJson = "{\"action\":\"ping\",\"client_time\":${System.currentTimeMillis()}}"
        webSocket?.send(pingJson)
    }

    fun requestAlbumArt() {
        webSocket?.send("{\"action\":\"get_art\"}")
    }

    fun sendMediaCommand(command: String, value: Any? = null) {
        val map = mutableMapOf<String, Any>("action" to "media", "command" to command)
        if (value != null) map["value"] = value
        webSocket?.send(gson.toJson(map))
    }

    fun sendDiscordCommand(
        command: String,
        soundId: String? = null,
        guildId: String? = null,
        streamKey: String? = null
    ) {
        if (command == "stop_watch_stream" || command == "watch_stream") {
            _streamFrameBytes.value = null
        }
        val map = mutableMapOf<String, Any>("action" to "discord", "command" to command)
        if (soundId != null) map["sound_id"] = soundId
        if (guildId != null) map["guild_id"] = guildId
        if (streamKey != null) map["stream_key"] = streamKey
        webSocket?.send(gson.toJson(map))
    }

    fun setPollingRate(hz: Int) {
        webSocket?.send("{\"action\":\"set_rate\",\"rate_hz\":$hz}")
    }

    private fun triggerReconnect(token: Long) {
        pingJob?.cancel()
        _isConnected.value = false
        if (!shouldReconnect || token != connectionToken) return

        reconnectJob?.cancel()
        reconnectJob = scope.launch(Dispatchers.IO) {
            delay(3000)
            if (shouldReconnect && token == connectionToken) {
                initiateConnection(token)
            }
        }
    }
}
