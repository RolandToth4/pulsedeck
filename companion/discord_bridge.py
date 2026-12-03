"""
PulseDeck Companion Agent
Localhost WebSocket bridge for the Vencord / BetterDiscord PulseDeckBridge plugin (127.0.0.1:4243).
"""

import json
from typing import Any, Awaitable, Callable, Dict, Optional, Set
import websockets


def _default_discord_state() -> Dict[str, Any]:
    return {
        "connected": False,
        "in_voice": False,
        "channel_name": "",
        "guild_name": "",
        "self_mute": False,
        "self_deaf": False,
        "video_enabled": False,
        "streaming": False,
        "soundboard": [],
        "active_streams": [],
    }


class DiscordBridgeServer:
    def __init__(self, host: str = "127.0.0.1", port: int = 4243):
        self.host = host
        self.port = port
        self.clients: Set[Any] = set()
        self.state: Dict[str, Any] = _default_discord_state()
        self._server = None
        self.on_stream_frame: Optional[Callable[[bytes], Awaitable[None]]] = None

    async def start(self):
        self._server = await websockets.serve(
            self._ws_handler,
            self.host,
            self.port,
            compression=None,
            max_size=4 * 1024 * 1024,
            write_limit=512 * 1024,
        )

    async def stop(self):
        if self._server is not None:
            self._server.close()
            await self._server.wait_closed()
            self._server = None

    async def _ws_handler(self, websocket):
        self.clients.add(websocket)
        self.state["connected"] = True
        print(f"[PULSEDECK] Discord bridge connected (clients: {len(self.clients)})")
        try:
            async for raw in websocket:
                if isinstance(raw, (bytes, bytearray)):
                    if self.on_stream_frame is not None:
                        await self.on_stream_frame(bytes(raw))
                    continue
                try:
                    msg = json.loads(raw)
                except json.JSONDecodeError:
                    continue
                if msg.get("type") == "discord_state":
                    self.state = {
                        "connected": True,
                        "in_voice": bool(msg.get("in_voice", False)),
                        "channel_name": str(msg.get("channel_name", "")),
                        "guild_name": str(msg.get("guild_name", "")),
                        "self_mute": bool(msg.get("self_mute", False)),
                        "self_deaf": bool(msg.get("self_deaf", False)),
                        "video_enabled": bool(msg.get("video_enabled", False)),
                        "streaming": bool(msg.get("streaming", False)),
                        "soundboard": msg.get("soundboard", []) if isinstance(msg.get("soundboard"), list) else [],
                        "active_streams": msg.get("active_streams", []) if isinstance(msg.get("active_streams"), list) else [],
                    }
        except websockets.exceptions.ConnectionClosed:
            pass
        finally:
            self.clients.discard(websocket)
            if not self.clients:
                self.state = _default_discord_state()
            print(f"[PULSEDECK] Discord bridge disconnected (remaining: {len(self.clients)})")

    def get_state(self) -> Dict[str, Any]:
        if not self.clients:
            return _default_discord_state()
        return self.state

    async def send_command(
        self,
        command: str,
        sound_id: Optional[str] = None,
        guild_id: Optional[str] = None,
        stream_key: Optional[str] = None,
    ) -> bool:
        if not self.clients or not command:
            return False

        payload: Dict[str, Any] = {"action": command}
        if sound_id is not None:
            payload["sound_id"] = sound_id
        if guild_id is not None:
            payload["guild_id"] = guild_id
        if stream_key is not None:
            payload["stream_key"] = stream_key

        msg_str = json.dumps(payload)
        sent = False
        dead = set()
        for ws in list(self.clients):
            try:
                await ws.send(msg_str)
                sent = True
            except Exception:
                dead.add(ws)
        for ws in dead:
            self.clients.discard(ws)
        if not self.clients:
            self.state = _default_discord_state()
        return sent
