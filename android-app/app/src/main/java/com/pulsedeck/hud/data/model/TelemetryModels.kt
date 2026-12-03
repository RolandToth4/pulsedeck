package com.pulsedeck.hud.data.model

import com.google.gson.annotations.SerializedName
import java.util.UUID

// ==========================================
// MULTI-PC HOST PROFILES & DISCORD
// ==========================================

data class HostProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "My PC",
    val ip: String = "192.168.1.100",
    val port: Int = 4242,
    val mac: String = ""
)

data class DiscordSound(
    @SerializedName("id") val id: String = "",
    @SerializedName("name") val name: String = "",
    @SerializedName("emoji") val emoji: String = "",
    @SerializedName("guild_id") val guildId: String = ""
)

data class DiscordStream(
    @SerializedName("stream_key") val streamKey: String = "",
    @SerializedName("owner_id") val ownerId: String = "",
    @SerializedName("owner_name") val ownerName: String = ""
)

data class DiscordData(
    @SerializedName("connected") val connected: Boolean = false,
    @SerializedName("in_voice") val inVoice: Boolean = false,
    @SerializedName("channel_name") val channelName: String = "",
    @SerializedName("guild_name") val guildName: String = "",
    @SerializedName("self_mute") val selfMute: Boolean = false,
    @SerializedName("self_deaf") val selfDeaf: Boolean = false,
    @SerializedName("video_enabled") val videoEnabled: Boolean = false,
    @SerializedName("streaming") val streaming: Boolean = false,
    @SerializedName("soundboard") val soundboard: List<DiscordSound> = emptyList(),
    @SerializedName("active_streams") val activeStreams: List<DiscordStream> = emptyList()
)

// ==========================================
// PC HOST TELEMETRY
// ==========================================

data class PcTelemetry(
    @SerializedName("type") val type: String = "telemetry",
    @SerializedName("timestamp") val timestamp: Long = 0L,
    @SerializedName("os") val os: String = "",
    @SerializedName("os_name") val osName: String = "",
    @SerializedName("rtss") val fpsData: FpsData = FpsData(),
    @SerializedName("cpu") val cpu: CpuData = CpuData(),
    @SerializedName("gpu") val gpu: GpuData = GpuData(),
    @SerializedName("memory") val memory: MemoryData = MemoryData(),
    @SerializedName("media") val media: MediaData = MediaData(),
    @SerializedName("night_light") val nightLight: NightLightData = NightLightData(),
    @SerializedName("discord") val discord: DiscordData = DiscordData()
)

data class NightLightData(
    @SerializedName("enabled") val enabled: Boolean = false,
    @SerializedName("intensity") val intensity: Float = 0f,
    @SerializedName("temperature_k") val temperatureK: Int = 6500
)

data class FpsData(
    @SerializedName("active") val active: Boolean = false,
    @SerializedName("process") val process: String = "Desktop",
    @SerializedName("fps") val fps: Float = 0f,
    @SerializedName("fps_1percent_low") val fps1PercentLow: Float = 0f,
    @SerializedName("frametime_ms") val frametimeMs: Float = 0f,
    @SerializedName("frametime_history") val frametimeHistory: List<Float> = emptyList()
)

data class CpuData(
    @SerializedName("name") val name: String = "CPU",
    @SerializedName("utilization") val utilization: Float = 0f,
    @SerializedName("package_temp") val packageTemp: Float = 0f,
    @SerializedName("package_power_w") val packagePowerW: Float = 0f,
    @SerializedName("clock_mhz") val clockMhz: Int = 0
)

data class GpuData(
    @SerializedName("name") val name: String = "GPU",
    @SerializedName("utilization") val utilization: Float = 0f,
    @SerializedName("core_temp") val coreTemp: Float = 0f,
    @SerializedName("hotspot_temp") val hotspotTemp: Float = 0f,
    @SerializedName("core_clock_mhz") val coreClockMhz: Int = 0,
    @SerializedName("mem_clock_mhz") val memClockMhz: Int = 0,
    @SerializedName("vram_temp") val vramTemp: Float = 0f,
    @SerializedName("vram_used_gb") val vramUsedGb: Float = 0f,
    @SerializedName("vram_total_gb") val vramTotalGb: Float = 0f,
    @SerializedName("vram_percent") val vramPercent: Float = 0f,
    @SerializedName("power_w") val powerW: Float = 0f
)

data class MemoryData(
    @SerializedName("ram_used_gb") val ramUsedGb: Float = 0f,
    @SerializedName("ram_total_gb") val ramTotalGb: Float = 0f,
    @SerializedName("ram_percent") val ramPercent: Float = 0f,
    @SerializedName("ram_temp") val ramTemp: Float = 0f,
    @SerializedName("pagefile_used_gb") val pagefileUsedGb: Float = 0f,
    @SerializedName("pagefile_total_gb") val pagefileTotalGb: Float = 0f,
    @SerializedName("pagefile_percent") val pagefilePercent: Float = 0f
)

data class MediaData(
    @SerializedName("active") val active: Boolean = false,
    @SerializedName("status") val status: String = "Stopped",
    @SerializedName("title") val title: String = "",
    @SerializedName("artist") val artist: String = "",
    @SerializedName("album") val album: String = "",
    @SerializedName("source") val source: String = "",
    @SerializedName("position_ms") val positionMs: Long = 0L,
    @SerializedName("duration_ms") val durationMs: Long = 0L,
    @SerializedName("has_art") val hasArt: Boolean = false,
    @SerializedName("art_id") val artId: String? = null
)

data class MediaArtPayload(
    @SerializedName("type") val type: String = "media_art",
    @SerializedName("art_id") val artId: String = "",
    @SerializedName("art_base64") val artBase64: String = ""
)

// ==========================================
// NETWORK PING METRICS
// ==========================================

data class PingMetrics(
    val pcLatencyMs: Long = -1L
)
