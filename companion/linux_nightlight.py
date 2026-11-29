"""
PulseDeck Companion Agent
Linux Night Light Monitor (GNOME primary via D-Bus / gsettings, KDE Plasma fallback)
"""

import re
import subprocess
import time
from typing import Dict, Any, Optional


class LinuxNightLightMonitor:
    def __init__(self, poll_interval_sec: float = 3.0):
        self.poll_interval_sec = poll_interval_sec
        self.last_check = 0.0
        self.cached_state: Dict[str, Any] = {
            "enabled": False,
            "intensity": 0.0,
            "temperature_k": 6500,
        }

    def _run_cmd(self, args) -> Optional[str]:
        try:
            out = subprocess.check_output(
                args,
                stderr=subprocess.DEVNULL,
                text=True,
                timeout=1.0,
            ).strip()
            return out
        except Exception:
            return None

    def _poll_gnome(self) -> Optional[Dict[str, Any]]:
        dbus_out = self._run_cmd([
            "gdbus", "call", "--session",
            "--dest", "org.gnome.SettingsDaemon.Color",
            "--object-path", "/org/gnome/SettingsDaemon/Color",
            "--method", "org.freedesktop.DBus.Properties.Get",
            "org.gnome.SettingsDaemon.Color", "NightLightActive",
        ])

        enabled: Optional[bool] = None
        if dbus_out is not None:
            low = dbus_out.lower()
            if "true" in low:
                enabled = True
            elif "false" in low:
                enabled = False

        if enabled is None:
            gs_enabled = self._run_cmd([
                "gsettings", "get",
                "org.gnome.settings-daemon.plugins.color",
                "night-light-enabled",
            ])
            if gs_enabled is None:
                return None
            enabled = gs_enabled.lower() == "true"

        kelvin = 4000
        gs_temp = self._run_cmd([
            "gsettings", "get",
            "org.gnome.settings-daemon.plugins.color",
            "night-light-temperature",
        ])
        if gs_temp:
            match = re.search(r"(\d+)", gs_temp)
            if match:
                parsed = int(match.group(1))
                if 1000 <= parsed <= 10000:
                    kelvin = parsed

        intensity = max(0.0, min(1.0, (6500 - kelvin) / (6500 - 1200))) if kelvin < 6500 else 0.0
        return {
            "enabled": enabled,
            "intensity": round(intensity, 2) if enabled else 0.0,
            "temperature_k": kelvin,
        }

    def _poll_kde(self) -> Optional[Dict[str, Any]]:
        running_out = self._run_cmd([
            "gdbus", "call", "--session",
            "--dest", "org.kde.KWin",
            "--object-path", "/org/kde/KWin/NightLight",
            "--method", "org.freedesktop.DBus.Properties.Get",
            "org.kde.KWin.NightLight", "running",
        ])
        if running_out is None:
            return None

        enabled = "true" in running_out.lower()
        kelvin = 4500
        temp_out = self._run_cmd([
            "gdbus", "call", "--session",
            "--dest", "org.kde.KWin",
            "--object-path", "/org/kde/KWin/NightLight",
            "--method", "org.freedesktop.DBus.Properties.Get",
            "org.kde.KWin.NightLight", "currentTemperature",
        ])
        if temp_out:
            match = re.search(r"(\d+)", temp_out)
            if match:
                parsed = int(match.group(1))
                if 1000 <= parsed <= 10000:
                    kelvin = parsed

        intensity = max(0.0, min(1.0, (6500 - kelvin) / (6500 - 1200))) if kelvin < 6500 else 0.0
        return {
            "enabled": enabled,
            "intensity": round(intensity, 2) if enabled else 0.0,
            "temperature_k": kelvin,
        }

    def get_state(self) -> Dict[str, Any]:
        now = time.time()
        if (now - self.last_check) < self.poll_interval_sec:
            return self.cached_state
        self.last_check = now

        state = self._poll_gnome() or self._poll_kde()
        if state is not None:
            self.cached_state = state
        return self.cached_state
