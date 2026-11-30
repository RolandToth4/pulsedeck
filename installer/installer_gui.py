"""
PulseDeck Cross-Platform GUI Installer & Uninstaller
Installs/uninstalls the PulseDeck Companion daemon, configures autostart & firewall,
displays connection info + pairing QR code, and configures Discord (Vencord / BetterDiscord).
"""

import json
import os
import re
import shutil
import socket
import struct
import subprocess
import sys
import tempfile
import threading
import time
import urllib.parse
import urllib.request
import uuid
import zipfile
from pathlib import Path
from typing import Callable, List, Optional

PREBUILT_VENCORD_URL = (
    "https://github.com/RolandToth4/pulsedeck/releases/latest/download/vencord-pulsedeck-dist.zip"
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


def build_pair_uri(hostname: str, lan_ip: str, port: int, mac: str) -> str:
    return "pulsedeck://pair?" + urllib.parse.urlencode({
        "n": hostname,
        "ip": lan_ip,
        "p": str(port),
        "mac": mac,
    })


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


def _kill_processes_windows(exe_names: List[str], wait_sec: float = 0.6) -> bool:
    if sys.platform != "win32":
        return False
    killed = False
    for name in exe_names:
        res = subprocess.run(
            ["taskkill", "/F", "/T", "/IM", name],
            capture_output=True,
            creationflags=subprocess.CREATE_NO_WINDOW,
        )
        if res.returncode == 0:
            killed = True
    if killed and wait_sec > 0:
        time.sleep(wait_sec)
    return killed


def _copy_file_with_retry(src: Path, dst: Path, retries: int = 12, delay: float = 0.35):
    old_path = dst.with_name(dst.name + ".old")
    if old_path.exists():
        try:
            old_path.unlink()
        except OSError:
            pass

    last_exc: Optional[Exception] = None
    for attempt in range(retries):
        try:
            shutil.copy2(src, dst)
            return
        except PermissionError as exc:
            last_exc = exc
            if attempt >= 3 and dst.exists():
                try:
                    if old_path.exists():
                        old_path.unlink()
                except OSError:
                    pass
                try:
                    dst.rename(old_path)
                    shutil.copy2(src, dst)
                    return
                except OSError:
                    pass
            time.sleep(delay)
    if last_exc is not None:
        raise last_exc


def _remove_path_with_retry(path: Path, retries: int = 8, delay: float = 0.4):
    last_exc: Optional[Exception] = None
    for _ in range(retries):
        if not path.exists():
            return
        try:
            if path.is_dir():
                shutil.rmtree(path)
            else:
                path.unlink()
            return
        except (PermissionError, OSError) as exc:
            last_exc = exc
            time.sleep(delay)
    if last_exc is not None:
        raise last_exc


def _rename_with_retry(src: Path, dst: Path, retries: int = 8, delay: float = 0.4):
    last_exc: Optional[Exception] = None
    for _ in range(retries):
        try:
            src.rename(dst)
            return
        except (PermissionError, OSError) as exc:
            last_exc = exc
            time.sleep(delay)
    if last_exc is not None:
        raise last_exc


def _write_app_asar(out_file: Path, patcher_path: Path):
    package_json_bytes = b'{\n\t"name": "discord",\n\t"main": "index.js"\n}'
    index_js_bytes = f"require({json.dumps(str(patcher_path))})".encode("utf-8")

    header = {
        "files": {
            "index.js": {"size": len(index_js_bytes), "offset": "0"},
            "package.json": {"size": len(package_json_bytes), "offset": str(len(index_js_bytes))},
        }
    }
    header_bytes = json.dumps(header, separators=(",", ":")).encode("utf-8")
    header_string_size = len(header_bytes)
    data_size = 4
    aligned_size = (header_string_size + data_size - 1) & ~(data_size - 1)
    header_size = aligned_size + 8
    header_object_size = aligned_size + data_size
    pad = aligned_size - header_string_size
    if pad > 0:
        header_bytes += b"0" * pad

    with open(out_file, "wb") as f:
        f.write(struct.pack("<4I", data_size, header_size, header_object_size, header_string_size))
        f.write(header_bytes)
        f.write(index_js_bytes)
        f.write(package_json_bytes)


def _is_pulsedeck_app_asar(app_asar: Path) -> bool:
    try:
        if app_asar.is_dir():
            idx = app_asar / "index.js"
            return idx.exists() and "pulsedeck" in idx.read_text(encoding="utf-8", errors="ignore").lower()
        if app_asar.is_file() and app_asar.stat().st_size < 65536:
            return b"pulsedeck" in app_asar.read_bytes().lower()
    except OSError:
        pass
    return False


def _register_windows_uninstaller(install_dir: Path, companion_exe: Path, log: Callable[[str], None]):
    if sys.platform != "win32" or not getattr(sys, "frozen", False):
        return
    try:
        import winreg
        uninstaller_exe = install_dir / "PulseDeck-Uninstaller.exe"
        src_exe = Path(sys.executable).resolve()
        if src_exe != uninstaller_exe.resolve():
            _copy_file_with_retry(src_exe, uninstaller_exe)

        reg_path = r"Software\Microsoft\Windows\CurrentVersion\Uninstall\PulseDeck"
        with winreg.CreateKey(winreg.HKEY_CURRENT_USER, reg_path) as key:
            winreg.SetValueEx(key, "DisplayName", 0, winreg.REG_SZ, "PulseDeck")
            winreg.SetValueEx(key, "UninstallString", 0, winreg.REG_SZ, f'"{uninstaller_exe}" --uninstall')
            winreg.SetValueEx(key, "DisplayIcon", 0, winreg.REG_SZ, str(companion_exe))
            winreg.SetValueEx(key, "Publisher", 0, winreg.REG_SZ, "PulseDeck")
            winreg.SetValueEx(key, "InstallLocation", 0, winreg.REG_SZ, str(install_dir))
        log("Registered PulseDeck in Windows Installed Apps.")
    except Exception as exc:
        log(f"Note: Could not register uninstaller ({exc}).")


def _configure_linux_firewall(log: Callable[[str], None]):
    ufw_bin = shutil.which("ufw")
    if ufw_bin:
        ufw_active = subprocess.run(
            ["systemctl", "is-active", "--quiet", "ufw"],
            capture_output=True,
        ).returncode == 0
        if not ufw_active:
            try:
                conf = Path("/etc/ufw/ufw.conf").read_text(encoding="utf-8", errors="ignore")
                ufw_active = "ENABLED=yes" in conf
            except OSError:
                pass

        if ufw_active:
            for rules_file in (Path("/etc/ufw/user.rules"), Path("/etc/ufw/user6.rules")):
                try:
                    if "--dport 4242" in rules_file.read_text(encoding="utf-8", errors="ignore"):
                        log("Firewall rule already present (UFW TCP 4242).")
                        return
                except OSError:
                    pass

            has_gui = bool(os.environ.get("DISPLAY") or os.environ.get("WAYLAND_DISPLAY"))
            pkexec_bin = shutil.which("pkexec")
            sudo_bin = shutil.which("sudo")

            res = None
            if pkexec_bin and has_gui:
                res = subprocess.run([pkexec_bin, ufw_bin, "allow", f"{DEFAULT_PORT}/tcp"], capture_output=True, text=True)
            elif sudo_bin and sys.stdin.isatty():
                res = subprocess.run([sudo_bin, ufw_bin, "allow", f"{DEFAULT_PORT}/tcp"])

            if res is not None and res.returncode == 0:
                log("Firewall rule added (UFW TCP 4242).")
            else:
                log(f"Firewall rule skipped — run: sudo ufw allow {DEFAULT_PORT}/tcp")
            return

    fw_bin = shutil.which("firewall-cmd")
    if fw_bin:
        fw_active = subprocess.run(
            ["systemctl", "is-active", "--quiet", "firewalld"],
            capture_output=True,
        ).returncode == 0
        if fw_active:
            has_gui = bool(os.environ.get("DISPLAY") or os.environ.get("WAYLAND_DISPLAY"))
            pkexec_bin = shutil.which("pkexec")
            sudo_bin = shutil.which("sudo")
            cmd_str = f"firewall-cmd --permanent --add-port={DEFAULT_PORT}/tcp && firewall-cmd --reload"

            res = None
            if pkexec_bin and has_gui:
                res = subprocess.run([pkexec_bin, "sh", "-c", cmd_str], capture_output=True, text=True)
            elif sudo_bin and sys.stdin.isatty():
                res = subprocess.run([sudo_bin, "sh", "-c", cmd_str])

            if res is not None and res.returncode == 0:
                log("Firewall rule added (firewalld TCP 4242).")
            else:
                log(f"Firewall rule skipped — run: sudo firewall-cmd --permanent --add-port={DEFAULT_PORT}/tcp && sudo firewall-cmd --reload")
            return


def _install_linux_fps_layer(install_dir: Path, log: Callable[[str], None]):
    c_path = install_dir / "linux_fps_layer.c"
    if not c_path.exists():
        return

    cc = shutil.which("gcc") or shutil.which("clang") or shutil.which("cc")
    if not cc:
        log("Note: C compiler not found — skipping Vulkan FPS layer (install gcc for live FPS).")
        return

    so_path = install_dir / "libpulsedeck_fps.so"
    res = subprocess.run(
        [cc, "-O2", "-shared", "-fPIC", "-o", str(so_path), str(c_path), "-lpthread", "-ldl"],
        capture_output=True,
        text=True,
    )
    if res.returncode != 0 or not so_path.exists():
        err = (res.stderr or res.stdout or "").strip().splitlines()
        detail = err[-1] if err else f"exit code {res.returncode}"
        log(f"Note: Could not build Vulkan FPS layer ({detail}).")
        return

    layer_dir = Path.home() / ".local" / "share" / "vulkan" / "implicit_layer.d"
    layer_dir.mkdir(parents=True, exist_ok=True)
    manifest = {
        "file_format_version": "1.0.0",
        "layer": {
            "name": "VK_LAYER_PULSEDECK_fps",
            "type": "GLOBAL",
            "api_version": "1.3.0",
            "library_path": str(so_path),
            "implementation_version": "1",
            "description": "PulseDeck Vulkan FPS & 1% Low Telemetry Layer",
            "functions": {
                "vkNegotiateLoaderLayerInterfaceVersion": "vkNegotiateLoaderLayerInterfaceVersion"
            },
            "disable_environment": {
                "DISABLE_PULSEDECK_FPS": "1"
            },
        },
    }
    (layer_dir / "pulsedeck_fps.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    log("Installed Vulkan FPS & 1% low layer.")


def install_companion(add_firewall: bool, add_autostart: bool, log: Callable[[str], None]) -> Path:
    install_dir = get_install_dir()
    install_dir.mkdir(parents=True, exist_ok=True)
    log(f"Install dir: {install_dir}")

    if sys.platform == "win32":
        _kill_processes_windows(["PulseDeck-Companion.exe"], wait_sec=0.8)

        bundled_exe = resource_path("PulseDeck-Companion.exe")
        if not bundled_exe.exists():
            bundled_exe = Path(__file__).resolve().parent / "PulseDeck-Companion.exe"

        target_exe = install_dir / "PulseDeck-Companion.exe"
        if bundled_exe.exists():
            _copy_file_with_retry(bundled_exe, target_exe)
            log("Installed PulseDeck-Companion.exe.")
            launch_target = str(target_exe)
            launch_args = ""
        else:
            comp_src = resource_path("companion")
            comp_dst = install_dir / "companion"
            comp_dst.mkdir(parents=True, exist_ok=True)
            for py_file in comp_src.glob("*.py"):
                shutil.copy2(py_file, comp_dst / py_file.name)
            shutil.copy2(comp_src / "requirements.txt", comp_dst / "requirements.txt")
            log("Copied companion modules.")
            launch_target = sys.executable
            launch_args = f'"{comp_dst / "tray_app.py"}"'

        _register_windows_uninstaller(install_dir, target_exe, log)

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
                    log("Autostart enabled.")
                else:
                    log("Warning: Startup shortcut failed.")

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
                log("Firewall rule added (TCP 4242).")
            else:
                log("Firewall rule skipped (run as Administrator if needed).")
    else:
        comp_src = resource_path("companion")
        for py_file in comp_src.glob("*.py"):
            shutil.copy2(py_file, install_dir / py_file.name)
        fps_c = comp_src / "linux_fps_layer.c"
        if fps_c.exists():
            shutil.copy2(fps_c, install_dir / fps_c.name)
        shutil.copy2(comp_src / "requirements.txt", install_dir / "requirements.txt")
        assets_src = resource_path("assets")
        if assets_src.exists():
            assets_dst = install_dir / "assets"
            assets_dst.mkdir(parents=True, exist_ok=True)
            for asset in assets_src.iterdir():
                if asset.is_file():
                    shutil.copy2(asset, assets_dst / asset.name)
        log("Copied companion modules.")

        venv_dir = install_dir / "venv"
        if not venv_dir.exists():
            log("Creating Python venv...")
            _run_cmd_stream([sys.executable, "-m", "venv", str(venv_dir)], install_dir, log)

        pip_bin = venv_dir / "bin" / "pip"
        log("Installing dependencies...")
        _run_cmd_stream([str(pip_bin), "install", "--upgrade", "pip"], install_dir, log)
        _run_cmd_stream([str(pip_bin), "install", "websockets", "psutil", "Pillow", "pystray", "qrcode"], install_dir, log)

        if add_autostart:
            svc_dir = Path.home() / ".config" / "systemd" / "user"
            svc_dir.mkdir(parents=True, exist_ok=True)
            svc_src = resource_path("installer/pulsedeck-companion.service")
            if svc_src.exists():
                shutil.copy2(svc_src, svc_dir / "pulsedeck-companion.service")
                _run_cmd_stream(["systemctl", "--user", "daemon-reload"], None, log)
                _run_cmd_stream(["systemctl", "--user", "enable", "--now", "pulsedeck-companion.service"], None, log)
                _run_cmd_stream(["systemctl", "--user", "restart", "pulsedeck-companion.service"], None, log)
                log("Enabled and restarted systemd service.")

        if add_firewall:
            _configure_linux_firewall(log)

        _install_linux_fps_layer(install_dir, log)

    return install_dir


def _app_version_key(path: Path) -> tuple:
    nums = [int(x) for x in re.findall(r"\d+", path.name)]
    return tuple(nums) if nums else (0,)


def _find_discord_resource_dirs() -> List[Path]:
    found: List[Path] = []
    seen: set = set()

    def _add(res_dir: Path):
        if not res_dir.exists():
            return
        try:
            resolved = str(res_dir.resolve())
        except OSError:
            resolved = str(res_dir)
        if resolved not in seen:
            seen.add(resolved)
            found.append(res_dir)

    if sys.platform == "win32":
        local_app = Path(os.environ.get("LOCALAPPDATA", str(Path.home() / "AppData" / "Local")))
        for channel in ("Discord", "DiscordPTB", "DiscordCanary"):
            base = local_app / channel
            if not base.exists():
                continue
            app_dirs = sorted(base.glob("app-*"), key=_app_version_key, reverse=True)
            if app_dirs:
                _add(app_dirs[0] / "resources")
    else:
        user_bases = [
            *(Path.home() / ".config" / ch for ch in ("discord", "discordptb", "discordcanary")),
            *(Path.home() / ".local" / "share" / ch for ch in ("discord", "discordptb", "discordcanary")),
            Path.home() / ".var" / "app" / "com.discordapp.Discord" / "config" / "discord",
            Path.home() / ".var" / "app" / "com.discordapp.DiscordPTB" / "config" / "discordptb",
            Path.home() / ".var" / "app" / "com.discordapp.DiscordCanary" / "config" / "discordcanary",
        ]
        for base in user_bases:
            if not base.exists():
                continue
            app_dirs = sorted(base.glob("app-*"), key=_app_version_key, reverse=True)
            for app_dir in app_dirs:
                res_dir = app_dir / "resources"
                if res_dir.exists():
                    _add(res_dir)
                    break

        static_cands = (
            Path("/opt/discord/resources"),
            Path("/opt/discord-canary/resources"),
            Path("/opt/discord-ptb/resources"),
            Path("/usr/share/discord/resources"),
            Path("/usr/share/discord-canary/resources"),
            Path("/usr/share/discord-ptb/resources"),
            Path("/usr/lib/discord/resources"),
            Path("/usr/lib64/discord/resources"),
            Path("/var/lib/flatpak/app/com.discordapp.Discord/current/active/files/discord/resources"),
            Path.home() / ".local" / "share" / "flatpak" / "app" / "com.discordapp.Discord" / "current" / "active" / "files" / "discord" / "resources",
        )
        for cand in static_cands:
            _add(cand)
    return found


def _configure_vesktop(dist_dir: Optional[Path], log: Callable[[str], None], only_remove_pulsedeck: bool = False) -> bool:
    if sys.platform == "win32":
        cfg_dirs = [Path(os.environ.get("APPDATA", "")) / "vesktop"]
    else:
        cfg_dirs = [
            Path.home() / ".config" / "vesktop",
            Path.home() / ".var" / "app" / "dev.vencord.Vesktop" / "config" / "vesktop",
        ]

    changed_any = False
    for cfg_dir in cfg_dirs:
        if not cfg_dir.exists():
            continue

        settings_path = cfg_dir / "settings.json"
        data = {}
        if settings_path.exists():
            try:
                data = json.loads(settings_path.read_text(encoding="utf-8"))
            except Exception:
                data = {}

        if dist_dir is None:
            cur = str(data.get("vencordDir", ""))
            if not only_remove_pulsedeck or "PulseDeck" in cur or "pulsedeck" in cur.lower():
                if "vencordDir" in data:
                    data.pop("vencordDir", None)
                    settings_path.write_text(json.dumps(data, indent=2), encoding="utf-8")
                    log(f"Removed PulseDeck vencordDir from Vesktop ({cfg_dir}).")
                    changed_any = True
        else:
            data["vencordDir"] = str(dist_dir)
            settings_path.write_text(json.dumps(data, indent=2), encoding="utf-8")
            log(f"Configured Vesktop ({cfg_dir}) -> {dist_dir}")
            changed_any = True

    return changed_any


def _patch_discord_with_dist(dist_dir: Path, log: Callable[[str], None]):
    patcher_js = dist_dir / "patcher.js"
    if not patcher_js.exists():
        raise FileNotFoundError(f"Expected Vencord patcher.js at {patcher_js}")

    patched_any = _configure_vesktop(dist_dir, log)

    res_dirs = _find_discord_resource_dirs()
    if res_dirs and sys.platform == "win32":
        if _kill_processes_windows(["Discord.exe", "DiscordPTB.exe", "DiscordCanary.exe"], wait_sec=1.0):
            log("Closed running Discord to apply Vencord patch.")

    for res_dir in res_dirs:
        app_dir = res_dir / "app"
        app_asar = res_dir / "app.asar"
        backup_asar = res_dir / "_app.asar"
        try:
            # Remove any legacy resources/app/ loader left by older PulseDeck versions
            legacy_idx = app_dir / "index.js"
            if legacy_idx.exists():
                content = legacy_idx.read_text(encoding="utf-8", errors="ignore")
                if "pulsedeck" in content.lower():
                    _remove_path_with_retry(app_dir)
                    log(f"Cleaned up legacy resources/app in {res_dir}")

            if backup_asar.exists():
                if app_asar.exists():
                    _remove_path_with_retry(app_asar)
                _write_app_asar(app_asar, patcher_js)
            else:
                if not app_asar.exists() or not app_asar.is_file():
                    log(f"Skipped {res_dir} (app.asar not found).")
                    continue
                _rename_with_retry(app_asar, backup_asar)
                try:
                    _write_app_asar(app_asar, patcher_js)
                except Exception:
                    if backup_asar.exists() and not app_asar.exists():
                        _rename_with_retry(backup_asar, app_asar)
                    raise

            log(f"Patched Discord (app.asar): {res_dir}")
            patched_any = True
        except PermissionError:
            log(f"Skipped {res_dir} (permission denied — quit Discord or run as admin).")
        except OSError as exc:
            log(f"Skipped {res_dir} ({exc} — quit Discord completely and retry).")

    if not patched_any:
        log(f"No Discord/Vesktop install found. Bundle saved at: {dist_dir}")
    elif sys.platform == "win32":
        log("Launch Discord and enable 'PulseDeckBridge' in Vencord Plugins.")
    else:
        log("Fully quit and relaunch Discord, then enable 'PulseDeckBridge' in Vencord Plugins.")


def install_discord_prebuilt(install_dir: Path, log: Callable[[str], None]):
    dist_dir = install_dir / "vencord-dist"
    if dist_dir.exists():
        shutil.rmtree(dist_dir, ignore_errors=True)
    dist_dir.mkdir(parents=True, exist_ok=True)

    with tempfile.TemporaryDirectory(prefix="pulsedeck-prebuilt-") as tmp:
        zip_path = Path(tmp) / "vencord-pulsedeck-dist.zip"
        log("Downloading Vencord bundle...")
        req = urllib.request.Request(PREBUILT_VENCORD_URL, headers={"User-Agent": "PulseDeck-Installer"})
        with urllib.request.urlopen(req, timeout=60) as resp, open(zip_path, "wb") as out:
            shutil.copyfileobj(resp, out)

        log("Extracting bundle...")
        with zipfile.ZipFile(zip_path, "r") as zf:
            zf.extractall(dist_dir)

        nested_dist = dist_dir / "dist"
        if nested_dist.is_dir() and not (dist_dir / "patcher.js").exists():
            for item in nested_dist.iterdir():
                shutil.move(str(item), str(dist_dir / item.name))
            nested_dist.rmdir()

    _patch_discord_with_dist(dist_dir, log)


def install_discord_from_source(install_dir: Path, log: Callable[[str], None]):
    for tool in ("git", "node", "pnpm"):
        if shutil.which(tool) is None:
            raise RuntimeError(f"Missing '{tool}' on PATH.")

    plugin_src = resource_path("discord-plugins/vencord/pulseDeckBridge/index.tsx")
    if not plugin_src.exists():
        raise FileNotFoundError(f"Plugin source not found: {plugin_src}")

    dist_dir = install_dir / "vencord-dist"

    with tempfile.TemporaryDirectory(prefix="pulsedeck-vencord-") as tmp:
        tmp_path = Path(tmp)
        vencord_dir = tmp_path / "Vencord"
        log("Cloning Vencord into temp folder...")
        if _run_cmd_stream(["git", "clone", "--depth", "1", VENCORD_REPO_URL, str(vencord_dir)], tmp_path, log) != 0:
            raise RuntimeError("git clone Vencord failed.")

        plugin_dst_dir = vencord_dir / "src" / "userplugins" / "pulseDeckBridge"
        plugin_dst_dir.mkdir(parents=True, exist_ok=True)
        shutil.copy2(plugin_src, plugin_dst_dir / "index.tsx")
        log("Injected PulseDeckBridge plugin.")

        pnpm_exe = shutil.which("pnpm") or "pnpm"
        log("Running pnpm install...")
        if _run_cmd_stream([pnpm_exe, "install"], vencord_dir, log) != 0:
            raise RuntimeError("pnpm install failed.")

        log("Running pnpm build...")
        if _run_cmd_stream([pnpm_exe, "build"], vencord_dir, log) != 0:
            raise RuntimeError("pnpm build failed.")

        built_dist = vencord_dir / "dist"
        if not built_dist.exists():
            raise RuntimeError("dist/ folder missing after build.")

        if dist_dir.exists():
            shutil.rmtree(dist_dir, ignore_errors=True)
        shutil.copytree(built_dist, dist_dir)
        log("Installed Vencord build & cleaned up temp folder.")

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
    log(f"Installed BetterDiscord plugin: {target}")


def uninstall_pulsedeck(log: Callable[[str], None]):
    install_dir = get_install_dir()
    log("=== Uninstalling PulseDeck ===")

    # 1. Stop companion
    if sys.platform == "win32":
        _kill_processes_windows(["PulseDeck-Companion.exe"], wait_sec=0.8)
        log("Stopped companion process.")
    else:
        subprocess.run(["systemctl", "--user", "disable", "--now", "pulsedeck-companion.service"], capture_output=True)
        svc_file = Path.home() / ".config" / "systemd" / "user" / "pulsedeck-companion.service"
        if svc_file.exists():
            svc_file.unlink()
            subprocess.run(["systemctl", "--user", "daemon-reload"], capture_output=True)
            log("Removed systemd service.")

    # 2. Unpatch Discord / Vesktop / BetterDiscord (PulseDeck entries only)
    res_dirs = _find_discord_resource_dirs()
    needs_discord_kill = False
    for res_dir in res_dirs:
        idx_file = res_dir / "app" / "index.js"
        has_legacy_app = idx_file.exists() and "pulsedeck" in idx_file.read_text(encoding="utf-8", errors="ignore").lower()
        if has_legacy_app or _is_pulsedeck_app_asar(res_dir / "app.asar"):
            needs_discord_kill = True
            break

    if needs_discord_kill and sys.platform == "win32":
        _kill_processes_windows(["Discord.exe", "DiscordPTB.exe", "DiscordCanary.exe"], wait_sec=1.0)

    for res_dir in res_dirs:
        app_dir = res_dir / "app"
        idx_file = app_dir / "index.js"
        backup_asar = res_dir / "_app.asar"
        app_asar = res_dir / "app.asar"
        try:
            if idx_file.exists():
                content = idx_file.read_text(encoding="utf-8", errors="ignore")
                if "pulsedeck" in content.lower():
                    _remove_path_with_retry(app_dir)
                    log(f"Removed legacy loader in {res_dir}")

            if backup_asar.exists():
                if not app_asar.exists():
                    _rename_with_retry(backup_asar, app_asar)
                    log(f"Restored app.asar in {res_dir}")
                elif _is_pulsedeck_app_asar(app_asar):
                    _remove_path_with_retry(app_asar)
                    _rename_with_retry(backup_asar, app_asar)
                    log(f"Unpatched Discord: {res_dir}")
        except Exception as exc:
            log(f"Skipped Discord unpatch at {res_dir}: {exc}")

    _configure_vesktop(None, log, only_remove_pulsedeck=True)

    bd_base = Path(os.environ.get("APPDATA", "")) / "BetterDiscord" if sys.platform == "win32" else Path.home() / ".config" / "BetterDiscord"
    bd_plugin = bd_base / "plugins" / "PulseDeckBridge.plugin.js"
    if bd_plugin.exists():
        bd_plugin.unlink()
        log("Removed BetterDiscord plugin.")

    # 3. Remove autostart, firewall, registry
    if sys.platform == "win32":
        lnk = Path(os.environ.get("APPDATA", "")) / "Microsoft" / "Windows" / "Start Menu" / "Programs" / "Startup" / "PulseDeck Companion.lnk"
        if lnk.exists():
            lnk.unlink()
            log("Removed Startup shortcut.")

        subprocess.run(
            ["netsh", "advfirewall", "firewall", "delete", "rule", "name=PulseDeck Companion (4242)"],
            capture_output=True,
            creationflags=subprocess.CREATE_NO_WINDOW,
        )
        log("Removed firewall rule (if present).")

        try:
            import winreg
            winreg.DeleteKey(winreg.HKEY_CURRENT_USER, r"Software\Microsoft\Windows\CurrentVersion\Uninstall\PulseDeck")
            log("Removed Installed Apps registry entry.")
        except FileNotFoundError:
            pass
        except Exception:
            pass
    else:
        layer_json = Path.home() / ".local" / "share" / "vulkan" / "implicit_layer.d" / "pulsedeck_fps.json"
        if layer_json.exists():
            layer_json.unlink()
            log("Removed Vulkan FPS layer.")

    # 4. Remove install folder (schedule delayed self-delete if running from inside install_dir)
    if install_dir.exists():
        running_from_install_dir = False
        try:
            exe_parent = Path(sys.executable).resolve().parent
            running_from_install_dir = (exe_parent == install_dir.resolve())
        except Exception:
            pass

        if sys.platform == "win32" and running_from_install_dir:
            subprocess.Popen(
                ["cmd", "/c", f'ping -n 3 127.0.0.1 >nul & rmdir /s /q "{install_dir}"'],
                creationflags=subprocess.CREATE_NO_WINDOW,
            )
            log(f"Scheduled removal of {install_dir}.")
        else:
            shutil.rmtree(install_dir, ignore_errors=True)
            log(f"Removed {install_dir}.")

    log("=== Uninstall Complete ===")


def launch_installed_companion(install_dir: Path, log: Callable[[str], None]):
    if sys.platform == "win32":
        exe_path = install_dir / "PulseDeck-Companion.exe"
        if exe_path.exists():
            subprocess.Popen([str(exe_path)], cwd=str(install_dir), creationflags=subprocess.CREATE_NO_WINDOW)
            log("Companion launched in system tray.")
            return
        tray_py = install_dir / "companion" / "tray_app.py"
        if tray_py.exists():
            subprocess.Popen([sys.executable, str(tray_py)], cwd=str(tray_py.parent))
            log("Companion launched.")
    else:
        res = subprocess.run(["systemctl", "--user", "restart", "pulsedeck-companion.service"], capture_output=True)
        if res.returncode == 0:
            log("Started pulsedeck-companion.service.")
        else:
            venv_py = install_dir / "venv" / "bin" / "python"
            host_py = install_dir / "pulsedeck_host.py"
            if venv_py.exists() and host_py.exists():
                subprocess.Popen([str(venv_py), str(host_py)], cwd=str(install_dir))
                log("Companion started.")


def _run_gui_ctk(start_uninstall: bool = False):
    import customtkinter as ctk
    from tkinter import messagebox

    ctk.set_appearance_mode("dark")
    ctk.set_default_color_theme("dark-blue")

    root = ctk.CTk(fg_color="#000000")
    root.title("PulseDeck")
    root.geometry("720x780")
    root.minsize(660, 720)

    ico_path = resource_path("assets/pulsedeck.ico")
    png_path = resource_path("assets/pulsedeck.png")

    def _apply_icon():
        if sys.platform == "win32" and ico_path.exists():
            try:
                root.iconbitmap(str(ico_path))
            except Exception:
                pass
        elif png_path.exists():
            try:
                import tkinter as tk
                icon_img = tk.PhotoImage(file=str(png_path))
                root.iconphoto(True, icon_img)
            except Exception:
                pass

    _apply_icon()
    root.after(250, _apply_icon)

    hostname = socket.gethostname()
    lan_ip = detect_lan_ip()
    mac_addr = detect_mac(lan_ip)
    pair_uri = build_pair_uri(hostname, lan_ip, DEFAULT_PORT, mac_addr)

    # Header with PulseDeck Logo
    header = ctk.CTkFrame(root, fg_color="transparent")
    header.pack(fill="x", padx=22, pady=(18, 10))

    if png_path.exists():
        try:
            from PIL import Image
            logo_pil = Image.open(png_path).convert("RGBA")
            logo_img = ctk.CTkImage(light_image=logo_pil, dark_image=logo_pil, size=(36, 36))
            ctk.CTkLabel(header, image=logo_img, text="").pack(side="left", padx=(0, 10))
        except Exception:
            pass

    ctk.CTkLabel(
        header,
        text="PulseDeck",
        font=("Segoe UI", 22, "bold"),
        text_color="#FFFFFF",
    ).pack(side="left")

    # Connection Card (Left: Info + Copy, Right: Pairing QR)
    conn_card = ctk.CTkFrame(
        root,
        fg_color="#111214",
        corner_radius=16,
        border_width=1,
        border_color="#1F2125",
    )
    conn_card.pack(fill="x", padx=22, pady=6)

    conn_left = ctk.CTkFrame(conn_card, fg_color="transparent")
    conn_left.pack(side="left", fill="both", expand=True, padx=16, pady=14)

    ctk.CTkLabel(
        conn_left,
        text="PAIRING",
        font=("Consolas", 11, "bold"),
        text_color="#909296",
    ).pack(anchor="w", pady=(0, 6))

    ctk.CTkLabel(
        conn_left,
        text=f"Name:  {hostname}\nIP:    {lan_ip}:{DEFAULT_PORT}\nMAC:   {mac_addr}",
        font=("Consolas", 12),
        text_color="#FFFFFF",
        justify="left",
    ).pack(anchor="w")

    def copy_info():
        root.clipboard_clear()
        root.clipboard_append(f"Name: {hostname}\nIP: {lan_ip}\nPort: {DEFAULT_PORT}\nMAC: {mac_addr}")
        append_log("Copied connection details.")

    ctk.CTkButton(
        conn_left,
        text="Copy Details",
        command=copy_info,
        corner_radius=10,
        height=30,
        width=110,
        fg_color="#1E2024",
        hover_color="#2C2F34",
        text_color="#FFFFFF",
        font=("Segoe UI", 12),
    ).pack(anchor="w", pady=(10, 0))

    # Inline Pairing QR Code inside rounded container
    try:
        import qrcode

        qr = qrcode.QRCode(border=1, box_size=5)
        qr.add_data(pair_uri)
        qr.make(fit=True)
        qr_pil = qr.make_image(fill_color="black", back_color="white").convert("RGB")
        qr_holder = ctk.CTkFrame(conn_card, fg_color="#FFFFFF", corner_radius=12)
        qr_holder.pack(side="right", padx=(8, 16), pady=14)
        qr_img = ctk.CTkImage(light_image=qr_pil, dark_image=qr_pil, size=(120, 120))
        ctk.CTkLabel(qr_holder, image=qr_img, text="").pack(padx=6, pady=6)
    except Exception:
        pass

    # Options Card
    opts_card = ctk.CTkFrame(
        root,
        fg_color="#111214",
        corner_radius=16,
        border_width=1,
        border_color="#1F2125",
    )
    opts_card.pack(fill="x", padx=22, pady=6)

    opts_inner = ctk.CTkFrame(opts_card, fg_color="transparent")
    opts_inner.pack(fill="x", padx=16, pady=12)

    autostart_var = ctk.BooleanVar(value=True)
    has_firewall = (
        sys.platform == "win32"
        or bool(shutil.which("ufw"))
        or bool(shutil.which("firewall-cmd"))
    )
    firewall_var = ctk.BooleanVar(value=has_firewall)

    ctk.CTkCheckBox(
        opts_inner,
        text="Start at login",
        variable=autostart_var,
        corner_radius=6,
        fg_color="#DA3E00",
        hover_color="#B83400",
        border_color="#3A3D45",
        text_color="#FFFFFF",
        font=("Segoe UI", 13),
    ).pack(anchor="w", pady=2)

    if has_firewall:
        ctk.CTkCheckBox(
            opts_inner,
            text="Allow firewall (4242)",
            variable=firewall_var,
            corner_radius=6,
            fg_color="#DA3E00",
            hover_color="#B83400",
            border_color="#3A3D45",
            text_color="#FFFFFF",
            font=("Segoe UI", 13),
        ).pack(anchor="w", pady=(6, 2))

    # Discord Card
    disc_card = ctk.CTkFrame(
        root,
        fg_color="#111214",
        corner_radius=16,
        border_width=1,
        border_color="#1F2125",
    )
    disc_card.pack(fill="x", padx=22, pady=6)

    disc_inner = ctk.CTkFrame(disc_card, fg_color="transparent")
    disc_inner.pack(fill="x", padx=16, pady=12)

    ctk.CTkLabel(
        disc_inner,
        text="DISCORD",
        font=("Consolas", 11, "bold"),
        text_color="#909296",
    ).pack(anchor="w", pady=(0, 6))

    discord_mode = ctk.StringVar(value="prebuilt")
    modes = [
        ("prebuilt", "Vencord (Pre-built)"),
        ("source", "Vencord (Build from source)"),
        ("betterdiscord", "BetterDiscord"),
        ("skip", "Skip"),
    ]
    for val, label in modes:
        ctk.CTkRadioButton(
            disc_inner,
            text=label,
            variable=discord_mode,
            value=val,
            fg_color="#DA3E00",
            hover_color="#B83400",
            border_color="#3A3D45",
            text_color="#FFFFFF",
            font=("Segoe UI", 13),
        ).pack(anchor="w", pady=3)

    # Bottom button bar packed BEFORE expanding log box so buttons never get clipped
    btn_frame = ctk.CTkFrame(root, fg_color="transparent")
    btn_frame.pack(side="bottom", fill="x", padx=22, pady=(8, 18))

    install_btn = ctk.CTkButton(
        btn_frame,
        text="Install",
        corner_radius=12,
        height=40,
        width=130,
        fg_color="#DA3E00",
        hover_color="#B83400",
        text_color="#FFFFFF",
        font=("Segoe UI", 13, "bold"),
    )
    install_btn.pack(side="left")

    launch_btn = ctk.CTkButton(
        btn_frame,
        text="Launch",
        corner_radius=12,
        height=40,
        width=110,
        fg_color="#1E2024",
        hover_color="#2C2F34",
        text_color="#FFFFFF",
        font=("Segoe UI", 13),
        state="disabled",
    )
    launch_btn.pack(side="left", padx=(10, 0))

    uninstall_btn = ctk.CTkButton(
        btn_frame,
        text="Uninstall",
        corner_radius=12,
        height=40,
        width=110,
        fg_color="#1E2024",
        hover_color="#2C2F34",
        text_color="#CCCCCC",
        font=("Segoe UI", 13),
    )
    uninstall_btn.pack(side="right")

    # Log box fills remaining space cleanly
    log_box = ctk.CTkTextbox(
        root,
        corner_radius=14,
        fg_color="#070708",
        border_width=1,
        border_color="#1A1C20",
        text_color="#CCCCCC",
        font=("Consolas", 11),
    )
    log_box.pack(fill="both", expand=True, padx=22, pady=(6, 4))

    def append_log(msg: str):
        root.after(0, lambda: (log_box.insert("end", msg + "\n"), log_box.see("end")))

    installed_dir_holder: List[Path] = []

    def set_busy(busy: bool):
        state = "disabled" if busy else "normal"
        root.after(0, lambda: (
            install_btn.configure(state=state),
            uninstall_btn.configure(state=state),
        ))

    def do_install():
        set_busy(True)
        launch_btn.configure(state="disabled")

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
                    append_log("Skipped Discord.")

                append_log("\n=== Done! Scan the QR code above in PulseDeck Settings. ===")
                root.after(0, lambda: launch_btn.configure(state="normal"))
            except Exception as exc:
                append_log(f"\n[ERROR] {exc}")
            finally:
                set_busy(False)

        threading.Thread(target=worker, daemon=True).start()

    def do_launch():
        if installed_dir_holder:
            launch_installed_companion(installed_dir_holder[0], append_log)

    def do_uninstall():
        if not messagebox.askyesno("Uninstall PulseDeck", "Remove PulseDeck Companion, autostart, firewall rule, and Discord patch?"):
            return
        set_busy(True)
        launch_btn.configure(state="disabled")

        def worker():
            try:
                uninstall_pulsedeck(append_log)
            except Exception as exc:
                append_log(f"\n[ERROR] {exc}")
            finally:
                set_busy(False)

        threading.Thread(target=worker, daemon=True).start()

    install_btn.configure(command=do_install)
    launch_btn.configure(command=do_launch)
    uninstall_btn.configure(command=do_uninstall)

    if start_uninstall:
        root.after(150, do_uninstall)

    root.mainloop()


def _run_gui_tk(start_uninstall: bool = False):
    import tkinter as tk
    from tkinter import messagebox, scrolledtext

    root = tk.Tk()
    root.title("PulseDeck")
    root.geometry("700x760")
    root.minsize(660, 720)
    root.configure(bg="#000000")

    # Set Window Icon
    ico_path = resource_path("assets/pulsedeck.ico")
    png_path = resource_path("assets/pulsedeck.png")
    if sys.platform == "win32" and ico_path.exists():
        try:
            root.iconbitmap(str(ico_path))
        except Exception:
            pass
    elif png_path.exists():
        try:
            icon_img = tk.PhotoImage(file=str(png_path))
            root.iconphoto(True, icon_img)
        except Exception:
            pass

    hostname = socket.gethostname()
    lan_ip = detect_lan_ip()
    mac_addr = detect_mac(lan_ip)
    pair_uri = build_pair_uri(hostname, lan_ip, DEFAULT_PORT, mac_addr)

    # Header with PulseDeck Logo
    header = tk.Frame(root, bg="#000000")
    header.pack(fill="x", padx=22, pady=(18, 10))

    if png_path.exists():
        try:
            from PIL import Image, ImageTk
            logo_pil = Image.open(png_path).convert("RGBA").resize((36, 36), Image.Resampling.LANCZOS)
            logo_photo = ImageTk.PhotoImage(logo_pil, master=root)
            logo_lbl = tk.Label(header, image=logo_photo, bg="#000000")
            logo_lbl.image = logo_photo
            logo_lbl.pack(side="left", padx=(0, 10))
        except Exception:
            pass

    tk.Label(
        header,
        text="PulseDeck",
        font=("Segoe UI", 20, "bold"),
        fg="#FFFFFF",
        bg="#000000",
    ).pack(side="left")

    # Connection Card (Left: Info + Copy, Right: Pairing QR)
    conn_card = tk.Frame(root, bg="#111214", padx=16, pady=12)
    conn_card.pack(fill="x", padx=22, pady=6)

    conn_left = tk.Frame(conn_card, bg="#111214")
    conn_left.pack(side="left", fill="both", expand=True)

    tk.Label(
        conn_left,
        text="PAIRING",
        font=("Consolas", 9, "bold"),
        fg="#909296",
        bg="#111214",
    ).pack(anchor="w", pady=(0, 6))

    tk.Label(
        conn_left,
        text=f"Name:  {hostname}\nIP:    {lan_ip}:{DEFAULT_PORT}\nMAC:   {mac_addr}",
        font=("Consolas", 10),
        fg="#FFFFFF",
        bg="#111214",
        justify="left",
    ).pack(anchor="w")

    def copy_info():
        root.clipboard_clear()
        root.clipboard_append(f"Name: {hostname}\nIP: {lan_ip}\nPort: {DEFAULT_PORT}\nMAC: {mac_addr}")
        append_log("Copied connection details.")

    tk.Button(
        conn_left,
        text="Copy Details",
        command=copy_info,
        bg="#1E2024",
        fg="#FFFFFF",
        activebackground="#2C2F34",
        activeforeground="#FFFFFF",
        relief="flat",
        font=("Segoe UI", 9),
        padx=12,
        pady=4,
    ).pack(anchor="w", pady=(10, 0))

    # Inline Pairing QR Code
    try:
        import qrcode
        from PIL import ImageTk

        qr = qrcode.QRCode(border=1, box_size=5)
        qr.add_data(pair_uri)
        qr.make(fit=True)
        qr_pil = qr.make_image(fill_color="black", back_color="white").convert("RGB").resize((124, 124))
        qr_photo = ImageTk.PhotoImage(qr_pil, master=root)
        qr_lbl = tk.Label(conn_card, image=qr_photo, bg="#FFFFFF", bd=4, relief="flat")
        qr_lbl.image = qr_photo
        qr_lbl.pack(side="right", padx=(12, 0))
    except Exception:
        pass

    # Options Card
    opts_card = tk.Frame(root, bg="#111214", padx=16, pady=10)
    opts_card.pack(fill="x", padx=22, pady=6)

    autostart_var = tk.BooleanVar(value=True)
    has_firewall = (
        sys.platform == "win32"
        or bool(shutil.which("ufw"))
        or bool(shutil.which("firewall-cmd"))
    )
    firewall_var = tk.BooleanVar(value=has_firewall)

    tk.Checkbutton(
        opts_card,
        text="Start at login",
        variable=autostart_var,
        font=("Segoe UI", 10),
        fg="#FFFFFF",
        bg="#111214",
        selectcolor="#1E2024",
        activebackground="#111214",
        activeforeground="#FFFFFF",
    ).pack(anchor="w")

    if has_firewall:
        tk.Checkbutton(
            opts_card,
            text="Allow firewall (4242)",
            variable=firewall_var,
            font=("Segoe UI", 10),
            fg="#FFFFFF",
            bg="#111214",
            selectcolor="#1E2024",
            activebackground="#111214",
            activeforeground="#FFFFFF",
        ).pack(anchor="w")

    # Discord Card
    disc_card = tk.Frame(root, bg="#111214", padx=16, pady=10)
    disc_card.pack(fill="x", padx=22, pady=6)

    tk.Label(
        disc_card,
        text="DISCORD",
        font=("Consolas", 9, "bold"),
        fg="#909296",
        bg="#111214",
    ).pack(anchor="w", pady=(0, 4))

    discord_mode = tk.StringVar(value="prebuilt")
    modes = [
        ("prebuilt", "Vencord (Pre-built)"),
        ("source", "Vencord (Build from source)"),
        ("betterdiscord", "BetterDiscord"),
        ("skip", "Skip"),
    ]
    for val, label in modes:
        tk.Radiobutton(
            disc_card,
            text=label,
            variable=discord_mode,
            value=val,
            font=("Segoe UI", 10),
            fg="#FFFFFF",
            bg="#111214",
            selectcolor="#1E2024",
            activebackground="#111214",
            activeforeground="#FFFFFF",
        ).pack(anchor="w")

    # Pack bottom button bar BEFORE expanding log box so buttons never get clipped
    btn_frame = tk.Frame(root, bg="#000000")
    btn_frame.pack(side="bottom", fill="x", padx=22, pady=(8, 18))

    install_btn = tk.Button(
        btn_frame,
        text="Install",
        font=("Segoe UI", 10, "bold"),
        bg="#DA3E00",
        fg="#FFFFFF",
        activebackground="#B83400",
        activeforeground="#FFFFFF",
        relief="flat",
        padx=22,
        pady=8,
    )
    install_btn.pack(side="left")

    launch_btn = tk.Button(
        btn_frame,
        text="Launch",
        font=("Segoe UI", 10),
        bg="#1E2024",
        fg="#FFFFFF",
        activebackground="#2C2F34",
        activeforeground="#FFFFFF",
        relief="flat",
        padx=16,
        pady=8,
        state="disabled",
    )
    launch_btn.pack(side="left", padx=(10, 0))

    uninstall_btn = tk.Button(
        btn_frame,
        text="Uninstall",
        font=("Segoe UI", 10),
        bg="#1E2024",
        fg="#CCCCCC",
        activebackground="#2C2F34",
        activeforeground="#FFFFFF",
        relief="flat",
        padx=16,
        pady=8,
    )
    uninstall_btn.pack(side="right")

    # Log box fills remaining space cleanly
    log_box = scrolledtext.ScrolledText(
        root,
        height=10,
        bg="#070708",
        fg="#CCCCCC",
        font=("Consolas", 9),
        relief="flat",
        padx=10,
        pady=8,
    )
    log_box.pack(fill="both", expand=True, padx=22, pady=(6, 4))

    def append_log(msg: str):
        root.after(0, lambda: (log_box.insert("end", msg + "\n"), log_box.see("end")))

    installed_dir_holder: List[Path] = []

    def set_busy(busy: bool):
        state = "disabled" if busy else "normal"
        root.after(0, lambda: (
            install_btn.config(state=state),
            uninstall_btn.config(state=state),
        ))

    def do_install():
        set_busy(True)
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
                    append_log("Skipped Discord.")

                append_log("\n=== Done! Scan the QR code above in PulseDeck Settings. ===")
                root.after(0, lambda: launch_btn.config(state="normal"))
            except Exception as exc:
                append_log(f"\n[ERROR] {exc}")
            finally:
                set_busy(False)

        threading.Thread(target=worker, daemon=True).start()

    def do_launch():
        if installed_dir_holder:
            launch_installed_companion(installed_dir_holder[0], append_log)

    def do_uninstall():
        if not messagebox.askyesno("Uninstall PulseDeck", "Remove PulseDeck Companion, autostart, firewall rule, and Discord patch?"):
            return
        set_busy(True)
        launch_btn.config(state="disabled")

        def worker():
            try:
                uninstall_pulsedeck(append_log)
            except Exception as exc:
                append_log(f"\n[ERROR] {exc}")
            finally:
                set_busy(False)

        threading.Thread(target=worker, daemon=True).start()

    install_btn.config(command=do_install)
    launch_btn.config(command=do_launch)
    uninstall_btn.config(command=do_uninstall)

    if start_uninstall:
        root.after(150, do_uninstall)

    root.mainloop()


def run_gui(start_uninstall: bool = False):
    try:
        import customtkinter  # noqa: F401
    except ImportError:
        _run_gui_tk(start_uninstall=start_uninstall)
        return
    _run_gui_ctk(start_uninstall=start_uninstall)


def run_cli(start_uninstall: bool = False):
    if start_uninstall:
        uninstall_pulsedeck(print)
        return

    lan_ip = detect_lan_ip()
    mac = detect_mac(lan_ip)
    print(f"PulseDeck CLI | IP: {lan_ip}:{DEFAULT_PORT} | MAC: {mac}")
    inst_dir = install_companion(add_firewall=True, add_autostart=True, log=print)
    print("\nDiscord setup:")
    print("  1) Vencord (Pre-built)")
    print("  2) Vencord (Build from source)")
    print("  3) BetterDiscord")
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
    is_uninstall = "--uninstall" in sys.argv
    if "--cli" in sys.argv:
        run_cli(start_uninstall=is_uninstall)
    else:
        try:
            run_gui(start_uninstall=is_uninstall)
        except Exception as exc:
            print(f"GUI unavailable ({exc}), switching to CLI mode...")
            run_cli(start_uninstall=is_uninstall)
