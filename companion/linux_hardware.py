"""
PulseDeck Companion Agent
Linux Hardware Telemetry Engine
Extracts CPU, AMD/NVIDIA GPU, and RAM/Swap metrics from sysfs, hwmon, powercap, and psutil.
"""

import glob
import os
import subprocess
import time
from typing import Dict, Any, Optional, Tuple
import psutil


def _read_text(path: str) -> Optional[str]:
    try:
        with open(path, "r", encoding="utf-8", errors="ignore") as f:
            return f.read().strip()
    except Exception:
        return None


def _read_float(path: str) -> Optional[float]:
    txt = _read_text(path)
    if txt is None:
        return None
    try:
        return float(txt)
    except ValueError:
        return None


class LinuxHardwareMonitor:
    def __init__(self):
        self.cpu_name = self._detect_cpu_name()
        self.amd_card_dir, self.amd_hwmon_dir, self.amd_gpu_name = self._detect_amd_gpu()
        self.rapl_energy_path, self.rapl_max_path = self._detect_rapl()
        self._last_rapl_energy: Optional[float] = None
        self._last_rapl_time: float = 0.0
        self._cached_cpu_power: float = 0.0

        self._last_nv_poll: float = 0.0
        self._cached_nv_gpu: Optional[Dict[str, Any]] = None

    def _detect_cpu_name(self) -> str:
        txt = _read_text("/proc/cpuinfo")
        if txt:
            for line in txt.splitlines():
                if line.lower().startswith("model name"):
                    parts = line.split(":", 1)
                    if len(parts) == 2:
                        return parts[1].strip()
        return "Linux CPU"

    def _detect_rapl(self) -> Tuple[Optional[str], Optional[str]]:
        for base in ("/sys/class/powercap/intel-rapl:0", "/sys/class/powercap/amd-rapl:0"):
            e_path = os.path.join(base, "energy_uj")
            if os.path.exists(e_path) and os.access(e_path, os.R_OK):
                m_path = os.path.join(base, "max_energy_range_uj")
                return e_path, (m_path if os.path.exists(m_path) else None)
        return None, None

    def _detect_amd_gpu(self) -> Tuple[Optional[str], Optional[str], str]:
        for card_dev in sorted(glob.glob("/sys/class/drm/card*/device")):
            vendor = _read_text(os.path.join(card_dev, "vendor")) or ""
            if "0x1002" not in vendor.lower():
                continue
            if not os.path.exists(os.path.join(card_dev, "gpu_busy_percent")):
                continue

            hwmon_dirs = sorted(glob.glob(os.path.join(card_dev, "hwmon", "hwmon*")))
            hwmon_dir = hwmon_dirs[0] if hwmon_dirs else None

            gpu_name = "AMD Radeon GPU"
            prod_name = _read_text(os.path.join(card_dev, "product_name"))
            if prod_name:
                gpu_name = prod_name
            else:
                uevent = _read_text(os.path.join(card_dev, "uevent")) or ""
                pci_slot = ""
                for line in uevent.splitlines():
                    if line.startswith("PCI_SLOT_NAME="):
                        pci_slot = line.split("=", 1)[1].strip()
                        break
                if pci_slot:
                    try:
                        out = subprocess.check_output(
                            ["lspci", "-s", pci_slot],
                            stderr=subprocess.DEVNULL,
                            text=True,
                            timeout=1.0
                        ).strip()
                        if ":" in out:
                            gpu_name = out.split(":", 2)[-1].strip()
                    except Exception:
                        pass
            return card_dev, hwmon_dir, gpu_name
        return None, None, "Linux GPU"

    def _read_cpu_temp_and_power(self) -> Tuple[float, float]:
        temp_c = 0.0
        power_w = 0.0

        for hwmon in sorted(glob.glob("/sys/class/hwmon/hwmon*")):
            name = (_read_text(os.path.join(hwmon, "name")) or "").lower()
            if name not in ("k10temp", "zenpower", "coretemp", "cpu_thermal", "acpitz"):
                continue

            labeled_temp: Optional[float] = None
            fallback_temp: Optional[float] = None
            for label_path in sorted(glob.glob(os.path.join(hwmon, "temp*_label"))):
                label = (_read_text(label_path) or "").lower()
                input_path = label_path.replace("_label", "_input")
                val = _read_float(input_path)
                if val is None:
                    continue
                if any(k in label for k in ("tctl", "tdie", "package", "cpu")):
                    labeled_temp = val / 1000.0
                    break
                if fallback_temp is None:
                    fallback_temp = val / 1000.0

            if labeled_temp is not None:
                temp_c = labeled_temp
            elif fallback_temp is not None:
                temp_c = fallback_temp
            else:
                val = _read_float(os.path.join(hwmon, "temp1_input"))
                if val is not None:
                    temp_c = val / 1000.0

            for p_path in sorted(glob.glob(os.path.join(hwmon, "power*_input"))):
                p_uw = _read_float(p_path)
                if p_uw is not None and p_uw > 0:
                    power_w = p_uw / 1_000_000.0
                    break

            if temp_c > 0:
                break

        if power_w <= 0.0 and self.rapl_energy_path:
            now = time.time()
            energy_uj = _read_float(self.rapl_energy_path)
            if energy_uj is not None:
                if self._last_rapl_energy is not None and (now - self._last_rapl_time) > 0.05:
                    dt = now - self._last_rapl_time
                    delta = energy_uj - self._last_rapl_energy
                    if delta < 0 and self.rapl_max_path:
                        max_range = _read_float(self.rapl_max_path) or 0.0
                        if max_range > 0:
                            delta += max_range
                    if delta >= 0:
                        self._cached_cpu_power = delta / (dt * 1_000_000.0)
                self._last_rapl_energy = energy_uj
                self._last_rapl_time = now
            power_w = self._cached_cpu_power

        return round(temp_c, 1), round(power_w, 1)

    def _read_ram_temp(self) -> float:
        max_temp = 0.0
        gpu_drivers = ("amdgpu", "nouveau", "i915", "xe", "nvidia")
        for hwmon in sorted(glob.glob("/sys/class/hwmon/hwmon*")):
            name = (_read_text(os.path.join(hwmon, "name")) or "").lower()
            if name in gpu_drivers:
                continue

            is_ram_chip = name in ("spd5118", "jc42", "ee1004")
            for t_path in sorted(glob.glob(os.path.join(hwmon, "temp*_input"))):
                lbl_path = t_path.replace("_input", "_label")
                lbl = (_read_text(lbl_path) or "").lower()
                if not is_ram_chip and not any(k in lbl for k in ("dimm", "dram")):
                    continue
                raw = _read_float(t_path)
                if raw is not None:
                    c = raw / 1000.0
                    if 0.0 < c < 120.0 and c > max_temp:
                        max_temp = c
        return round(max_temp, 1)

    def _read_amd_gpu_metrics(self) -> Dict[str, Any]:
        card_dir = self.amd_card_dir
        hwmon = self.amd_hwmon_dir

        gpu_util = _read_float(os.path.join(card_dir, "gpu_busy_percent")) or 0.0
        vram_used_b = _read_float(os.path.join(card_dir, "mem_info_vram_used")) or 0.0
        vram_total_b = _read_float(os.path.join(card_dir, "mem_info_vram_total")) or 0.0

        vram_used_gb = round(vram_used_b / (1024 ** 3), 2)
        vram_total_gb = round(vram_total_b / (1024 ** 3), 2) if vram_total_b > 0 else 8.0
        vram_pct = round((vram_used_gb / vram_total_gb) * 100.0, 1) if vram_total_gb > 0 else 0.0

        core_temp = 0.0
        hotspot_temp = 0.0
        vram_temp = 0.0
        power_w = 0.0
        core_clock_mhz = 0
        mem_clock_mhz = 0

        if hwmon:
            labeled = {}
            for label_path in glob.glob(os.path.join(hwmon, "temp*_label")):
                lbl = (_read_text(label_path) or "").lower()
                val = _read_float(label_path.replace("_label", "_input"))
                if val is not None:
                    labeled[lbl] = val / 1000.0

            core_temp = labeled.get("edge") or ((_read_float(os.path.join(hwmon, "temp1_input")) or 0.0) / 1000.0)
            hotspot_temp = (
                labeled.get("junction")
                or ((_read_float(os.path.join(hwmon, "temp2_input")) or 0.0) / 1000.0)
                or core_temp
            )
            vram_temp = labeled.get("mem") or ((_read_float(os.path.join(hwmon, "temp3_input")) or 0.0) / 1000.0)

            p_uw = (
                _read_float(os.path.join(hwmon, "power1_average"))
                or _read_float(os.path.join(hwmon, "power1_input"))
                or 0.0
            )
            power_w = p_uw / 1_000_000.0

            sclk_hz = _read_float(os.path.join(hwmon, "freq1_input")) or 0.0
            mclk_hz = _read_float(os.path.join(hwmon, "freq2_input")) or 0.0
            core_clock_mhz = int(round(sclk_hz / 1_000_000.0))
            mem_clock_mhz = int(round(mclk_hz / 1_000_000.0))

        return {
            "name": self.amd_gpu_name,
            "utilization": round(gpu_util, 1),
            "core_temp": round(core_temp, 1),
            "hotspot_temp": round(hotspot_temp, 1),
            "core_clock_mhz": core_clock_mhz,
            "mem_clock_mhz": mem_clock_mhz,
            "vram_temp": round(vram_temp, 1),
            "vram_used_gb": vram_used_gb,
            "vram_total_gb": vram_total_gb,
            "vram_percent": vram_pct,
            "power_w": round(power_w, 1),
        }

    def _read_nvidia_gpu_metrics(self) -> Optional[Dict[str, Any]]:
        now = time.time()
        if self._cached_nv_gpu is not None and (now - self._last_nv_poll) < 1.0:
            return self._cached_nv_gpu

        try:
            out = subprocess.check_output(
                [
                    "nvidia-smi",
                    "--query-gpu=name,utilization.gpu,temperature.gpu,clocks.current.graphics,clocks.current.memory,memory.used,memory.total,power.draw",
                    "--format=csv,noheader,nounits"
                ],
                stderr=subprocess.DEVNULL,
                text=True,
                timeout=1.0
            ).strip()
            if not out:
                return None
            parts = [p.strip() for p in out.splitlines()[0].split(",")]
            if len(parts) < 8:
                return None

            def _num(s: str) -> float:
                try:
                    return float(s)
                except ValueError:
                    return 0.0

            vram_used_gb = round(_num(parts[5]) / 1024.0, 2)
            vram_total_gb = round(_num(parts[6]) / 1024.0, 2) or 8.0
            vram_pct = round((vram_used_gb / vram_total_gb) * 100.0, 1)
            temp_c = round(_num(parts[2]), 1)

            data = {
                "name": parts[0],
                "utilization": round(_num(parts[1]), 1),
                "core_temp": temp_c,
                "hotspot_temp": temp_c,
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

    def get_telemetry(self) -> Dict[str, Any]:
        vmem = psutil.virtual_memory()
        swap = psutil.swap_memory()
        cpu_pct = psutil.cpu_percent(interval=None)

        clock_mhz = 0
        try:
            freq = psutil.cpu_freq()
            if freq and freq.current:
                clock_mhz = int(round(freq.current))
        except Exception:
            pass
        if clock_mhz == 0:
            khz = _read_float("/sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq")
            if khz:
                clock_mhz = int(round(khz / 1000.0))

        cpu_temp, cpu_power = self._read_cpu_temp_and_power()

        cpu_data = {
            "name": self.cpu_name,
            "utilization": round(cpu_pct, 1),
            "package_temp": cpu_temp,
            "package_power_w": cpu_power,
            "clock_mhz": clock_mhz,
        }

        if self.amd_card_dir:
            gpu_data = self._read_amd_gpu_metrics()
        else:
            gpu_data = self._read_nvidia_gpu_metrics() or {
                "name": "Linux GPU",
                "utilization": 0.0,
                "core_temp": 0.0,
                "hotspot_temp": 0.0,
                "core_clock_mhz": 0,
                "mem_clock_mhz": 0,
                "vram_temp": 0.0,
                "vram_used_gb": 0.0,
                "vram_total_gb": 8.0,
                "vram_percent": 0.0,
                "power_w": 0.0,
            }

        mem_data = {
            "ram_used_gb": round((vmem.total - vmem.available) / (1024 ** 3), 1),
            "ram_total_gb": round(vmem.total / (1024 ** 3), 1),
            "ram_percent": round(vmem.percent, 1),
            "ram_temp": self._read_ram_temp(),
            "pagefile_used_gb": round(swap.used / (1024 ** 3), 2),
            "pagefile_total_gb": round(swap.total / (1024 ** 3), 2),
            "pagefile_percent": round(swap.percent, 1),
        }

        return {
            "cpu": cpu_data,
            "gpu": gpu_data,
            "memory": mem_data,
        }
