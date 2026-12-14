#!/usr/bin/env bash
# Puts Lotuspad in the menu for this user: links in ~/.local/bin (lotuspad, lotus-agent), the icon and the
# desktop entry. Run it from the unpacked app image.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
mkdir -p ~/.local/bin ~/.local/share/applications ~/.local/share/icons/hicolor/256x256/apps
ln -sf "$HERE/bin/Lotuspad" ~/.local/bin/lotuspad
ln -sf "$HERE/bin/lotus-agent" ~/.local/bin/lotus-agent
cp "$HERE/lotuspad.png" ~/.local/share/icons/hicolor/256x256/apps/lotuspad.png
command -v gtk-update-icon-cache >/dev/null \
  && gtk-update-icon-cache -f -t -q ~/.local/share/icons/hicolor || true
# the launcher by its full path: the desktop session's PATH often lacks ~/.local/bin, and an entry
# whose program it cannot find is not shown
sed "s|^Exec=lotuspad |Exec=\"$HERE/bin/Lotuspad\" |" "$HERE/lotuspad.desktop" \
  > ~/.local/share/applications/lotuspad.desktop
command -v update-desktop-database >/dev/null && update-desktop-database ~/.local/share/applications || true
echo "Lotuspad installed: run lotuspad [folder], or find it in the menu."
