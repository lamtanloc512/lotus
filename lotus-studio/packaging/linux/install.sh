#!/usr/bin/env bash
# Puts Lotus Studio in the menu for this user: links in ~/.local/bin (lotus-studio, lotus-agent), the icon and the
# desktop entry. Run it from the unpacked app image.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
mkdir -p ~/.local/bin ~/.local/share/applications ~/.local/share/icons/hicolor/256x256/apps
ln -sf "$HERE/bin/LotusStudio" ~/.local/bin/lotus-studio
ln -sf "$HERE/bin/lotus-agent" ~/.local/bin/lotus-agent
cp "$HERE/lotus-studio.png" ~/.local/share/icons/hicolor/256x256/apps/lotus-studio.png
cp "$HERE/lotus-studio.desktop" ~/.local/share/applications/lotus-studio.desktop
command -v update-desktop-database >/dev/null && update-desktop-database ~/.local/share/applications || true
echo "Lotus Studio installed: run lotus-studio [folder], or find it in the menu."
