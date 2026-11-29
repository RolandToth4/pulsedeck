"""
PulseDeck Companion Agent
Linux MPRIS2 Media Service (via playerctl)
"""

import asyncio
import base64
import hashlib
import os
import shutil
import urllib.parse
import urllib.request
from typing import Dict, Any, Optional


class LinuxMediaService:
    def __init__(self):
        self.playerctl_bin = shutil.which("playerctl")
        self.current_art_base64: Optional[str] = None
        self.current_art_id: Optional[str] = None
        self.last_track_key: str = ""
        self.last_art_url: str = ""

    async def initialize(self):
        self.playerctl_bin = shutil.which("playerctl")

    async def _run_playerctl(self, *args: str) -> Optional[str]:
        if not self.playerctl_bin:
            return None
        try:
            proc = await asyncio.create_subprocess_exec(
                self.playerctl_bin,
                *args,
                stdout=asyncio.subprocess.PIPE,
                stderr=asyncio.subprocess.DEVNULL,
            )
            stdout, _ = await asyncio.wait_for(proc.communicate(), timeout=1.5)
            if proc.returncode != 0:
                return None
            return stdout.decode("utf-8", errors="ignore").strip()
        except Exception:
            return None

    def _fetch_artwork_sync(self, art_url: str) -> Optional[str]:
        if not art_url:
            return None
        try:
            if art_url.startswith("file://"):
                parsed = urllib.parse.urlparse(art_url)
                local_path = urllib.parse.unquote(parsed.path)
                if os.path.exists(local_path):
                    with open(local_path, "rb") as f:
                        return base64.b64encode(f.read()).decode("utf-8")
            elif art_url.startswith("http://") or art_url.startswith("https://"):
                req = urllib.request.Request(art_url, headers={"User-Agent": "PulseDeck/1.0"})
                with urllib.request.urlopen(req, timeout=3.0) as resp:
                    if resp.status == 200:
                        data = resp.read(5 * 1024 * 1024)
                        if data:
                            return base64.b64encode(data).decode("utf-8")
            elif os.path.exists(art_url):
                with open(art_url, "rb") as f:
                    return base64.b64encode(f.read()).decode("utf-8")
        except Exception:
            return None
        return None

    def _empty_state(self, status: str = "Stopped") -> Dict[str, Any]:
        return {
            "active": False,
            "status": status,
            "title": "",
            "artist": "",
            "album": "",
            "source": "",
            "position_ms": 0,
            "duration_ms": 0,
            "has_art": False,
            "art_id": None,
        }

    async def get_media_state(self) -> Dict[str, Any]:
        if not self.playerctl_bin:
            return self._empty_state("Unavailable")

        fmt = "{{playerName}}\t{{status}}\t{{title}}\t{{artist}}\t{{album}}\t{{mpris:length}}\t{{mpris:artUrl}}"
        raw = await self._run_playerctl("metadata", "--format", fmt)
        if not raw:
            self.last_track_key = ""
            self.last_art_url = ""
            self.current_art_base64 = None
            self.current_art_id = None
            return self._empty_state("Stopped")

        parts = raw.split("\t")
        while len(parts) < 7:
            parts.append("")

        source_raw, status_raw, title, artist, album, length_str, art_url = parts[:7]
        source = source_raw.capitalize() if source_raw else "Media Player"
        status_str = status_raw if status_raw in ("Playing", "Paused", "Stopped") else "Stopped"
        is_playing = (status_str == "Playing")

        duration_ms = 0
        try:
            if length_str:
                duration_ms = max(0, int(length_str) // 1000)
        except ValueError:
            duration_ms = 0

        position_ms = 0
        pos_raw = await self._run_playerctl("position")
        if pos_raw:
            try:
                position_ms = max(0, int(float(pos_raw) * 1000))
                if duration_ms > 0:
                    position_ms = min(duration_ms, position_ms)
            except ValueError:
                position_ms = 0

        track_key = f"{source}::{title}::{artist}::{album}"
        if track_key != self.last_track_key or art_url != self.last_art_url:
            self.last_track_key = track_key
            self.last_art_url = art_url
            if art_url:
                art_b64 = await asyncio.to_thread(self._fetch_artwork_sync, art_url)
                if art_b64:
                    self.current_art_base64 = art_b64
                    self.current_art_id = hashlib.md5(art_b64[:256].encode()).hexdigest()[:12]
                else:
                    self.current_art_base64 = None
                    self.current_art_id = None
            else:
                self.current_art_base64 = None
                self.current_art_id = None

        return {
            "active": bool(title or is_playing),
            "status": status_str,
            "title": title,
            "artist": artist,
            "album": album,
            "source": source,
            "position_ms": position_ms,
            "duration_ms": duration_ms,
            "has_art": bool(self.current_art_base64),
            "art_id": self.current_art_id,
        }

    def get_cached_artwork(self) -> Optional[str]:
        return self.current_art_base64

    async def execute_command(self, command: str, value: Any = None) -> bool:
        if not self.playerctl_bin:
            return False

        if command in ("play_pause", "toggle"):
            return (await self._run_playerctl("play-pause")) is not None
        if command == "play":
            return (await self._run_playerctl("play")) is not None
        if command == "pause":
            return (await self._run_playerctl("pause")) is not None
        if command in ("next", "skip_next"):
            return (await self._run_playerctl("next")) is not None
        if command in ("prev", "previous", "skip_previous"):
            return (await self._run_playerctl("previous")) is not None
        if command == "seek" and value is not None:
            try:
                pos_sec = max(0.0, float(value) / 1000.0)
                return (await self._run_playerctl("position", f"{pos_sec:.2f}")) is not None
            except (ValueError, TypeError):
                return False
        return False
