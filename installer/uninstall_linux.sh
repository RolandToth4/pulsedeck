#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

if python3 -c "import tkinter" >/dev/null 2>&1 && [ -n "${DISPLAY:-}${WAYLAND_DISPLAY:-}" ]; then
    exec python3 "$SCRIPT_DIR/installer_gui.py" --uninstall
else
    exec python3 "$SCRIPT_DIR/installer_gui.py" --cli --uninstall
fi
