//! Wire format shared by the browser clients and the Rust bridge.

use serde::{Deserialize, Serialize};

// Button bits. Keep in sync with web/js/play.js.
pub const BTN_A: u32 = 1 << 0;
pub const BTN_B: u32 = 1 << 1;
pub const BTN_X: u32 = 1 << 2;
pub const BTN_Y: u32 = 1 << 3;
pub const BTN_LB: u32 = 1 << 4;
pub const BTN_RB: u32 = 1 << 5;
pub const BTN_BACK: u32 = 1 << 6;
pub const BTN_START: u32 = 1 << 7;
pub const BTN_GUIDE: u32 = 1 << 8;
pub const BTN_L3: u32 = 1 << 9;
pub const BTN_R3: u32 = 1 << 10;
pub const BTN_DPAD_UP: u32 = 1 << 11;
pub const BTN_DPAD_DOWN: u32 = 1 << 12;
pub const BTN_DPAD_LEFT: u32 = 1 << 13;
pub const BTN_DPAD_RIGHT: u32 = 1 << 14;

/// One controller state. Sticks are -1.0..=1.0 (up is positive), triggers
/// are 0.0..=1.0, buttons are a bitmask.
#[derive(Clone, Copy, Debug, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct PadInput {
    pub lx: f32,
    pub ly: f32,
    pub rx: f32,
    pub ry: f32,
    pub lt: f32,
    pub rt: f32,
    pub b: u32,
}

impl PadInput {
    pub fn sanitized(mut self) -> Self {
        self.lx = clean_axis(self.lx);
        self.ly = clean_axis(self.ly);
        self.rx = clean_axis(self.rx);
        self.ry = clean_axis(self.ry);
        self.lt = clean_trigger(self.lt);
        self.rt = clean_trigger(self.rt);
        // Drop unknown bits so a hostile client cannot set reserved bits.
        self.b &= 0x7fff;
        self
    }

    pub fn is_neutral(&self) -> bool {
        self.lx == 0.0
            && self.ly == 0.0
            && self.rx == 0.0
            && self.ry == 0.0
            && self.lt == 0.0
            && self.rt == 0.0
            && self.b == 0
    }
}

fn clean_axis(value: f32) -> f32 {
    if value.is_finite() {
        value.clamp(-1.0, 1.0)
    } else {
        0.0
    }
}

fn clean_trigger(value: f32) -> f32 {
    if value.is_finite() {
        value.clamp(0.0, 1.0)
    } else {
        0.0
    }
}

/// Seat occupancy sent to the UI.
#[derive(Clone, Debug, Serialize, PartialEq)]
pub struct SeatView {
    pub slot: u8,
    pub connected: bool,
}

/// Messages from the Rust server to a browser.
#[derive(Clone, Debug, Serialize)]
#[serde(tag = "type", rename_all = "snake_case")]
pub enum ServerMessage {
    Welcome {
        client_id: u64,
        seats: [SeatView; 2],
    },
    Lobby {
        seats: [SeatView; 2],
    },
    Joined {
        slot: u8,
    },
    Rejected {
        slot: u8,
        reason: String,
        seats: [SeatView; 2],
    },
    Left,
    Kicked {
        slot: u8,
        client_id: u64,
    },
    /// Low-rate input mirror used by the PC dashboard. Phones ignore it.
    Telemetry {
        pads: [PadInput; 2],
    },
    Rumble {
        slot: u8,
        weak: u8,
        strong: u8,
        led: u8,
    },
    Pong {
        id: u64,
        client_ms: f64,
        server_ms: u64,
    },
}

/// Messages from a browser to the Rust server.
#[derive(Clone, Debug, Deserialize)]
#[serde(tag = "type", rename_all = "snake_case")]
pub enum ClientMessage {
    Join {
        slot: u8,
        #[serde(default)]
        force: bool,
    },
    Leave,
    Input {
        #[serde(flatten)]
        pad: PadInput,
    },
    Ping {
        id: u64,
        #[serde(default)]
        t: f64,
    },
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn sanitize_clamps_and_drops_unknown_bits() {
        let input = PadInput {
            lx: f32::NAN,
            ly: 4.0,
            rx: -9.0,
            lt: 2.0,
            b: 0xffff_ffff,
            ..Default::default()
        }
        .sanitized();

        assert_eq!(input.lx, 0.0);
        assert_eq!(input.ly, 1.0);
        assert_eq!(input.rx, -1.0);
        assert_eq!(input.lt, 1.0);
        assert_eq!(input.b, 0x7fff);
    }

    #[test]
    fn parses_input_message() {
        let value = serde_json::json!({
            "type": "input",
            "lx": 0.5,
            "ly": -0.5,
            "b": 3
        });
        let message: ClientMessage = serde_json::from_value(value).unwrap();
        match message {
            ClientMessage::Input { pad } => {
                assert_eq!(pad.lx, 0.5);
                assert_eq!(pad.ly, -0.5);
                assert_eq!(pad.b, 3);
            }
            _ => panic!("expected input"),
        }
    }
}
