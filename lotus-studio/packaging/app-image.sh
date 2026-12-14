#!/usr/bin/env bash
# Lotus Studio as an app image for Linux: jpackage's launcher (bin/LotusStudio), a trimmed Java
# runtime and the Quarkus app, plus a desktop entry and an install script. Build first:
#   mvn -q -pl lotus-studio -am install -DskipTests
# then: lotus-studio/packaging/app-image.sh <dest>
set -euo pipefail
DEST=${1:?the folder to make the app image in}
HERE="$(cd "$(dirname "$0")" && pwd)"
REPO="$(cd "$HERE/../.." && pwd)"
VERSION=0.1.7
JAVA_BIN="${JAVA_HOME:+$JAVA_HOME/bin/}"
APP="$REPO/lotus-studio/target/quarkus-app"
[ -f "$APP/quarkus-run.jar" ] || { echo "build lotus-studio first: $APP is missing" >&2; exit 2; }

mkdir -p "$DEST"
rm -rf -- "${DEST:?}/LotusStudio"
"${JAVA_BIN}jpackage" --type app-image --name LotusStudio --app-version "$VERSION" \
  --vendor "The Lotus contributors" --copyright "Apache-2.0" \
  --description "A code editor and coding-agent harness" \
  --input "$APP" --main-jar quarkus-run.jar \
  --java-options --enable-native-access=ALL-UNNAMED \
  --java-options --add-opens=java.base/java.lang=ALL-UNNAMED \
  --java-options -XX:+UseZGC --java-options -Xmx4g --java-options -XX:SoftMaxHeapSize=768m \
  --java-options -XX:ZUncommitDelay=30 \
  --jlink-options "--strip-debug --no-man-pages --no-header-files --generate-cds-archive" \
  --icon "$REPO/lotus-pad/packaging/linux/lotuspad.png" --dest "$DEST"
cp "$REPO/LICENSE" "$REPO/NOTICE" "$DEST/LotusStudio/"
cp "$REPO/lotus-pad/packaging/linux/lotuspad.png" "$DEST/LotusStudio/lotus-studio.png"

cat > "$DEST/LotusStudio/lotus-studio.desktop" <<'ENTRY'
[Desktop Entry]
Type=Application
Name=Lotus Studio
GenericName=Code Editor
Comment=A code editor and coding-agent harness
Exec=lotus-studio %f
Icon=lotus-studio
Terminal=false
Categories=Development;IDE;TextEditor;
Keywords=editor;agent;code;lsp;git;
StartupWMClass=LotusStudio
ENTRY

cat > "$DEST/LotusStudio/install.sh" <<'INSTALL'
#!/usr/bin/env bash
# Puts Lotus Studio in the menu for this user: a link in ~/.local/bin, the icon and the entry.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
mkdir -p ~/.local/bin ~/.local/share/applications ~/.local/share/icons/hicolor/256x256/apps
ln -sf "$HERE/bin/LotusStudio" ~/.local/bin/lotus-studio
cp "$HERE/lotus-studio.png" ~/.local/share/icons/hicolor/256x256/apps/lotus-studio.png
cp "$HERE/lotus-studio.desktop" ~/.local/share/applications/lotus-studio.desktop
command -v update-desktop-database >/dev/null && update-desktop-database ~/.local/share/applications || true
echo "Lotus Studio installed: run lotus-studio, or find it in the menu."
INSTALL
chmod +x "$DEST/LotusStudio/install.sh"
echo "$DEST/LotusStudio"
