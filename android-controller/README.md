# DuoPad Controller — Native Android App (Kotlin)

A **native Kotlin Android app** that speaks the DuoPad WebSocket protocol directly to your PC bridge. No WebView — the gamepad UI is rendered natively on a Canvas with touch handling, analog sticks, triggers, rumble, custom layouts, and haptic feedback.

## Features

- **Scan QR** button on the connect screen: scan the QR on the PC dashboard and the PC address/port is filled in, saved, and connected automatically
- Fullscreen play mode (system bars hidden while holding a seat)
- Xbox 360-style gamepad with dual analog sticks, analog triggers, D-pad, face buttons, bumpers, L3/R3, View, Menu, Guide
- Multi-touch, stick response curves (linear / exponential / S-curve), digital trigger mode
- Turbo (rapid fire), sticky buttons, button remapping, PES 2017 preset
- Control layout editor (drag/resize controls) and multiple LED themes
- Server rumble → phone vibration
- Latency readout (median RTT / jitter)
- PC IP / port dialog and connection status
- Landscape orientation, screen stays on

## Protocol

Connects to `ws://<PC-IP>:<port>/ws` and exchanges JSON messages matching the Rust bridge (`src/protocol.rs`, `src/ws.rs`):

| Client → Server | Server → Client |
|---|---|
| `join {slot, force}` | `welcome {client_id, seats}` |
| `leave` | `lobby {seats}` |
| `input {lx, ly, rx, ry, lt, rt, b}` | `joined {slot}` |
| `ping {id, t}` | `rejected {slot, reason, seats}` |
| | `left` |
| | `kicked {slot, client_id}` |
| | `rumble {slot, weak, strong, led}` |
| | `pong {id, client_ms, server_ms}` |
| | `telemetry {pads}` |

## Project layout

```
android-controller/
├── build.gradle
├── settings.gradle
├── gradle.properties
├── gradle/wrapper/
└── app/
    ├── build.gradle
    ├── proguard-rules.pro
    └── src/main/
        ├── AndroidManifest.xml
        ├── java/com/duopad/controller/
        │   ├── MainActivity.kt        # UI, seats, QR scanner, play mode
        │   ├── SettingsActivity.kt    # Settings screen
        │   ├── CustomizationActivity.kt # Themes, remap, layout editor
        │   ├── LayoutEditorView.kt    # Drag/resize control layout
        │   ├── GamepadView.kt         # Canvas-rendered gamepad + touch
        │   ├── InputState.kt          # Button/stick state tracking
        │   ├── PreferencesManager.kt  # Saved player preferences
        │   ├── Protocol.kt            # Shared data types (matches Rust)
        │   └── DuoPadWebSocket.kt     # RFC 6455 WebSocket client (java.net.Socket)
        └── res/
            ├── layout/ (main, settings, customization, connect dialog)
            ├── values/ (strings, colors, themes)
            └── drawable/ (icons, launcher)
```

## Build the APK

### Prerequisites
- Android Studio with Android SDK (`compileSdk 34`, build-tools 34)
- JDK 17 (bundled with Android Studio)

### Via Android Studio
1. Open Android Studio → **File → Open** → select `android-controller`
2. Wait for Gradle sync to finish
3. **Build → Build Bundle(s) / APK(s) → Build APK(s)**
4. Debug APK output:
   `android-controller/app/build/outputs/apk/debug/app-debug.apk`

### Via command line
```powershell
cd android-controller
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The APK is signed with the Android debug key for sideloading and updates over older DuoPad Controller builds.

## First run

1. Make sure `duopad.exe` is running on your PC.
2. Connect your phone to the same Wi-Fi / hotspot as the PC.
3. Open **DuoPad Controller**.
4. Tap **Scan QR** and point it at the controller QR on the PC dashboard (or tap **Connect to PC** and type the address shown on the dashboard; default `192.168.137.1:8080`).
5. Tap **Take Player 1** (or **Take Player 2**) on each phone.
6. Launch a game with XInput / split-screen support.

## Requirements on the PC

- DuoPad bridge running (`duopad.exe`)
- Windows Firewall allowing inbound TCP 8080 (DuoPad adds this automatically when elevated)
- Phone and PC on the same subnet

## Notes

- The QR scanner uses `com.journeyapps:zxing-android-embedded:4.3.0` and requests the camera permission on first use.
- WebSocket uses a small built-in RFC 6455 client over `java.net.Socket` (no OkHttp dependency); JSON uses the app's own `SimpleJson` helpers.
- If you want to rebuild with a release signature, configure `signingConfigs` in `app/build.gradle` and run `./gradlew assembleRelease`.
