"""
PulseDeck Companion Agent
Windows Hardware Telemetry Engine
Primary source: MSI Afterburner Shared Memory (MAHMSharedMemory).
Fallback: LibreHardwareMonitor / psutil.
"""

import ctypes
from ctypes import wintypes
import json
import math
import os
import platform
import re
import shutil
import struct
import subprocess
import time
import urllib.request
import winreg
from typing import Dict, Any, Optional, Tuple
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


def _is_valid_val(val: Any) -> bool:
    return isinstance(val, (int, float)) and not math.isnan(val) and not math.isinf(val) and abs(val) < 1e8


def _score_gpu_name(name: str, vram_gb: float) -> float:
    low = name.lower()
    score = vram_gb
    if any(k in low for k in ("nvidia", "geforce", "rtx", "gtx", "quadro", "radeon rx", "radeon pro", "arc")):
        score += 100.0
    elif any(k in low for k in ("intel", "uhd", "iris", "microsoft basic")) or (
        "vega" in low and "rx" not in low and "arc" not in low
    ):
        score -= 50.0
    return score


def _detect_windows_gpu_info() -> Tuple[str, float]:
    candidates = []
    try:
        base_path = r"SYSTEM\CurrentControlSet\Control\Class\{4d36e968-e325-11ce-bfc1-08002be10318}"
        with winreg.OpenKey(winreg.HKEY_LOCAL_MACHINE, base_path) as base_key:
            for idx in range(16):
                try:
                    sub_name = winreg.EnumKey(base_key, idx)
                    with winreg.OpenKey(base_key, sub_name) as sub_key:
                        desc_str = ""
                        vram_gb = 0.0
                        try:
                            desc, _ = winreg.QueryValueEx(sub_key, "DriverDesc")
                            if isinstance(desc, str) and desc.strip():
                                desc_str = desc.strip()
                        except Exception:
                            pass
                        if not desc_str:
                            continue
                        try:
                            mem_bytes, _ = winreg.QueryValueEx(sub_key, "HardwareInformation.qwMemorySize")
                            if isinstance(mem_bytes, int) and mem_bytes > 0:
                                vram_gb = round(mem_bytes / (1024 ** 3), 2)
                        except Exception:
                            pass
                        if vram_gb <= 0.0:
                            try:
                                mem_bytes, _ = winreg.QueryValueEx(sub_key, "HardwareInformation.MemorySize")
                                if isinstance(mem_bytes, int) and mem_bytes > 0:
                                    vram_gb = round(mem_bytes / (1024 ** 3), 2)
                            except Exception:
                                pass
                        candidates.append((_score_gpu_name(desc_str, vram_gb), desc_str, vram_gb))
                except OSError:
                    break
    except Exception:
        pass

    if candidates:
        candidates.sort(key=lambda item: item[0], reverse=True)
        _, best_name, best_vram = candidates[0]
        return best_name, (best_vram if best_vram > 0.0 else 4.0)
    return "GPU", 8.0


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
        self._nv_smi_path: Optional[str] = self._find_nvidia_smi()
        self._last_nv_poll: float = 0.0
        self._cached_nv_gpu: Optional[Dict[str, Any]] = None

    def _find_nvidia_smi(self) -> Optional[str]:
        found = shutil.which("nvidia-smi")
        if found:
            return found
        for cand in (
            r"C:\Windows\System32\nvidia-smi.exe",
            r"C:\Program Files\NVIDIA Corporation\NVSMI\nvidia-smi.exe",
        ):
            if os.path.exists(cand):
                return cand
        return None

    def _read_nvidia_smi(self) -> Optional[Dict[str, Any]]:
        if not self._nv_smi_path:
            return None
        now = time.time()
        if self._cached_nv_gpu is not None and (now - self._last_nv_poll) < 1.0:
            return self._cached_nv_gpu

        try:
            creation_flags = getattr(subprocess, "CREATE_NO_WINDOW", 0)
            out = subprocess.check_output(
                [
                    self._nv_smi_path,
                    "--query-gpu=name,utilization.gpu,temperature.gpu,clocks.current.graphics,clocks.current.memory,memory.used,memory.total,power.draw",
                    "--format=csv,noheader,nounits",
                ],
                stderr=subprocess.DEVNULL,
                text=True,
                timeout=1.5,
                creationflags=creation_flags,
            ).strip()
            if not out:
                self._last_nv_poll = now
                return None

            parts = [p.strip() for p in out.splitlines()[0].split(",")]
            if len(parts) < 8:
                self._last_nv_poll = now
                return None

            def _num(s: str) -> float:
                cleaned = s.strip()
                if not cleaned or "n/a" in cleaned.lower():
                    return 0.0
                try:
                    v = float(cleaned)
                    return v if _is_valid_val(v) else 0.0
                except ValueError:
                    return 0.0

            vram_used_mb = _num(parts[5])
            vram_total_mb = _num(parts[6])
            vram_used_gb = round(vram_used_mb / 1024.0, 2)
            vram_total_gb = round(vram_total_mb / 1024.0, 2) if vram_total_mb > 0 else self.gpu_vram_total_gb
            vram_pct = round((vram_used_gb / vram_total_gb) * 100.0, 1) if vram_total_gb > 0 else 0.0
            core_temp = round(_num(parts[2]), 1)

            data = {
                "name": parts[0] or self.gpu_name,
                "utilization": round(_num(parts[1]), 1),
                "core_temp": core_temp,
                "hotspot_temp": core_temp,
                "core_clock_mhz": int(round(_num(parts[3]))),
                "mem_clock_mhz": int(round(_num(parts[4]))),
                "vram_temp": 0.0,
                "vram_used_gb": vram_used_gb,
                "vram_total_gb": vram_total_gb,
                "vram_percent": vram_pct,
                "power_w": round(_num(parts[7]), 1),
            }
            self._cached_nv_gpu = data
            self._last_nv_poll = now
            return data
        except Exception:
            self._last_nv_poll = now
            return None

    def _extract_mahm_gpu(self, mahm_sensors: Dict[str, float]) -> Optional[Dict[str, Any]]:
        lower_map = {k.lower(): v for k, v in mahm_sensors.items() if _is_valid_val(v)}
        if not lower_map:
            return None

        indices = {""}
        for key in lower_map:
            m = re.match(r"^gpu(\d+)\s+", key)
            if m:
                indices.add(m.group(1))
            m2 = re.search(r"\s(\d+)$", key)
            if m2 and any(key.startswith(p) for p in ("core clock", "memory clock", "power", "memory usage")):
                indices.add(m2.group(1))

        def _pick(idx: str, *names: str) -> Optional[float]:
            for base in names:
                cands = [base] if not idx else [f"gpu{idx} {base}", f"{base} {idx}"]
                for cand in cands:
                    if cand in lower_map:
                        return lower_map[cand]
            return None

        best_score = -1.0
        best_gpu: Optional[Dict[str, Any]] = None

        for idx in sorted(indices):
            util = _pick(idx, "gpu usage") if idx else lower_map.get("gpu usage")
            temp = _pick(idx, "gpu temperature") if idx else lower_map.get("gpu temperature")
            temp2 = _pick(idx, "gpu temperature 2") if idx else lower_map.get("gpu temperature 2")
            core_clk = _pick(idx, "core clock")
            mem_clk = _pick(idx, "memory clock")
            mem_temp = _pick(idx, "memory temperature")
            power = _pick(idx, "power", "gpu power")
            mem_usage = _pick(idx, "memory usage")

            if all(v is None for v in (util, temp, temp2, core_clk, mem_clk, mem_temp, power, mem_usage)):
                continue

            u_val = round(util, 1) if util is not None else 0.0
            t_val = round(temp, 1) if temp is not None else 0.0
            hs_val = round(temp2, 1) if temp2 is not None else t_val
            cc_val = int(round(core_clk)) if core_clk is not None else 0
            mc_val = int(round(mem_clk)) if mem_clk is not None else 0
            mt_val = round(mem_temp, 1) if mem_temp is not None else 0.0
            pw_val = round(power, 1) if power is not None else 0.0
            vram_gb = round(mem_usage / 1024.0, 2) if mem_usage is not None else 0.0
            vram_pct = round((vram_gb / self.gpu_vram_total_gb) * 100.0, 1) if self.gpu_vram_total_gb > 0 else 0.0

            score = (
                (5.0 if pw_val > 0 else 0.0)
                + (4.0 if cc_val > 0 else 0.0)
                + (3.0 if mc_val > 0 else 0.0)
                + (2.0 if t_val > 0 else 0.0)
                + (1.0 if u_val > 0 else 0.0)
                + min(vram_gb, 16.0)
            )
            if score > best_score:
                best_score = score
                best_gpu = {
                    "name": self.gpu_name,
                    "utilization": u_val,
                    "core_temp": t_val,
                    "hotspot_temp": hs_val,
                    "core_clock_mhz": cc_val,
                    "mem_clock_mhz": mc_val,
                    "vram_temp": mt_val,
                    "vram_used_gb": vram_gb,
                    "vram_total_gb": self.gpu_vram_total_gb,
                    "vram_percent": vram_pct,
                    "power_w": pw_val,
                }

        return best_gpu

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
            "ram_temp": 0.0,
            "pagefile_used_gb": round(swap.used / (1024 ** 3), 2),
            "pagefile_total_gb": round(swap.total / (1024 ** 3), 2),
            "pagefile_percent": round(swap.percent, 1),
        }

        mahm_sensors = self.mahm.read_sensors()
        if mahm_sensors:
            ram_keys = (
                "ram temperature",
                "dimm temperature",
                "dimm1 temperature",
                "dram temperature",
                "memory module temperature",
            )
            max_ram_temp = 0.0
            for k, v in mahm_sensors.items():
                if k.lower() in ram_keys and _is_valid_val(v) and 0.0 < v < 120.0:
                    if v > max_ram_temp:
                        max_ram_temp = v
            if max_ram_temp > 0.0:
                mem_data["ram_temp"] = round(max_ram_temp, 1)
            cpu_temp = mahm_sensors.get("CPU temperature", mahm_sensors.get("CPU1 temperature"))
            if _is_valid_val(cpu_temp):
                cpu_data["package_temp"] = round(cpu_temp, 1)

            cpu_pwr = mahm_sensors.get("CPU power")
            if _is_valid_val(cpu_pwr):
                cpu_data["package_power_w"] = round(cpu_pwr, 1)

            cpu_clk = mahm_sensors.get("CPU clock", mahm_sensors.get("CPU1 clock"))
            if _is_valid_val(cpu_clk):
                cpu_data["clock_mhz"] = int(round(cpu_clk, 0))

            cpu_use = mahm_sensors.get("CPU usage")
            if _is_valid_val(cpu_use):
                cpu_data["utilization"] = round(cpu_use, 1)

            mahm_gpu = self._extract_mahm_gpu(mahm_sensors)
            if mahm_gpu is not None:
                gpu_data = mahm_gpu

        no_meaningful_gpu = (
            gpu_data["core_temp"] == 0.0
            and gpu_data["core_clock_mhz"] == 0
            and gpu_data["power_w"] == 0.0
            and gpu_data["vram_used_gb"] == 0.0
        )
        nv_gpu = self._read_nvidia_smi()
        if nv_gpu is not None:
            if no_meaningful_gpu:
                gpu_data = nv_gpu
            else:
                if nv_gpu["name"] and any(k in gpu_data["name"].lower() for k in ("intel", "uhd", "iris", "gpu")):
                    gpu_data["name"] = nv_gpu["name"]
                for key in (
                    "utilization",
                    "core_temp",
                    "hotspot_temp",
                    "core_clock_mhz",
                    "mem_clock_mhz",
                    "vram_used_gb",
                    "vram_total_gb",
                    "vram_percent",
                    "power_w",
                ):
                    if not gpu_data.get(key):
                        gpu_data[key] = nv_gpu[key]

        if not mahm_sensors:
            self._fetch_lhm()
        return {
            "cpu": cpu_data,
            "gpu": gpu_data,
            "memory": mem_data,
        }
