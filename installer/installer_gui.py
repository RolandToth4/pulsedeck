"""
PulseDeck Cross-Platform GUI Installer
Installs the PulseDeck Companion agent, configures autostart & firewall,
displays connection info (IP, Port, MAC), and sets up the Discord bridge
(Pre-built Vencord, Fresh Vencord build from source, or BetterDiscord).
"""

import glob
import json
import os
import shutil
import socket
import subprocess
import sys
import tempfile
import threading
import urllib.request
import uuid
import zipfile
from pathlib import Path
from typing import Callable, List, Optional

PREBUILT_VENCORD_URL = (
    "https://github.com/RolandToth4/pulsedeck/releases/download/latest/vencord-pulsedeck-dist.zip"
)
VENCORD_REPO_URL = "https://github.com/Vendicated/Vencord.git"
DEFAULT_PORT = 4242


def resource_path(rel_path: str) -> Path:
    if hasattr(sys, "_MEIPASS"):
        return Path(sys._MEIPASS) / rel_path
    return Path(__file__).resolve().parent.parent / rel_path


def detect_lan_ip() -> str:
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


def detect_mac(target_ip: str = "") -> str:
    try:
        import psutil
        addrs = psutil.net_if_addrs()
        af_link = getattr(psutil, "AF_LINK", None)
        for _, iface_addrs in addrs.items():
            has_ip = any(a.family == socket.AF_INET and a.address == target_ip for a in iface_addrs)
            if target_ip and not has_ip:
                continue
            for a in iface_addrs:
                if (af_link is not None and a.family == af_link) or (
                    hasattr(socket, "AF_PACKET") and a.family == socket.AF_PACKET
                ):
                    mac = a.address.replace("-", ":").upper()
                    if len(mac) == 17 and mac != "00:00:00:00:00:00":
                        return mac
    except Exception:
        pass
    node = uuid.getnode()
    return ":".join(f"{(node >> shift) & 0xFF:02X}" for shift in range(40, -1, -8))


def get_install_dir() -> Path:
    if sys.platform == "win32":
        base = Path(os.environ.get("LOCALAPPDATA", str(Path.home() / "AppData" / "Local")))
        return base / "PulseDeck"
    return Path.home() / ".local" / "share" / "pulsedeck"


def _run_cmd_stream(cmd: List[str], cwd: Optional[Path], log: Callable[[str], None]) -> int:
    creation_flags = subprocess.CREATE_NO_WINDOW if sys.platform == "win32" else 0
    proc = subprocess.Popen(
        cmd,
        cwd=str(cwd) if cwd else None,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        text=True,
        encoding="utf-8",
        errors="replace",
        creationflags=creation_flags,
    )
    assert proc.stdout is not None
    for line in proc.stdout:
        stripped = line.rstrip()
        if stripped:
            log(stripped)
    return proc.wait()


def install_companion(add_firewall: bool, add_autostart: bool, log: Callable[[str], None]) -> Path:
    install_dir = get_install_dir()
    install_dir.mkdir(parents=True, exist_ok=True)
    log(f"Installing PulseDeck Companion to: {install_dir}")

    if sys.platform == "win32":
        bundled_exe = resource_path("PulseDeck-Companion.exe")
        if not bundled_exe.exists():
            bundled_exe = Path(__file__).resolve().parent / "PulseDeck-Companion.exe"

        target_exe = install_dir / "PulseDeck-Companion.exe"
        if bundled_exe.exists():
            shutil.copy2(bundled_exe, target_exe)
            log("Copied PulseDeck-Companion.exe.")
            launch_target = str(target_exe)
            launch_args = ""
        else:
            comp_src = resource_path("companion")
            comp_dst = install_dir / "companion"
            comp_dst.mkdir(parents=True, exist_ok=True)
            for py_file in comp_src.glob("*.py"):
                shutil.copy2(py_file, comp_dst / py_file.name)
            shutil.copy2(comp_src / "requirements.txt", comp_dst / "requirements.txt")
            log("Copied companion Python modules.")
            launch_target = sys.executable
            launch_args = f'"{comp_dst / "tray_app.py"}"'

        if add_autostart:
            startup_dir = Path(os.environ.get("APPDATA", "")) / "Microsoft" / "Windows" / "Start Menu" / "Programs" / "Startup"
            if startup_dir.exists():
                lnk_path = startup_dir / "PulseDeck Companion.lnk"
                ps_script = (
                    f'$ws = New-Object -ComObject WScript.Shell; '
                    f'$s = $ws.CreateShortcut("{lnk_path}"); '
                    f'$s.TargetPath = "{launch_target}"; '
                    f'$s.Arguments = \'{launch_args}\'; '
                    f'$s.WorkingDirectory = "{install_dir}"; '
                    f'$s.Save()'
                )
                res = subprocess.run(
                    ["powershell", "-NoProfile", "-Command", ps_script],
                    capture_output=True,
                    text=True,
                    creationflags=subprocess.CREATE_NO_WINDOW,
                )
                if res.returncode == 0:
                    log("Created Windows Startup shortcut.")
                else:
                    log("Warning: Could not create Startup shortcut automatically.")

        if add_firewall:
            res = subprocess.run(
                [
                    "netsh", "advfirewall", "firewall", "add", "rule",
                    "name=PulseDeck Companion (4242)",
                    "dir=in", "action=allow", "protocol=TCP", f"localport={DEFAULT_PORT}",
                ],
                capture_output=True,
                text=True,
                creationflags=subprocess.CREATE_NO_WINDOW,
            )
            if res.returncode == 0:
                log("Added Windows Firewall rule for TCP port 4242.")
            else:
                log("Note: Firewall rule skipped (run installer as Administrator if needed).")
    else:
        comp_src = resource_path("companion")
        for py_file in comp_src.glob("*.py"):
            shutil.copy2(py_file, install_dir / py_file.name)
        shutil.copy2(comp_src / "requirements.txt", install_dir / "requirements.txt")
        log("Copied companion Python modules.")

        venv_dir = install_dir / "venv"
        if not venv_dir.exists():
            log("Creating Python virtual environment...")
            _run_cmd_stream([sys.executable, "-m", "venv", str(venv_dir)], install_dir, log)

        pip_bin = venv_dir / "bin" / "pip"
        log("Installing companion Python dependencies...")
        _run_cmd_stream([str(pip_bin), "install", "--upgrade", "pip"], install_dir, log)
        _run_cmd_stream([str(pip_bin), "install", "websockets", "psutil", "Pillow", "pystray"], install_dir, log)

        if add_autostart:
            svc_dir = Path.home() / ".config" / "systemd" / "user"
            svc_dir.mkdir(parents=True, exist_ok=True)
            svc_src = resource_path("installer/pulsedeck-companion.service")
            if svc_src.exists():
                shutil.copy2(svc_src, svc_dir / "pulsedeck-companion.service")
                _run_cmd_stream(["systemctl", "--user", "daemon-reload"], None, log)
                _run_cmd_stream(["systemctl", "--user", "enable", "--now", "pulsedeck-companion.service"], None, log)
                log("Enabled systemd user service: pulsedeck-companion.service")

    return install_dir


def _find_discord_resource_dirs() -> List[Path]:
    found: List[Path] = []
    if sys.platform == "win32":
        local_app = Path(os.environ.get("LOCALAPPDATA", str(Path.home() / "AppData" / "Local")))
        for channel in ("Discord", "DiscordPTB", "DiscordCanary"):
            base = local_app / channel
            if not base.exists():
                continue
            app_dirs = sorted(base.glob("app-*"), reverse=True)
            if app_dirs:
                res_dir = app_dirs[0] / "resources"
                if res_dir.exists():
                    found.append(res_dir)
    else:
        for cand in (
            Path("/opt/discord/resources"),
            Path("/opt/discord-canary/resources"),
            Path("/opt/discord-ptb/resources"),
            Path("/usr/share/discord/resources"),
        ):
            if cand.exists():
                found.append(cand)
    return found


def _configure_vesktop(dist_dir: Path, log: Callable[[str], None]) -> bool:
    if sys.platform == "win32":
        cfg_dir = Path(os.environ.get("APPDATA", "")) / "vesktop"
    else:
        cfg_dir = Path.home() / ".config" / "vesktop"

    if not cfg_dir.exists():
        return False

    settings_path = cfg_dir / "settings.json"
    data = {}
    if settings_path.exists():
        try:
            data = json.loads(settings_path.read_text(encoding="utf-8"))
        except Exception:
            data = {}
    data["vencordDir"] = str(dist_dir)
    settings_path.write_text(json.dumps(data, indent=2), encoding="utf-8")
    log(f"Configured Vesktop vencordDir -> {dist_dir}")
    return True


def _patch_discord_with_dist(dist_dir: Path, log: Callable[[str], None]):
    patcher_js = dist_dir / "patcher.js"
    if not patcher_js.exists():
        raise FileNotFoundError(f"Expected Vencord patcher.js at {patcher_js}")

    patched_any = _configure_vesktop(dist_dir, log)

    for res_dir in _find_discord_resource_dirs():
        app_dir = res_dir / "app"
        app_asar = res_dir / "app.asar"
        orig_asar = res_dir / "_app.asar"
        try:
            if app_asar.exists() and not orig_asar.exists():
                app_asar.rename(orig_asar)
                log(f"Renamed app.asar -> _app.asar in {res_dir}")
            app_dir.mkdir(parents=True, exist_ok=True)
            (app_dir / "package.json").write_text(
                json.dumps({"name": "discord", "main": "index.js"}, indent=2),
                encoding="utf-8",
            )
            patcher_posix = str(patcher_js).replace("\\", "/")
            (app_dir / "index.js").write_text(
                f'require("{patcher_posix}");\n',
                encoding="utf-8",
            )
            log(f"Patched Discord client at: {res_dir}")
            patched_any = True
        except PermissionError:
            log(f"Skipped {res_dir} (permission denied — quit Discord first or run as admin).")
        except OSError as exc:
            log(f"Skipped {res_dir} ({exc} — quit Discord completely and try again).")

    if not patched_any:
        log("No local Discord or Vesktop installation found to auto-patch.")
        log(f"Vencord dist bundle saved at: {dist_dir}")
    else:
        log("Restart Discord/Vesktop and enable 'PulseDeckBridge' in Vencord Plugins.")


def install_discord_prebuilt(install_dir: Path, log: Callable[[str], None]):
    dist_dir = install_dir / "vencord-dist"
    if dist_dir.exists():
        shutil.rmtree(dist_dir, ignore_errors=True)
    dist_dir.mkdir(parents=True, exist_ok=True)

    with tempfile.TemporaryDirectory(prefix="pulsedeck-prebuilt-") as tmp:
        zip_path = Path(tmp) / "vencord-pulsedeck-dist.zip"
        log("Downloading pre-built Vencord bundle from GitHub Releases...")
        req = urllib.request.Request(PREBUILT_VENCORD_URL, headers={"User-Agent": "PulseDeck-Installer"})
        with urllib.request.urlopen(req, timeout=60) as resp, open(zip_path, "wb") as out:
            shutil.copyfileobj(resp, out)

        log("Extracting Vencord bundle...")
        with zipfile.ZipFile(zip_path, "r") as zf:
            zf.extractall(dist_dir)

        # Normalize if zip contained a nested dist/ folder
        nested_dist = dist_dir / "dist"
        if nested_dist.is_dir() and not (dist_dir / "patcher.js").exists():
            for item in nested_dist.iterdir():
                shutil.move(str(item), str(dist_dir / item.name))
            nested_dist.rmdir()

    _patch_discord_with_dist(dist_dir, log)


def install_discord_from_source(install_dir: Path, log: Callable[[str], None]):
    for tool in ("git", "node", "pnpm"):
        if shutil.which(tool) is None:
            raise RuntimeError(f"Missing required tool '{tool}' on PATH for source build.")

    plugin_src = resource_path("discord-plugins/vencord/pulseDeckBridge/index.tsx")
    if not plugin_src.exists():
        raise FileNotFoundError(f"Plugin source not found: {plugin_src}")

    dist_dir = install_dir / "vencord-dist"

    with tempfile.TemporaryDirectory(prefix="pulsedeck-vencord-") as tmp:
        tmp_path = Path(tmp)
        vencord_dir = tmp_path / "Vencord"
        log("Cloning latest Vencord into temporary directory...")
        if _run_cmd_stream(["git", "clone", "--depth", "1", VENCORD_REPO_URL, str(vencord_dir)], tmp_path, log) != 0:
            raise RuntimeError("git clone Vencord failed.")

        plugin_dst_dir = vencord_dir / "src" / "userplugins" / "pulseDeckBridge"
        plugin_dst_dir.mkdir(parents=True, exist_ok=True)
        shutil.copy2(plugin_src, plugin_dst_dir / "index.tsx")
        log("Injected PulseDeckBridge userplugin.")

        pnpm_exe = shutil.which("pnpm") or "pnpm"
        log("Installing Vencord dependencies (pnpm install)...")
        if _run_cmd_stream([pnpm_exe, "install"], vencord_dir, log) != 0:
            raise RuntimeError("pnpm install failed.")

        log("Building Vencord (pnpm build)...")
        if _run_cmd_stream([pnpm_exe, "build"], vencord_dir, log) != 0:
            raise RuntimeError("pnpm build failed.")

        built_dist = vencord_dir / "dist"
        if not built_dist.exists():
            raise RuntimeError("Build finished but dist/ folder was not found.")

        if dist_dir.exists():
            shutil.rmtree(dist_dir, ignore_errors=True)
        shutil.copytree(built_dist, dist_dir)
        log(f"Installed fresh Vencord dist to {dist_dir} (cleaning up temporary build folder...)")

    _patch_discord_with_dist(dist_dir, log)


def install_betterdiscord_plugin(log: Callable[[str], None]):
    plugin_src = resource_path("discord-plugins/betterdiscord/PulseDeckBridge.plugin.js")
    if not plugin_src.exists():
        raise FileNotFoundError(f"BetterDiscord plugin not found: {plugin_src}")

    if sys.platform == "win32":
        bd_dir = Path(os.environ.get("APPDATA", "")) / "BetterDiscord"
    else:
        bd_dir = Path.home() / ".config" / "BetterDiscord"

    plugins_dir = bd_dir / "plugins"
    plugins_dir.mkdir(parents=True, exist_ok=True)
    target = plugins_dir / "PulseDeckBridge.plugin.js"
    shutil.copy2(plugin_src, target)
    log(f"Installed BetterDiscord plugin to: {target}")
    log("Enable 'PulseDeckBridge' in Discord Settings → BetterDiscord → Plugins.")


def launch_installed_companion(install_dir: Path, log: Callable[[str], None]):
    if sys.platform == "win32":
        exe_path = install_dir / "PulseDeck-Companion.exe"
        if exe_path.exists():
            subprocess.Popen([str(exe_path)], cwd=str(install_dir), creationflags=subprocess.CREATE_NO_WINDOW)
            log("Launched PulseDeck-Companion.exe in system tray.")
            return
        tray_py = install_dir / "companion" / "tray_app.py"
        if tray_py.exists():
            subprocess.Popen([sys.executable, str(tray_py)], cwd=str(tray_py.parent))
            log("Launched PulseDeck Companion.")
    else:
        res = subprocess.run(["systemctl", "--user", "restart", "pulsedeck-companion.service"], capture_output=True)
        if res.returncode == 0:
            log("Started pulsedeck-companion.service.")
        else:
            venv_py = install_dir / "venv" / "bin" / "python"
            host_py = install_dir / "pulsedeck_host.py"
            if venv_py.exists() and host_py.exists():
                subprocess.Popen([str(venv_py), str(host_py)], cwd=str(install_dir))
                log("Started PulseDeck Companion in background.")


def run_gui():
    import tkinter as tk
    from tkinter import scrolledtext

    root = tk.Tk()
    root.title("PulseDeck Installer")
    root.geometry("620x640")
    root.configure(bg="#0A0A0A")

    lan_ip = detect_lan_ip()
    mac_addr = detect_mac(lan_ip)

    title_lbl = tk.Label(
        root,
        text="PulseDeck Setup",
        font=("Segoe UI", 18, "bold"),
        fg="#FFFFFF",
        bg="#0A0A0A",
    )
    title_lbl.pack(pady=(16, 4))

    sub_lbl = tk.Label(
        root,
        text="Companion Telemetry Daemon & Discord Bridge Installer",
        font=("Segoe UI", 10),
        fg="#909296",
        bg="#0A0A0A",
    )
    sub_lbl.pack(pady=(0, 12))

    # Connection Info Card
    info_frame = tk.Frame(root, bg="#141618", padx=14, pady=10)
    info_frame.pack(fill="x", padx=20, pady=6)

    tk.Label(
        info_frame,
        text=f"PC Name: {socket.gethostname()}    |    IP: {lan_ip}:{DEFAULT_PORT}    |    MAC: {mac_addr}",
        font=("Consolas", 9),
        fg="#FFFFFF",
        bg="#141618",
    ).pack(side="left")

    def copy_info():
        root.clipboard_clear()
        root.clipboard_append(f"Name: {socket.gethostname()}\nIP: {lan_ip}\nPort: {DEFAULT_PORT}\nMAC: {mac_addr}")
        append_log("Copied connection details to clipboard.")

    tk.Button(
        info_frame,
        text="Copy",
        command=copy_info,
        bg="#1E2024",
        fg="#FFFFFF",
        relief="flat",
        padx=10,
        pady=2,
    ).pack(side="right")

    # Options Card
    opts_frame = tk.Frame(root, bg="#141618", padx=14, pady=10)
    opts_frame.pack(fill="x", padx=20, pady=6)

    autostart_var = tk.BooleanVar(value=True)
    firewall_var = tk.BooleanVar(value=(sys.platform == "win32"))

    tk.Checkbutton(
        opts_frame,
        text="Start PulseDeck Companion automatically at login",
        variable=autostart_var,
        fg="#FFFFFF",
        bg="#141618",
        selectcolor="#1E2024",
        activebackground="#141618",
        activeforeground="#FFFFFF",
    ).pack(anchor="w")

    if sys.platform == "win32":
        tk.Checkbutton(
            opts_frame,
            text="Allow port 4242 through Windows Firewall",
            variable=firewall_var,
            fg="#FFFFFF",
            bg="#141618",
            selectcolor="#1E2024",
            activebackground="#141618",
            activeforeground="#FFFFFF",
        ).pack(anchor="w")

    # Discord Mode Card
    disc_frame = tk.Frame(root, bg="#141618", padx=14, pady=10)
    disc_frame.pack(fill="x", padx=20, pady=6)

    tk.Label(
        disc_frame,
        text="Discord Integration",
        font=("Segoe UI", 10, "bold"),
        fg="#FFFFFF",
        bg="#141618",
    ).pack(anchor="w", pady=(0, 4))

    discord_mode = tk.StringVar(value="prebuilt")
    modes = [
        ("prebuilt", "Pre-built Vencord (Fast, Recommended — no Node/Git needed)"),
        ("source", "Build Fresh Vencord from Source (clones & builds in temp dir)"),
        ("betterdiscord", "BetterDiscord Single-File Plugin (PulseDeckBridge.plugin.js)"),
        ("skip", "Skip Discord Integration"),
    ]
    for val, label in modes:
        tk.Radiobutton(
            disc_frame,
            text=label,
            variable=discord_mode,
            value=val,
            fg="#FFFFFF",
            bg="#141618",
            selectcolor="#1E2024",
            activebackground="#141618",
            activeforeground="#FFFFFF",
        ).pack(anchor="w")

    # Log box
    log_box = scrolledtext.ScrolledText(
        root,
        height=13,
        bg="#050505",
        fg="#CCCCCC",
        font=("Consolas", 9),
        relief="flat",
        padx=8,
        pady=8,
    )
    log_box.pack(fill="both", expand=True, padx=20, pady=8)

    def append_log(msg: str):
        root.after(0, lambda: (log_box.insert("end", msg + "\n"), log_box.see("end")))

    # Buttons
    btn_frame = tk.Frame(root, bg="#0A0A0A")
    btn_frame.pack(fill="x", padx=20, pady=(4, 16))

    install_btn = tk.Button(
        btn_frame,
        text="Install PulseDeck",
        font=("Segoe UI", 10, "bold"),
        bg="#DA3E00",
        fg="#FFFFFF",
        relief="flat",
        padx=18,
        pady=8,
    )
    install_btn.pack(side="left")

    launch_btn = tk.Button(
        btn_frame,
        text="Launch Companion",
        font=("Segoe UI", 10),
        bg="#1E2024",
        fg="#FFFFFF",
        relief="flat",
        padx=14,
        pady=8,
        state="disabled",
    )
    launch_btn.pack(side="right")

    installed_dir_holder: List[Path] = []

    def do_install():
        install_btn.config(state="disabled")
        launch_btn.config(state="disabled")

        def worker():
            try:
                inst_dir = install_companion(firewall_var.get(), autostart_var.get(), append_log)
                installed_dir_holder.clear()
                installed_dir_holder.append(inst_dir)

                mode = discord_mode.get()
                if mode == "prebuilt":
                    install_discord_prebuilt(inst_dir, append_log)
                elif mode == "source":
                    install_discord_from_source(inst_dir, append_log)
                elif mode == "betterdiscord":
                    install_betterdiscord_plugin(append_log)
                else:
                    append_log("Skipped Discord integration.")

                append_log("\n=== Installation Complete! ===")
                append_log(f"Enter IP {lan_ip}, Port {DEFAULT_PORT}, MAC {mac_addr} in the PulseDeck Android app.")
                root.after(0, lambda: launch_btn.config(state="normal"))
            except Exception as exc:
                append_log(f"\n[ERROR] {exc}")
            finally:
                root.after(0, lambda: install_btn.config(state="normal"))

        threading.Thread(target=worker, daemon=True).start()

    def do_launch():
        if installed_dir_holder:
            launch_installed_companion(installed_dir_holder[0], append_log)

    install_btn.config(command=do_install)
    launch_btn.config(command=do_launch)

    root.mainloop()


def run_cli():
    lan_ip = detect_lan_ip()
    mac = detect_mac(lan_ip)
    print(f"PulseDeck CLI Installer | IP: {lan_ip}:{DEFAULT_PORT} | MAC: {mac}")
    inst_dir = install_companion(add_firewall=False, add_autostart=True, log=print)
    print("\nChoose Discord setup:")
    print("  1) Pre-built Vencord (fast)")
    print("  2) Build fresh Vencord from source (temp dir)")
    print("  3) BetterDiscord plugin")
    print("  4) Skip")
    choice = input("Select [1-4] (default 1): ").strip() or "1"
    if choice == "1":
        install_discord_prebuilt(inst_dir, print)
    elif choice == "2":
        install_discord_from_source(inst_dir, print)
    elif choice == "3":
        install_betterdiscord_plugin(print)
    launch_installed_companion(inst_dir, print)


if __name__ == "__main__":
    if "--cli" in sys.argv:
        run_cli()
    else:
        try:
            run_gui()
        except Exception as exc:
            print(f"GUI unavailable ({exc}), switching to CLI mode...")
            run_cli()
