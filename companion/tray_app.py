"""
PulseDeck Companion Tray Application (tray_app.py)
Starts the PulseDeck telemetry daemon in a background thread and displays
a system tray icon with LAN IP, MAC address, and Quit actions.
Falls back cleanly to console mode if no system tray is available.
"""

import asyncio
import sys
import threading

from pulsedeck_host import PulseDeckDaemon, get_primary_lan_ip, get_primary_mac


def _create_tray_image():
    from PIL import Image, ImageDraw

    size = 64
    img = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    draw = ImageDraw.Draw(img)
    # Dark circle background
    draw.ellipse((2, 2, size - 2, size - 2), fill=(10, 10, 10, 255), outline=(255, 255, 255, 255), width=3)
    # Pulse waveform in PulseDeck accent orange (#DA3E00)
    points = [
        (12, 32),
        (22, 32),
        (27, 18),
        (33, 46),
        (39, 24),
        (44, 32),
        (52, 32),
    ]
    draw.line(points, fill=(218, 62, 0, 255), width=4, joint="curve")
    return img


def _copy_to_clipboard(text: str):
    try:
        import tkinter as tk
        root = tk.Tk()
        root.withdraw()
        root.clipboard_clear()
        root.clipboard_append(text)
        root.update()
        root.destroy()
    except Exception:
        pass


def main():
    daemon = PulseDeckDaemon()
    loop_holder = {}

    def run_daemon():
        loop = asyncio.new_event_loop()
        asyncio.set_event_loop(loop)
        loop_holder["loop"] = loop
        try:
            loop.run_until_complete(daemon.start())
        except Exception as exc:
            print(f"[PULSEDECK] Daemon error: {exc}")
        finally:
            loop.close()

    worker = threading.Thread(target=run_daemon, daemon=True)
    worker.start()

    lan_ip = get_primary_lan_ip()
    mac = get_primary_mac(lan_ip)

    try:
        import pystray

        def on_copy_info(icon, item):
            _copy_to_clipboard(f"IP: {lan_ip}:{daemon.port}\nMAC: {mac}")

        def on_quit(icon, item):
            loop = loop_holder.get("loop")
            if loop and not loop.is_closed():
                loop.call_soon_threadsafe(daemon.stop)
            icon.stop()

        menu = pystray.Menu(
            pystray.MenuItem(f"PulseDeck ({lan_ip}:{daemon.port})", None, enabled=False),
            pystray.MenuItem(f"MAC: {mac}", None, enabled=False),
            pystray.Menu.SEPARATOR,
            pystray.MenuItem("Copy IP & MAC", on_copy_info),
            pystray.MenuItem("Quit", on_quit),
        )
        tray = pystray.Icon("PulseDeck", _create_tray_image(), "PulseDeck Companion", menu)
        tray.run()
    except Exception:
        # Headless fallback
        try:
            worker.join()
        except KeyboardInterrupt:
            loop = loop_holder.get("loop")
            if loop and not loop.is_closed():
                loop.call_soon_threadsafe(daemon.stop)
            sys.exit(0)


if __name__ == "__main__":
    main()
