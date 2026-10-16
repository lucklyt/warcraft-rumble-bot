#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT="$(pwd)"
./scripts/build_native_macos.sh
mkdir -p build/installer dist
if [[ ! -x build/dmg-tools/bin/dmgbuild ]]; then
    python3 -m venv build/dmg-tools
    build/dmg-tools/bin/pip install 'dmgbuild==1.6.5'
fi
swift scripts/render_installer_background.swift "$ROOT" "$ROOT/build/installer/background.png"
APP="$ROOT/build/installer/魔兽大作战小助手.app"
# Stage a fresh copy; custom Finder metadata must never contaminate signed apps.
if [[ -d "$APP" ]]; then rm -rf "$APP"; fi
ditto "$ROOT/dist/RumbleNative.app" "$APP"
swift scripts/style_installer_icons.swift "$ROOT/build/installer/Applications" "$ROOT/native/Assets/ApplicationsIcon.png"
DMG="$ROOT/dist/魔兽大作战小助手.dmg"
build/dmg-tools/bin/dmgbuild -s scripts/dmg_settings.py \
    -D "application=$APP" \
    -D "applications_alias=$ROOT/build/installer/Applications" \
    -D "background=$ROOT/build/installer/background.png" \
    -D "icon=$ROOT/native/Assets/AppIcon.icns" \
    '魔兽大作战小助手' "$DMG"
hdiutil verify "$DMG"
echo "Built: $DMG"
