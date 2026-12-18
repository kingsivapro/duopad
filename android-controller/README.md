# DuoPad Controller — Native Android App (Kotlin)

A **native Kotlin Android app** that speaks the DuoPad WebSocket protocol directly to your PC bridge. No WebView — the gamepad UI is rendered natively with touch handling, analog sticks, triggers, rumble, and haptic feedback.

## Protocol

Connects to `ws://<PC-IP>:8080/ws` and exchanges JSON messages matching the Rust bridge (`src/protocol.rs`, `src/ws.rs`):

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

Button bitmask and `PadInput` fields are kept in sync with the Rust bridge.

## Features

- Native Xbox 360-style gamepad UI (Canvas-drawn)
- Dual analog sticks with deadzone
- Analog triggers (LT/RT)
- Face buttons A/B/X/Y, D-pad, LB/RB, L3/R3, View, Menu, Guide
- Multi-touch (use both sticks + buttons simultaneously)
- Seat selection (Player 1 / Player 2) with takeover
- Server rumble → phone vibration
- Auto input loop at ~60 Hz
- PC IP / port settings (saved to SharedPreferences)
- Landscape orientation, fullscreen, screen stays on

## Project layout

```
android-controller/
├── build.gradle
├── settings.gradle
├── gradle.properties
├── app/
│   ├── build.gradle
│   ├── proguard-rules.pro
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── java/com/duopad/controller/
│       │   ├── MainActivity.kt        # UI + seat + WebSocket lifecycle
│       │   ├── SettingsActivity.kt    # PC IP/port settings
│       │   ├── GamepadView.kt         # Canvas-rendered gamepad + touch
│       │   ├── InputState.kt          # Button/stick state tracking
│       │   ├── Protocol.kt            # JSON data classes (matches Rust)
│       │   └── DuoPadWebSocket.kt     # OkHttp WebSocket client
│       └── res/
│           ├── layout/
│           ├── values/ (strings, colors, themes)
│           └── drawable/ (ic_launcher, ic_launcher_round)
```

## Build the APK (you do this in Android Studio)

I cannot compile APKs here — no Android SDK is installed on this machine. You build it yourself:

### Prerequisites
- Android Studio (latest stable) with Android SDK
- `compileSdk 34` / build-tools installed

### Via Android Studio
1. Open Android Studio → **File → Open** → select `duopad/android-controller`
2. Wait for Gradle sync to finish
3. Connect your Android phone (USB debugging on) or start an emulator
4. Click **Run ▶** or **Build → Bundle(s) / APK(s) → Build APK(s)**
5. Debug APK output:
   `android-controller/app/build/outputs/apk/debug/app-debug.apk`

### Via command line
```powershell
cd duopad/android-controller
gradle wrapper
./gradlew assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

## First run

1. Make sure `duopad.exe` is running on your PC.
2. Connect your phone to the same hotspot / Wi-Fi as the PC.
3. Open the app. Default PC IP is `192.168.137.1` (Windows Mobile Hotspot), port `8080`.
4. If your PC has a different IP, tap **Settings** and enter it (shown on the DuoPad dashboard / QR code).
5. Tap **Take Player 1** (or Player 2) on each phone.
6. Launch a game with XInput / split-screen support.

## Requirements on the PC

- DuoPad bridge running (`duopad.exe`)
- Windows Firewall allowing inbound TCP 8080 (DuoPad adds this automatically when elevated)
- Phone and PC on the same subnet

## Notes

- This is a **native Kotlin client**, not a WebView wrapper. The UI and touch handling are drawn directly on Android Canvas.
- WebSocket uses OkHttp; JSON uses Gson.
- If you want to rebuild with a release signature, configure `signingConfigs` in `app/build.gradle` and run `./gradlew assembleRelease`.
