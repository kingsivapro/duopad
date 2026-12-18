//! WebSocket endpoint: one socket per phone (or dashboard), with a simple
//! JSON protocol so it is easy to inspect in DevTools.

use std::sync::Arc;
use std::time::{SystemTime, UNIX_EPOCH};

use axum::extract::State;
use axum::extract::ws::{Message, WebSocket, WebSocketUpgrade};
use axum::response::IntoResponse;
use tokio::sync::broadcast::error::RecvError;

use crate::AppState;
use crate::hub::JoinOutcome;
use crate::protocol::{ClientMessage, ServerMessage};

pub async fn handler(
    ws: WebSocketUpgrade,
    State(state): State<Arc<AppState>>,
) -> impl IntoResponse {
    ws.max_message_size(16 * 1024)
        .on_upgrade(move |socket| handle_socket(socket, state))
}

async fn handle_socket(mut socket: WebSocket, state: Arc<AppState>) {
    let client_id = state.hub.new_client_id();
    let clients = state.hub.client_connected();
    tracing::debug!(client_id, clients, "websocket connected");

    let mut events = state.hub.subscribe();

    let welcome = ServerMessage::Welcome {
        client_id,
        seats: state.hub.seats(),
    };
    if send_json(&mut socket, &welcome).await.is_err() {
        state.hub.client_disconnected();
        return;
    }
    let lobby = ServerMessage::Lobby {
        seats: state.hub.seats(),
    };
    if send_json(&mut socket, &lobby).await.is_err() {
        state.hub.client_disconnected();
        return;
    }

    loop {
        tokio::select! {
            incoming = socket.recv() => {
                match incoming {
                    Some(Ok(Message::Text(text))) => {
                        match serde_json::from_str::<ClientMessage>(text.as_str()) {
                            Ok(message) => {
                                if !handle_client_message(
                                    &mut socket,
                                    &state,
                                    client_id,
                                    message,
                                )
                                .await
                                {
                                    break;
                                }
                            }
                            Err(error) => {
                                tracing::trace!(client_id, %error, "ignoring malformed message");
                            }
                        }
                    }
                    Some(Ok(Message::Ping(payload))) => {
                        if socket.send(Message::Pong(payload)).await.is_err() {
                            break;
                        }
                    }
                    Some(Ok(Message::Close(_))) | None => break,
                    Some(Ok(_)) => {}
                    Some(Err(error)) => {
                        tracing::debug!(client_id, %error, "websocket read error");
                        break;
                    }
                }
            }
            event = events.recv() => {
                match event {
                    Ok(message) => {
                        if send_json(&mut socket, &message).await.is_err() {
                            break;
                        }
                    }
                    Err(RecvError::Lagged(skipped)) => {
                        tracing::debug!(client_id, skipped, "websocket lagged");
                    }
                    Err(RecvError::Closed) => break,
                }
            }
        }
    }

    state.hub.leave_all(client_id);
    let clients = state.hub.client_disconnected();
    tracing::debug!(client_id, clients, "websocket disconnected");
}

/// Returns false when the socket should be closed.
async fn handle_client_message(
    socket: &mut WebSocket,
    state: &Arc<AppState>,
    client_id: u64,
    message: ClientMessage,
) -> bool {
    match message {
        ClientMessage::Join { slot, force } => match state.hub.join(client_id, slot, force) {
            JoinOutcome::Joined => {
                tracing::info!(client_id, slot, force, "player joined");
                send_json(socket, &ServerMessage::Joined { slot })
                    .await
                    .is_ok()
            }
            JoinOutcome::Taken { old_client_id } => {
                tracing::info!(client_id, slot, old_client_id, "seat rejected (occupied)");
                send_json(
                    socket,
                    &ServerMessage::Rejected {
                        slot,
                        reason: "seat_taken".into(),
                        seats: state.hub.seats(),
                    },
                )
                .await
                .is_ok()
            }
            JoinOutcome::InvalidSlot => send_json(
                socket,
                &ServerMessage::Rejected {
                    slot,
                    reason: "invalid_slot".into(),
                    seats: state.hub.seats(),
                },
            )
            .await
            .is_ok(),
        },
        ClientMessage::Leave => {
            state.hub.leave_all(client_id);
            send_json(socket, &ServerMessage::Left).await.is_ok()
        }
        ClientMessage::Input { pad } => {
            if let Some(slot) = state.hub.seat_for_client(client_id) {
                state.hub.update_input(client_id, slot, pad);
            }
            true
        }
        ClientMessage::Ping { id, t } => {
            let server_ms = SystemTime::now()
                .duration_since(UNIX_EPOCH)
                .map(|duration| duration.as_millis() as u64)
                .unwrap_or(0);
            send_json(
                socket,
                &ServerMessage::Pong {
                    id,
                    client_ms: t,
                    server_ms,
                },
            )
            .await
            .is_ok()
        }
    }
}

async fn send_json(socket: &mut WebSocket, message: &ServerMessage) -> Result<(), ()> {
    let text = serde_json::to_string(message).map_err(|_| ())?;
    socket
        .send(Message::Text(text.into()))
        .await
        .map_err(|_| ())
}
