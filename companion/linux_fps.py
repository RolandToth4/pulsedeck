"""
PulseDeck Companion Agent
Linux FPS / Frametime Reader
Reads live stats from PulseDeck's Vulkan implicit layer (/dev/shm/pulsedeck_fps_*.txt)
with fallback to Gamescope stats pipe/file if present.
"""

import collections
import glob
import math
import os
import time
from typing import Dict, Any, List, Optional


def _is_valid_fps(val: Any) -> bool:
    return isinstance(val, (int, float)) and not math.isnan(val) and not math.isinf(val) and 1.0 < val <= 1000.0


class LinuxFPSReader:
    def __init__(self, history_size: int = 120):
        self.history_size = history_size
        self.frametime_history = collections.deque([0.0] * history_size, maxlen=history_size)
        self.stats_path = os.environ.get("PULSEDECK_FPS_FILE", "/tmp/gamescope-stats")

    def close(self):
        pass

    def _idle_payload(self) -> Dict[str, Any]:
        self.frametime_history.append(0.0)
        return {
            "active": False,
            "process": "Desktop",
            "fps": 0.0,
            "fps_1percent_low": 0.0,
            "frametime_ms": 0.0,
            "frametime_history": list(self.frametime_history),
        }

    def _read_vulkan_layer_telemetry(self) -> Optional[Dict[str, Any]]:
        now = time.time()
        best_mtime = 0.0
        best_data: Optional[Dict[str, Any]] = None

        for path in glob.glob("/dev/shm/pulsedeck_fps_*.txt"):
            try:
                mtime = os.path.getmtime(path)
            except OSError:
                continue

            age = now - mtime
            if age > 30.0:
                try:
                    os.unlink(path)
                except OSError:
                    pass
                continue

            if age > 3.0 or mtime <= best_mtime:
                continue

            try:
                with open(path, "r", encoding="utf-8", errors="ignore") as f:
                    content = f.read()
            except OSError:
                continue

            fields: Dict[str, str] = {}
            for ln in content.splitlines():
                if "=" in ln:
                    k, v = ln.split("=", 1)
                    fields[k.strip().lower()] = v.strip()

            try:
                fps = float(fields.get("fps", "0"))
                fps_1pct = float(fields.get("fps_1pct", "0"))
                ft_ms = float(fields.get("frametime_ms", "0"))
            except ValueError:
                continue

            if not _is_valid_fps(fps):
                continue

            proc = fields.get("process", "GAME").strip() or "GAME"
            history_vals: List[float] = []
            hist_raw = fields.get("history", "")
            if hist_raw:
                for token in hist_raw.split(","):
                    token = token.strip()
                    if not token:
                        continue
                    try:
                        history_vals.append(round(float(token), 2))
                    except ValueError:
                        pass

            best_mtime = mtime
            best_data = {
                "process": proc,
                "fps": fps,
                "fps_1pct": fps_1pct,
                "ft_ms": ft_ms,
                "history": history_vals,
            }

        if best_data is None:
            return None

        fps = best_data["fps"]
        ft_ms = best_data["ft_ms"] if best_data["ft_ms"] > 0.0 else round(1000.0 / fps, 2)
        raw_1pct = best_data["fps_1pct"]
        fps_1pct = raw_1pct if _is_valid_fps(raw_1pct) else round(fps * 0.85, 1)

        history_vals = best_data["history"]
        if history_vals:
            trimmed = history_vals[-self.history_size:]
            padded = [0.0] * max(0, self.history_size - len(trimmed)) + trimmed
            self.frametime_history = collections.deque(padded, maxlen=self.history_size)
        else:
            self.frametime_history.append(round(ft_ms, 2))

        return {
            "active": True,
            "process": best_data["process"],
            "fps": round(fps, 1),
            "fps_1percent_low": round(fps_1pct, 1),
            "frametime_ms": round(ft_ms, 2),
            "frametime_history": list(self.frametime_history),
        }

    def read_telemetry(self) -> Dict[str, Any]:
        vulkan_data = self._read_vulkan_layer_telemetry()
        if vulkan_data is not None:
            return vulkan_data

        if not self.stats_path or not os.path.exists(self.stats_path):
            return self._idle_payload()

        try:
            mtime = os.path.getmtime(self.stats_path)
            if (time.time() - mtime) > 3.0:
                return self._idle_payload()

            with open(self.stats_path, "r", encoding="utf-8", errors="ignore") as f:
                lines = [ln.strip() for ln in f.read().splitlines() if ln.strip()]

            if not lines:
                return self._idle_payload()

            fps = 0.0
            ft_ms = 0.0
            proc = "GAMESCOPE"

            for ln in lines[-12:]:
                if "=" in ln:
                    k, v = ln.split("=", 1)
                    k = k.strip().lower()
                    v = v.strip()
                    if k in ("fps", "framerate"):
                        fps = float(v)
                    elif k in ("frametime", "frametime_ms"):
                        ft_ms = float(v)
                    elif k in ("process", "app", "name"):
                        proc = v.upper()
                elif "," in ln:
                    parts = [p.strip() for p in ln.split(",")]
                    try:
                        cand_fps = float(parts[0])
                        if cand_fps > 1.0:
                            fps = cand_fps
                            if len(parts) > 1:
                                ft_ms = float(parts[1])
                    except ValueError:
                        pass

            if not _is_valid_fps(fps):
                return self._idle_payload()

            if ft_ms <= 0.0:
                ft_ms = round(1000.0 / fps, 2)

            self.frametime_history.append(round(ft_ms, 2))
            valid_ft = [s for s in self.frametime_history if 1.0 <= s <= 1000.0]
            if len(valid_ft) >= 10:
                sorted_ft = sorted(valid_ft)
                p99_ft = sorted_ft[min(int(len(sorted_ft) * 0.99), len(sorted_ft) - 1)]
                fps_1pct = round(1000.0 / p99_ft, 1) if p99_ft >= 1.0 else round(fps * 0.85, 1)
            else:
                fps_1pct = round(fps * 0.85, 1)
            if not _is_valid_fps(fps_1pct):
                fps_1pct = round(fps * 0.85, 1)

            return {
                "active": True,
                "process": proc,
                "fps": round(fps, 1),
                "fps_1percent_low": fps_1pct,
                "frametime_ms": round(ft_ms, 2),
                "frametime_history": list(self.frametime_history),
            }
        except Exception:
            return self._idle_payload()
