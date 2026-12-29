#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright 2026, Unbolt Inc.

# Reproducible .deb build for Unbolt Hub desktop.
#
#   ./build-deb.sh [version]        -> build/deb/unbolt-hub_<version>_all.deb
#
# Pure packaging: the desktop app is plain Python, so the package ships the
# sources and a launcher. Same layout as the other family .debs.
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
VERSION=${1:-$(cat "$ROOT/VERSION" 2>/dev/null || echo 0.0.0)}
STAGE="$ROOT/build/deb/unbolt-hub_${VERSION}_all"
OUT="$ROOT/build/deb/unbolt-hub_${VERSION}_all.deb"

[ -f "$ROOT/unbolt_tokens.py" ] || { echo "unbolt_tokens.py missing - run tokens/gen_tokens.py" >&2; exit 1; }
[ -d "$ROOT/vendor/qrcode" ] || { echo "vendor/qrcode missing" >&2; exit 1; }

rm -rf "$STAGE"
mkdir -p "$STAGE/DEBIAN" "$STAGE/usr/bin" "$STAGE/usr/lib/unbolt" \
         "$STAGE/usr/share/doc/unbolt-hub" \
         "$STAGE/usr/share/applications" \
         "$STAGE/usr/share/icons/hicolor/512x512/apps"

# code
install -m 755 "$ROOT/hub.py"          "$STAGE/usr/lib/unbolt/hub.py"
install -m 755 "$ROOT/webview_hub.py"  "$STAGE/usr/lib/unbolt/webview_hub.py"
cp -r "$ROOT/../app/src/main/assets/site" "$STAGE/usr/lib/unbolt/site"
install -m 644 "$ROOT/bolt_splash.py"  "$STAGE/usr/lib/unbolt/bolt_splash.py"
install -m 755 "$ROOT/bolt_splash_gtk.py" "$STAGE/usr/lib/unbolt/bolt_splash_gtk.py"
install -m 644 "$ROOT/updater.py"      "$STAGE/usr/lib/unbolt/updater.py"
install -m 644 "$ROOT/unbolt_tokens.py" "$STAGE/usr/lib/unbolt/unbolt_tokens.py"
install -m 644 "$ROOT/unbolt.png"      "$STAGE/usr/lib/unbolt/unbolt.png"
cp -r "$ROOT/vendor"                   "$STAGE/usr/lib/unbolt/vendor"
# never ship bytecode: wrong interpreter, and it is build noise
find "$STAGE" -name __pycache__ -type d -prune -exec rm -rf {} + 2>/dev/null || true
find "$STAGE" -name "*.pyc" -delete 2>/dev/null || true

# launcher
cat > "$STAGE/usr/bin/unbolt-hub" <<'EOF'
#!/bin/sh
exec env UNBOLT_HUB_SITE=/usr/lib/unbolt/site python3 /usr/lib/unbolt/webview_hub.py "$@"
EOF
chmod 755 "$STAGE/usr/bin/unbolt-hub"

# documentation, licence, desktop entry, icon
install -m 644 "$ROOT/../LICENSE"                  "$STAGE/usr/share/doc/unbolt-hub/LICENSE"
install -m 644 "$ROOT/debian/copyright"            "$STAGE/usr/share/doc/unbolt-hub/copyright"
install -m 644 "$ROOT/unbolt.png"                  "$STAGE/usr/share/icons/hicolor/512x512/apps/unbolt-hub.png"
cat > "$STAGE/usr/share/applications/unbolt-hub.desktop" <<'EOF'
[Desktop Entry]
Type=Application
Name=Unbolt Hub
Comment=Device dashboard, tools and updates for the Unbolt ecosystem
Exec=unbolt-hub
Icon=unbolt-hub
Terminal=false
Categories=Utility;
StartupNotify=true
EOF

cat > "$STAGE/DEBIAN/control" <<EOF
Package: unbolt-hub
Version: ${VERSION}
Architecture: all
Maintainer: Unbolt Lab <unbolt@getyahrootback.com>
Homepage: https://getyahrootback.com
Section: utils
Priority: optional
Depends: python3, python3-pyside6.qtwebenginewidgets, adb
Recommends: python3-tk
Description: Unbolt Hub desktop control panel
 Launches the Unbolt desktop tools, reads phone versions over adb, checks the
 ecosystem update manifest and links the device wiki.
 .
 Source: https://codeberg.org/getbacktoyahroots/unbolt-hub
 Licence: GPL-3.0-or-later (see /usr/share/doc/unbolt-hub/copyright).
EOF

dpkg-deb --root-owner-group -Zxz --build "$STAGE" "$OUT" >/dev/null
echo "$(sha256sum "$OUT" | cut -d' ' -f1)  $OUT"

# Every build lands on the desktop immediately.
if [ -x "$HOME/Applications/Unbolt/install-latest.sh" ]; then
  "$HOME/Applications/Unbolt/install-latest.sh" >/dev/null 2>&1 || true
fi
