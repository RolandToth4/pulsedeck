"""
PulseDeck Companion Agent
Windows Night Light Monitor
Reads active state and color temperature/intensity from Windows CloudStore registry.
"""

import winreg
from typing import Dict, Any

STATE_REG_PATH = (
    r"Software\Microsoft\Windows\CurrentVersion\CloudStore\Store\DefaultAccount\Current"
    r"\default$windows.data.bluelightreduction.bluelightreductionstate"
    r"\windows.data.bluelightreduction.bluelightreductionstate"
)

SETTINGS_REG_PATH = (
    r"Software\Microsoft\Windows\CurrentVersion\CloudStore\Store\DefaultAccount\Current"
    r"\default$windows.data.bluelightreduction.settings"
    r"\windows.data.bluelightreduction.settings"
)


class NightLightMonitor:
    def __init__(self):
        self.cached_state: Dict[str, Any] = {
            "enabled": False,
            "intensity": 0.0,
            "temperature_k": 6500,
        }

    def get_state(self) -> Dict[str, Any]:
        is_enabled = False
        kelvin = 4500

        try:
            with winreg.OpenKey(winreg.HKEY_CURRENT_USER, STATE_REG_PATH) as state_key:
                state_data, _ = winreg.QueryValueEx(state_key, "Data")
                second_cb = state_data.find(b"\x43\x42\x01\x00", 4)
                is_enabled = (
                    second_cb != -1
                    and len(state_data) >= second_cb + 6
                    and state_data[second_cb + 4] == 0x10
                    and state_data[second_cb + 5] == 0x00
                )
        except Exception:
            is_enabled = False

        try:
            with winreg.OpenKey(winreg.HKEY_CURRENT_USER, SETTINGS_REG_PATH) as settings_key:
                settings_data, _ = winreg.QueryValueEx(settings_key, "Data")
                for i in range(len(settings_data) - 4):
                    if settings_data[i] == 207 and settings_data[i + 1] == 40:
                        b1 = settings_data[i + 2]
                        b2 = settings_data[i + 3]
                        decoded = ((b1 & 0x7F) >> 1) | ((b2 & 0x7F) << 6)
                        if 1000 <= decoded <= 10000:
                            kelvin = decoded
                        break
        except Exception:
            pass

        intensity = max(0.0, min(1.0, (6500 - kelvin) / (6500 - 1200))) if kelvin < 6500 else 0.0
        effective_intensity = round(intensity, 2) if is_enabled else 0.0

        self.cached_state = {
            "enabled": is_enabled,
            "intensity": effective_intensity,
            "temperature_k": kelvin,
        }
        return self.cached_state
