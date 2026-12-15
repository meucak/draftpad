# DraftPad

Native Android (Kotlin) **Bluetooth HID Gamepad** controller styled in the **S12 Cyanotype Blueprint** design system.

Your phone acts as a real physical Bluetooth Gamepad (`BluetoothHidDevice`, `SUBCLASS2_GAMEPAD`) for an Android tablet — **no receiver app or root required on the tablet**.

## Features (v0.3.0)
- **8-Axis, 32-Button Bluetooth HID Gamepad (`BluetoothHidDevice`):** 60 Hz report loop sending 32 buttons (16 standard + cockpit `L3/R3/AUX1..6`), 8-way D-Pad (Hat Switch), 4 stick axes (`LX/LY`, `RX/RY`), horizontal `Rudder` (`-127..127`), persistent `Throttle` (`0..255`), and dual analog triggers (`Brake` / `Accelerator`, `0..255`).
- **4 Dedicated Cockpit Profiles (`STD`, `ARABA`, `UÇAK`, `FPS`):** Flight cockpit includes persistent sticky `GAZ KOLU` (`0–255`), horizontal `DÜMEN` (`Rudder`), `YOKE`, and cockpit switches.
- **Size & Width Layout Editor (`DÜZENLE`):** Drag any control, scale overall size (`B-`/`B+`), adjust width aspect (`E-`/`E+`), or toggle extra controls (`EKLE`), saved per profile.
- **Clean Lifecycle & Notification `DURDUR`:** `START_NOT_STICKY` service removes notification on task swipe, notification **DURDUR** action, or in-app **YAYINI DURDUR**; **YAYINI BAŞLAT / SDP YENİLE** cleanly restarts HID broadcast anytime.
- **Multi-Tab Menu (`AYARLAR` / `PROFİL` / `SİSTEM`):** Haptics OFF by default, Volume-key triggers, Gyroscope steering, optional Telemetry box, Stick Deadzone (`0–24%`), and Drive updater.
- **Scrollable Bluetooth Diagnostics:** 2-column landscape BT panel with scrollable bonded device list, 1-tap Discoverable, SDP restart, and live diagnostic log.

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
