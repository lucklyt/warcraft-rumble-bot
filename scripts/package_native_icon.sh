#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
ICONSET="$(mktemp -d)/AppIcon.iconset"
mkdir -p "$ICONSET"
for SIZE in 16 32 128 256 512; do
    sips -z "$SIZE" "$SIZE" native/Assets/AppIcon-macos.png --out "$ICONSET/icon_${SIZE}x${SIZE}.png" >/dev/null
    DOUBLE=$((SIZE * 2))
    sips -z "$DOUBLE" "$DOUBLE" native/Assets/AppIcon-macos.png --out "$ICONSET/icon_${SIZE}x${SIZE}@2x.png" >/dev/null
done
iconutil -c icns "$ICONSET" -o native/Assets/AppIcon.icns
rm -r "$(dirname "$ICONSET")"
