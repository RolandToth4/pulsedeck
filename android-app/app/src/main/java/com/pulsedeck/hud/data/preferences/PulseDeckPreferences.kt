package com.pulsedeck.hud.data.preferences

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.ui.graphics.Color
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.pulsedeck.hud.data.model.HostProfile

class PulseDeckPreferences(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("pulsedeck_prefs", Context.MODE_PRIVATE)
    private val gson = Gson()

    var hostProfiles: List<HostProfile>
        get() {
            val raw = prefs.getString("host_profiles_json", null)
            if (!raw.isNullOrBlank()) {
                try {
                    val listType = object : TypeToken<List<HostProfile>>() {}.type
                    val parsed: List<HostProfile>? = gson.fromJson(raw, listType)
                    if (!parsed.isNullOrEmpty()) {
                        return parsed
                    }
                } catch (_: Exception) {
                    // Fall back to default profile
                }
            }
            return listOf(
                HostProfile(
                    id = "default-pc",
                    name = "My PC",
                    ip = "192.168.1.100",
                    port = 4242,
                    mac = ""
                )
            )
        }
        set(value) {
            val sanitized = value.ifEmpty {
                listOf(HostProfile(id = "default-pc", name = "My PC"))
            }
            prefs.edit().putString("host_profiles_json", gson.toJson(sanitized)).apply()
        }

    var accentColorHex: String
        get() = prefs.getString("accent_color_hex", "#DA3E00") ?: "#DA3E00"
        set(value) = prefs.edit().putString("accent_color_hex", value).apply()

    var activeCooldownSec: Int
        get() = prefs.getInt("active_cooldown_sec", 30)
        set(value) = prefs.edit().putInt("active_cooldown_sec", value).apply()

    var fontFamilyChoice: String
        get() = prefs.getString("font_family_choice", "sans") ?: "sans"
        set(value) = prefs.edit().putString("font_family_choice", value).apply()

    var clockStyle: String
        get() = prefs.getString("clock_style", "digital") ?: "digital"
        set(value) = prefs.edit().putString("clock_style", value).apply()

    var showTopBarClock: Boolean
        get() = prefs.getBoolean("show_top_bar_clock", true)
        set(value) = prefs.edit().putBoolean("show_top_bar_clock", value).apply()

    var showTopBarDate: Boolean
        get() = prefs.getBoolean("show_top_bar_date", true)
        set(value) = prefs.edit().putBoolean("show_top_bar_date", value).apply()

    var showPassiveMediaPill: Boolean
        get() = prefs.getBoolean("show_passive_media_pill", true)
        set(value) = prefs.edit().putBoolean("show_passive_media_pill", value).apply()

    var floaterScale: Float
        get() = prefs.getFloat("floater_scale", 1.0f).coerceIn(1.0f, 1.4f)
        set(value) = prefs.edit().putFloat("floater_scale", value.coerceIn(1.0f, 1.4f)).apply()

    var oledDriftEnabled: Boolean
        get() = prefs.getBoolean("oled_drift_enabled", true)
        set(value) = prefs.edit().putBoolean("oled_drift_enabled", value).apply()

    var oledDriftIntervalSec: Int
        get() = prefs.getInt("oled_drift_interval_sec", 60)
        set(value) = prefs.edit().putInt("oled_drift_interval_sec", value).apply()

    var oledDriftRadiusPx: Float
        get() = prefs.getFloat("oled_drift_radius_px", 64f)
        set(value) = prefs.edit().putFloat("oled_drift_radius_px", value).apply()

    var targetRefreshRate120: Boolean
        get() = prefs.getBoolean("target_refresh_rate_120", true)
        set(value) = prefs.edit().putBoolean("target_refresh_rate_120", value).apply()

    var telemetryRateHz: Int
        get() = prefs.getInt("telemetry_rate_hz", 2)
        set(value) = prefs.edit().putInt("telemetry_rate_hz", value).apply()

    var autoConnect: Boolean
        get() = prefs.getBoolean("auto_connect", false)
        set(value) = prefs.edit().putBoolean("auto_connect", value).apply()

    var noConnectionTimeoutMin: Int
        get() = prefs.getInt("no_connection_timeout_min", 5)
        set(value) = prefs.edit().putInt("no_connection_timeout_min", value).apply()

    fun getParsedAccentColor(): Color {
        return try {
            val clean = accentColorHex.trim().removePrefix("#")
            val colorLong = clean.toLong(16)
            when (clean.length) {
                6 -> Color(colorLong or 0x00000000FF000000)
                8 -> Color(colorLong)
                else -> Color(0xFFDA3E00)
            }
        } catch (_: Exception) {
            Color(0xFFDA3E00)
        }
    }
}
