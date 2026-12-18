/* DuoPad PC dashboard — live seat + input monitoring. */
(() => {
  "use strict";

  const BITS = {
    a: 1 << 0,
    b: 1 << 1,
    x: 1 << 2,
    y: 1 << 3,
    lb: 1 << 4,
    rb: 1 << 5,
    back: 1 << 6,
    start: 1 << 7,
    guide: 1 << 8,
    l3: 1 << 9,
    r3: 1 << 10,
    up: 1 << 11,
    down: 1 << 12,
    left: 1 << 13,
    right: 1 << 14,
  };

  const $ = (selector, root = document) => root.querySelector(selector);
  const $$ = (selector, root = document) => Array.from(root.querySelectorAll(selector));

  const cards = [$('[data-card="1"]'), $('[data-card="2"]')];
  const els = {
    driverChip: $("#driver-chip"),
    driverText: $("#driver-text"),
    version: $("#version"),
    footerVersion: $("#footer-version"),
    linkDot: $("#link-dot"),
    linkNote: $("#link-note"),
    qrStatus: $("#qr-status"),
    qrFootDot: $(".qr-foot .live-dot"),
    qrImg: $("#qr-img"),
    qrNote: $("#qr-note"),
    qrTabs: $$(".qr-tab"),
    playUrl: $("#play-url"),
    copyBtn: $("#copy-url"),
    allowFirewall: $("#allow-firewall"),
    mode: $("#stat-mode"),
    rate: $("#stat-rate"),
    clients: $("#stat-clients"),
    uptime: $("#stat-uptime"),
    driverDetail: $("#driver-detail"),
    checkDriver: $("#check-driver"),
    checkP1: $("#check-p1"),
    checkP2: $("#check-p2"),
    toast: $("#toast"),
  };

  const state = {
    ws: null,
    link: "linking",
    reconnectTimer: 0,
    reconnectDelay: 900,
    seats: [false, false],
    status: null,
    uptimeBase: null,
    uptimeAt: 0,
    qrMode: "play",
    toastTimer: 0,
    apiTimer: 0,
  };

  /* ---------- helpers ---------- */

  function setText(node, value) {
    if (node && node.textContent !== value) node.textContent = value;
  }

  function formatUptime(seconds) {
    const total = Math.max(0, Math.floor(seconds));
    const hours = Math.floor(total / 3600);
    const minutes = Math.floor((total % 3600) / 60);
    const secs = total % 60;
    if (hours > 0) return `${hours}h ${minutes}m`;
    if (minutes > 0) return `${minutes}m ${secs}s`;
    return `${secs}s`;
  }

  function showToast(message) {
    window.clearTimeout(state.toastTimer);
    els.toast.textContent = message;
    els.toast.classList.add("is-show");
    state.toastTimer = window.setTimeout(() => els.toast.classList.remove("is-show"), 2400);
  }

  function setLink(link) {
    state.link = link;
    refreshLinkUi();
  }

  function refreshLinkUi() {
    const online = state.link === "online";
    els.linkDot.classList.toggle("is-off", state.link === "offline");
    els.linkDot.classList.toggle("is-wait", state.link === "linking");

    if (online) {
      const count = state.seats.filter(Boolean).length;
      setText(
        els.linkNote,
        count === 2
          ? "Bridge online · both controllers connected"
          : count === 1
            ? "Bridge online · one controller connected"
            : "Bridge online · waiting for phones",
      );
    } else if (state.link === "offline") {
      setText(els.linkNote, "Bridge unreachable · retrying");
    } else {
      setText(els.linkNote, "Connecting to bridge…");
    }

    els.qrFootDot.classList.toggle("is-off", state.link === "offline");
    els.qrFootDot.classList.toggle("is-wait", state.link !== "online");

    if (!online) {
      setText(els.qrStatus, state.link === "offline" ? "BRIDGE OFFLINE · RETRYING" : "BRIDGE STARTING…");
    } else {
      const count = state.seats.filter(Boolean).length;
      setText(
        els.qrStatus,
        count === 2
          ? "TWO CONTROLLERS READY"
          : count === 1
            ? "ONE CONTROLLER LINKED · ONE SEAT OPEN"
            : "READY · BOTH SEATS OPEN",
      );
    }
  }

  /* ---------- seats ---------- */

  function applySeats(seats) {
    if (!Array.isArray(seats)) return;
    const next = [false, false];
    for (const seat of seats) {
      const index = Number(seat?.slot) - 1;
      if (index === 0 || index === 1) next[index] = Boolean(seat.connected);
    }
    state.seats = next;

    els.checkP1.classList.toggle("is-checked", next[0]);
    els.checkP2.classList.toggle("is-checked", next[1]);

    $$(".seat-pip").forEach((pip) => {
      const index = Number(pip.dataset.seatMini) - 1;
      pip.classList.toggle("is-on", Boolean(next[index]));
    });

    for (let index = 0; index < 2; index += 1) {
      const card = cards[index];
      if (!card) continue;
      const connected = next[index];
      card.classList.toggle("is-linked", connected);
      const pill = $(`[data-card-state="${index + 1}"]`, card);
      const label = $("[data-card-state-label]", card);
      if (pill) pill.classList.toggle("is-connected", connected);
      if (label) label.textContent = connected ? "LINKED" : "WAITING";
      const status = $("[data-card-status]", card);
      if (status) {
        status.textContent = connected
          ? `Player ${index + 1} phone connected`
          : `Waiting for Player ${index + 1} to connect`;
      }
    }

    refreshLinkUi();
  }

  /* ---------- telemetry ---------- */

  function setStick(card, axis, x, y) {
    const stick = $(`[data-vis-stick="${axis}"]`, card);
    if (!stick) return;
    const dot = $(".mini-stick-dot", stick);
    if (!dot) return;
    const rect = stick.getBoundingClientRect();
    const max = Math.max(2, (rect.width - dot.offsetWidth) / 2 - 1);
    const nx = clamp(Number(x) || 0, -1, 1);
    const ny = clamp(Number(y) || 0, -1, 1);
    dot.style.transform = `translate(${(nx * max).toFixed(2)}px, ${(-ny * max).toFixed(2)}px)`;
    stick.classList.toggle("is-active", Math.hypot(nx, ny) > 0.04);
  }

  function clamp(value, min, max) {
    return Math.min(max, Math.max(min, value));
  }

  function applyTelemetry(pads) {
    if (!Array.isArray(pads)) return;
    for (let index = 0; index < 2; index += 1) {
      const card = cards[index];
      const pad = pads[index];
      if (!card || !pad) continue;

      setStick(card, "l", pad.lx, pad.ly);
      setStick(card, "r", pad.rx, pad.ry);

      const lt = clamp(Number(pad.lt) || 0, 0, 1);
      const rt = clamp(Number(pad.rt) || 0, 0, 1);
      for (const [name, value] of [["lt", lt], ["rt", rt]]) {
        const meter = $(`[data-vis-trigger="${name}"]`, card);
        if (!meter) continue;
        meter.style.setProperty("--v", value.toFixed(3));
        meter.classList.toggle("is-on", value > 0.015);
      }

      const buttons = Number(pad.b) | 0;
      for (const node of $$("[data-vis-btn]", card)) {
        const name = node.dataset.visBtn;
        const bit = BITS[name];
        if (bit) node.classList.toggle("is-on", (buttons & bit) !== 0);
      }
      for (const node of $$("[data-vis-dir]", card)) {
        const name = node.dataset.visDir;
        const bit = BITS[name];
        if (bit) node.classList.toggle("is-on", (buttons & bit) !== 0);
      }

      const active =
        buttons !== 0 ||
        lt > 0.015 ||
        rt > 0.015 ||
        Math.abs(Number(pad.lx) || 0) > 0.05 ||
        Math.abs(Number(pad.ly) || 0) > 0.05 ||
        Math.abs(Number(pad.rx) || 0) > 0.05 ||
        Math.abs(Number(pad.ry) || 0) > 0.05;

      card.classList.toggle("is-live", active);
      const caption = $("[data-input-status]", card);
      if (caption) caption.textContent = active ? "INPUT ACTIVE" : "NO INPUT";
    }
  }

  function resetVisuals() {
    for (const card of cards) {
      if (!card) continue;
      applyTelemetryForCard(card);
    }
  }

  function applyTelemetryForCard(card) {
    setStick(card, "l", 0, 0);
    setStick(card, "r", 0, 0);
    card.classList.remove("is-live");
    for (const meter of $$("[data-vis-trigger]", card)) {
      meter.style.setProperty("--v", "0");
      meter.classList.remove("is-on");
    }
    for (const node of $$("[data-vis-btn], [data-vis-dir]", card)) {
      node.classList.remove("is-on");
    }
    const caption = $("[data-input-status]", card);
    if (caption) caption.textContent = "NO INPUT";
  }

  /* ---------- bridge API ---------- */

  function applyStatus(data) {
    if (!data) return;
    state.status = data;

    if (data.version) {
      setText(els.version, data.version);
      setText(els.footerVersion, data.version);
    }

    if (data.play_url) {
      setText(els.playUrl, data.play_url);
    }
    applyQrMode();

    applySeats(data.seats);

    const pads = data.pads || {};
    const mode = pads.mode;
    const driverReady = mode === "vigem" && pads.connected === true;

    els.driverChip.classList.toggle("is-ready", driverReady);
    els.driverChip.classList.toggle("is-sim", !driverReady && mode === "simulation");
    els.driverChip.classList.remove("is-error");
    if (driverReady) {
      setText(els.driverText, "VIGEMBUS READY");
    } else if (mode === "simulation") {
      setText(els.driverText, "SIMULATION MODE");
    } else {
      setText(els.driverText, "DRIVER CHECK");
    }

    els.checkDriver.classList.toggle("is-checked", driverReady);

    setText(els.mode, driverReady ? "Xbox 360 · ViGEmBus" : mode === "simulation" ? "Simulation only" : "—");
    setText(els.rate, pads.rate_hz ? `${pads.rate_hz} Hz` : "—");
    setText(els.clients, String(Number(data.clients) || 0));
    state.uptimeBase = Number(data.uptime_secs) || 0;
    state.uptimeAt = Date.now();
    setText(els.uptime, formatUptime(state.uptimeBase));

    if (pads.error) {
      setText(els.driverDetail, `ViGEmBus problem: ${pads.error} — running in simulation mode.`);
    } else if (driverReady) {
      const errors = Number(pads.update_errors) || 0;
      setText(
        els.driverDetail,
        `${pads.driver || "ViGEmBus"} · two pads plugged in · ${pads.rate_hz || 125} Hz update loop` +
          (errors > 0 ? ` · ${errors} dropped update${errors === 1 ? "" : "s"}` : ""),
      );
    } else {
      setText(
        els.driverDetail,
        "Simulation mode: inputs show here, but no virtual pad is created. Install ViGEmBus to play games.",
      );
    }
  }

  async function fetchStatus() {
    try {
      const response = await fetch("/api/status", { cache: "no-store" });
      if (!response.ok) throw new Error(`status ${response.status}`);
      const data = await response.json();
      applyStatus(data);
    } catch {
      if (!state.ws) setLink("offline");
      els.driverChip.classList.remove("is-ready", "is-sim");
      els.driverChip.classList.add("is-error");
      setText(els.driverText, "BRIDGE OFFLINE");
      setText(els.driverDetail, "Cannot reach the Rust bridge. Start duopad.exe, then reload this page.");
    }
  }

  /* ---------- websocket ---------- */

  function connect() {
    if (state.ws && (state.ws.readyState === WebSocket.OPEN || state.ws.readyState === WebSocket.CONNECTING)) {
      return;
    }
    window.clearTimeout(state.reconnectTimer);
    state.reconnectTimer = 0;
    setLink("linking");

    const protocol = location.protocol === "https:" ? "wss:" : "ws:";
    let ws;
    try {
      ws = new WebSocket(`${protocol}//${location.host}/ws`);
    } catch {
      setLink("offline");
      scheduleReconnect();
      return;
    }
    state.ws = ws;

    ws.addEventListener("open", () => {
      if (state.ws !== ws) return;
      state.reconnectDelay = 900;
      setLink("linking");
    });

    ws.addEventListener("message", (event) => {
      if (state.ws !== ws) return;
      let message;
      try {
        message = JSON.parse(event.data);
      } catch {
        return;
      }
      if (message.type === "welcome" || message.type === "lobby") {
        setLink("online");
        applySeats(message.seats);
      } else if (message.type === "telemetry") {
        applyTelemetry(message.pads);
      }
    });

    ws.addEventListener("close", () => {
      if (state.ws !== ws) return;
      state.ws = null;
      setLink("offline");
      resetVisuals();
      scheduleReconnect();
    });

    ws.addEventListener("error", () => {
      try {
        ws.close();
      } catch {
        /* close event handles retries */
      }
    });
  }

  function scheduleReconnect() {
    if (state.reconnectTimer) return;
    const delay = state.reconnectDelay;
    state.reconnectDelay = Math.min(Math.round(state.reconnectDelay * 1.7), 5000);
    state.reconnectTimer = window.setTimeout(() => {
      state.reconnectTimer = 0;
      connect();
    }, delay);
  }

  /* ---------- QR mode (controller / app install) ---------- */

  function qrModeUrl(mode) {
    if (mode === "install") return state.status?.install_url || "";
    return state.status?.play_url || "";
  }

  function applyQrMode() {
    const install = state.qrMode === "install";
    if (els.qrImg) {
      const src = install ? "/qr-install.svg" : "/qr.svg";
      if (els.qrImg.getAttribute("src") !== src) els.qrImg.setAttribute("src", src);
      els.qrImg.alt = install
        ? "QR code to install the DuoPad Android app"
        : "QR code that opens the DuoPad controller";
    }
    for (const tab of els.qrTabs) {
      const active = tab.dataset.qrMode === state.qrMode;
      tab.classList.toggle("is-active", active);
      tab.setAttribute("aria-selected", active ? "true" : "false");
    }
    const url = qrModeUrl(state.qrMode);
    if (url && els.playUrl) setText(els.playUrl, url);
    if (els.qrNote) {
      setText(
        els.qrNote,
        install
          ? "Scan with an Android phone to open the installer page, download the DuoPad Controller APK from this PC and install it."
          : "Both phones can scan this same code. The page is served from your PC, so mobile data is never used.",
      );
    }
    if (els.copyBtn) {
      const label = install ? "Copy install URL" : "Copy controller URL";
      els.copyBtn.title = label;
      els.copyBtn.setAttribute("aria-label", label);
    }
  }

  for (const tab of els.qrTabs) {
    tab.addEventListener("click", () => {
      state.qrMode = tab.dataset.qrMode === "install" ? "install" : "play";
      applyQrMode();
    });
  }

  /* ---------- copy button ---------- */

  async function copyUrl() {
    const install = state.qrMode === "install";
    const url = qrModeUrl(state.qrMode) || els.playUrl.textContent;
    if (!url) return;
    try {
      await navigator.clipboard.writeText(url);
      showToast(install ? "Install URL copied - open it on an Android phone." : "Controller URL copied - open it on both phones.");
    } catch {
      const area = document.createElement("textarea");
      area.value = url;
      area.setAttribute("readonly", "");
      area.style.position = "fixed";
      area.style.opacity = "0";
      document.body.appendChild(area);
      area.select();
      let copied = false;
      try {
        copied = document.execCommand("copy");
      } catch {
        copied = false;
      }
      document.body.removeChild(area);
      showToast(copied ? "URL copied." : `URL: ${url}`);
    }
  }

  els.copyBtn.addEventListener("click", copyUrl);

  /* ---------- allow firewall ---------- */

  async function allowFirewall() {
    try {
      const response = await fetch("/api/allow-firewall", {
        method: "POST",
        cache: "no-store",
      });
      const data = await response.json();
      if (data.ok) {
        showToast(data.message || "Port 8080 opened — phones can connect now.");
      } else {
        showToast(data.message || "Firewall rule could not be added.");
      }
    } catch {
      showToast("Could not reach the bridge to add the firewall rule.");
    }
  }

  els.allowFirewall?.addEventListener("click", allowFirewall);

  /* ---------- boot ---------- */

  if (window.location.hash === "#install") state.qrMode = "install";
  setLink("linking");
  refreshLinkUi();
  applySeats(state.seats);
  applyQrMode();
  fetchStatus();
  connect();

  state.apiTimer = window.setInterval(fetchStatus, 4000);
  window.setInterval(() => {
    if (state.uptimeBase == null) return;
    const elapsed = (Date.now() - state.uptimeAt) / 1000;
    setText(els.uptime, formatUptime(state.uptimeBase + elapsed));
  }, 1000);

  // The dashboard stays useful even if the tab is hidden and timers pause.
  document.addEventListener("visibilitychange", () => {
    if (!document.hidden) {
      fetchStatus();
      if (!state.ws) connect();
    }
  });
})();
