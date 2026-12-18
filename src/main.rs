#![cfg_attr(
    all(windows, not(debug_assertions), not(test)),
    windows_subsystem = "windows"
)]

mod hub;
mod pads;
mod protocol;
mod ws;

#[cfg(windows)]
mod desktop;

use std::future::IntoFuture;
use std::net::{IpAddr, SocketAddr};
use std::sync::{Arc, RwLock};
use std::time::{Duration, Instant};

use axum::body::Body;
use axum::extract::State;
use axum::http::{StatusCode, Uri, header};
use axum::response::{IntoResponse, Response};
use axum::routing::{get, post};
use axum::serve::ListenerExt;
use axum::{Json, Router};
use clap::Parser;
use rust_embed::RustEmbed;
use serde::Serialize;
use tokio::sync::broadcast;
use tracing_subscriber::EnvFilter;

use crate::hub::Hub;
use crate::pads::PadStatus;
use crate::protocol::{SeatView, ServerMessage};

const VERSION: &str = env!("CARGO_PKG_VERSION");

#[derive(RustEmbed)]
#[folder = "web/"]
struct Assets;

#[derive(RustEmbed)]
#[folder = "apk/"]
struct ApkAssets;

#[derive(Parser, Debug, Clone)]
#[command(
    name = "duopad",
    version,
    about = "Two-player phone gamepad bridge for Windows"
)]
struct Args {
    /// TCP port for the dashboard and phones.
    #[arg(short, long, default_value_t = 8080)]
    port: u16,

    /// Address to bind. 0.0.0.0 exposes the bridge on your local network.
    #[arg(long, default_value = "0.0.0.0")]
    bind: IpAddr,

    /// Override the LAN host/IP shown in the QR code (auto-detected by default).
    #[arg(long)]
    host: Option<String>,

    /// Run without ViGEmBus. Inputs are visible in the dashboard but no gamepad is created.
    #[arg(long)]
    no_vigem: bool,

    /// Open the dashboard in your default browser instead of the desktop window.
    #[arg(long)]
    browser: bool,

    /// Do not open the dashboard window or browser.
    #[arg(long)]
    no_open: bool,
}

pub struct AppState {
    pub hub: Arc<Hub>,
    pub pad_status: Arc<RwLock<PadStatus>>,
    url_base: String,
    host: String,
    port: u16,
    started: Instant,
}

fn main() {
    let args = Args::parse();
    init_tracing();
    let desktop_mode = cfg!(windows) && !args.no_open && !args.browser;

    if let Err(error) = run(args, desktop_mode) {
        tracing::error!("{error:#}");
        eprintln!("{error:#}");
        #[cfg(windows)]
        if desktop_mode || !cfg!(debug_assertions) {
            show_error_dialog(&format!("DuoPad could not start:\n\n{error:#}"));
        }
        std::process::exit(1);
    }
}

fn init_tracing() {
    let builder = tracing_subscriber::fmt()
        .with_env_filter(
            EnvFilter::try_from_default_env().unwrap_or_else(|_| EnvFilter::new("duopad=info")),
        )
        .with_target(false)
        .compact();

    // Release builds are GUI-subsystem binaries, so stdout is not visible.
    // Keep a small log next to the app data instead.
    #[cfg(windows)]
    if !cfg!(debug_assertions)
        && let Some(file) = open_log_file()
    {
        builder.with_ansi(false).with_writer(file).init();
        return;
    }

    builder.init();
}

#[cfg(windows)]
fn open_log_file() -> Option<std::fs::File> {
    use std::path::PathBuf;

    let base = std::env::var_os("LOCALAPPDATA")
        .map(PathBuf::from)
        .unwrap_or_else(std::env::temp_dir);
    let dir = base.join("DuoPad");
    std::fs::create_dir_all(&dir).ok()?;
    let path = dir.join("duopad.log");

    if std::fs::metadata(&path).is_ok_and(|meta| meta.len() > 2_000_000) {
        let _ = std::fs::remove_file(&path);
    }

    std::fs::OpenOptions::new()
        .create(true)
        .append(true)
        .open(path)
        .ok()
}

fn run(args: Args, desktop_mode: bool) -> anyhow::Result<()> {
    // Double-clicking DuoPad while its background bridge is already running
    // should open the dashboard, not start a second server and show a port error.
    if existing_bridge_on_port(args.port) {
        let url = format!("http://localhost:{}/", args.port);
        tracing::info!("DuoPad is already running; opening the existing dashboard");
        if args.no_open {
            return Ok(());
        }
        #[cfg(windows)]
        if desktop_mode {
            return desktop::open_existing(url);
        }
        open_browser(&url);
        return Ok(());
    }

    let listener = bind_listener(&args)?;

    #[cfg(windows)]
    {
        // DuoPad now runs elevated (requireAdministrator manifest), so we can
        // add the firewall rule automatically at startup. Phones on the same
        // hotspot can then connect without any manual firewall configuration.
        ensure_firewall_rule();
    }

    if desktop_mode {
        #[cfg(windows)]
        return desktop::run(args, listener);
        #[cfg(not(windows))]
        unreachable!("desktop mode requires Windows");
    }

    let open_dashboard = !args.no_open && !args.browser;
    run_server(args, listener, None, open_dashboard)
}

/// Add an inbound Windows Firewall rule for TCP 8080 (private profile).
/// Runs at startup so phones can connect immediately.
#[cfg(windows)]
fn ensure_firewall_rule() {
    // Skip if the rule already exists.
    let check = std::process::Command::new("netsh")
        .args([
            "advfirewall", "firewall", "show", "rule", "name=DuoPad",
        ])
        .output();
    if let Ok(output) = &check
        && output.status.success()
    {
        let stdout = String::from_utf8_lossy(&output.stdout);
        if stdout.contains("DuoPad") {
            return; // rule already present
        }
    }

    let output = std::process::Command::new("netsh")
        .args([
            "advfirewall",
            "firewall",
            "add",
            "rule",
            "name=DuoPad",
            "dir=in",
            "action=allow",
            "protocol=TCP",
            "localport=8080",
            "profile=private",
        ])
        .output();

    match output {
        Ok(output) if output.status.success() => {
            tracing::info!("Firewall rule added: TCP 8080 inbound (private)");
        }
        Ok(output) => {
            let stderr = String::from_utf8_lossy(&output.stderr);
            tracing::warn!("Could not add firewall rule: {stderr}");
        }
        Err(error) => {
            tracing::warn!("Could not run netsh: {error}");
        }
    }
}

#[cfg(not(windows))]
fn ensure_firewall_rule() {
    // Firewall auto-config is Windows-only.
}

/// Check whether this port already serves a DuoPad bridge. Only a valid
/// DuoPad status response is reused; unrelated apps still get a port error.
fn existing_bridge_on_port(port: u16) -> bool {
    use std::io::{Read, Write};
    use std::net::{Ipv4Addr, Shutdown, TcpStream};

    let addr = SocketAddr::new(IpAddr::V4(Ipv4Addr::LOCALHOST), port);
    for attempt in 1..=3 {
        let Ok(mut stream) = TcpStream::connect_timeout(&addr, Duration::from_millis(300)) else {
            if attempt == 3 {
                return false;
            }
            let _ = std::thread::sleep(Duration::from_millis(150));
            continue;
        };
        let _ = stream.set_read_timeout(Some(Duration::from_millis(600)));
        let _ = stream.set_write_timeout(Some(Duration::from_millis(300)));
        let request = format!(
            "GET /api/status HTTP/1.0\r\nHost: localhost:{port}\r\nConnection: close\r\n\r\n"
        );
        if stream.write_all(request.as_bytes()).is_err() {
            if attempt == 3 {
                return false;
            }
            let _ = std::thread::sleep(Duration::from_millis(150));
            continue;
        }
        let _ = stream.shutdown(Shutdown::Write);

        let mut response = String::new();
        if stream.take(16 * 1024).read_to_string(&mut response).is_err() {
            if attempt == 3 {
                return false;
            }
            let _ = std::thread::sleep(Duration::from_millis(150));
            continue;
        }
        if is_duopad_status_response(&response) {
            return true;
        }
        if attempt == 3 {
            return false;
        }
        let _ = std::thread::sleep(Duration::from_millis(150));
    }
    false
}

fn is_duopad_status_response(response: &str) -> bool {
    (response.starts_with("HTTP/1.1 200") || response.starts_with("HTTP/1.0 200"))
        && response.contains("\"dashboard_url\"")
        && response.contains("\"play_url\"")
        && response.contains("\"seats\"")
        && response.contains("\"pads\"")
}

fn bind_listener(args: &Args) -> anyhow::Result<std::net::TcpListener> {
    let bind_addr = SocketAddr::new(args.bind, args.port);
    let listener = std::net::TcpListener::bind(bind_addr).map_err(|error| {
        anyhow::anyhow!(
            "could not listen on {bind_addr}: {error}\nTry another port with --port 8081."
        )
    })?;
    listener.set_nonblocking(true)?;
    Ok(listener)
}

fn run_server(
    args: Args,
    listener: std::net::TcpListener,
    desktop_shutdown: Option<tokio::sync::oneshot::Receiver<()>>,
    open_dashboard: bool,
) -> anyhow::Result<()> {
    let runtime = tokio::runtime::Builder::new_multi_thread()
        .enable_all()
        .build()?;
    runtime.block_on(serve(args, listener, desktop_shutdown, open_dashboard))
}

async fn serve(
    args: Args,
    listener: std::net::TcpListener,
    desktop_shutdown: Option<tokio::sync::oneshot::Receiver<()>>,
    open_dashboard: bool,
) -> anyhow::Result<()> {
    let (host, loopback_only) = advertised_host(&args);
    let url_base = make_url(&host, args.port);
    let dashboard_url = format!("{url_base}/");
    let play_url = format!("{url_base}/play");

    let (events, _) = broadcast::channel::<ServerMessage>(256);
    let mut pads = pads::start(args.no_vigem, events.clone());
    let pad_status = pads.shared.status.clone();
    let hub = Arc::new(Hub::new(pads.shared.inputs.clone(), events));

    let state = Arc::new(AppState {
        hub: hub.clone(),
        pad_status,
        url_base: url_base.clone(),
        host: host.clone(),
        port: args.port,
        started: Instant::now(),
    });

    spawn_telemetry(hub.clone());

    let app = Router::new()
        .route("/", get(index))
        .route("/play", get(play))
        .route("/install", get(install))
        .route("/qr.svg", get(qr_svg))
        .route("/qr-install.svg", get(qr_install_svg))
        .route("/download/app.apk", get(download_apk))
        .route("/api/status", get(api_status))
        .route("/api/allow-firewall", post(api_allow_firewall))
        .route("/ws", get(ws::handler))
        .fallback(get(static_asset))
        .with_state(state.clone());

    let listener = tokio::net::TcpListener::from_std(listener).map_err(anyhow::Error::from)?;
    let listener = listener.tap_io(|stream| {
        // Small input packets are sent dozens of times per second. Nagle's
        // algorithm can otherwise batch them and add noticeable lag.
        if let Err(error) = stream.set_nodelay(true) {
            tracing::debug!(%error, "could not enable TCP_NODELAY");
        }
    });

    print_banner(
        &dashboard_url,
        &play_url,
        &host,
        args.port,
        &args,
        loopback_only,
    );

    if open_dashboard {
        let local_url = format!("http://localhost:{}/", args.port);
        tokio::spawn(async move {
            tokio::time::sleep(Duration::from_millis(450)).await;
            open_browser(&local_url);
        });
    }

    let (stop_tx, mut stop_rx) = tokio::sync::watch::channel(false);
    let server = axum::serve(listener, app)
        .with_graceful_shutdown(async move {
            let _ = stop_rx.wait_for(|stopped| *stopped).await;
        })
        .into_future();
    tokio::pin!(server);

    let shutdown = shutdown_signal(desktop_shutdown);
    tokio::pin!(shutdown);

    tokio::select! {
        result = &mut server => {
            pads.shutdown();
            return result.map_err(anyhow::Error::from);
        }
        _ = &mut shutdown => {
            tracing::info!("shutting down; unplugging virtual controllers...");
        }
    }

    let _ = stop_tx.send(true);
    if tokio::time::timeout(Duration::from_millis(1500), &mut server)
        .await
        .is_err()
    {
        tracing::warn!("browser connections did not close in time");
    }

    // Ask the pad thread to unplug the virtual controllers before exiting so
    // Windows does not keep phantom Xbox controllers around.
    pads.shutdown();
    Ok(())
}

fn advertised_host(args: &Args) -> (String, bool) {
    if let Some(host) = args
        .host
        .as_deref()
        .map(str::trim)
        .filter(|h| !h.is_empty())
    {
        return (host.to_string(), false);
    }
    if args.bind.is_loopback() {
        return ("127.0.0.1".into(), true);
    }

    let interfaces = local_ip_address::list_afinet_netifas().unwrap_or_default();
    match pick_lan_host(&interfaces, local_ip_address::local_ip().ok()) {
        Some(ip) => (format_host(ip), false),
        None => ("127.0.0.1".into(), true),
    }
}

/// Pick the address phones should use. A laptop can be on two networks at
/// once (home Wi-Fi + its own Mobile Hotspot), and the default route points at
/// the wrong one. Prefer Windows' Mobile Hotspot / ICS address when present.
/// Virtual adapters (VMware, VirtualBox, WireGuard, Hamachi, Bluetooth, etc.)
/// are skipped so the QR code / install page never advertises an address
/// phones cannot reach.
fn is_virtual_iface(name: &str) -> bool {
    let n = name.to_ascii_lowercase();
    n.contains("vmware")
        || n.contains("virtualbox")
        || n.contains("virtual ")
        || n.contains("-virtual")
        || n.contains("tunnel")
        || n.contains("wireguard")
        || n.contains("hamachi")
        || n.contains("zerotier")
        || n.contains("bluetooth")
        || n.contains("pseudo")
        || n.contains("loopback")
        || n.contains("isdn")
        || n.contains("wan ")
        || n.contains("ppp")
}

fn pick_lan_host(interfaces: &[(String, IpAddr)], default: Option<IpAddr>) -> Option<IpAddr> {
    let real: Vec<(String, IpAddr)> = interfaces
        .iter()
        .filter(|(name, _)| !is_virtual_iface(name))
        .map(|(name, ip)| (name.clone(), *ip))
        .collect();

    if let Some(ip) = real.iter().find_map(|(_, ip)| match ip {
        // Windows Internet Connection Sharing always puts the host here.
        IpAddr::V4(v4) if v4.octets() == [192, 168, 137, 1] => Some(*ip),
        _ => None,
    }) {
        return Some(ip);
    }

    if let Some(ip) = real.iter().find_map(|(name, ip)| {
        let name = name.to_ascii_lowercase();
        let is_ap = name.contains("wi-fi direct") || name.contains("local area connection*");
        match ip {
            IpAddr::V4(v4) if is_ap && !v4.is_loopback() && v4.is_private() => Some(*ip),
            _ => None,
        }
    }) {
        return Some(ip);
    }

    // Prefer the default-route IP only if it is on a real (non-virtual) adapter.
    match default {
        Some(ip) if !ip.is_loopback() && real.iter().any(|(_, i)| *i == ip) => Some(ip),
        _ => real
            .iter()
            .find_map(|(_, ip)| (!ip.is_loopback()).then_some(*ip)),
    }
}

fn format_host(ip: IpAddr) -> String {
    match ip {
        IpAddr::V6(ip) => format!("[{ip}]"),
        IpAddr::V4(ip) => ip.to_string(),
    }
}

fn make_url(host: &str, port: u16) -> String {
    if port == 80 {
        format!("http://{host}")
    } else {
        format!("http://{host}:{port}")
    }
}

fn print_banner(
    dashboard_url: &str,
    play_url: &str,
    host: &str,
    port: u16,
    args: &Args,
    loopback_only: bool,
) {
    println!();
    println!("  DUOPAD  ·  two-player phone gamepad bridge");
    println!("  ------------------------------------------------------------");
    println!("  PC dashboard : {dashboard_url}");
    println!("  Controllers  : {play_url}");
    println!("  Bind address : {}:{port}", args.bind);
    if host == "127.0.0.1" || host == "[::1]" {
        println!("  Network      : loopback only");
    } else {
        println!("  Network      : {host}");
    }
    println!("  ------------------------------------------------------------");
    println!("  1. Put this PC and both phones on the same Wi-Fi / hotspot.");
    println!("  2. Scan the QR code on the dashboard with each phone.");
    println!("  3. Pick Player 1 on one phone and Player 2 on the other.");
    println!("  4. Launch a game with controller / split-screen support.");
    if loopback_only {
        println!();
        println!("  ! No LAN address detected. Phones will not reach 127.0.0.1.");
        println!("    Connect Wi-Fi/hotspot, or pass --host <your-ip>.");
    }
    println!("  ! If phones cannot connect, allow TCP {port} on Windows Firewall");
    println!("    for Private networks (see README).");
    println!();
}

fn spawn_telemetry(hub: Arc<Hub>) {
    tokio::spawn(async move {
        let mut interval = tokio::time::interval(Duration::from_millis(50));
        loop {
            interval.tick().await;
            let pads = hub.inputs();
            hub.broadcast(ServerMessage::Telemetry { pads });
        }
    });
}

async fn shutdown_signal(desktop: Option<tokio::sync::oneshot::Receiver<()>>) {
    let ctrl_c = async {
        tokio::signal::ctrl_c()
            .await
            .expect("failed to install Ctrl+C handler");
    };

    #[cfg(unix)]
    let terminate = async {
        tokio::signal::unix::signal(tokio::signal::unix::SignalKind::terminate())
            .expect("failed to install SIGTERM handler")
            .recv()
            .await;
    };

    #[cfg(not(unix))]
    let terminate = std::future::pending::<()>();

    let desktop = async {
        match desktop {
            Some(receiver) => {
                let _ = receiver.await;
            }
            None => std::future::pending::<()>().await,
        }
    };

    tokio::select! {
        _ = ctrl_c => {},
        _ = terminate => {},
        _ = desktop => {},
    }
}

async fn index() -> Response {
    embedded("index.html")
}

async fn play() -> Response {
    embedded("play.html")
}

async fn install() -> Response {
    embedded("install.html")
}

async fn download_apk() -> Response {
    let Some(asset) = ApkAssets::get("duopad-controller.apk") else {
        return StatusCode::NOT_FOUND.into_response();
    };
    let bytes = asset.data.into_owned();
    Response::builder()
        .status(StatusCode::OK)
        .header(header::CONTENT_TYPE, "application/vnd.android.package-archive")
        .header(header::CONTENT_DISPOSITION, "attachment; filename=\"DuoPadController.apk\"")
        .header(header::CONTENT_LENGTH, bytes.len().to_string())
        .header(header::CACHE_CONTROL, "no-cache")
        .header("x-content-type-options", "nosniff")
        .body(Body::from(bytes))
        .unwrap_or_else(|_| StatusCode::INTERNAL_SERVER_ERROR.into_response())
}

async fn static_asset(uri: Uri) -> Response {
    let path = uri.path().trim_start_matches('/');
    if path.is_empty() {
        return StatusCode::NOT_FOUND.into_response();
    }
    embedded(path)
}

fn embedded(path: &str) -> Response {
    if path.contains("..") || path.contains('\\') {
        return StatusCode::NOT_FOUND.into_response();
    }

    let Some(asset) = Assets::get(path) else {
        return StatusCode::NOT_FOUND.into_response();
    };

    let mime = mime_guess::from_path(path).first_or_octet_stream();
    let cache = if path.ends_with(".html") {
        "no-cache"
    } else {
        "public, max-age=300"
    };

    Response::builder()
        .status(StatusCode::OK)
        .header(header::CONTENT_TYPE, mime.as_ref())
        .header(header::CACHE_CONTROL, cache)
        .body(Body::from(asset.data.into_owned()))
        .unwrap_or_else(|_| StatusCode::INTERNAL_SERVER_ERROR.into_response())
}

async fn qr_svg(State(state): State<Arc<AppState>>) -> Response {
    qr_svg_response(&format!("{}/play", state.url_base))
}

async fn qr_install_svg(State(state): State<Arc<AppState>>) -> Response {
    qr_svg_response(&format!("{}/install", state.url_base))
}

fn qr_svg_response(payload: &str) -> Response {
    match qrcode::QrCode::new(payload.as_bytes()) {
        Ok(code) => {
            let svg = code
                .render::<qrcode::render::svg::Color>()
                .min_dimensions(240, 240)
                .dark_color(qrcode::render::svg::Color("#08111f"))
                .light_color(qrcode::render::svg::Color("#ffffff"))
                .build();
            Response::builder()
                .status(StatusCode::OK)
                .header(header::CONTENT_TYPE, "image/svg+xml; charset=utf-8")
                .header(header::CACHE_CONTROL, "no-store")
                .body(Body::from(svg))
                .unwrap_or_else(|_| StatusCode::INTERNAL_SERVER_ERROR.into_response())
        }
        Err(error) => {
            tracing::error!("could not generate QR code: {error}");
            StatusCode::INTERNAL_SERVER_ERROR.into_response()
        }
    }
}

#[derive(Serialize)]
struct StatusResponse {
    version: &'static str,
    dashboard_url: String,
    play_url: String,
    install_url: String,
    host: String,
    port: u16,
    uptime_secs: u64,
    clients: usize,
    seats: [SeatView; 2],
    pads: PadStatus,
}

async fn api_status(State(state): State<Arc<AppState>>) -> Json<StatusResponse> {
    let pads = state
        .pad_status
        .read()
        .map(|status| status.clone())
        .unwrap_or_else(|_| PadStatus {
            mode: "simulation",
            driver: "Unavailable".into(),
            connected: false,
            error: Some("pad status lock poisoned".into()),
            rate_hz: pads::PAD_RATE_HZ,
            update_errors: 0,
        });

    Json(StatusResponse {
        version: VERSION,
        dashboard_url: format!("{}/", state.url_base),
        play_url: format!("{}/play", state.url_base),
        install_url: format!("{}/install", state.url_base),
        host: state.host.clone(),
        port: state.port,
        uptime_secs: state.started.elapsed().as_secs(),
        clients: state.hub.client_count(),
        seats: state.hub.seats(),
        pads,
    })
}

#[derive(serde::Serialize)]
struct FirewallResponse {
    ok: bool,
    message: String,
}

async fn api_allow_firewall() -> Json<FirewallResponse> {
    #[cfg(windows)]
    {
        // DuoPad runs elevated (requireAdministrator manifest), so netsh works directly.
        let output = std::process::Command::new("netsh")
            .args([
                "advfirewall",
                "firewall",
                "add",
                "rule",
                "name=DuoPad",
                "dir=in",
                "action=allow",
                "protocol=TCP",
                "localport=8080",
                "profile=private",
            ])
            .output();

        match output {
            Ok(output) if output.status.success() => Json(FirewallResponse {
                ok: true,
                message: "Port 8080 opened for private networks. Phones can now connect.".to_string(),
            }),
            Ok(output) => {
                let stderr = String::from_utf8_lossy(&output.stderr);
                Json(FirewallResponse {
                    ok: false,
                    message: format!("Firewall rule could not be added: {stderr}"),
                })
            }
            Err(error) => Json(FirewallResponse {
                ok: false,
                message: format!("Could not run netsh: {error}"),
            }),
        }
    }
    #[cfg(not(windows))]
    {
        Json(FirewallResponse {
            ok: false,
            message: "Firewall auto-config is Windows-only.".to_string(),
        })
    }
}

pub(crate) fn open_browser(url: &str) {
    #[cfg(target_os = "windows")]
    {
        use windows_sys::Win32::UI::Shell::ShellExecuteW;
        use windows_sys::Win32::UI::WindowsAndMessaging::SW_SHOWNORMAL;

        let operation: Vec<u16> = "open".encode_utf16().chain(std::iter::once(0)).collect();
        let target: Vec<u16> = url.encode_utf16().chain(std::iter::once(0)).collect();
        // ShellExecuteW avoids the console window that `cmd /C start` flashes
        // for a GUI-subsystem executable.
        unsafe {
            ShellExecuteW(
                std::ptr::null_mut(),
                operation.as_ptr(),
                target.as_ptr(),
                std::ptr::null(),
                std::ptr::null(),
                SW_SHOWNORMAL,
            );
        }
    }
    #[cfg(target_os = "macos")]
    {
        let _ = std::process::Command::new("open").arg(url).spawn();
    }
    #[cfg(all(unix, not(target_os = "macos")))]
    {
        let _ = std::process::Command::new("xdg-open").arg(url).spawn();
    }
}

#[cfg(windows)]
fn show_error_dialog(message: &str) {
    use windows_sys::Win32::UI::WindowsAndMessaging::{MB_ICONERROR, MB_OK, MessageBoxW};

    let text: Vec<u16> = message.encode_utf16().chain(std::iter::once(0)).collect();
    let title: Vec<u16> = "DuoPad".encode_utf16().chain(std::iter::once(0)).collect();
    unsafe {
        MessageBoxW(
            std::ptr::null_mut(),
            text.as_ptr(),
            title.as_ptr(),
            MB_OK | MB_ICONERROR,
        );
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn ip(text: &str) -> IpAddr {
        text.parse().unwrap()
    }

    #[test]
    fn prefers_windows_hotspot_gateway_over_default_route() {
        let interfaces = vec![
            ("Wi-Fi".into(), ip("10.202.73.82")),
            ("Local Area Connection* 10".into(), ip("192.168.137.1")),
        ];
        assert_eq!(
            pick_lan_host(&interfaces, Some(ip("10.202.73.82"))),
            Some(ip("192.168.137.1"))
        );
    }

    #[test]
    fn prefers_wifi_direct_adapter_on_non_default_subnet() {
        let interfaces = vec![
            ("Wi-Fi".into(), ip("192.168.1.20")),
            (
                "Microsoft Wi-Fi Direct Virtual Adapter #2".into(),
                ip("172.20.10.1"),
            ),
        ];
        assert_eq!(
            pick_lan_host(&interfaces, Some(ip("192.168.1.20"))),
            Some(ip("172.20.10.1"))
        );
    }

    #[test]
    fn falls_back_to_default_route_address() {
        let interfaces = vec![("Wi-Fi".into(), ip("192.168.43.7"))];
        assert_eq!(
            pick_lan_host(&interfaces, Some(ip("192.168.43.7"))),
            Some(ip("192.168.43.7"))
        );
    }

    #[test]
    fn ignores_loopback_and_returns_none_when_nothing_usable() {
        let interfaces = vec![("Loopback".into(), ip("127.0.0.1"))];
        assert_eq!(pick_lan_host(&interfaces, Some(ip("127.0.0.1"))), None);
    }

    #[test]
    fn formats_ipv6_with_brackets() {
        assert_eq!(format_host(ip("fe80::1")), "[fe80::1]");
        assert_eq!(format_host(ip("192.168.1.5")), "192.168.1.5");
    }

    #[test]
    fn recognizes_only_duopad_status_responses() {
        let duopad = "HTTP/1.1 200 OK\r\n\r\n{\"dashboard_url\":\"http://localhost:8080/\",\"play_url\":\"http://localhost:8080/play\",\"seats\":[],\"pads\":{}}";
        assert!(is_duopad_status_response(duopad));

        let other_app = "HTTP/1.1 200 OK\r\n\r\n{\"status\":\"ok\"}";
        assert!(!is_duopad_status_response(other_app));
        assert!(!is_duopad_status_response("HTTP/1.1 404 Not Found\r\n\r\n"));
    }
}
