# DuoPad

**Two phones. Two controllers. One PC.**

DuoPad turns two phones into a pair of virtual Xbox 360 controllers for Windows.
A single Rust binary serves a mobile web gamepad over your local hotspot and bridges
both phones to real XInput pads through [ViGEmBus](https://github.com/nefarius/ViGEmBus).
No router, no internet, no app store — just scan a QR code.

## How it works

```
 iPhone / Android ── Wi-Fi ──┐
                             ├──► duopad.exe (Axum + WebSocket) ──► ViGEmBus ──► Xbox 360 pad 1 / 2 ──► Game
 iPhone / Android ── Wi-Fi ──┘
```

- The **PC** runs the bridge, hosts the dashboard, and generates the QR code.
- Each **phone** opens `http://<PC-IP>:8080/play` in its browser and claims Player 1 or Player 2.
- Every touch sample is sanitized, mapped through a radial deadzone, and written to a virtual
  Xbox 360 controller at 125 Hz. Rumble from the game is forwarded back to the phone's vibration motor.

Works with any game that supports XInput controllers — including split-screen and co-op titles.

## Screenshots

![DuoPad dashboard with live controller preview](docs/dashboard.jpg)

![DuoPad phone controller](web/images/controller-current.png)

The two controller cards on the dashboard mirror the current phone controller layout and
light up live as each player moves sticks, pulls triggers, or presses buttons.

## Install from Releases

Grab the latest builds from the [Releases](../../releases/latest) page — no build tools needed.
There is no installer; both downloads are self-contained files you run directly.

### Windows bridge (`duopad.exe`)

1. Install [ViGEmBus](https://github.com/nefarius/ViGEmBus/releases) (one-time). Games only see
   the virtual Xbox 360 pads when this driver is present; without it DuoPad runs in simulation mode.
2. Download **`duopad.exe`** from the latest release and put it anywhere you like.
3. Double-click `duopad.exe` and accept the UAC prompt. The release build requests administrator
   rights so it can add the Windows Firewall rule for TCP 8080 automatically.
4. Windows SmartScreen may show a warning because the binary is not code-signed:
   click **More info → Run anyway**.
5. The DuoPad dashboard window opens. Put the PC and both phones on the same Wi-Fi / hotspot,
   scan the QR code with each phone, and tap **Take Player 1** / **Take Player 2**.

### Android app (`duopad-controller.apk`, optional)

Phones do **not** need an app: scanning the QR code opens the web gamepad in any modern browser.

For the native Kotlin controller instead:

1. Download **`duopad-controller.apk`** from the latest release.
2. On the phone, allow **Install unknown apps** for your file manager or browser.
3. Open the APK and install it (requires Android 6.0 or newer).
4. Start `duopad.exe` on the PC first, open **DuoPad Controller**, tap **Scan QR** and
   point it at the controller QR on the PC dashboard. The PC IP/port is filled in and saved
   automatically (you can still enter it manually in **Settings**, default
   `192.168.137.1:8080`).
5. Pick **Take Player 1** or **Take Player 2**. The app keeps a foreground service and
   wake lock so the connection stays alive while it is minimized, and reconnects
   automatically if the socket drops.

## Requirements

| Component | Notes |
| --- | --- |
| Windows 10/11 | 64-bit |
| [ViGEmBus driver](https://github.com/nefarius/ViGEmBus/releases) | Installed and running. DuoPad falls back to simulation mode without it. |
| Rust 1.95+ | Only needed to build from source. |
| Two phones | Any modern iPhone or Android with a browser. |
| Hotspot / Wi-Fi | PC-hosted hotspot, phone-hosted hotspot, or a router without internet all work. |

The PC side is a real desktop app: release builds launch straight into a DuoPad window
(WebView2) with no console and no browser chrome. WebView2 is already present on Windows 10/11.

## Quick start

```powershell
# Build
cargo build --release

# Run: opens the DuoPad desktop window
.\target\release\duopad.exe
```

Prefer the old browser behavior? Run `duopad --browser`. To run as a headless server with
no window at all, use `duopad --no-open`.

Then:

1. Put the PC and both phones on the same Wi-Fi / hotspot.
2. Open the dashboard (default <http://localhost:8080/>) and scan the QR code with each phone.
3. On one phone tap **Take Player 1**, on the other **Take Player 2**.
4. Launch a game with controller / split-screen support.

For a fullscreen gamepad on mobile, use **Add to Home Screen** (iOS Safari / Android Chrome).
The manifest requests landscape and fullscreen.

## No router? Only two phones and a laptop? That is enough

DuoPad does not need a router, a third phone, or internet. All three devices just need to be on
one local network. Pick whichever is easiest:

### Option A — one phone shares its hotspot (most reliable)

1. On phone A, turn on **Personal Hotspot** (iPhone) or **Portable hotspot** (Android).
2. Join that hotspot from the laptop and from phone B.
3. Start `duopad.exe` on the laptop.
4. Open the dashboard URL on the laptop, then scan the QR with phone B.
   Phone A (the hotspot host) can also open the URL shown on the dashboard manually.
5. Phone A taps **Player 1**, phone B taps **Player 2**.

DuoPad traffic stays on the hotspot; it does not use mobile data or the internet.
If the host phone cannot reach the laptop's IP, use Option B.

### Option B — the laptop shares its hotspot

1. Windows **Settings → Network & internet → Mobile hotspot** → turn it on.
2. Connect both phones to the hotspot shown there.
3. **Start the hotspot before `duopad.exe`.** DuoPad automatically prefers the Windows
   hotspot address (`192.168.137.1`) when it exists, even if the laptop is also on Wi-Fi.
4. If the dashboard still shows a different IP, run `duopad --host 192.168.137.1`.

> Some Wi-Fi cards/drivers do not support Mobile Hotspot, and some Windows setups require an
> internet connection to enable it. If the toggle refuses to turn on, use Option A.

## CLI options

```
duopad [OPTIONS]

  -p, --port <PORT>   TCP port for the dashboard and phones [default: 8080]
      --bind <ADDR>   Address to bind [default: 0.0.0.0]
      --host <HOST>   Override the LAN IP advertised in the QR code
      --no-vigem      Run in simulation mode (no virtual pad is created)
      --browser       Open the dashboard in the default browser instead of the app window
      --no-open       Do not open the dashboard window or browser
```

Useful cases:

- **Port already taken:** `duopad --port 8081`
- **Multiple network adapters / wrong IP in QR:** `duopad --host 192.168.137.1`
- **Testing the UI without ViGEmBus:** `duopad --no-vigem`
- **Browser instead of the app window:** `duopad --browser`
- **Headless / server-style launch:** `duopad --no-open`

Release builds write a small log to `%LOCALAPPDATA%\DuoPad\duopad.log`; it is reset when it
grows past 2 MB. Closing the app window stops the server and unplugs both virtual controllers.

## Hotspot setup

### PC-hosted hotspot

1. Windows **Settings → Network & internet → Mobile hotspot**.
2. Turn it on and connect both phones to it.
3. Allow TCP 8080 through Windows Firewall (see below) — the first run usually prompts.
4. Start DuoPad after the hotspot is on. The advertised IP is usually `192.168.137.1`.

### Phone-hosted hotspot

1. Turn on the hotspot on one phone.
2. Join it from the PC and the other phone.
3. Run `duopad.exe`, then scan the QR code with both phones (the host phone can open the URL manually).

### Windows Firewall

Allow inbound TCP 8080 on Private networks:

```powershell
netsh advfirewall firewall add rule name="DuoPad" dir=in action=allow protocol=TCP localport=8080 profile=private
```

If phones still cannot connect: confirm all devices are on the same subnet, that the Windows
network profile is **Private**, and that your antivirus is not blocking the listener.

## Controls

The mobile gamepad matches a standard Xbox 360 layout:

| Control | Mobile | Keyboard test |
| --- | --- | --- |
| Left stick / L3 | Left stick + click | `WASD` |
| Right stick / R3 | Right stick + click | Arrow keys |
| A / B / X / Y | Face buttons | `J` / `K` / `U` / `I` |
| LB / RB | Bumpers | `Q` / `E` |
| LT / RT | Analog triggers (drag up = deeper) | `1` / `3` |
| D-pad | D-pad | (touch only) |
| View / Menu | Utility buttons | `Backspace` / `Enter` |
| Guide | Xbox button | `G` |
| Rumble | Supported where the browser exposes the Vibration API (mostly Android) | — |

iOS Safari does not expose the Vibration API, so rumble is Android-first.

### Layout editor

Open the gear button on the gamepad and scroll to **Control layout**. Each phone can resize
the left stick, D-pad, right stick, face buttons, shoulder buttons, and the gap between them.
Sizes are saved in that phone's browser. If a large layout would overlap on a short screen,
DuoPad automatically shrinks it just enough to fit; **Reset sizes** restores 100%.

### Button map, themes, and LED styles

The gear sheet also contains a full **Button map**. Every on-screen control can send any
Xbox 360 action: face buttons, bumpers, analog triggers, View, Menu, Guide, stick clicks,
and D-pad directions. Remapped controls show a small output badge while you play, such as
`A` with a `B` badge, so you always know what the phone is sending. **Reset map** restores
the standard layout. Mapping also applies to the optional keyboard test keys.

**Look & feel** controls the pad's LEDs:

- **LED theme** - Duo seat colors, Aurora, Ember, Acid, Violet, Ice, Mono, or a custom
  accent color picked on the phone.
- **Button LEDs** - Glow, Solid, Ring, Pulse, or Off. Solid uses filled, high-contrast
  buttons and is the easiest style to read in bright rooms.
- **Analog LEDs** - Halo, Solid, Ring, Pulse, or Off for both thumbsticks.
- **Digital triggers** - when enabled, a tap sends a full 100% trigger pull instead of
  dragging up and down for an analog pull.

All of these preferences are stored locally in that phone's browser, so each player can
use a different theme and mapping. **Reset look** restores the default appearance.

### PES 2017 notes

Start DuoPad before PES, then link both phones. PES scans controllers when it starts.

- In **PES Settings**, choose **XInput**. The Controller and Device dropdowns are
  intentionally disabled in XInput mode, so an empty Device field is normal.
- Player One is XInput slot 0 / Controller 1, and Player Two is slot 1 / Controller 2.
- Use PES's in-game button settings, or change what each phone sends with DuoPad's
  **Button map**, if a control does not match your preferred layout.

**Low-latency link** (also in the settings sheet) sends a tiny input keepalive about 20 times
per second so the phone's Wi-Fi radio does not fall asleep between packets. Leave it on for
the lowest latency; turn it off if you care more about battery.

### Play aids

Under **Settings → Play aids** are three features to make play easier:

- **Sticky buttons** - tap a button once to hold it on, tap again to release. Great for
  sprint in PES so you don't have to keep your thumb pressed down the whole match. Sticky
  buttons show a small accent dot when locked on. Turn the master toggle off to release all
  sticky buttons at once.
- **Turbo (rapid fire)** - when enabled, holding a button auto-repeats it at the chosen rate
  (1–30 times per second). Useful for rapid actions without mashing.
- **Stick response curve** - choose how analog stick movement maps to in-game speed:
  - **Linear** - steady, direct response (default).
  - **Exponential** - gentle at low stick angles, steeper near the edge. Best for fine
    dribbling control.
  - **S-curve** - gentle at both low and high ends, steeper in the middle.

All play-aid preferences are stored locally on each phone, so Player 1 and Player 2 can
use different settings.

### PES 2017 one-tap preset

For PES 2017 specifically, tap **Apply PES 2017 preset** in the Play aids section. It
configures everything at once:

- **Sticky buttons ON** - sprint without holding the button down
- **Turbo 12 Hz** - rapid shooting / passing when you hold a button
- **Exponential stick curve** - fine dribbling at low stick angles
- **Digital triggers ON** - full-power shot or pass on a single tap

Then link both phones and start PES. PES scans controllers at startup, so keep DuoPad
running before you launch the game.

### Arrange: move and resize every button

Open **Settings → Arrange buttons**. In arrange mode:

- **Move** — drag any button (or drag around a group like the face buttons) to place it
  wherever you want on the pad.
- **Resize** — each control shows a small handle at its bottom-right corner. Drag it
  out to make the button bigger, or in to make it smaller. Great for making A/B/X/Y
  easier to hit in PES.
- **Reset** — clears all custom positions and sizes back to default.

Positions and sizes are saved per phone, so Player 1 and Player 2 can have completely
different layouts.

## HTTP API

| Route | Description |
| --- | --- |
| `GET /` | PC dashboard |
| `GET /play` | Mobile controller |
| `GET /qr.svg` | QR code for the controller URL |
| `GET /api/status` | JSON: version, URLs, seats, pad mode, uptime, client count |
| `GET /ws` | WebSocket for phones (join / leave / input / ping) and dashboard telemetry |

## Project layout

```
src/
  main.rs      Server bootstrap, routes, QR, status API, CLI, embedded assets
  hub.rs       Seat ownership (P1/P2), input storage, broadcasts
  pads.rs      ViGEmBus bridge, 125 Hz update loop, mapping, rumble, simulation fallback
  protocol.rs  Wire format, sanitization, button bits
  ws.rs        WebSocket session handling
web/
  index.html   PC dashboard
  play.html    Mobile controller
  css/ js/     Self-contained UI assets (no CDN, works offline)
  icons/       PWA icons
```

## Status model

- **ViGEm mode** — ViGEmBus was found; two Xbox 360 pads are plugged in.
- **Simulation mode** — no driver; inputs are visible on the dashboard but games see no controller.
- A seat is exclusive. Taking an occupied seat asks for confirmation and kicks the previous phone.
- Disconnecting releases the seat automatically; a quick reconnect rejoins the same seat.

## Windows Firewall & administrator privileges

DuoPad runs with administrator privileges (`requireAdministrator` manifest) so it can
configure Windows Firewall automatically:

- **On startup** — DuoPad adds an inbound firewall rule for TCP port 8080 (private
  networks). Phones on the same hotspot can connect immediately — no manual setup.
- **Dashboard button** — click **Allow phones (open 8080)** on the PC dashboard
  (`http://<pc-ip>:8080/`) to add or refresh the rule at any time.
- **Manual fallback** — if you prefer to do it yourself, run this in an Administrator
  PowerShell:
  ```
  netsh advfirewall firewall add rule name=DuoPad dir=in action=allow protocol=TCP localport=8080 profile=private
  ```

Make sure your PC and both phones are on the same hotspot Wi-Fi, and the PC's network
profile is set to **Private** (not Public).

## Troubleshooting

| Symptom | Fix |
| --- | --- |
| QR code shows `127.0.0.1` | No LAN IP detected. Connect a network adapter or pass `--host <ip>`. |
| Phones cannot reach the PC | Firewall rule above; same subnet; Private network profile. Make sure DuoPad is running (it elevates automatically). |
| Driver chip says **Simulation mode** | Install ViGEmBus and reboot; check Device Manager for the ViGEmBus device. |
| Game ignores the controller | Prefer XInput mode in-game; unplug real controllers if seat numbering matters. |
| Buttons stick after a disconnect | The server zeroes the pad on leave; if a game still holds input, rejoin and release. |
| An extra Xbox 360 pad appears | A previously interrupted run left a virtual pad. Reboot Windows (or remove the device in Device Manager). Normal shutdown unplugs DuoPad's pads. |
| One phone has 100–400 ms latency | Turn off VPN, battery saver, and adaptive Wi-Fi on that phone; keep it closer to the hotspot host; use a 5 GHz hotspot band if available. The settings sheet shows median latency and jitter, and **Low-latency link** keeps the Wi-Fi radio awake. |
| Port in use | `--port 8081`, then regenerate/reload the dashboard. |

## Development

```powershell
cargo test        # protocol, seat, and mapping unit tests
cargo build       # debug build with assets read from disk (edit web/ and refresh)
cargo build --release  # single self-contained executable
```

In debug builds `rust-embed` reads assets from `web/` at runtime, so UI edits only need a refresh.
Release builds embed everything into the executable.

## License

MIT — see [LICENSE](LICENSE).
DuoPad is an independent project and is not affiliated with Microsoft, Xbox, or NEXPAD.
