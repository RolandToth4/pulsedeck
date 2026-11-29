# PulseDeck

An OLED-safe Android desk HUD, media deck, Wake-on-LAN controller, and Discord voice/soundboard controller for Windows and Linux PCs.

## Features

- **OLED Burn-In Preservation Engine**
  - **Active Mode**: Accent-tinted (or live album-art-sampled) ambient glow, top navigation bar, and full interactive controls.
  - **Passive Mode**: Pure `#000000` background, attenuated typography, and configurable coordinate wander (`16px–100px`) to prevent burn-in.
  - **Night Light Sync**: Matches Windows 11 Night Light or Linux GNOME/KDE Night Light warmth using multiplicative blending (`BlendMode.Multiply`) so `#000000` pixels stay strictly off.
- **Multi-PC Expandable Deck**
  - Add any number of PCs (Name, IP, Port, MAC).
  - Each PC expands into its own submenu: **Telemetry**, **Media**, and **Discord** (shown automatically when connected).
- **Live PC Telemetry & Frametime Graph**
  - **Windows**: MSI Afterburner shared memory (`MAHMSharedMemory`) + RivaTuner Statistics Server (`RTSS`) FPS / 1% lows / frametimes + WinRT media & album art.
  - **Linux**: Native `sysfs`/`hwmon`/RAPL CPU & AMD/NVIDIA GPU metrics, optional Gamescope FPS stats, and MPRIS2 (`playerctl`) media + album art.
- **Wake-on-LAN Power Screen**
  - Offline PC tabs display a Power button that sends UDP magic packets (`ports 9 & 7`) with a 60-second wake countdown.
- **Discord Voice & Soundboard Control**
  - Mute, Deafen, Camera, Screen Share, Disconnect, and Soundboard playback (active server + Discord defaults) via Vencord or BetterDiscord.
- **In-Place OTA Updates**
  - Update directly from **Settings → About & Updates → Update App**.

---

## Quick Start

### 1. Android App
1. Download **`PulseDeck.apk`** from the [Latest Release](https://github.com/RolandToth4/pulsedeck/releases/latest) and install it on your phone/tablet.
2. On first launch, PulseDeck opens **Settings**. Add your PC's **Name**, **LAN IP**, **Port (`4242`)**, and **MAC Address** (for Wake-on-LAN), then tap **Apply**.

### 2. PC Companion + Discord Bridge (Windows)
1. Download and run **`PulseDeck-Installer.exe`** from the [Latest Release](https://github.com/RolandToth4/pulsedeck/releases/latest).
2. The installer displays your PC's **LAN IP** and **MAC Address**, installs the background tray companion with autostart, opens TCP port `4242` in Windows Firewall, and lets you choose your Discord integration:
   - **Pre-built Vencord (Fast, Recommended):** Downloads the latest pre-built Vencord bundle with `PulseDeckBridge` and patches Discord/Vesktop in one click.
   - **Build Fresh Vencord from Source:** Clones latest Vencord into a temporary folder, injects `PulseDeckBridge`, builds via `pnpm`, installs, and cleans up the temp folder (requires Git, Node.js, and pnpm).
   - **BetterDiscord Plugin:** Installs `PulseDeckBridge.plugin.js` directly into your BetterDiscord plugins folder.
3. *(Optional)* For live FPS, frametime graphs, and full GPU/CPU sensors on Windows, install **MSI Afterburner + RTSS**.

### 3. PC Companion (Linux)
```bash
git clone https://github.com/RolandToth4/pulsedeck.git
cd pulsedeck/installer
./install_linux.sh
```
Install `playerctl` (`sudo pacman -S playerctl` or `sudo apt install playerctl`) for MPRIS2 media controls & cover art, and ensure TCP port `4242` is allowed through your firewall if enabled (`ufw`/`firewalld`).

### 4. Wake-on-LAN Notes
- Enable **Wake on LAN / Power On By PCI-E** in your motherboard BIOS/UEFI.
- Wake-on-LAN broadcasts work when your phone is on the **same local network** as the PC.

---

## License

Released under the [MIT License](LICENSE).
