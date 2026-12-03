"""
PulseDeck Companion Daemon (pulsedeck_host.py)
Cross-platform (Windows & Linux) low-latency telemetry broadcaster over WebSocket (:4242)
with local Vencord/BetterDiscord WebSocket bridge (127.0.0.1:4243).
"""

import asyncio
import json
import os
import socket
import sys
import time
import uuid
from typing import Set, Dict, Any

import psutil
import websockets

from discord_bridge import DiscordBridgeServer

IS_WINDOWS = (sys.platform == "win32")

if IS_WINDOWS:
    from win_rtss import RTSSReader as FPSReader
    from win_hardware import HardwareMonitor
    from win_media import MediaService
    from win_nightlight import NightLightMonitor
else:
    from linux_fps import LinuxFPSReader as FPSReader
    from linux_hardware import LinuxHardwareMonitor as HardwareMonitor
    from linux_media import LinuxMediaService as MediaService
    from linux_nightlight import LinuxNightLightMonitor as NightLightMonitor

DEFAULT_PORT = 4242
DEFAULT_RATE_HZ = 2


def detect_os_info():
    if IS_WINDOWS:
        return "windows", "Windows"
    os_name = "Linux"
    try:
        if os.path.exists("/etc/os-release"):
            with open("/etc/os-release", "r", encoding="utf-8", errors="ignore") as f:
                for line in f:
                    if line.startswith("PRETTY_NAME="):
                        os_name = line.split("=", 1)[1].strip().strip('"')
                        break
                    if line.startswith("NAME=") and os_name == "Linux":
                        os_name = line.split("=", 1)[1].strip().strip('"')
    except Exception:
        pass
    return "linux", os_name


def get_primary_lan_ip() -> str:
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
            s.connect(("8.8.8.8", 80))
            return s.getsockname()[0]
    except Exception:
        try:
            for ip in socket.gethostbyname_ex(socket.gethostname())[2]:
                if not ip.startswith("127."):
                    return ip
        except Exception:
            pass
    return "127.0.0.1"


def get_primary_mac(target_ip: str = "") -> str:
    try:
        addrs = psutil.net_if_addrs()
        af_link = getattr(psutil, "AF_LINK", None)
        for iface, iface_addrs in addrs.items():
            has_target_ip = any(a.family == socket.AF_INET and a.address == target_ip for a in iface_addrs)
            if target_ip and not has_target_ip:
                continue
            for a in iface_addrs:
                if (af_link is not None and a.family == af_link) or (hasattr(socket, "AF_PACKET") and a.family == socket.AF_PACKET):
                    mac = a.address.replace("-", ":").upper()
                    if len(mac) == 17 and mac != "00:00:00:00:00:00":
                        return mac
    except Exception:
        pass
    node = uuid.getnode()
    return ":".join(f"{(node >> shift) & 0xFF:02X}" for shift in range(40, -1, -8))


class PulseDeckDaemon:
    def __init__(self, host: str = "0.0.0.0", port: int = DEFAULT_PORT):
        self.host = host
        self.port = port
        self.connected_clients: Set[Any] = set()
        self.client_rates: Dict[Any, int] = {}
        self.stream_watchers: Set[Any] = set()
        self._stream_sending: Set[Any] = set()
        self._pending_stream_frame: Dict[Any, bytes] = {}
        self._logged_first_stream_frame = False

        self.os_type, self.os_name = detect_os_info()
        self.rtss = FPSReader(history_size=120)
        self.hardware = HardwareMonitor()
        self.media = MediaService()
        self.nightlight = NightLightMonitor()
        self.discord = DiscordBridgeServer("127.0.0.1", 4243)
        self.discord.on_stream_frame = self._forward_stream_frame

        self.is_running = False
        self.base_rate_hz = DEFAULT_RATE_HZ
        self._stop_event: asyncio.Event | None = None

    async def handle_client_message(self, websocket, message_str: str):
        try:
            msg = json.loads(message_str)
            action = msg.get("action")

            if action == "ping":
                await websocket.send(json.dumps({
                    "type": "pong",
                    "client_time": msg.get("client_time", 0),
                    "host_time": int(time.time() * 1000),
                }))

            elif action == "media":
                cmd = msg.get("command")
                val = msg.get("value")
                success = await self.media.execute_command(cmd, val)
                await websocket.send(json.dumps({
                    "type": "media_ack",
                    "command": cmd,
                    "success": success,
                }))

            elif action == "get_art":
                art_b64 = self.media.get_cached_artwork()
                await websocket.send(json.dumps({
                    "type": "media_art",
                    "art_id": self.media.current_art_id,
                    "art_base64": art_b64 or "",
                }))

            elif action == "set_rate":
                requested_hz = int(msg.get("rate_hz", DEFAULT_RATE_HZ))
                clamped_hz = max(1, min(60, requested_hz))
                self.client_rates[websocket] = clamped_hz
                await websocket.send(json.dumps({
                    "type": "config_ack",
                    "rate_hz": clamped_hz,
                }))

            elif action == "discord":
                cmd = msg.get("command", "")
                sound_id = msg.get("sound_id")
                guild_id = msg.get("guild_id")
                stream_key = msg.get("stream_key")
                if cmd == "watch_stream":
                    self.stream_watchers.add(websocket)
                    self._logged_first_stream_frame = False
                    success = await self.discord.send_command(cmd, sound_id, guild_id, stream_key)
                    print(f"[PULSEDECK] Stream watch requested: {stream_key} (forwarded={success})")
                elif cmd == "stop_watch_stream":
                    self.stream_watchers.discard(websocket)
                    self._pending_stream_frame.pop(websocket, None)
                    if not self.stream_watchers:
                        self._logged_first_stream_frame = False
                        success = await self.discord.send_command(cmd, sound_id, guild_id, stream_key)
                        print("[PULSEDECK] Stream watch stopped")
                    else:
                        success = True
                        print(f"[PULSEDECK] Stream watcher removed (remaining={len(self.stream_watchers)})")
                else:
                    success = await self.discord.send_command(cmd, sound_id, guild_id, stream_key)
                await websocket.send(json.dumps({
                    "type": "discord_ack",
                    "command": cmd,
                    "success": success,
                }))

        except json.JSONDecodeError:
            pass
        except Exception as ex:
            print(f"[PULSEDECK] Error handling message: {ex}")

    async def register(self, websocket):
        self.connected_clients.add(websocket)
        self.client_rates[websocket] = self.base_rate_hz
        client_ip = websocket.remote_address[0] if websocket.remote_address else "Unknown"
        print(f"[PULSEDECK] Client connected: {client_ip} (Total: {len(self.connected_clients)})")

        try:
            await websocket.send(json.dumps({
                "type": "welcome",
                "host_node": socket.gethostname(),
                "os": self.os_type,
                "os_name": self.os_name,
                "rate_hz": self.base_rate_hz,
                "server_time": int(time.time() * 1000),
            }))
        except Exception:
            pass

    async def _send_frame_to_client(self, websocket, initial_bytes: bytes):
        self._stream_sending.add(websocket)
        frame_bytes: bytes | None = initial_bytes
        try:
            while frame_bytes is not None and websocket in self.stream_watchers and websocket in self.connected_clients:
                await websocket.send(frame_bytes)
                frame_bytes = self._pending_stream_frame.pop(websocket, None)
        except Exception:
            await self.unregister(websocket)
        finally:
            self._pending_stream_frame.pop(websocket, None)
            self._stream_sending.discard(websocket)

    async def _forward_stream_frame(self, frame_bytes: bytes):
        if not self.stream_watchers:
            return
        if not self._logged_first_stream_frame:
            self._logged_first_stream_frame = True
            print(f"[PULSEDECK] Forwarding stream frames ({len(frame_bytes)} bytes, watchers={len(self.stream_watchers)})")
        for ws in list(self.stream_watchers):
            if ws not in self.connected_clients:
                continue
            if ws in self._stream_sending:
                self._pending_stream_frame[ws] = frame_bytes
                continue
            asyncio.create_task(self._send_frame_to_client(ws, frame_bytes))

    async def unregister(self, websocket):
        self.connected_clients.discard(websocket)
        self.client_rates.pop(websocket, None)
        was_watching = websocket in self.stream_watchers
        self.stream_watchers.discard(websocket)
        self._pending_stream_frame.pop(websocket, None)
        self._stream_sending.discard(websocket)
        if was_watching and not self.stream_watchers:
            await self.discord.send_command("stop_watch_stream")
        client_ip = websocket.remote_address[0] if websocket.remote_address else "Unknown"
        print(f"[PULSEDECK] Client disconnected: {client_ip} (Remaining: {len(self.connected_clients)})")

    async def ws_handler(self, websocket):
        await self.register(websocket)
        try:
            async for message in websocket:
                await self.handle_client_message(websocket, message)
        except websockets.exceptions.ConnectionClosed:
            pass
        finally:
            await self.unregister(websocket)

    async def broadcast_loop(self):
        last_media_poll = 0.0
        cached_media_state = {}

        while self.is_running:
            start_time = time.time()

            if self.connected_clients:
                rtss_data = self.rtss.read_telemetry()
                hw_data = self.hardware.get_telemetry()

                if (start_time - last_media_poll) >= 0.2:
                    cached_media_state = await self.media.get_media_state()
                    last_media_poll = start_time

                payload = {
                    "type": "telemetry",
                    "timestamp": int(start_time * 1000),
                    "os": self.os_type,
                    "os_name": self.os_name,
                    "rtss": rtss_data,
                    "cpu": hw_data["cpu"],
                    "gpu": hw_data["gpu"],
                    "memory": hw_data["memory"],
                    "media": cached_media_state,
                    "night_light": self.nightlight.get_state(),
                    "discord": self.discord.get_state(),
                }

                payload_str = json.dumps(payload)
                disconnected = set()
                for ws in list(self.connected_clients):
                    try:
                        await ws.send(payload_str)
                    except Exception:
                        disconnected.add(ws)

                for ws in disconnected:
                    await self.unregister(ws)

            elapsed = time.time() - start_time
            sleep_duration = max(0.005, (1.0 / self.base_rate_hz) - elapsed)
            await asyncio.sleep(sleep_duration)

    def stop(self):
        self.is_running = False
        if self._stop_event is not None:
            self._stop_event.set()

    async def start(self):
        self.is_running = True
        self._stop_event = asyncio.Event()
        await self.media.initialize()

        lan_ip = get_primary_lan_ip()
        mac = get_primary_mac(lan_ip)

        print("=" * 60)
        print("  PULSEDECK COMPANION AGENT")
        print(f"  Host: {socket.gethostname()} | OS: {self.os_name} ({self.os_type})")
        print(f"  WebSocket: ws://{lan_ip}:{self.port}")
        print(f"  MAC (WOL): {mac}")
        print("  Discord Bridge: ws://127.0.0.1:4243")
        print("=" * 60)

        await self.discord.start()
        server = await websockets.serve(
            self.ws_handler,
            self.host,
            self.port,
            compression=None,
            max_size=4 * 1024 * 1024,
            write_limit=512 * 1024,
        )
        broadcast_task = asyncio.create_task(self.broadcast_loop())

        try:
            await self._stop_event.wait()
        except asyncio.CancelledError:
            pass
        finally:
            self.is_running = False
            broadcast_task.cancel()
            server.close()
            await server.wait_closed()
            await self.discord.stop()
            self.rtss.close()


def main():
    daemon = PulseDeckDaemon()
    try:
        asyncio.run(daemon.start())
    except KeyboardInterrupt:
        print("\n[PULSEDECK] Shutting down gracefully...")


if __name__ == "__main__":
    main()
