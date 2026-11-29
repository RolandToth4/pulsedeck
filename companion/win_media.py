"""
PulseDeck Companion Agent
Windows GSMTC Media Transport Hook (WinRT)
"""

import base64
import hashlib
import time
from typing import Dict, Any, Optional

try:
    from winrt.windows.media.control import (
        GlobalSystemMediaTransportControlsSessionManager as MediaManager,
        GlobalSystemMediaTransportControlsSessionPlaybackStatus as PlaybackStatus,
    )
    from winrt.windows.storage.streams import DataReader
    WINRT_AVAILABLE = True
except ImportError:
    WINRT_AVAILABLE = False


class MediaService:
    def __init__(self):
        self.manager = None
        self.current_art_base64: Optional[str] = None
        self.current_art_id: Optional[str] = None
        self.last_track_key: str = ""
        self.art_retry_pending: bool = False

    async def initialize(self):
        if not WINRT_AVAILABLE:
            return
        try:
            self.manager = await MediaManager.request_async()
        except Exception:
            self.manager = None

    async def _extract_thumbnail(self, thumbnail_ref) -> Optional[str]:
        if not thumbnail_ref:
            return None
        try:
            stream = await thumbnail_ref.open_read_async()
            size = stream.size
            if size == 0:
                return None
            reader = DataReader(stream)
            await reader.load_async(size)
            byte_array = bytearray(size)
            reader.read_bytes(byte_array)
            return base64.b64encode(byte_array).decode("utf-8")
        except Exception:
            return None

    def _empty(self, status: str) -> Dict[str, Any]:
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
        if not WINRT_AVAILABLE:
            return self._empty("Unavailable")

        if not self.manager:
            await self.initialize()
            if not self.manager:
                return self._empty("Stopped")

        try:
            session = self.manager.get_current_session()
            if not session:
                return self._empty("Stopped")

            playback_info = session.get_playback_info()
            status_enum = playback_info.playback_status if playback_info else None
            status_map = {
                PlaybackStatus.CLOSED: "Closed",
                PlaybackStatus.OPENED: "Opened",
                PlaybackStatus.CHANGING: "Changing",
                PlaybackStatus.STOPPED: "Stopped",
                PlaybackStatus.PLAYING: "Playing",
                PlaybackStatus.PAUSED: "Paused",
            }
            status_str = status_map.get(status_enum, "Unknown")
            is_playing = (status_str == "Playing")

            source_app = session.source_app_user_model_id or "Media Player"
            if "Spotify" in source_app:
                source_app = "Spotify"
            elif "Chrome" in source_app:
                source_app = "Chrome"
            elif "Edge" in source_app:
                source_app = "Edge"

            props = await session.try_get_media_properties_async()
            title = props.title if props else ""
            artist = props.artist if props else ""
            album = props.album_title if props else ""

            track_key = f"{source_app}::{title}::{artist}::{album}"
            if track_key != self.last_track_key:
                self.last_track_key = track_key
                self.art_retry_pending = False
                if props and props.thumbnail:
                    art_b64 = await self._extract_thumbnail(props.thumbnail)
                    if art_b64:
                        self.current_art_base64 = art_b64
                        self.current_art_id = hashlib.md5(art_b64[:256].encode()).hexdigest()[:12]
                    else:
                        self.current_art_base64 = None
                        self.current_art_id = None
                        self.art_retry_pending = True
                else:
                    self.current_art_base64 = None
                    self.current_art_id = None
                    if title:
                        self.art_retry_pending = True
            elif self.art_retry_pending and self.current_art_base64 is None:
                self.art_retry_pending = False
                if props and props.thumbnail:
                    art_b64 = await self._extract_thumbnail(props.thumbnail)
                    if art_b64:
                        self.current_art_base64 = art_b64
                        self.current_art_id = hashlib.md5(art_b64[:256].encode()).hexdigest()[:12]

            timeline = session.get_timeline_properties()
            position_ms = 0
            duration_ms = 0

            if timeline:
                duration_ms = int(timeline.end_time.total_seconds() * 1000)
                base_pos = int(timeline.position.total_seconds() * 1000)
                if is_playing and timeline.last_updated_time:
                    try:
                        elapsed = (time.time() - timeline.last_updated_time.timestamp()) * 1000
                        position_ms = min(duration_ms, max(0, int(base_pos + elapsed)))
                    except Exception:
                        position_ms = base_pos
                else:
                    position_ms = base_pos

            return {
                "active": bool(title or is_playing),
                "status": status_str,
                "title": title,
                "artist": artist,
                "album": album,
                "source": source_app,
                "position_ms": position_ms,
                "duration_ms": duration_ms,
                "has_art": bool(self.current_art_base64),
                "art_id": self.current_art_id,
            }

        except Exception:
            return self._empty("Error")

    def get_cached_artwork(self) -> Optional[str]:
        return self.current_art_base64

    async def execute_command(self, command: str, value: Any = None) -> bool:
        if not self.manager:
            await self.initialize()
            if not self.manager:
                return False

        try:
            session = self.manager.get_current_session()
            if not session:
                return False

            if command in ("play_pause", "toggle"):
                return await session.try_toggle_play_pause_async()
            if command == "play":
                return await session.try_play_async()
            if command == "pause":
                return await session.try_pause_async()
            if command in ("next", "skip_next"):
                return await session.try_skip_next_async()
            if command in ("prev", "previous", "skip_previous"):
                return await session.try_skip_previous_async()
            if command == "seek" and value is not None:
                pos_100ns = int(value) * 10000
                return await session.try_change_playback_position_async(pos_100ns)
        except Exception:
            return False
        return False
