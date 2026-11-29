"""
PulseDeck Companion Agent
Windows Hardware Telemetry Engine
Primary source: MSI Afterburner Shared Memory (MAHMSharedMemory).
Fallback: LibreHardwareMonitor / psutil.
"""

import ctypes
from ctypes import wintypes
import json
import platform
import struct
import time
import urllib.request
import winreg
from typing import Dict, Any, Optional
import psutil

FILE_MAP_READ = 0x0004
MAHM_SIGNATURE = 0x4D41484D  # 'MAHM' in ASCII

kernel32 = ctypes.windll.kernel32
kernel32.OpenFileMappingW.restype = wintypes.HANDLE
kernel32.OpenFileMappingW.argtypes = [wintypes.DWORD, wintypes.BOOL, wintypes.LPCWSTR]
kernel32.MapViewOfFile.restype = wintypes.LPVOID
kernel32.MapViewOfFile.argtypes = [wintypes.HANDLE, wintypes.DWORD, wintypes.DWORD, wintypes.DWORD, ctypes.c_size_t]
kernel32.UnmapViewOfFile.restype = wintypes.BOOL
kernel32.UnmapViewOfFile.argtypes = [wintypes.LPCVOID]
kernel32.CloseHandle.restype = wintypes.BOOL
kernel32.CloseHandle.argtypes = [wintypes.HANDLE]


def _detect_windows_cpu_name() -> str:
    try:
        with winreg.OpenKey(
            winreg.HKEY_LOCAL_MACHINE,
            r"HARDWARE\DESCRIPTION\System\CentralProcessor\0"
        ) as key:
            val, _ = winreg.QueryValueEx(key, "ProcessorNameString")
            if isinstance(val, str) and val.strip():
                return val.strip()
    except Exception:
        pass
    return platform.processor() or "Windows CPU"


def _detect_windows_gpu_info():
    name = "GPU"
    vram_gb = 8.0
    try:
        base_path = r"SYSTEM\CurrentControlSet\Control\Class\{4d36e968-e325-11ce-bfc1-08002be10318}"
        with winreg.OpenKey(winreg.HKEY_LOCAL_MACHINE, base_path) as base_key:
            for idx in range(8):
                try:
                    sub_name = winreg.EnumKey(base_key, idx)
                    with winreg.OpenKey(base_key, sub_name) as sub_key:
                        try:
                            desc, _ = winreg.QueryValueEx(sub_key, "DriverDesc")
                            if isinstance(desc, str) and desc.strip():
                                name = desc.strip()
                        except Exception:
                            pass
                        try:
                            mem_bytes, _ = winreg.QueryValueEx(sub_key, "HardwareInformation.qwMemorySize")
                            if isinstance(mem_bytes, int) and mem_bytes > 0:
                                vram_gb = round(mem_bytes / (1024 ** 3), 2)
                                return name, vram_gb
                        except Exception:
                            pass
                except OSError:
                    break
    except Exception:
        pass
    return name, vram_gb


class MAHMReader:
    """Reads hardware telemetry directly from MSI Afterburner Shared Memory."""

    def __init__(self):
        self.h_map: Optional[int] = None
        self.p_view: Optional[int] = None
        self.last_open_attempt = 0.0

    def _open(self) -> bool:
        if self.p_view:
            return True

        now = time.time()
        if now - self.last_open_attempt < 2.0:
            return False
        self.last_open_attempt = now

        try:
            self.h_map = kernel32.OpenFileMappingW(FILE_MAP_READ, False, "MAHMSharedMemory")
            if not self.h_map:
                return False

            self.p_view = kernel32.MapViewOfFile(self.h_map, FILE_MAP_READ, 0, 0, 0)
            if not self.p_view:
                kernel32.CloseHandle(self.h_map)
                self.h_map = None
                return False

            sig = ctypes.c_uint32.from_address(self.p_view).value
            if sig != MAHM_SIGNATURE:
                self.close()
                return False

            return True
        except Exception:
            self.close()
            return False

    def close(self):
        if self.p_view:
            try:
                kernel32.UnmapViewOfFile(self.p_view)
            except Exception:
                pass
            self.p_view = None
        if self.h_map:
            try:
                kernel32.CloseHandle(self.h_map)
            except Exception:
                pass
            self.h_map = None

    def read_sensors(self) -> Optional[Dict[str, float]]:
        if not self._open():
            return None

        try:
            p = self.p_view
            sig = ctypes.c_uint32.from_address(p).value
            if sig != MAHM_SIGNATURE:
                self.close()
                return None

            hdr_size = ctypes.c_uint32.from_address(p + 8).value
            num_entries = ctypes.c_uint32.from_address(p + 12).value
            entry_size = ctypes.c_uint32.from_address(p + 16).value

            sensors = {}
            for i in range(num_entries):
                offset = hdr_size + i * entry_size
                raw = ctypes.string_at(p + offset, entry_size)
                name = raw[0:260].split(b'\x00')[0].decode('latin-1').strip()
                val, = struct.unpack('<f', raw[1300:1304])
                sensors[name] = val

            return sensors
        except Exception:
            self.close()
            return None


class HardwareMonitor:
    def __init__(self, lhm_url: str = "http://127.0.0.1:8085/data.json"):
        self.mahm = MAHMReader()
        self.lhm_url = lhm_url
        self.last_lhm_poll = 0.0
        self.cached_lhm_data: Optional[Dict[str, Any]] = None
        self.lhm_poll_interval = 0.5
        self.cpu_name = _detect_windows_cpu_name()
        self.gpu_name, self.gpu_vram_total_gb = _detect_windows_gpu_info()

    def _fetch_lhm(self) -> Optional[Dict[str, Any]]:
        now = time.time()
        if self.cached_lhm_data and (now - self.last_lhm_poll < self.lhm_poll_interval):
            return self.cached_lhm_data

        try:
            req = urllib.request.Request(self.lhm_url, headers={"User-Agent": "PulseDeck/1.0"})
            with urllib.request.urlopen(req, timeout=0.25) as response:
                if response.status == 200:
                    data = json.loads(response.read().decode("utf-8"))
                    self.cached_lhm_data = data
                    self.last_lhm_poll = now
                    return data
        except Exception:
            self.cached_lhm_data = None
        return None

    def get_telemetry(self) -> Dict[str, Any]:
        vmem = psutil.virtual_memory()
        swap = psutil.swap_memory()
        cpu_pct = psutil.cpu_percent(interval=None)
        freq = psutil.cpu_freq()

        cpu_data = {
            "name": self.cpu_name,
            "utilization": round(cpu_pct, 1),
            "package_temp": 0.0,
            "package_power_w": 0.0,
            "clock_mhz": int(round(freq.current)) if freq and freq.current else 0,
        }

        gpu_data = {
            "name": self.gpu_name,
            "utilization": 0.0,
            "core_temp": 0.0,
            "hotspot_temp": 0.0,
            "core_clock_mhz": 0,
            "mem_clock_mhz": 0,
            "vram_temp": 0.0,
            "vram_used_gb": 0.0,
            "vram_total_gb": self.gpu_vram_total_gb,
            "vram_percent": 0.0,
            "power_w": 0.0,
        }

        mem_data = {
            "ram_used_gb": round((vmem.total - vmem.available) / (1024 ** 3), 1),
            "ram_total_gb": round(vmem.total / (1024 ** 3), 1),
            "ram_percent": round(vmem.percent, 1),
            "pagefile_used_gb": round(swap.used / (1024 ** 3), 2),
            "pagefile_total_gb": round(swap.total / (1024 ** 3), 2),
            "pagefile_percent": round(swap.percent, 1),
        }

        mahm_sensors = self.mahm.read_sensors()
        if mahm_sensors:
            if "CPU temperature" in mahm_sensors:
                cpu_data["package_temp"] = round(mahm_sensors["CPU temperature"], 1)
            elif "CPU1 temperature" in mahm_sensors:
                cpu_data["package_temp"] = round(mahm_sensors["CPU1 temperature"], 1)

            if "CPU power" in mahm_sensors:
                cpu_data["package_power_w"] = round(mahm_sensors["CPU power"], 1)

            if "CPU clock" in mahm_sensors:
                cpu_data["clock_mhz"] = int(round(mahm_sensors["CPU clock"], 0))
            elif "CPU1 clock" in mahm_sensors:
                cpu_data["clock_mhz"] = int(round(mahm_sensors["CPU1 clock"], 0))

            if "CPU usage" in mahm_sensors:
                cpu_data["utilization"] = round(mahm_sensors["CPU usage"], 1)

            if "GPU usage" in mahm_sensors:
                gpu_data["utilization"] = round(mahm_sensors["GPU usage"], 1)

            if "GPU temperature" in mahm_sensors:
                gpu_data["core_temp"] = round(mahm_sensors["GPU temperature"], 1)

            if "GPU temperature 2" in mahm_sensors:
                gpu_data["hotspot_temp"] = round(mahm_sensors["GPU temperature 2"], 1)
            elif "GPU temperature" in mahm_sensors:
                gpu_data["hotspot_temp"] = round(mahm_sensors["GPU temperature"], 1)

            if "Core clock" in mahm_sensors:
                gpu_data["core_clock_mhz"] = int(round(mahm_sensors["Core clock"], 0))

            if "Memory clock" in mahm_sensors:
                gpu_data["mem_clock_mhz"] = int(round(mahm_sensors["Memory clock"], 0))

            if "Memory temperature" in mahm_sensors:
                gpu_data["vram_temp"] = round(mahm_sensors["Memory temperature"], 1)

            if "Power" in mahm_sensors:
                gpu_data["power_w"] = round(mahm_sensors["Power"], 1)

            if "Memory usage" in mahm_sensors:
                vram_mb = mahm_sensors["Memory usage"]
                gpu_data["vram_used_gb"] = round(vram_mb / 1024.0, 2)
                if gpu_data["vram_total_gb"] > 0:
                    gpu_data["vram_percent"] = round((gpu_data["vram_used_gb"] / gpu_data["vram_total_gb"]) * 100.0, 1)

            return {
                "cpu": cpu_data,
                "gpu": gpu_data,
                "memory": mem_data,
            }

        self._fetch_lhm()
        return {
            "cpu": cpu_data,
            "gpu": gpu_data,
            "memory": mem_data,
        }
