"""
PulseDeck Companion Agent
Windows RTSS Shared Memory Parser (ctypes)
Connects to RivaTuner Statistics Server (RTSS) for real-time 3D telemetry.
"""

import ctypes
from ctypes import wintypes
import collections
import math
import time
import os
import struct
from typing import Dict, Any, Optional

FILE_MAP_READ = 0x0004
SIGNATURE_RTSS = 0x52545353  # 'RTSS'
MAHM_SIGNATURE = 0x4D41484D  # 'MAHM'

kernel32 = ctypes.windll.kernel32

OpenFileMappingW = kernel32.OpenFileMappingW
OpenFileMappingW.restype = wintypes.HANDLE
OpenFileMappingW.argtypes = [wintypes.DWORD, wintypes.BOOL, wintypes.LPCWSTR]

MapViewOfFile = kernel32.MapViewOfFile
MapViewOfFile.restype = wintypes.LPVOID
MapViewOfFile.argtypes = [wintypes.HANDLE, wintypes.DWORD, wintypes.DWORD, wintypes.DWORD, ctypes.c_size_t]

UnmapViewOfFile = kernel32.UnmapViewOfFile
UnmapViewOfFile.restype = wintypes.BOOL
UnmapViewOfFile.argtypes = [wintypes.LPCVOID]

CloseHandle = kernel32.CloseHandle
CloseHandle.restype = wintypes.BOOL
CloseHandle.argtypes = [wintypes.HANDLE]

GetTickCount = kernel32.GetTickCount
GetTickCount.restype = wintypes.DWORD

EXCLUDED_PROCESSES = {
    "rtss.exe",
    "python.exe",
    "explorer.exe",
    "dwm.exe",
    "devenv.exe",
    "snippingtool.exe",
    "tabtip.exe",
    "phoneexperiencehost.exe",
    "cpumetricsserver.exe",
    "amdow.exe",
    "tailscale-ipn.exe",
}


def _is_valid_fps(val: Any) -> bool:
    return isinstance(val, (int, float)) and not math.isnan(val) and not math.isinf(val) and 1.0 < val <= 1000.0


class RTSSReader:
    def __init__(self, history_size: int = 120):
        self.history_size = history_size
        self.frametime_history = collections.deque([0.0] * history_size, maxlen=history_size)
        self.h_map: Optional[int] = None
        self.p_view: Optional[int] = None
        self.last_poll_time: float = time.time()

    def _open_shared_memory(self) -> bool:
        if self.p_view:
            return True

        self.h_map = OpenFileMappingW(FILE_MAP_READ, False, "RTSSSharedMemoryV2")
        if not self.h_map:
            self.h_map = OpenFileMappingW(FILE_MAP_READ, False, "RTSSSharedMemory")

        if not self.h_map:
            return False

        self.p_view = MapViewOfFile(self.h_map, FILE_MAP_READ, 0, 0, 0)
        if not self.p_view:
            CloseHandle(self.h_map)
            self.h_map = None
            return False

        return True

    def close(self):
        if self.p_view:
            UnmapViewOfFile(self.p_view)
            self.p_view = None
        if self.h_map:
            CloseHandle(self.h_map)
            self.h_map = None

    def _read_mahm_fallback(self) -> Optional[Dict[str, Any]]:
        try:
            h_mahm = OpenFileMappingW(FILE_MAP_READ, False, "MAHMSharedMemory")
            if not h_mahm:
                return None

            p_mahm = MapViewOfFile(h_mahm, FILE_MAP_READ, 0, 0, 0)
            if not p_mahm:
                CloseHandle(h_mahm)
                return None

            try:
                mahm_sig = ctypes.c_uint32.from_address(p_mahm).value
                if mahm_sig != MAHM_SIGNATURE:
                    return None

                hdr_size = ctypes.c_uint32.from_address(p_mahm + 8).value
                num_entries = ctypes.c_uint32.from_address(p_mahm + 12).value
                entry_size = ctypes.c_uint32.from_address(p_mahm + 16).value

                mahm_fps = 0.0
                mahm_1pct = 0.0

                for i in range(num_entries):
                    offset = hdr_size + i * entry_size
                    raw = ctypes.string_at(p_mahm + offset, entry_size)
                    name = raw[0:260].split(b'\x00')[0].decode('latin-1').strip()
                    if name.lower() == "framerate":
                        val, = struct.unpack('<f', raw[1300:1304])
                        mahm_fps = val
                    elif name.lower() == "framerate 1% low":
                        val, = struct.unpack('<f', raw[1300:1304])
                        mahm_1pct = val

                if _is_valid_fps(mahm_fps):
                    ft_ms = round(1000.0 / mahm_fps, 2)
                    self.frametime_history.append(ft_ms)
                    valid_1pct = round(mahm_1pct, 1) if _is_valid_fps(mahm_1pct) else round(mahm_fps * 0.85, 1)
                    return {
                        "active": True,
                        "process": "3D GAME",
                        "fps": round(mahm_fps, 1),
                        "fps_1percent_low": valid_1pct,
                        "frametime_ms": ft_ms,
                        "frametime_history": list(self.frametime_history),
                    }
            finally:
                UnmapViewOfFile(p_mahm)
                CloseHandle(h_mahm)
        except Exception:
            pass
        return None

    def read_telemetry(self) -> Dict[str, Any]:
        self.last_poll_time = time.time()

        if not self._open_shared_memory():
            mahm_result = self._read_mahm_fallback()
            if mahm_result:
                return mahm_result

            self.frametime_history.append(0.0)
            return {
                "active": False,
                "process": "Desktop",
                "fps": 0.0,
                "fps_1percent_low": 0.0,
                "frametime_ms": 0.0,
                "frametime_history": list(self.frametime_history),
            }

        try:
            p = self.p_view
            sig = ctypes.c_uint32.from_address(p).value
            if sig != SIGNATURE_RTSS:
                self.close()
                mahm_result = self._read_mahm_fallback()
                if mahm_result:
                    return mahm_result

                self.frametime_history.append(0.0)
                return {
                    "active": False,
                    "process": "Desktop",
                    "fps": 0.0,
                    "fps_1percent_low": 0.0,
                    "frametime_ms": 0.0,
                    "frametime_history": list(self.frametime_history),
                }

            version = ctypes.c_uint32.from_address(p + 4).value
            app_entry_size = ctypes.c_uint32.from_address(p + 8).value
            app_arr_offset = ctypes.c_uint32.from_address(p + 12).value
            app_arr_size = ctypes.c_uint32.from_address(p + 16).value
            last_fg_app = ctypes.c_uint32.from_address(p + 64).value if version >= 0x00020010 else 0
            tick = GetTickCount()

            best_entry_addr: Optional[int] = None
            best_diff = 3000
            best_proc_name = "Desktop"

            if 0 <= last_fg_app < app_arr_size:
                addr = p + app_arr_offset + last_fg_app * app_entry_size
                pid = ctypes.c_uint32.from_address(addr).value
                if pid > 0:
                    raw_name = (ctypes.c_char * 260).from_address(addr + 4).value.decode('utf-8', errors='ignore')
                    base_name = os.path.basename(raw_name).lower()
                    if not any(ex in base_name for ex in EXCLUDED_PROCESSES):
                        time1 = ctypes.c_uint32.from_address(addr + 272).value
                        frame_time = ctypes.c_uint32.from_address(addr + 280).value
                        diff = (tick - time1) & 0xFFFFFFFF
                        if time1 > 0 and diff < 3000 and frame_time > 0:
                            best_entry_addr = addr
                            best_diff = diff
                            best_proc_name = base_name

            if best_entry_addr is None:
                for i in range(app_arr_size):
                    addr = p + app_arr_offset + i * app_entry_size
                    pid = ctypes.c_uint32.from_address(addr).value
                    if pid <= 0:
                        continue

                    raw_name = (ctypes.c_char * 260).from_address(addr + 4).value.decode('utf-8', errors='ignore')
                    base_name = os.path.basename(raw_name).lower()
                    if any(ex in base_name for ex in EXCLUDED_PROCESSES):
                        continue

                    time1 = ctypes.c_uint32.from_address(addr + 272).value
                    frame_time = ctypes.c_uint32.from_address(addr + 280).value
                    frames = ctypes.c_uint32.from_address(addr + 276).value
                    diff = (tick - time1) & 0xFFFFFFFF

                    if time1 > 0 and diff < best_diff and (frame_time > 0 or frames > 0):
                        best_diff = diff
                        best_entry_addr = addr
                        best_proc_name = base_name

            if best_entry_addr is None:
                mahm_result = self._read_mahm_fallback()
                if mahm_result:
                    return mahm_result

                self.frametime_history.append(0.0)
                return {
                    "active": False,
                    "process": "Desktop",
                    "fps": 0.0,
                    "fps_1percent_low": 0.0,
                    "frametime_ms": 0.0,
                    "frametime_history": list(self.frametime_history),
                }

            addr = best_entry_addr
            time0 = ctypes.c_uint32.from_address(addr + 268).value
            time1 = ctypes.c_uint32.from_address(addr + 272).value
            frames = ctypes.c_uint32.from_address(addr + 276).value
            frame_time_us = ctypes.c_uint32.from_address(addr + 280).value

            if 1000 <= frame_time_us < 2_000_000 and frame_time_us != 0xFFFFFFFF:
                fps = 1000000.0 / frame_time_us
                frametime_ms = round(frame_time_us / 1000.0, 2)
            elif time1 > time0 and frames > 0:
                fps = (1000.0 * frames) / (time1 - time0)
                frametime_ms = round(1000.0 / fps, 2) if _is_valid_fps(fps) else 0.0
            else:
                fps = 0.0
                frametime_ms = 0.0

            if not _is_valid_fps(fps):
                mahm_result = self._read_mahm_fallback()
                if mahm_result:
                    return mahm_result
                self.frametime_history.append(0.0)
                return {
                    "active": False,
                    "process": "Desktop",
                    "fps": 0.0,
                    "fps_1percent_low": 0.0,
                    "frametime_ms": 0.0,
                    "frametime_history": list(self.frametime_history),
                }

            buf_pos = ctypes.c_uint32.from_address(addr + 5020).value
            buf = (ctypes.c_uint32 * 1024).from_address(addr + 924)
            recent_samples = []
            for k in reversed(range(min(self.history_size, 1024))):
                idx = (buf_pos - 1 - k) % 1024
                val_us = buf[idx]
                if 1000 <= val_us < 2_000_000:
                    recent_samples.append(round(val_us / 1000.0, 2))

            if recent_samples:
                self.frametime_history = collections.deque(recent_samples[-self.history_size:], maxlen=self.history_size)
            else:
                self.frametime_history.append(frametime_ms)

            low1_raw = ctypes.c_uint32.from_address(addr + 9176).value
            if 0 < low1_raw < 10000:
                fps_1pct = round(low1_raw / 10.0, 1)
            else:
                valid_ft = [s for s in self.frametime_history if 1.0 <= s <= 1000.0]
                if len(valid_ft) >= 10:
                    sorted_ft = sorted(valid_ft)
                    p99_idx = int(len(sorted_ft) * 0.99)
                    p99_ft = sorted_ft[min(p99_idx, len(sorted_ft) - 1)]
                    fps_1pct = round(1000.0 / p99_ft, 1) if p99_ft >= 1.0 else round(fps * 0.85, 1)
                else:
                    fps_1pct = round(fps * 0.85, 1)

            if not _is_valid_fps(fps_1pct):
                fps_1pct = round(fps * 0.85, 1)

            clean_name = os.path.splitext(best_proc_name)[0].upper()
            is_active = _is_valid_fps(fps)

            return {
                "active": is_active,
                "process": clean_name if is_active else "Desktop",
                "fps": round(fps, 1),
                "fps_1percent_low": round(fps_1pct, 1),
                "frametime_ms": frametime_ms,
                "frametime_history": list(self.frametime_history),
            }

        except Exception:
            self.close()
            mahm_result = self._read_mahm_fallback()
            if mahm_result:
                return mahm_result

            self.frametime_history.append(0.0)
            return {
                "active": False,
                "process": "Desktop",
                "fps": 0.0,
                "fps_1percent_low": 0.0,
                "frametime_ms": 0.0,
                "frametime_history": list(self.frametime_history),
            }
