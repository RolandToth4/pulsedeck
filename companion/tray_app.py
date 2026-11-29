"""
PulseDeck Companion Tray Application (tray_app.py)
Starts the PulseDeck telemetry daemon in a background thread and displays
a system tray icon with LAN IP, MAC address, Pairing QR popup, and Quit actions.
"""

import asyncio
import socket
import sys
import threading
import urllib.parse
from pathlib import Path

from pulsedeck_host import PulseDeckDaemon, get_primary_lan_ip, get_primary_mac


def _resource_path(rel_path: str) -> Path:
    if hasattr(sys, "_MEIPASS"):
        return Path(sys._MEIPASS) / rel_path
    return Path(__file__).resolve().parent.parent / rel_path


def _load_logo_image():
    from PIL import Image, ImageDraw

    png_path = _resource_path("assets/pulsedeck.png")
    if png_path.exists():
        try:
            return Image.open(png_path).convert("RGBA")
        except Exception:
            pass

    size = 64
    img = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    draw = ImageDraw.Draw(img)
    draw.ellipse((2, 2, size - 2, size - 2), fill=(0, 0, 0, 255), outline=(255, 255, 255, 255), width=3)
    points = [(12, 32), (22, 32), (27, 18), (33, 46), (39, 24), (44, 32), (52, 32)]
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


def _show_pairing_qr(hostname: str, lan_ip: str, port: int, mac: str):
    def worker():
        try:
            import tkinter as tk
            import qrcode
            from PIL import ImageTk

            pair_uri = "pulsedeck://pair?" + urllib.parse.urlencode({
                "n": hostname,
                "ip": lan_ip,
                "p": str(port),
                "mac": mac,
            })

            qr = qrcode.QRCode(border=2, box_size=6)
            qr.add_data(pair_uri)
            qr.make(fit=True)
            qr_pil = qr.make_image(fill_color="black", back_color="white").convert("RGB").resize((220, 220))

            win = tk.Tk()
            win.title("PulseDeck Pairing QR")
            win.configure(bg="#000000")
            win.resizable(False, False)

            ico_path = _resource_path("assets/pulsedeck.ico")
            if sys.platform == "win32" and ico_path.exists():
                try:
                    win.iconbitmap(str(ico_path))
                except Exception:
                    pass

            tk.Label(
                win,
                text="Scan in PulseDeck Settings",
                font=("Segoe UI", 12, "bold"),
                fg="#FFFFFF",
                bg="#000000",
            ).pack(pady=(16, 10), padx=24)

            qr_photo = ImageTk.PhotoImage(qr_pil, master=win)
            qr_lbl = tk.Label(win, image=qr_photo, bg="#FFFFFF", bd=6, relief="flat")
            qr_lbl.image = qr_photo
            qr_lbl.pack(padx=24, pady=6)

            tk.Label(
                win,
                text=f"{hostname}  ·  {lan_ip}:{port}\nMAC: {mac}",
                font=("Consolas", 9),
                fg="#909296",
                bg="#000000",
                justify="center",
            ).pack(pady=(10, 16), padx=20)

            win.mainloop()
        except Exception as exc:
            print(f"[PULSEDECK] QR window error: {exc}")

    threading.Thread(target=worker, daemon=True).start()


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

    hostname = socket.gethostname()
    lan_ip = get_primary_lan_ip()
    mac = get_primary_mac(lan_ip)

    try:
        import pystray

        def on_show_qr(icon, item):
            _show_pairing_qr(hostname, lan_ip, daemon.port, mac)

        def on_copy_info(icon, item):
            _copy_to_clipboard(f"Name: {hostname}\nIP: {lan_ip}:{daemon.port}\nMAC: {mac}")

        def on_quit(icon, item):
            loop = loop_holder.get("loop")
            if loop and not loop.is_closed():
                loop.call_soon_threadsafe(daemon.stop)
            icon.stop()

        menu = pystray.Menu(
            pystray.MenuItem(f"{hostname} ({lan_ip}:{daemon.port})", None, enabled=False),
            pystray.MenuItem(f"MAC: {mac}", None, enabled=False),
            pystray.Menu.SEPARATOR,
            pystray.MenuItem("Show Pairing QR", on_show_qr),
            pystray.MenuItem("Copy IP & MAC", on_copy_info),
            pystray.MenuItem("Quit", on_quit),
        )
        tray = pystray.Icon("PulseDeck", _load_logo_image(), "PulseDeck Companion", menu)
        tray.run()
    except Exception:
        try:
            worker.join()
        except KeyboardInterrupt:
            loop = loop_holder.get("loop")
            if loop and not loop.is_closed():
                loop.call_soon_threadsafe(daemon.stop)
            sys.exit(0)


if __name__ == "__main__":
    main()
