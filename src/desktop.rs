//! Native desktop shell for the PC dashboard.
//!
//! The Axum server runs on a background thread while tao owns the main thread
//! (required for Windows windowing). A window that owns its server stops it on
//! close; a window attached to an existing bridge leaves that bridge running.

use std::net::TcpListener;
use std::time::Duration;

use tao::dpi::{LogicalPosition, LogicalSize};
use tao::event::{Event, WindowEvent};
use tao::event_loop::{ControlFlow, EventLoop};
use tao::platform::windows::IconExtWindows;
use tao::window::{Icon, WindowBuilder};
use wry::WebViewBuilder;

use crate::Args;

type ServerControl = (
    tokio::sync::oneshot::Sender<()>,
    std::sync::mpsc::Receiver<bool>,
);

pub fn run(args: Args, listener: TcpListener) -> anyhow::Result<()> {
    let url = format!("http://localhost:{}/", args.port);
    let (shutdown_tx, shutdown_rx) = tokio::sync::oneshot::channel();
    let (done_tx, done_rx) = std::sync::mpsc::channel();

    let _server = std::thread::Builder::new()
        .name("duopad-server".into())
        .spawn(move || {
            let result = crate::run_server(args, listener, Some(shutdown_rx), false);
            if let Err(error) = &result {
                tracing::error!("server stopped: {error:#}");
            }
            let _ = done_tx.send(result.is_ok());
        })?;

    run_window(url, Some((shutdown_tx, done_rx)))
}

/// Show the native dashboard for a bridge that is already running. Closing
/// this window only closes the dashboard; it leaves the background bridge up.
pub fn open_existing(url: String) -> anyhow::Result<()> {
    run_window(url, None)
}

fn run_window(url: String, server: Option<ServerControl>) -> anyhow::Result<()> {
    let event_loop = EventLoop::new();
    let icon = Icon::from_resource(1, None).ok();
    let mut builder = WindowBuilder::new()
        .with_title("DuoPad")
        .with_inner_size(LogicalSize::new(1180.0, 760.0))
        .with_min_inner_size(LogicalSize::new(760.0, 520.0))
        .with_window_icon(icon)
        .with_visible(false);

    if let Some(monitor) = event_loop.primary_monitor() {
        let scale = monitor.scale_factor();
        let origin = monitor.position().to_logical::<f64>(scale);
        let screen = monitor.size().to_logical::<f64>(scale);
        let x = origin.x + ((screen.width - 1180.0) / 2.0).max(0.0);
        let y = origin.y + ((screen.height - 760.0) / 2.0).max(0.0);
        builder = builder.with_position(LogicalPosition::new(x, y));
    }

    let window = builder.build(&event_loop)?;

    let webview = WebViewBuilder::new()
        .with_url(&url)
        .with_background_color((5, 10, 18, 255))
        .with_devtools(cfg!(debug_assertions))
        .with_new_window_req_handler(|url, _features| {
            // Links such as "Controller" should not spawn an unmanaged second
            // WebView window; hand them to the normal browser instead.
            crate::open_browser(&url);
            wry::NewWindowResponse::Deny
        })
        .build(&window)?;

    window.set_visible(true);
    // A launcher may pass a hidden show-state through to the first window;
    // make sure DuoPad still appears restored.
    window.set_minimized(false);
    window.set_focus();

    let mut webview = Some(webview);
    let (mut shutdown_tx, mut done_rx) = match server {
        Some((tx, rx)) => (Some(tx), Some(rx)),
        None => (None, None),
    };
    let startup_deadline = std::time::Instant::now() + Duration::from_millis(1500);
    let mut startup_done = false;

    event_loop.run(move |event, _, control_flow| {
        *control_flow = ControlFlow::Wait;

        // The first ShowWindow call in a process can inherit the launcher's
        // STARTUPINFO show state (for example "minimized"). Check briefly after
        // the loop starts so a launcher can never leave DuoPad minimized.
        if !startup_done {
            if window.is_minimized() {
                window.set_minimized(false);
                window.set_focus();
            }
            if std::time::Instant::now() >= startup_deadline {
                startup_done = true;
            } else {
                *control_flow =
                    ControlFlow::WaitUntil(std::time::Instant::now() + Duration::from_millis(100));
            }
        }

        if let Event::WindowEvent {
            event: WindowEvent::CloseRequested,
            ..
        } = event
        {
            // Dropping the webview closes its dashboard WebSocket. If this
            // window owns the server, also stop it and unplug the virtual pads.
            drop(webview.take());
            if let Some(tx) = shutdown_tx.take() {
                let _ = tx.send(());
            }
            if let Some(rx) = done_rx.take() {
                let _ = rx.recv_timeout(Duration::from_secs(3));
            }
            *control_flow = ControlFlow::Exit;
        }
    });
}
