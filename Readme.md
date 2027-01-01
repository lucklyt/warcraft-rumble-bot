# Warcraft Rumble Bot (Android)

English | [中文](README_zh.md)

A standalone Android automation assistant for **Warcraft Rumble**. Runs directly on your Android phone, tablet, or emulator with no PC or external ADB required.

> Download APK: [GitHub Releases](https://github.com/lucklyt/warcraft-rumble-bot/releases/latest)

---

## Features

- **Dual Control Modes**:
  - **Shizuku (Recommended)**: Captures screenshots via shell channel and injects smooth 60Hz curved touch gestures with no screen-recording permission prompt.
  - **Accessibility Service**: Works out of the box without Shizuku. Uses native `AccessibilityService.takeScreenshot()` on Android 11+ (no `MediaProjection` popup), with fallback on Android 8–10.
- **Dual UI Modes & Edge-Hide Overlay**:
  - **Floating Overlay**: Warcraft crest floating bubble + expandable mini HUD card. Drag the bubble to the left or right screen edge to dock & hide into a slim translucent handle; swipe inward (or tap) to pop it back out, with Android system-gesture exclusion.
  - **Notification Bar Mode**: Control Start / Stop / Exit directly from the notification shade without granting overlay permission.
- **Bilingual UI & Game OCR (`English` / `中文`)**:
  - Switch between English and Chinese in-app with live updates across the main screen, floating overlay, and notifications.
  - **English mode** automatically switches to ML Kit's dedicated Latin recognizer and official game UI terminology, backed by bounded fuzzy OCR matching and structural/visual fallbacks so minor OCR typos never stall navigation.
- **Full-Loop Automation & Tactical Combat**:
  - Supports **Auto (Quests, then PvP)**, **Quests (PvE)**, **Arclight Surge**, **PvP**, and seasonal Co-op modes (**Hallow's End**, **Winter Veil**, **Arthas**).
  - Automatically rotates quest selections, exits defeats to the World Map, shields upper daily-reward `Claim Reward!` buttons while claiming quest rewards, switches map lane arrows, and handles XP tome & mini/leader choices.
  - Detects blue deployment zones, gold veins, Kobold Miner & mini roles (tank/melee/ranged/flying/unbound/spell), and enemy health/level badges, with dynamic base-HP monitoring and defense-first camera patrol.
- **Persistent Live Statistics**:
  - Tracks total battles, wins/losses with separate **PvP (`P`) / PvE (`E`)** breakdown, win rate, runtime, XP, and Arc Energy (distinguished by cyan bolt icon). Persisted locally until manually reset.
- **Long-Run Stability**:
  - Uses `specialUse` foreground service type to avoid Android 15's 6-hour `dataSync` foreground timeout.

---

## Download & Install (ABI Split APKs)

Choose the APK matching your device from [GitHub Releases](https://github.com/lucklyt/warcraft-rumble-bot/releases/latest):

| Suffix | Target Device |
|---|---|
| `-arm64-v8a.apk` | Modern 64-bit Android phones & tablets (**Recommended**) |
| `-armeabi-v7a.apk` | Legacy 32-bit Android devices |
| `-x86_64.apk` | 64-bit Android emulators (e.g., BlueStacks, MuMu) |
| `-universal.apk` | Universal APK (includes all ABIs above) |

---

## Quick Start

1. Install the APK and grant **Notification** permission (and **Display over other apps** if using Floating Overlay mode).
2. Choose **Language** (`English` or `中文`) to match your in-game language, then select **Controller** (`Shizuku` or `Accessibility`) and **UI Mode** (`Overlay` or `Notification`).
3. Complete setup:
   - **Shizuku**: Start Shizuku and grant permission to this app.
   - **Accessibility**: Enable **Warcraft Rumble Bot** in Android Accessibility settings.
4. Pick a **Mode**, tap **Start Overlay Bot** (or **Start Notification Bot**), switch to *Warcraft Rumble*, and tap **Start** (drag the bubble to either screen edge anytime to hide it).
5. **Background Tip**: Set battery optimization to **Unrestricted** / allow background activity so the system does not kill the assistant during long sessions.

---

## Build from Source

Requires **JDK 17** and **Android SDK 35**.

```bash
cd android
./gradlew testDebugUnitTest   # Run JVM unit tests
./gradlew assembleDebug       # Build debug APKs
./gradlew assembleRelease     # Build release APKs
```

Outputs are generated in `android/app/build/outputs/apk/`.

---

## CI / Releases

GitHub Actions workflow: [.github/workflows/android-release.yml](.github/workflows/android-release.yml)

- Publishing a `v*` GitHub Release automatically builds and attaches signed ABI-split + universal APKs.
- Manual builds can also be triggered via `workflow_dispatch`.

---

## Disclaimer

This project is intended solely for educational and automation research purposes. Please evaluate the risks and comply with the game's Terms of Service before use.
