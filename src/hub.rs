//! Seat assignment, latest controller state, and fan-out to browser sockets.

use std::sync::atomic::{AtomicU64, AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};

use tokio::sync::broadcast;

use crate::protocol::{PadInput, SeatView, ServerMessage};

#[derive(Clone, Copy)]
struct Seat {
    client_id: u64,
}

pub enum JoinOutcome {
    Joined,
    Taken { old_client_id: u64 },
    InvalidSlot,
}

pub struct Hub {
    seats: Mutex<[Option<Seat>; 2]>,
    inputs: Arc<Mutex<[PadInput; 2]>>,
    events: broadcast::Sender<ServerMessage>,
    clients: AtomicUsize,
    next_client_id: AtomicU64,
}

impl Hub {
    pub fn new(
        inputs: Arc<Mutex<[PadInput; 2]>>,
        events: broadcast::Sender<ServerMessage>,
    ) -> Self {
        Self {
            seats: Mutex::new([None, None]),
            inputs,
            events,
            clients: AtomicUsize::new(0),
            next_client_id: AtomicU64::new(1),
        }
    }

    pub fn new_client_id(&self) -> u64 {
        self.next_client_id.fetch_add(1, Ordering::Relaxed)
    }

    pub fn subscribe(&self) -> broadcast::Receiver<ServerMessage> {
        self.events.subscribe()
    }

    pub fn client_connected(&self) -> usize {
        self.clients.fetch_add(1, Ordering::Relaxed) + 1
    }

    pub fn client_disconnected(&self) -> usize {
        self.clients
            .try_update(Ordering::Relaxed, Ordering::Relaxed, |count| {
                Some(count.saturating_sub(1))
            })
            .unwrap_or(0)
            .saturating_sub(1)
    }

    pub fn client_count(&self) -> usize {
        self.clients.load(Ordering::Relaxed)
    }

    pub fn seats(&self) -> [SeatView; 2] {
        let seats = self.seats.lock().unwrap();
        [
            SeatView {
                slot: 1,
                connected: seats[0].is_some(),
            },
            SeatView {
                slot: 2,
                connected: seats[1].is_some(),
            },
        ]
    }

    pub fn join(&self, client_id: u64, slot: u8, force: bool) -> JoinOutcome {
        if !(1..=2).contains(&slot) {
            return JoinOutcome::InvalidSlot;
        }
        let index = (slot - 1) as usize;

        let replaced = {
            let mut seats = self.seats.lock().unwrap();
            let existing = seats[index];
            if let Some(old) = existing {
                if !force {
                    return JoinOutcome::Taken {
                        old_client_id: old.client_id,
                    };
                }
                seats[index] = Some(Seat { client_id });
                Some(old.client_id)
            } else {
                seats[index] = Some(Seat { client_id });
                None
            }
        };

        self.set_input(index, PadInput::default());
        if let Some(old_client_id) = replaced {
            let _ = self.events.send(ServerMessage::Kicked {
                slot,
                client_id: old_client_id,
            });
        }
        self.broadcast_lobby();
        JoinOutcome::Joined
    }

    pub fn leave_slot(&self, client_id: u64, slot: u8) -> bool {
        if !(1..=2).contains(&slot) {
            return false;
        }
        let index = (slot - 1) as usize;
        let removed = {
            let mut seats = self.seats.lock().unwrap();
            if seats[index].is_some_and(|seat| seat.client_id == client_id) {
                seats[index] = None;
                true
            } else {
                false
            }
        };
        if removed {
            self.set_input(index, PadInput::default());
            self.broadcast_lobby();
        }
        removed
    }

    /// Release any seat owned by a disconnecting socket.
    pub fn leave_all(&self, client_id: u64) -> Option<u8> {
        let released = {
            let mut seats = self.seats.lock().unwrap();
            let mut released = None;
            for (index, seat) in seats.iter_mut().enumerate() {
                if seat.is_some_and(|seat| seat.client_id == client_id) {
                    *seat = None;
                    released = Some((index + 1) as u8);
                }
            }
            released
        };
        if let Some(slot) = released {
            self.set_input((slot - 1) as usize, PadInput::default());
            self.broadcast_lobby();
        }
        released
    }

    pub fn seat_for_client(&self, client_id: u64) -> Option<u8> {
        let seats = self.seats.lock().unwrap();
        seats
            .iter()
            .position(|seat| seat.is_some_and(|seat| seat.client_id == client_id))
            .map(|index| (index + 1) as u8)
    }

    pub fn update_input(&self, client_id: u64, slot: u8, input: PadInput) -> bool {
        if !(1..=2).contains(&slot) {
            return false;
        }
        let index = (slot - 1) as usize;
        let owned = {
            let seats = self.seats.lock().unwrap();
            seats[index].is_some_and(|seat| seat.client_id == client_id)
        };
        if !owned {
            return false;
        }
        self.set_input(index, input.sanitized());
        true
    }

    fn set_input(&self, index: usize, input: PadInput) {
        if let Ok(mut inputs) = self.inputs.lock() {
            inputs[index] = input;
        }
    }

    pub fn inputs(&self) -> [PadInput; 2] {
        *self.inputs.lock().unwrap()
    }

    pub fn broadcast_lobby(&self) {
        let _ = self.events.send(ServerMessage::Lobby {
            seats: self.seats(),
        });
    }

    pub fn broadcast(&self, message: ServerMessage) {
        let _ = self.events.send(message);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn hub() -> (Hub, Arc<Mutex<[PadInput; 2]>>) {
        let inputs = Arc::new(Mutex::new([PadInput::default(); 2]));
        let (tx, _rx) = broadcast::channel(32);
        (Hub::new(inputs.clone(), tx), inputs)
    }

    #[test]
    fn seats_are_exclusive_unless_forced() {
        let (hub, _) = hub();
        assert!(matches!(hub.join(10, 1, false), JoinOutcome::Joined));
        assert!(matches!(
            hub.join(11, 1, false),
            JoinOutcome::Taken { old_client_id: 10 }
        ));
        // A forced join succeeds in reclaiming the seat and kicks the previous
        // owner through the event stream.
        assert!(matches!(hub.join(11, 1, true), JoinOutcome::Joined));
        assert!(hub.seats()[0].connected);
        assert_eq!(hub.seat_for_client(11), Some(1));
        assert_eq!(hub.seat_for_client(10), None);
    }

    #[test]
    fn only_the_owner_can_send_input() {
        let (hub, inputs) = hub();
        hub.join(10, 2, false);
        let pad = PadInput {
            b: 1,
            ..Default::default()
        };
        assert!(!hub.update_input(99, 2, pad));
        assert_eq!(inputs.lock().unwrap()[1], PadInput::default());
        assert!(hub.update_input(10, 2, pad));
        assert_eq!(inputs.lock().unwrap()[1].b, 1);
    }

    #[test]
    fn leaving_clears_input() {
        let (hub, inputs) = hub();
        hub.join(10, 1, false);
        let pad = PadInput {
            lt: 1.0,
            ..Default::default()
        };
        assert!(hub.update_input(10, 1, pad));
        assert_eq!(hub.leave_all(10), Some(1));
        assert_eq!(inputs.lock().unwrap()[0], PadInput::default());
        assert!(!hub.seats()[0].connected);
    }
}
