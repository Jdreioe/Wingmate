#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
BIN_DIR="$HOME/.local/bin"
INSTALLED_BIN="$BIN_DIR/wingmate-kde"

echo "==> Building Release Wingmate KDE (Kotlin/Native + C++/Qt6/Kirigami)"
WINGMATE_CORE_VARIANT=releaseStatic bash "$ROOT_DIR/ci_scripts/verify_linux.sh"

mkdir -p "$BIN_DIR"
cp "$ROOT_DIR/linuxApp/build/wingmate-kde" "$INSTALLED_BIN"
chmod +x "$INSTALLED_BIN"
INSTALLED_GAZE="$BIN_DIR/wingmate-gaze"
cp "$ROOT_DIR/linuxApp/build/wingmate-gaze" "$INSTALLED_GAZE"
chmod +x "$INSTALLED_GAZE"

DATA_HOME="${XDG_DATA_HOME:-$HOME/.local/share}"
mkdir -p \
  "$DATA_HOME/applications" \
  "$DATA_HOME/icons/hicolor/scalable/apps" \
  "$DATA_HOME/krunner/dbusplugins" \
  "$DATA_HOME/dbus-1/services" \
  "$DATA_HOME/systemd/user"

cp "$ROOT_DIR/linuxApp/data/io.github.jdreioe.wingmate.svg" \
  "$DATA_HOME/icons/hicolor/scalable/apps/io.github.jdreioe.wingmate.svg"

sed "s|^Exec=.*|Exec=\"$INSTALLED_BIN\"|" \
  "$ROOT_DIR/linuxApp/data/io.github.jdreioe.wingmate.desktop" \
  > "$DATA_HOME/applications/io.github.jdreioe.wingmate.desktop"

# Remove stale legacy desktop entry if its target binary no longer exists
LEGACY_DESKTOP="$DATA_HOME/applications/com.hojmoseit.wingmate.desktop"
if [[ -f "$LEGACY_DESKTOP" ]]; then
  LEGACY_EXEC="$(sed -n 's/^Exec="\?\([^" ]*\).*/\1/p' "$LEGACY_DESKTOP" | head -n 1)"
  if [[ -n "$LEGACY_EXEC" && ! -x "$LEGACY_EXEC" ]] && ! command -v "$LEGACY_EXEC" >/dev/null 2>&1; then
    rm -f "$LEGACY_DESKTOP"
  fi
fi

cp "$ROOT_DIR/linuxApp/data/wingmate-krunner.desktop" \
  "$DATA_HOME/krunner/dbusplugins/wingmate-krunner.desktop"

cat > "$DATA_HOME/dbus-1/services/io.github.jdreioe.wingmate.service" <<EOF
[D-BUS Service]
Name=io.github.jdreioe.wingmate
Exec="$INSTALLED_BIN" --background
EOF

# Gaze Control (#129): Wingmate starts this user service when gaze is turned on in Accessibility.
# Rewrite Exec to the full installed path so xdg-desktop-portal resolves the desktop file even
# when ~/.local/bin is not on the portal service's PATH.
sed "s|^Exec=.*|Exec=\"$INSTALLED_GAZE\"|" \
  "$ROOT_DIR/linuxApp/data/io.github.jdreioe.wingmate.gaze.desktop" \
  > "$DATA_HOME/applications/io.github.jdreioe.wingmate.gaze.desktop"
sed "s|^ExecStart=.*|ExecStart=\"$INSTALLED_GAZE\"|" \
  "$ROOT_DIR/linuxApp/data/app-io.github.jdreioe.wingmate.gaze.service.in" \
  > "$DATA_HOME/systemd/user/app-io.github.jdreioe.wingmate.gaze.service"
command -v systemctl >/dev/null && systemctl --user daemon-reload || true
# A running service keeps the old binary until it restarts.
command -v systemctl >/dev/null && systemctl --user try-restart app-io.github.jdreioe.wingmate.gaze.service || true

# Install compiled KDE gettext translations (.mo)
if [[ -d "$ROOT_DIR/linuxApp/build/locale" ]]; then
  mkdir -p "$DATA_HOME/locale"
  cp -r "$ROOT_DIR/linuxApp/build/locale/"* "$DATA_HOME/locale/"
fi

command -v kbuildsycoca6 >/dev/null && kbuildsycoca6 --noincremental || true
command -v kquitapp6 >/dev/null && kquitapp6 krunner || true

echo "Installed Wingmate KDE to $INSTALLED_BIN"
echo "KRunner plugin active: press Alt+Space and type 'say hello' or 'wm <query>'."
