//! Virtual controller bridge. On Windows this drives two Xbox 360 pads
//! through ViGEmBus; everywhere else (or with `--no-vigem`) it runs in
//! simulation mode so the browser UI can still be developed.

use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex, RwLock};
use std::thread::{self, JoinHandle};
use std::time::{Duration, Instant};

use serde::Serialize;
use tokio::sync::broadcast;

use crate::protocol::{
    BTN_A, BTN_B, BTN_BACK, BTN_DPAD_DOWN, BTN_DPAD_LEFT, BTN_DPAD_RIGHT, BTN_DPAD_UP, BTN_GUIDE,
    BTN_L3, BTN_LB, BTN_R3, BTN_RB, BTN_START, BTN_X, BTN_Y, PadInput, ServerMessage,
};

pub const PAD_RATE_HZ: u32 = 125;
const PAD_TICK: Duration = Duration::from_millis(8);
const SERVER_STICK_DEADZONE: f32 = 0.04;

#[derive(Clone, Debug, Serialize)]
pub struct PadStatus {
    /// "vigem" or "simulation".
    pub mode: &'static str,
    pub driver: String,
    pub connected: bool,
    pub error: Option<String>,
    pub rate_hz: u32,
    pub update_errors: u64,
}

pub struct PadShared {
    pub inputs: Arc<Mutex<[PadInput; 2]>>,
    pub status: Arc<RwLock<PadStatus>>,
    pub stop: Arc<AtomicBool>,
}

pub struct PadRuntime {
    pub shared: Arc<PadShared>,
    join: Option<JoinHandle<()>>,
}

impl PadRuntime {
    pub fn shutdown(&mut self) {
        self.shared.stop.store(true, Ordering::Relaxed);
        if let Some(handle) = self.join.take() {
            let _ = handle.join();
        }
    }
}

impl Drop for PadRuntime {
    fn drop(&mut self) {
        self.shutdown();
    }
}

pub fn start(force_simulation: bool, events: broadcast::Sender<ServerMessage>) -> PadRuntime {
    let inputs = Arc::new(Mutex::new([PadInput::default(); 2]));
    let status = Arc::new(RwLock::new(PadStatus {
        mode: "simulation",
        driver: "Simulation".into(),
        connected: false,
        error: None,
        rate_hz: PAD_RATE_HZ,
        update_errors: 0,
    }));
    let stop = Arc::new(AtomicBool::new(false));

    #[cfg(windows)]
    if !force_simulation {
        match start_vigem(inputs.clone(), status.clone(), stop.clone(), events.clone()) {
            Ok(handle) => {
                tracing::info!("two virtual Xbox 360 controllers are ready");
                return PadRuntime {
                    shared: Arc::new(PadShared {
                        inputs,
                        status,
                        stop,
                    }),
                    join: Some(handle),
                };
            }
            Err(error) => {
                tracing::warn!("ViGEmBus bridge unavailable: {error}");
                tracing::warn!(
                    "Starting in simulation mode. Install ViGEmBus from https://vigem.org and restart to control real games."
                );
                if let Ok(mut status) = status.write() {
                    status.error = Some(error);
                }
            }
        }
    }

    if force_simulation {
        tracing::info!("running in simulation mode (--no-vigem)");
    } else if !cfg!(windows) {
        tracing::info!("running in simulation mode (ViGEmBus is Windows-only)");
    }

    let handle = {
        let stop = stop.clone();
        thread::Builder::new()
            .name("duopad-sim".into())
            .spawn(move || {
                while !stop.load(Ordering::Relaxed) {
                    thread::sleep(Duration::from_millis(250));
                }
            })
            .expect("spawn simulation thread")
    };

    PadRuntime {
        shared: Arc::new(PadShared {
            inputs,
            status,
            stop,
        }),
        join: Some(handle),
    }
}

#[cfg(windows)]
fn start_vigem(
    inputs: Arc<Mutex<[PadInput; 2]>>,
    status: Arc<RwLock<PadStatus>>,
    stop: Arc<AtomicBool>,
    events: broadcast::Sender<ServerMessage>,
) -> Result<JoinHandle<()>, String> {
    use vigem_rust::{Client, X360Notification, Xbox360};

    let client = Client::connect().map_err(|error| format!("{error}"))?;

    let pad1 = client
        .new_x360_target()
        .plug()
        .map_err(|error| format!("could not create player 1 pad: {error}"))?
        .wait_for_ready_timeout(Duration::from_secs(3))
        .map_err(|error| format!("player 1 pad did not become ready: {error}"))?;
    let pad2 = client
        .new_x360_target()
        .plug()
        .map_err(|error| format!("could not create player 2 pad: {error}"))?
        .wait_for_ready_timeout(Duration::from_secs(3))
        .map_err(|error| format!("player 2 pad did not become ready: {error}"))?;

    let notes1: vigem_rust::NotificationReceiver<X360Notification> =
        pad1.register_notification()
            .map_err(|error| format!("could not listen for player 1 rumble: {error}"))?;
    let notes2 = pad2
        .register_notification()
        .map_err(|error| format!("could not listen for player 2 rumble: {error}"))?;
    spawn_rumble_reader(notes1, 1, events.clone());
    spawn_rumble_reader(notes2, 2, events);

    let thread_status = status.clone();
    let handle = thread::Builder::new()
        .name("duopad-pads".into())
        .spawn(move || {
            // Keep the bus client alive for the whole lifetime of both pads.
            let _client = client;
            let pads: [vigem_rust::TargetHandle<Xbox360>; 2] = [pad1, pad2];
            let mut errors: u64 = 0;
            let mut last_publish = Instant::now();
            let mut last_warn = Instant::now() - Duration::from_secs(10);

            while !stop.load(Ordering::Relaxed) {
                let snapshot = *inputs.lock().unwrap();
                for (index, pad) in pads.iter().enumerate() {
                    let report = to_report(snapshot[index]);
                    if let Err(error) = pad.update(&report)
                        && !is_report_dropped(&error)
                    {
                        errors += 1;
                        if last_warn.elapsed() >= Duration::from_secs(5) {
                            tracing::warn!("controller {index} update failed: {error}");
                            last_warn = Instant::now();
                        }
                    }
                }

                if last_publish.elapsed() >= Duration::from_secs(1) {
                    if let Ok(mut status) = thread_status.write() {
                        status.update_errors = errors;
                    }
                    last_publish = Instant::now();
                }

                thread::sleep(PAD_TICK);
            }

            for pad in &pads {
                let _ = pad.unplug();
            }
            if let Ok(mut status) = thread_status.write() {
                status.connected = false;
            }
            tracing::info!("virtual controllers unplugged");
        })
        .map_err(|error| format!("could not start controller thread: {error}"))?;

    if let Ok(mut status) = status.write() {
        status.mode = "vigem";
        status.driver = "ViGEmBus · Xbox 360".into();
        status.connected = true;
        status.error = None;
    }

    Ok(handle)
}

#[cfg(windows)]
fn is_report_dropped(error: &vigem_rust::ClientError) -> bool {
    matches!(
        error,
        vigem_rust::ClientError::Bus(vigem_rust::BusError::TargetNotReady { .. })
    )
}

#[cfg(windows)]
fn spawn_rumble_reader(
    receiver: vigem_rust::NotificationReceiver<vigem_rust::X360Notification>,
    slot: u8,
    events: broadcast::Sender<ServerMessage>,
) {
    let _ = thread::Builder::new()
        .name(format!("duopad-rumble-{slot}"))
        .spawn(move || {
            let mut last = (0u8, 0u8, 0u8);
            let mut last_sent = Instant::now() - Duration::from_secs(1);
            while let Ok(note) = receiver.recv() {
                let current = (note.small_motor, note.large_motor, note.led_number);
                let active = current.0 > 0 || current.1 > 0;
                if current != last || (active && last_sent.elapsed() >= Duration::from_millis(80)) {
                    last = current;
                    last_sent = Instant::now();
                    let _ = events.send(ServerMessage::Rumble {
                        slot,
                        weak: current.0,
                        strong: current.1,
                        led: current.2,
                    });
                }
            }
        });
}

/// Map the browser input onto an Xbox 360 report.
#[cfg(windows)]
fn to_report(input: PadInput) -> vigem_rust::X360Report {
    use vigem_rust::{X360Button, X360Report};

    let mut buttons = X360Button::empty();
    let map = [
        (BTN_A, X360Button::A),
        (BTN_B, X360Button::B),
        (BTN_X, X360Button::X),
        (BTN_Y, X360Button::Y),
        (BTN_LB, X360Button::LEFT_SHOULDER),
        (BTN_RB, X360Button::RIGHT_SHOULDER),
        (BTN_BACK, X360Button::BACK),
        (BTN_START, X360Button::START),
        (BTN_GUIDE, X360Button::GUIDE),
        (BTN_L3, X360Button::LEFT_THUMB),
        (BTN_R3, X360Button::RIGHT_THUMB),
        (BTN_DPAD_UP, X360Button::DPAD_UP),
        (BTN_DPAD_DOWN, X360Button::DPAD_DOWN),
        (BTN_DPAD_LEFT, X360Button::DPAD_LEFT),
        (BTN_DPAD_RIGHT, X360Button::DPAD_RIGHT),
    ];

    for (bit, button) in map {
        if input.b & bit != 0 {
            buttons |= button;
        }
    }

    let (lx, ly) = deadzone(input.lx, input.ly);
    let (rx, ry) = deadzone(input.rx, input.ry);

    X360Report {
        buttons,
        left_trigger: trigger_byte(input.lt),
        right_trigger: trigger_byte(input.rt),
        thumb_lx: axis_i16(lx),
        thumb_ly: axis_i16(ly),
        thumb_rx: axis_i16(rx),
        thumb_ry: axis_i16(ry),
    }
}

#[cfg(windows)]
fn axis_i16(value: f32) -> i16 {
    if value >= 0.0 {
        (value * 32767.0).round().clamp(-32768.0, 32767.0) as i16
    } else {
        (value * 32768.0).round().clamp(-32768.0, 32767.0) as i16
    }
}

#[cfg(windows)]
fn trigger_byte(value: f32) -> u8 {
    (value * 255.0).round().clamp(0.0, 255.0) as u8
}

/// Small radial deadzone so worn phones do not drift in-game.
#[cfg(windows)]
fn deadzone(x: f32, y: f32) -> (f32, f32) {
    let magnitude = (x * x + y * y).sqrt();
    if magnitude <= SERVER_STICK_DEADZONE {
        return (0.0, 0.0);
    }
    let scaled =
        ((magnitude - SERVER_STICK_DEADZONE) / (1.0 - SERVER_STICK_DEADZONE)).min(1.0) / magnitude;
    (x * scaled, y * scaled)
}

#[cfg(all(test, windows))]
mod tests {
    use super::*;

    #[test]
    fn maps_buttons_and_axes() {
        let input = PadInput {
            lx: 1.0,
            ly: -1.0,
            lt: 1.0,
            b: BTN_A | BTN_Y | BTN_DPAD_LEFT | BTN_START,
            ..Default::default()
        };
        let report = to_report(input);

        assert!(report.buttons.contains(vigem_rust::X360Button::A));
        assert!(report.buttons.contains(vigem_rust::X360Button::Y));
        assert!(report.buttons.contains(vigem_rust::X360Button::DPAD_LEFT));
        assert!(report.buttons.contains(vigem_rust::X360Button::START));
        assert!(!report.buttons.contains(vigem_rust::X360Button::B));
        // A diagonal is normalized to unit length, so each axis is ~0.707.
        assert!((report.thumb_lx - 23170).abs() <= 1);
        assert!((report.thumb_ly + 23170).abs() <= 1);
        assert_eq!(report.left_trigger, 255);
        assert_eq!(report.right_trigger, 0);
    }

    #[test]
    fn deadzone_centers_and_preserves_full_scale() {
        assert_eq!(deadzone(0.01, -0.01), (0.0, 0.0));
        let (x, y) = deadzone(1.0, 0.0);
        assert!((x - 1.0).abs() < 0.0001);
        assert_eq!(y, 0.0);
    }
}
