"""
PulseDeck Companion Agent
Linux FPS / Frametime Reader
Optionally reads live stats from Gamescope stats pipe/file if present.
"""

import collections
import os
import time
from typing import Dict, Any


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

    def read_telemetry(self) -> Dict[str, Any]:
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

            if fps <= 1.0:
                return self._idle_payload()

            if ft_ms <= 0.0:
                ft_ms = round(1000.0 / fps, 2)

            self.frametime_history.append(round(ft_ms, 2))
            valid_ft = [s for s in self.frametime_history if s > 1.0]
            if len(valid_ft) >= 10:
                sorted_ft = sorted(valid_ft)
                p99_ft = sorted_ft[min(int(len(sorted_ft) * 0.99), len(sorted_ft) - 1)]
                fps_1pct = round(1000.0 / p99_ft, 1) if p99_ft > 0 else round(fps * 0.85, 1)
            else:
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
