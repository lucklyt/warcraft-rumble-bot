#!/bin/bash
set -euo pipefail
if [[ -z "${DEVELOPER_DIR:-}" && -d /Applications/Xcode.app/Contents/Developer ]]; then
    export DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer
fi
cd "$(dirname "$0")/.."
ROOT="$(pwd)"
APP="$ROOT/dist/RumbleNative.app"
STAGING="$ROOT/dist/RumbleNative.staging.app"
swift build --package-path native -c release
mkdir -p "$STAGING/Contents/MacOS" "$STAGING/Contents/Resources/static"
cp native/.build/release/RumbleNative "$STAGING/Contents/MacOS/RumbleNative"
cp native/Assets/AppIcon.icns "$STAGING/Contents/Resources/AppIcon.icns"
cp native/Assets/AppIcon.png "$STAGING/Contents/Resources/AppEmblem.png"
cp native/Assets/WarcraftStone.png "$STAGING/Contents/Resources/WarcraftStone.png"
rsync -a --delete --exclude='ocr' --exclude='docs' --exclude='energy' static/ "$STAGING/Contents/Resources/static/"
native/.build/release/RumbleDiagnostics prepare-energy static "$STAGING/Contents/Resources/static/energy/model.json"
cat > "$STAGING/Contents/Info.plist" <<'PLIST'
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>CFBundleExecutable</key><string>RumbleNative</string>
<key>CFBundleIdentifier</key><string>com.rumblebot.native</string>
<key>CFBundleName</key><string>魔兽大作战小助手</string>
<key>CFBundleDisplayName</key><string>魔兽大作战小助手</string>
<key>CFBundleIconFile</key><string>AppIcon</string>
<key>CFBundlePackageType</key><string>APPL</string>
<key>CFBundleShortVersionString</key><string>0.2.0</string>
<key>CFBundleVersion</key><string>2</string>
<key>LSMinimumSystemVersion</key><string>14.0</string>
<key>NSScreenCaptureUsageDescription</key><string>截取所选模拟器窗口以识别游戏画面。</string>
<key>NSHighResolutionCapable</key><true/>
</dict></plist>
PLIST
codesign --force --deep --sign - "$STAGING"
if [[ -d "$APP" ]]; then rm -rf "$APP"; fi
mv "$STAGING" "$APP"
echo "Built: $APP"
