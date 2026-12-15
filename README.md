# DraftPad

Native Android (Kotlin) **Bluetooth HID Gamepad** controller styled in the **S12 Cyanotype Blueprint** design system.

Your phone acts as a real physical Bluetooth Gamepad (`BluetoothHidDevice`, `SUBCLASS2_GAMEPAD`) for an Android tablet — **no receiver app or root required on the tablet**.

## Features (v0.1.0 — Faz 0 HID Test)
- **True Bluetooth HID Gamepad (`BluetoothHidDevice`):** 60 Hz report loop sending 16 buttons, 8-way D-Pad (Hat Switch), dual analog sticks (`LX/LY`, `RX/RY`), and dual analog triggers (`L2/R2`, hybrid analog + digital button bits).
- **Multi-Touch S12 Blueprint Canvas:** Pointer-ID isolated touch engine on a dual-scale cyanotype drafting grid with ISO 3-tier line weights, 45° active hatching, callout badges, live HID telemetry, and raw 9-byte hex monitor.
- **Gyroscope Steering & Volume Triggers:** `GAME_ROTATION_VECTOR` tilt steering with deadzone, EMA smoothing, and tap-to-zero calibration; physical Volume Up/Down keys mapped to `R1`/`L1`.
- **Bluetooth Diagnostics Panel:** Pairing guide, 1-tap Discoverable (`120s`), SDP re-registration, bonded host list with 1-tap connect/disconnect, auto-connect on bond completion, and live diagnostic event log.
- **In-App Google Drive Self-Updater:** Checks `version.json` on Google Drive and downloads/installs `draftpad.apk` directly inside the app.

## Pairing Guide
1. Open **DraftPad** on your phone, grant Bluetooth permissions, and wait until the top bar shows `HID: HAZIR`.
2. Tap **BT** → **GÖRÜNÜR YAP** (`120s`).
3. On your tablet, open Bluetooth settings and pair with your phone.
4. *(Important)* If the tablet and phone were previously paired before using DraftPad, **Forget / Unpair** on the tablet first so it refreshes the HID SDP profile, then pair again.

## Download & In-App Updates
- **Google Drive Folder:** https://drive.google.com/drive/folders/12ibslWZNQYVltXszz3OilB7TN0s539cV
- Install `draftpad.apk` (`minSdk 28` / Android 9+) and use the in-app **GÜNCELLE** button for subsequent updates.

## Build & Publish
```bash
./gradlew testDebugUnitTest assembleRelease
./publish-drive.sh "Release notes"
```
