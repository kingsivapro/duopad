/* DuoPad mobile controller — no dependencies, no external requests. */
(() => {
  "use strict";

  const BTN = {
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

  const KEY_BITS = {
    KeyJ: BTN.a,
    KeyK: BTN.b,
    KeyU: BTN.x,
    KeyI: BTN.y,
    KeyQ: BTN.lb,
    KeyE: BTN.rb,
    Enter: BTN.start,
    Backspace: BTN.back,
    KeyG: BTN.guide,
    KeyC: BTN.l3,
    KeyV: BTN.r3,
  };

  const ACTION_LABELS = {
    a: "A", b: "B", x: "X", y: "Y",
    lb: "LB", rb: "RB", lt: "LT", rt: "RT",
    back: "VIEW", start: "MENU", guide: "GUIDE",
    l3: "L3", r3: "R3",
    up: "UP", down: "DOWN", left: "LEFT", right: "RIGHT",
  };

  const MAP_SOURCES = [
    "a", "b", "x", "y", "lb", "rb", "lt", "rt",
    "back", "start", "guide", "l3", "r3",
    "up", "down", "left", "right",
  ];

  const MAP_SOURCE_LABELS = {
    a: "A button", b: "B button", x: "X button", y: "Y button",
    lb: "Left bumper", rb: "Right bumper", lt: "Left trigger", rt: "Right trigger",
    back: "View button", start: "Menu button", guide: "Guide button",
    l3: "Left stick click", r3: "Right stick click",
    up: "D-pad up", down: "D-pad down", left: "D-pad left", right: "D-pad right",
  };

  const MAP_SOURCE_SHORT = {
    a: "A", b: "B", x: "X", y: "Y", lb: "LB", rb: "RB", lt: "LT", rt: "RT",
    back: "VIEW", start: "MENU", guide: "GUIDE", l3: "L3", r3: "R3",
    up: "↑", down: "↓", left: "←", right: "→",
  };

  const DEFAULT_MAP = Object.fromEntries(MAP_SOURCES.map((source) => [source, source]));

  const THEME_PRESETS = {
    duo: null,
    aurora: { accent: "#43e9ff", accent2: "#2d6bff" },
    ember: { accent: "#ff9f45", accent2: "#ff3d68" },
    acid: { accent: "#b6ff3d", accent2: "#00e5a0" },
    violet: { accent: "#c084ff", accent2: "#ff4fd8" },
    ice: { accent: "#d7f4ff", accent2: "#66b8ff" },
    mono: { accent: "#f4f7ff", accent2: "#8f9bb3" },
  };

  const THEME_LABELS = {
    duo: "Duo seat colors",
    aurora: "Aurora",
    ember: "Ember",
    acid: "Acid",
    violet: "Violet",
    ice: "Ice",
    mono: "Mono",
    custom: "Custom",
  };

  const LED_STYLES = new Set(["glow", "solid", "ring", "pulse", "off"]);
  const ANALOG_STYLES = new Set(["halo", "solid", "ring", "pulse", "off"]);
  const LED_LABELS = { glow: "Glow", solid: "Solid", ring: "Ring", pulse: "Pulse", off: "Off" };
  const ANALOG_LABELS = { halo: "Halo", solid: "Solid", ring: "Ring", pulse: "Pulse", off: "Off" };

  const HINT_KEYS = new Set([
    ...Object.keys(KEY_BITS),
    "KeyW", "KeyA", "KeyS", "KeyD",
    "ArrowUp", "ArrowDown", "ArrowLeft", "ArrowRight",
    "Digit1", "Digit3",
  ]);

  const DEFAULTS = {
    haptics: true,
    deadzone: 8,
    invertY: false,
    lowLatency: true,
    sizeStickL: 100,
    sizeDpad: 100,
    sizeStickR: 100,
    sizeFace: 100,
    sizeShoulder: 100,
    stackGap: 0,
    theme: "duo",
    customAccent: "#43e9ff",
    ledStyle: "glow",
    analogStyle: "halo",
    digitalTriggers: false,
    map: { ...DEFAULT_MAP },
    positions: {},
    scales: {},
    controllerBg: "none",
    stickyButtons: {},
    turboRate: 0,
    stickCurve: "linear",
    scales: {},
  };
  const SIZE_MAX = { sizeStickL: 130, sizeDpad: 130, sizeStickR: 130, sizeFace: 160, sizeShoulder: 130 };

  const MOVE_KEYS = [
    "lt", "lb", "rb", "rt",
    "dpad", "stickL", "stickR",
    "faceY", "faceX", "faceB", "faceA",
    "utility", "l3", "view", "guide", "menu", "r3",
  ];
  const FACE_MOVE_KEYS = ["faceY", "faceX", "faceB", "faceA"];
  const FACE_SCALE_KEY = "face";
  const SCALE_KEYS = [
    FACE_SCALE_KEY,
    "stickL", "stickR", "dpad", "utility",
    "lt", "lb", "rt", "rb",
    "l3", "view", "guide", "menu", "r3",
  ];
  const SETTINGS_KEY = "duopad.settings.v1";
  const $ = (selector, root = document) => root.querySelector(selector);
  const $$ = (selector, root = document) => Array.from(root.querySelectorAll(selector));
  const clamp = (value, min, max) => Math.min(max, Math.max(min, value));
  const clampAxis = (value) => clamp(Number.isFinite(value) ? value : 0, -1, 1);
  const round = (value) => Math.round(value * 1000) / 1000;
  const hasOwn = (object, key) => Object.prototype.hasOwnProperty.call(object, key);

  const el = {
    app: $("#app"),
    gamepad: $("#gamepad"),
    seatBadge: $("#seat-badge"),
    connPill: $("#conn-pill"),
    connText: $("#conn-text"),
    latencyPill: $("#latency-pill"),
    latencyValue: $("#latency-value"),
    fullscreenBtn: $("#fullscreen-btn"),
    settingsBtn: $("#settings-btn"),
    lobby: $("#lobby"),
    lobbyConn: $("#lobby-conn"),
    seatCards: $$(".seat-card"),
    keyboardHintBtn: $("#keyboard-hint-btn"),
    keyboardHint: $("#keyboard-hint"),
    reconnect: $("#reconnect"),
    retryBtn: $("#retry-btn"),
    backToLobby: $("#back-to-lobby"),
    rotate: $("#rotate"),
    rotateDismiss: $("#rotate-dismiss"),
    sheet: $("#settings"),
    sheetBackdrop: $("#sheet-backdrop"),
    sheetClose: $("#sheet-close"),
    haptics: $("#haptics-toggle"),
    lowLatency: $("#low-latency-toggle"),
    deadzone: $("#deadzone"),
    deadzoneValue: $("#deadzone-value"),
    invertY: $("#invert-y"),
    digitalTriggers: $("#digital-triggers"),
    themeGrid: $("#theme-grid"),
    themeValue: $("#theme-value"),
    accentColor: $("#accent-color"),
    customThemeSwatch: $("#custom-theme-swatch"),
    ledStyle: $("#led-style"),
    ledStyleValue: $("#led-style-value"),
    analogStyle: $("#analog-style"),
    analogStyleValue: $("#analog-style-value"),
    lookReset: $("#look-reset"),
    buttonMap: $("#button-map"),
    buttonMapMore: $("#button-map-more"),
    mapReset: $("#map-reset"),
    sizeStickL: $("#size-stick-l"),
    sizeStickLValue: $("#size-stick-l-value"),
    sizeDpad: $("#size-dpad"),
    sizeDpadValue: $("#size-dpad-value"),
    sizeStickR: $("#size-stick-r"),
    sizeStickRValue: $("#size-stick-r-value"),
    sizeFace: $("#size-face"),
    sizeFaceValue: $("#size-face-value"),
    sizeShoulder: $("#size-shoulder"),
    sizeShoulderValue: $("#size-shoulder-value"),
    stackGap: $("#stack-gap"),
    stackGapValue: $("#stack-gap-value"),
    layoutReset: $("#layout-reset"),
    layoutReset: $("#layout-reset"),
    controllerBgGrid: $("#controller-bg-grid"),
    controllerBgValue: $("#controller-bg-value"),
    arrangeOpen: $("#arrange-open"),
    arrangeBar: $("#arrange-bar"),
    arrangeDone: $("#arrange-done"),
    arrangeReset: $("#arrange-reset"),
    arrangeResize: $("#arrange-resize"),
    arrangeResizeSlider: $("#arrange-resize-slider"),
    arrangeResizeValue: $("#arrange-resize-value"),
    arrangeResizeLabel: $("#arrange-resize-label"),
    arrangeResizeClose: $("#arrange-resize-close"),
    stickyToggle: $("#sticky-toggle"),
    turboRate: $("#turbo-rate"),
    turboValue: $("#turbo-value"),
    stickCurveGrid: $("#stick-curve-grid"),
    playAidsReset: $("#play-aids-reset"),
    pesPreset: $("#pes-preset"),
    sheetFullscreen: $("#sheet-fullscreen"),
    sheetLatency: $("#sheet-latency"),
    sheetJitter: $("#sheet-jitter"),
    sheetRate: $("#sheet-rate"),
    sheetSeat: $("#sheet-seat"),
    linkTip: $("#link-tip"),
    leaveBtn: $("#leave-btn"),
    takeover: $("#takeover"),
    takeoverTitle: $("#takeover-title"),
    takeoverCancel: $("#takeover-cancel"),
    takeoverConfirm: $("#takeover-confirm"),
    toast: $("#toast"),
  };

  const state = {
    ws: null,
    connection: "idle",
    clientId: 0,
    slot: 0,
    rejoinSlot: 0,
    seats: [false, false],
    pendingJoin: null,
    pendingTakeover: 0,
    joinBusy: false,
    everOnline: false,
    reconnectTimer: 0,
    reconnectDelay: 700,
    pingTimer: 0,
    pingId: 1,
    lastPongAt: 0,
    rtt: null,
    rttSamples: [],
    sendCount: 0,
    rateTimer: 0,
    lastSent: "",
    lastInputSentAt: 0,
    rotateDismissed: false,
    toastTimer: 0,
    arranging: false,
    arrangeDrag: null,
    selectedMove: null,
    stickyState: {},
    turboTimer: 0,
  };

  const settings = loadSettings();
  const sticks = {
    l: { x: 0, y: 0, active: false },
    r: { x: 0, y: 0, active: false },
  };
  const buttons = { touch: 0, dpad: 0, keyboard: 0 };
  const triggers = { lt: 0, rt: 0 };
  const heldKeys = new Set();
  const resetters = [];

  /* ---------- small helpers ---------- */

  function loadSettings() {
    const blank = () => ({ ...DEFAULTS, map: { ...DEFAULT_MAP }, positions: {}, scales: {} });
    try {
      const raw = localStorage.getItem(SETTINGS_KEY);
      if (!raw) return blank();
      const parsed = JSON.parse(raw);
      const map = { ...DEFAULT_MAP };
      if (parsed.map && typeof parsed.map === "object") {
        for (const source of MAP_SOURCES) {
          const target = parsed.map[source];
          if (typeof target === "string" && hasOwn(ACTION_LABELS, target)) {
            map[source] = target;
          }
        }
      }
      const theme = typeof parsed.theme === "string"
        && (parsed.theme === "custom" || hasOwn(THEME_PRESETS, parsed.theme))
        ? parsed.theme
        : DEFAULTS.theme;
      const customAccent = /^#[0-9a-f]{6}$/i.test(parsed.customAccent || "")
        ? parsed.customAccent
        : DEFAULTS.customAccent;
      return {
        haptics: parsed.haptics !== false,
        lowLatency: parsed.lowLatency !== false,
        deadzone: clamp(Number(parsed.deadzone) || 0, 0, 30),
        invertY: parsed.invertY === true,
        sizeStickL: clamp(Number(parsed.sizeStickL) || 100, 60, 130),
        sizeDpad: clamp(Number(parsed.sizeDpad) || 100, 60, 130),
        sizeStickR: clamp(Number(parsed.sizeStickR) || 100, 60, 130),
        sizeFace: clamp(Number(parsed.sizeFace) || 100, 60, 160),
        sizeShoulder: clamp(Number(parsed.sizeShoulder) || 100, 60, 130),
        stackGap: clamp(Number(parsed.stackGap) || 0, 0, 28),
        theme,
        customAccent,
        ledStyle: LED_STYLES.has(parsed.ledStyle) ? parsed.ledStyle : DEFAULTS.ledStyle,
        analogStyle: ANALOG_STYLES.has(parsed.analogStyle) ? parsed.analogStyle : DEFAULTS.analogStyle,
        digitalTriggers: parsed.digitalTriggers === true,
        map,
        positions: sanitizePositions(parsed.positions),
        scales: sanitizeScales(parsed.scales),
        controllerBg: ["none", "grid", "circuit", "pulse"].includes(parsed.controllerBg)
          ? parsed.controllerBg
          : DEFAULTS.controllerBg,
        stickyButtons: typeof parsed.stickyButtons === "object" && parsed.stickyButtons !== null
          ? parsed.stickyButtons
          : {},
        turboRate: clamp(Number(parsed.turboRate) || 0, 0, 30),
        stickCurve: ["linear", "exponential", "s-curve"].includes(parsed.stickCurve)
          ? parsed.stickCurve
          : DEFAULTS.stickCurve,
      };
    } catch {
      return blank();
    }
  }

  function sanitizePositions(raw) {
    const positions = {};
    if (!raw || typeof raw !== "object") return positions;
    for (const key of MOVE_KEYS) {
      const entry = raw[key];
      if (!entry || typeof entry !== "object") continue;
      const x = Number(entry.x);
      const y = Number(entry.y);
      if (!Number.isFinite(x) || !Number.isFinite(y)) continue;
      if (Math.abs(x) < 0.0005 && Math.abs(y) < 0.0005) continue;
      positions[key] = { x: clamp(x, -2, 2), y: clamp(y, -2, 2) };
    }
    return positions;
  }

  function sanitizeScales(raw) {
    const scales = {};
    if (!raw || typeof raw !== "object") return scales;
    for (const key of SCALE_KEYS) {
      const s = Number(raw[key]);
      if (!Number.isFinite(s)) continue;
      scales[key] = clamp(s, 40, 200);
    }
    // Older builds saved a separate scale per face button. Fold the first
    // one into the single face-group scale so nobody loses their layout.
    if (!hasOwn(scales, FACE_SCALE_KEY)) {
      for (const key of FACE_MOVE_KEYS) {
        const s = Number(raw[key]);
        if (Number.isFinite(s)) {
          scales[FACE_SCALE_KEY] = clamp(s, 40, 200);
          break;
        }
      }
    }
    return scales;
  }

  function saveSettings() {
    try {
      localStorage.setItem(SETTINGS_KEY, JSON.stringify(settings));
    } catch {
      /* private mode: settings simply do not persist */
    }
  }

  /* ---------- color, LED and mapping helpers ---------- */

  function hexToRgb(hex) {
    const match = /^#?([0-9a-f]{6})$/i.exec(String(hex || ""));
    if (!match) return null;
    const value = Number.parseInt(match[1], 16);
    return {
      r: (value >> 16) & 255,
      g: (value >> 8) & 255,
      b: value & 255,
    };
  }

  function normalizeHex(value) {
    return /^#[0-9a-f]{6}$/i.test(String(value || "")) ? String(value).toLowerCase() : DEFAULTS.customAccent;
  }

  function shadeHex(hex, percent) {
    const rgb = hexToRgb(hex);
    if (!rgb) return hex;
    const factor = 1 + percent / 100;
    const channel = (value) => clamp(Math.round(value * factor), 0, 255);
    return `#${[channel(rgb.r), channel(rgb.g), channel(rgb.b)]
      .map((value) => value.toString(16).padStart(2, "0"))
      .join("")}`;
  }

  function rgbaFromHex(hex, alpha) {
    const rgb = hexToRgb(hex);
    if (!rgb) return `rgba(67, 233, 255, ${alpha})`;
    return `rgba(${rgb.r}, ${rgb.g}, ${rgb.b}, ${alpha})`;
  }

  function applyTheme() {
    const style = document.body.style;
    if (settings.theme === "duo") {
      for (const prop of ["--accent", "--accent-2", "--accent-glow", "--accent-soft"]) {
        style.removeProperty(prop);
      }
      return;
    }

    const accent = settings.theme === "custom"
      ? normalizeHex(settings.customAccent)
      : (THEME_PRESETS[settings.theme] || THEME_PRESETS.aurora).accent;
    const accent2 = settings.theme === "custom"
      ? shadeHex(accent, -28)
      : (THEME_PRESETS[settings.theme] || THEME_PRESETS.aurora).accent2;

    style.setProperty("--accent", accent);
    style.setProperty("--accent-2", accent2);
    style.setProperty("--accent-glow", rgbaFromHex(accent, 0.36));
    style.setProperty("--accent-soft", rgbaFromHex(accent, 0.13));
  }

  function applyLook() {
    document.body.dataset.theme = settings.theme;
    document.body.dataset.led = settings.ledStyle;
    document.body.dataset.analog = settings.analogStyle;
    applyTheme();

    if (el.customThemeSwatch) {
      const accent = normalizeHex(settings.customAccent);
      el.customThemeSwatch.style.setProperty("--sw1", accent);
      el.customThemeSwatch.style.setProperty("--sw2", shadeHex(accent, -28));
    }
  }

  function syncSegment(container, key) {
    if (!container) return;
    for (const button of $$("button[data-value]", container)) {
      const active = button.dataset.value === settings[key];
      button.classList.toggle("is-selected", active);
      button.setAttribute("aria-pressed", String(active));
    }
  }

  function syncLookUi() {
    if (el.themeValue) el.themeValue.textContent = THEME_LABELS[settings.theme] || "Duo seat colors";
    if (el.accentColor) el.accentColor.value = normalizeHex(settings.customAccent);

    for (const chip of $$(".theme-chip", el.themeGrid)) {
      const active = chip.dataset.theme === settings.theme;
      chip.classList.toggle("is-selected", active);
      chip.setAttribute("aria-pressed", String(active));
    }

    syncSegment(el.ledStyle, "ledStyle");
    syncSegment(el.analogStyle, "analogStyle");
    if (el.ledStyleValue) el.ledStyleValue.textContent = LED_LABELS[settings.ledStyle] || "Glow";
    if (el.analogStyleValue) el.analogStyleValue.textContent = ANALOG_LABELS[settings.analogStyle] || "Halo";
    applyLook();
  }

  function syncControllerBgUi() {
    if (!el.controllerBgValue) return;
    const labels = { none: "None", grid: "Cyber grid", circuit: "Neon circuit", pulse: "Glow rings" };
    el.controllerBgValue.textContent = labels[settings.controllerBg] || "None";
    document.body.setAttribute("data-bg", settings.controllerBg);
    for (const chip of $$(".theme-chip", el.controllerBgGrid)) {
      const active = chip.dataset.bg === settings.controllerBg;
      chip.classList.toggle("is-selected", active);
      chip.setAttribute("aria-pressed", String(active));
    }
  }

  function setupSegment(container) {
    if (!container) return;
    container.addEventListener("click", (event) => {
      const button = event.target instanceof Element
        ? event.target.closest("button[data-value]")
        : null;
      if (!button || !container.contains(button)) return;
      const key = container === el.ledStyle ? "ledStyle" : "analogStyle";
      settings[key] = button.dataset.value;
      saveSettings();
      syncLookUi();
      haptic(7);
    });
  }

  el.controllerBgGrid.addEventListener("click", (event) => {
    const chip = event.target instanceof Element ? event.target.closest(".theme-chip") : null;
    if (!chip || !el.controllerBgGrid.contains(chip)) return;
    const bg = chip.dataset.bg;
    if (!bg) return;
    settings.controllerBg = bg;
    saveSettings();
    syncControllerBgUi();
    haptic(7);
  });

  el.stickyToggle.addEventListener("change", () => {
    settings.stickyButtons.enabled = el.stickyToggle.checked;
    if (!settings.stickyButtons.enabled) {
      state.stickyState = {};
      for (const control of $$("[data-button]")) {
        control.classList.remove("is-sticky");
      }
    }
    saveSettings();
    haptic(7);
  });

  el.turboRate.addEventListener("input", () => {
    settings.turboRate = clamp(Number(el.turboRate.value) || 0, 0, 30);
    el.turboValue.textContent = settings.turboRate > 0 ? `${settings.turboRate} Hz` : "Off";
    saveSettings();
  });

  el.stickCurveGrid.addEventListener("click", (event) => {
    const chip = event.target instanceof Element ? event.target.closest(".theme-chip") : null;
    if (!chip || !el.stickCurveGrid.contains(chip)) return;
    const curve = chip.dataset.curve;
    if (!curve) return;
    settings.stickCurve = curve;
    saveSettings();
    syncPlayAidsUi();
    haptic(7);
  });

  el.playAidsReset.addEventListener("click", () => {
    settings.stickyButtons = { ...DEFAULTS.stickyButtons };
    settings.turboRate = DEFAULTS.turboRate;
    settings.stickCurve = DEFAULTS.stickCurve;
    state.stickyState = {};
    for (const control of $$("[data-button]")) {
      control.classList.remove("is-sticky");
    }
    syncPlayAidsUi();
    saveSettings();
    haptic(12);
  });

  el.pesPreset.addEventListener("click", () => {
    // Optimal one-tap setup for PES 2017:
    // - Sticky buttons ON (sprint without holding)
    // - Turbo 12 Hz (rapid shooting / passing)
    // - Exponential stick curve (fine dribbling at low speeds)
    // - Digital triggers ON (full-power shot/pass on tap)
    settings.stickyButtons = { ...DEFAULTS.stickyButtons, enabled: true };
    settings.turboRate = 12;
    settings.stickCurve = "exponential";
    settings.digitalTriggers = true;
    el.digitalTriggers.checked = true;
    syncPlayAidsUi();
    saveSettings();
    showToast("PES 2017 preset applied");
    haptic(12);
  });

  const controlBySource = new Map();
  for (const node of $$("[data-button]")) controlBySource.set(node.dataset.button, node);
  for (const node of $$("[data-control]")) controlBySource.set(node.dataset.control, node);

  function updateMapPreview() {
    for (const [source, control] of controlBySource) {
      const action = settings.map[source] || source;
      if (action !== source && ACTION_LABELS[action]) {
        control.dataset.mapLabel = ACTION_LABELS[action];
      } else {
        delete control.dataset.mapLabel;
      }
      const label = MAP_SOURCE_LABELS[source] || source;
      control.setAttribute(
        "aria-label",
        action === source ? label : `${label} (sends ${ACTION_LABELS[action] || action})`,
      );
    }
  }

  function buildMapGroup(container, sources) {
    if (!container) return;
    container.replaceChildren();
    for (const source of sources) {
      const row = document.createElement("label");
      row.className = "map-row";

      const name = document.createElement("span");
      name.className = "map-name";
      name.textContent = MAP_SOURCE_SHORT[source] || source;

      const select = document.createElement("select");
      select.className = "map-select";
      select.dataset.mapSource = source;
      select.setAttribute("aria-label", MAP_SOURCE_LABELS[source] || source);
      for (const target of MAP_SOURCES) {
        const option = document.createElement("option");
        option.value = target;
        option.textContent = ACTION_LABELS[target];
        select.append(option);
      }
      select.value = settings.map[source] || source;
      select.addEventListener("change", () => {
        const target = select.value;
        if (!hasOwn(ACTION_LABELS, target)) return;
        settings.map[source] = target;
        saveSettings();
        updateMapPreview();
        haptic(6);
      });

      row.append(name, select);
      container.append(row);
    }
  }

  function buildMapUi() {
    buildMapGroup(el.buttonMap, MAP_SOURCES.slice(0, 8));
    buildMapGroup(el.buttonMapMore, MAP_SOURCES.slice(8));
  }

  function syncMapUi() {
    for (const select of $$("select[data-map-source]")) {
      const source = select.dataset.mapSource;
      if (source && settings.map[source]) select.value = settings.map[source];
    }
    updateMapPreview();
  }

  function haptic(ms = 8) {
    if (!settings.haptics || typeof navigator.vibrate !== "function") return;
    try {
      navigator.vibrate(ms);
    } catch {
      /* vibration is a nice-to-have */
    }
  }

  function hapticRumble(weak, strong) {
    if (!settings.haptics || typeof navigator.vibrate !== "function") return;
    const intensity = Math.max(weak || 0, strong || 0);
    try {
      if (intensity <= 0) {
        navigator.vibrate(0);
      } else {
        navigator.vibrate(30 + Math.round((intensity / 255) * 90));
      }
    } catch {
      /* ignore */
    }
  }

  function showToast(message) {
    window.clearTimeout(state.toastTimer);
    el.toast.textContent = message;
    el.toast.classList.add("is-show");
    state.toastTimer = window.setTimeout(() => {
      el.toast.classList.remove("is-show");
    }, 2800);
  }

  function show(node) {
    if (node) node.classList.remove("is-hidden");
  }

  function hide(node) {
    if (node) node.classList.add("is-hidden");
  }

  function canPlay() {
    return state.connection === "online" && state.slot > 0;
  }

  /* ---------- connection indicator ---------- */

  function setConnection(status) {
    state.connection = status;
    el.connPill.classList.toggle("is-online", status === "online");
    el.connPill.classList.toggle("is-offline", status === "offline");

    let label = "LINKING";
    if (status === "online") label = state.slot ? `P${state.slot} · LINKED` : "ONLINE";
    if (status === "offline") label = "OFFLINE";
    el.connText.textContent = label;

    el.lobbyConn.classList.toggle("is-online", status === "online");
    el.lobbyConn.classList.toggle("is-offline", status === "offline");
    const lobbyLabel = el.lobbyConn.querySelector("span");
    if (lobbyLabel) {
      lobbyLabel.textContent =
        status === "online"
          ? "CONNECTED TO PC"
          : status === "linking"
            ? "CONNECTING TO PC…"
            : "PC UNREACHABLE · RETRYING";
    }

    if (status !== "online") {
      el.latencyPill.classList.add("is-hidden");
      el.sheetLatency.textContent = "—";
    }
  }

  function updateSeatBadge() {
    if (state.slot > 0) {
      el.seatBadge.textContent = `P${state.slot}`;
      show(el.seatBadge);
      el.sheetSeat.textContent = `P${state.slot}`;
    } else {
      hide(el.seatBadge);
      el.sheetSeat.textContent = "—";
    }
  }

  function setCardPending(slot) {
    const card = el.seatCards.find((node) => Number(node.dataset.slot) === slot);
    if (!card) return;
    const status = $("[data-seat-status]", card);
    const label = $("[data-seat-label]", status);
    status.className = "seat-status";
    label.textContent = "LINKING TO SEAT…";
  }

  function renderSeats() {
    for (const card of el.seatCards) {
      const slot = Number(card.dataset.slot);
      const status = $("[data-seat-status]", card);
      const label = $("[data-seat-label]", status);
      const cta = $("[data-seat-cta]", card);
      const mine = state.slot === slot;
      const occupied = Boolean(state.seats[slot - 1]);

      status.classList.remove("is-free", "is-taken", "is-mine");
      card.classList.toggle("is-mine", mine);

      if (state.connection === "offline") {
        label.textContent = "PC OFFLINE · RETRYING";
        cta.textContent = "WAITING FOR LINK";
      } else if (mine) {
        status.classList.add("is-mine");
        label.textContent = "YOU'RE IN · READY";
        cta.textContent = "RESUME CONTROLLER";
      } else if (state.joinBusy && state.pendingJoin?.slot === slot) {
        label.textContent = "LINKING TO SEAT…";
        cta.textContent = "PLEASE WAIT";
      } else if (occupied) {
        status.classList.add("is-taken");
        label.textContent = "OCCUPIED · TAKE OVER";
        cta.textContent = "TAKE OVER SEAT";
      } else {
        status.classList.add("is-free");
        label.textContent = "OPEN · TAP TO JOIN";
        cta.textContent = "TAKE THIS SEAT";
      }
    }
  }

  /* ---------- websocket link ---------- */

  function send(message) {
    if (!state.ws || state.ws.readyState !== WebSocket.OPEN) return false;
    try {
      state.ws.send(JSON.stringify(message));
      return true;
    } catch {
      return false;
    }
  }

  function connect() {
    if (state.ws && (state.ws.readyState === WebSocket.OPEN || state.ws.readyState === WebSocket.CONNECTING)) {
      return;
    }
    window.clearTimeout(state.reconnectTimer);
    state.reconnectTimer = 0;
    setConnection("linking");

    const protocol = location.protocol === "https:" ? "wss:" : "ws:";
    let socket;
    try {
      socket = new WebSocket(`${protocol}//${location.host}/ws`);
    } catch {
      handleClose();
      return;
    }
    state.ws = socket;

    socket.addEventListener("open", () => {
      if (state.ws !== socket) return;
      state.reconnectDelay = 700;
      setConnection("linking");
    });

    socket.addEventListener("message", (event) => {
      if (state.ws !== socket) return;
      let message;
      try {
        message = JSON.parse(event.data);
      } catch {
        return;
      }
      handleMessage(message);
    });

    socket.addEventListener("close", () => {
      if (state.ws !== socket) return;
      handleClose();
    });

    socket.addEventListener("error", () => {
      try {
        socket.close();
      } catch {
        /* close event drives the retry */
      }
    });
  }

  function scheduleReconnect() {
    if (state.reconnectTimer) return;
    const delay = state.reconnectDelay;
    state.reconnectDelay = Math.min(Math.round(state.reconnectDelay * 1.65), 5000);
    state.reconnectTimer = window.setTimeout(() => {
      state.reconnectTimer = 0;
      connect();
    }, delay);
  }

  function handleClose() {
    const hadSlot = state.slot > 0;
    if (hadSlot) state.rejoinSlot = state.slot;
    state.ws = null;
    state.slot = 0;
    state.joinBusy = false;
    state.autoJoining = false;
    state.pendingJoin = null;
    state.pendingTakeover = 0;
    stopPings();
    releaseAllInputs(true);
    updateSeatBadge();
    hide(el.takeover);
    setConnection("offline");
    renderSeats();
    el.latencyPill.classList.add("is-hidden");

    if (hadSlot && state.everOnline) {
      hide(el.lobby);
      show(el.reconnect);
      el.gamepad.setAttribute("aria-hidden", "true");
    }
    scheduleReconnect();
  }

  function handleMessage(message) {
    switch (message.type) {
      case "welcome": {
        state.clientId = Number(message.client_id) || 0;
        state.everOnline = true;
        state.reconnectDelay = 700;
        state.lastPongAt = performance.now();
        updateSeats(message.seats);
        setConnection("online");
        updateSeatBadge();
        startPings();
        if (state.rejoinSlot > 0) {
          state.autoJoining = true;
          requestJoin(state.rejoinSlot, false);
        } else if (state.pendingJoin) {
          const pending = state.pendingJoin;
          requestJoin(pending.slot, pending.force);
        }
        break;
      }
      case "lobby": {
        updateSeats(message.seats);
        break;
      }
      case "joined": {
        handleJoined(Number(message.slot));
        break;
      }
      case "rejected": {
        handleRejected(message);
        break;
      }
      case "left": {
        state.slot = 0;
        state.rejoinSlot = 0;
        state.joinBusy = false;
        state.pendingJoin = null;
        delete document.body.dataset.slot;
        updateSeatBadge();
        renderSeats();
        break;
      }
      case "kicked": {
        if (Number(message.client_id) === state.clientId) {
          const lost = state.slot || Number(message.slot) || 1;
          state.slot = 0;
          state.rejoinSlot = 0;
          state.joinBusy = false;
          state.autoJoining = false;
          state.pendingJoin = null;
          state.pendingTakeover = 0;
          delete document.body.dataset.slot;
          updateSeatBadge();
          renderSeats();
          hide(el.takeover);
          hide(el.reconnect);
          show(el.lobby);
          el.gamepad.setAttribute("aria-hidden", "true");
          closeSheet();
          showToast(`Player ${lost} was taken over by another phone.`);
          haptic(45);
        }
        break;
      }
      case "rumble": {
        if (Number(message.slot) === state.slot) {
          hapticRumble(Number(message.weak) || 0, Number(message.strong) || 0);
        }
        break;
      }
      case "pong": {
        const sentAt = Number(message.client_ms);
        if (Number.isFinite(sentAt) && sentAt > 0) {
          const sample = Math.max(1, performance.now() - sentAt);
          state.rttSamples.push(sample);
          if (state.rttSamples.length > 8) state.rttSamples.shift();
          const sorted = state.rttSamples.slice().sort((a, b) => a - b);
          const median = sorted[Math.floor(sorted.length / 2)];
          const min = Math.round(sorted[0]);
          const max = Math.round(sorted[sorted.length - 1]);
          state.rtt = median;
          showLatency(Math.max(1, Math.round(median)), {
            min,
            max,
            jitter: max - min,
          });
        }
        state.lastPongAt = performance.now();
        break;
      }
      default:
        break;
    }
  }

  function updateSeats(seats) {
    if (!Array.isArray(seats)) return;
    const next = [false, false];
    for (const seat of seats) {
      const index = Number(seat?.slot) - 1;
      if (index === 0 || index === 1) next[index] = Boolean(seat.connected);
    }
    state.seats = next;
    renderSeats();
  }

  function showLatency(ms, stats) {
    el.latencyValue.textContent = String(ms);
    show(el.latencyPill);
    el.sheetLatency.textContent = `${ms} ms`;
    if (stats) {
      el.latencyPill.title = `min ${stats.min} · median ${ms} · max ${stats.max} ms`;
      el.sheetJitter.textContent = `${stats.jitter} ms`;
      el.linkTip.classList.toggle("is-hidden", ms < 120 && stats.jitter < 100);
    }
  }

  function startPings() {
    if (state.pingTimer) return;
    state.lastPongAt = performance.now();
    state.rttSamples = [];
    state.pingTimer = window.setInterval(() => {
      if (!state.ws || state.ws.readyState !== WebSocket.OPEN) return;
      if (performance.now() - state.lastPongAt > 8000) {
        try {
          state.ws.close();
        } catch {
          /* ignore */
        }
        return;
      }
      send({ type: "ping", id: state.pingId++, t: performance.now() });
    }, 1000);
  }

  function stopPings() {
    if (state.pingTimer) {
      window.clearInterval(state.pingTimer);
      state.pingTimer = 0;
    }
    state.rtt = null;
    state.rttSamples = [];
    el.latencyPill.classList.add("is-hidden");
    el.latencyPill.removeAttribute("title");
    el.sheetLatency.textContent = "—";
    el.sheetJitter.textContent = "—";
    el.linkTip.classList.add("is-hidden");
  }

  /* ---------- seats & joining ---------- */

  function requestJoin(slot, force = false) {
    if (slot !== 1 && slot !== 2) return;
    if (state.joinBusy) return;
    if (state.slot === slot) {
      hide(el.lobby);
      show(el.gamepad);
      el.gamepad.setAttribute("aria-hidden", "false");
      return;
    }

    state.pendingJoin = { slot, force };
    state.joinBusy = true;
    setCardPending(slot);
    renderSeats();

    if (!send({ type: "join", slot, force })) {
      state.joinBusy = false;
      showToast("Waiting for the PC link…");
      if (state.reconnectTimer) {
        window.clearTimeout(state.reconnectTimer);
        state.reconnectTimer = 0;
      }
      connect();
    }
  }

  function handleJoined(slot) {
    if (slot !== 1 && slot !== 2) return;
    state.slot = slot;
    state.rejoinSlot = slot;
    state.joinBusy = false;
    state.autoJoining = false;
    state.pendingJoin = null;
    state.pendingTakeover = 0;
    document.body.dataset.slot = String(slot);
    updateSeatBadge();
    updateSeats(
      state.seats.map((connected, index) => ({
        slot: index + 1,
        connected: connected || index + 1 === slot,
      })),
    );
    hide(el.lobby);
    hide(el.reconnect);
    hide(el.takeover);
    show(el.gamepad);
    el.gamepad.setAttribute("aria-hidden", "false");
    setConnection("online");
    haptic(14);
  }

  function handleRejected(message) {
    const slot = Number(message.slot) || 0;
    const wasForce = state.pendingJoin?.force === true;
    const wasAuto = state.autoJoining;
    state.joinBusy = false;
    state.autoJoining = false;
    state.pendingJoin = null;
    updateSeats(message.seats);
    renderSeats();

    if (message.reason === "invalid_slot") {
      showToast("That player seat is not available.");
      return;
    }

    if (wasAuto) {
      state.rejoinSlot = 0;
      hide(el.reconnect);
      show(el.lobby);
      delete document.body.dataset.slot;
      updateSeatBadge();
      setConnection(state.ws ? "online" : "offline");
      showToast(`Could not reclaim Player ${slot}; the seat is in use.`);
      return;
    }

    if (message.reason === "seat_taken" && !wasForce) {
      openTakeover(slot);
      return;
    }

    showToast("Could not take the seat. Try again.");
  }

  function openTakeover(slot) {
    state.pendingTakeover = slot;
    el.takeoverTitle.textContent = `Take over Player ${slot}?`;
    show(el.takeover);
    haptic(10);
  }

  function leaveSeat() {
    if (!state.slot) return;
    const slot = state.slot;
    if (send({ type: "leave" })) {
      /* the server clears the seat input immediately */
    }
    state.slot = 0;
    state.rejoinSlot = 0;
    state.joinBusy = false;
    state.autoJoining = false;
    state.pendingJoin = null;
    state.pendingTakeover = 0;
    delete document.body.dataset.slot;
    releaseAllInputs(true);
    updateSeatBadge();
    closeSheet();
    closeTakeover();
    renderSeats();
    show(el.lobby);
    hide(el.reconnect);
    hide(el.gamepad);
    el.gamepad.setAttribute("aria-hidden", "true");
    setConnection(state.ws && state.ws.readyState === WebSocket.OPEN ? "online" : "offline");
    showToast(`You left Player ${slot}.`);
  }

  function closeTakeover() {
    state.pendingTakeover = 0;
    hide(el.takeover);
  }

  function backToLobby() {
    state.slot = 0;
    state.rejoinSlot = 0;
    state.joinBusy = false;
    state.autoJoining = false;
    state.pendingJoin = null;
    closeTakeover();
    hide(el.reconnect);
    hide(el.gamepad);
    el.gamepad.setAttribute("aria-hidden", "true");
    show(el.lobby);
    delete document.body.dataset.slot;
    updateSeatBadge();
    renderSeats();
  }

  el.seatCards.forEach((card) => {
    card.addEventListener("click", () => {
      const slot = Number(card.dataset.slot);
      if (!slot) return;
      if (state.slot === slot) {
        hide(el.lobby);
        el.gamepad.setAttribute("aria-hidden", "false");
        return;
      }
      haptic(8);
      if (state.seats[slot - 1]) {
        openTakeover(slot);
      } else {
        requestJoin(slot, false);
      }
    });
  });

  el.takeoverCancel.addEventListener("click", closeTakeover);
  el.takeoverConfirm.addEventListener("click", () => {
    const slot = state.pendingTakeover;
    closeTakeover();
    if (slot) requestJoin(slot, true);
  });
  el.takeover.addEventListener("click", (event) => {
    if (event.target === el.takeover) closeTakeover();
  });

  el.retryBtn.addEventListener("click", () => {
    window.clearTimeout(state.reconnectTimer);
    state.reconnectTimer = 0;
    if (state.ws) {
      try {
        state.ws.close();
      } catch {
        /* ignore */
      }
      state.ws = null;
    }
    connect();
  });

  el.backToLobby.addEventListener("click", backToLobby);
  el.leaveBtn.addEventListener("click", leaveSeat);

  el.keyboardHintBtn.addEventListener("click", () => {
    el.keyboardHint.classList.toggle("is-hidden");
  });

  /* ---------- fullscreen, sheet, orientation ---------- */

  function syncFullscreenButton() {
    const active = Boolean(document.fullscreenElement);
    el.sheetFullscreen.textContent = active ? "Exit fullscreen" : "Enter fullscreen";
    el.fullscreenBtn.setAttribute("aria-label", active ? "Exit fullscreen" : "Enter fullscreen");
  }

  async function toggleFullscreen() {
    try {
      if (document.fullscreenElement) {
        await document.exitFullscreen();
      } else {
        const root = document.documentElement;
        if (root.requestFullscreen) {
          await root.requestFullscreen({ navigationUI: "hide" });
        }
        if (window.screen?.orientation?.lock) {
          try {
            await window.screen.orientation.lock("landscape");
          } catch {
            /* desktop browsers and iOS may refuse */
          }
        }
      }
    } catch {
      showToast("Fullscreen is not available in this browser.");
    }
    syncFullscreenButton();
  }

  el.fullscreenBtn.addEventListener("click", toggleFullscreen);
  el.sheetFullscreen.addEventListener("click", toggleFullscreen);
  document.addEventListener("fullscreenchange", syncFullscreenButton);

  function openSheet() {
    if (state.arranging) return;
    releaseAllInputs(true);
    show(el.sheetBackdrop);
    el.sheet.classList.add("is-open");
    el.sheet.setAttribute("aria-hidden", "false");
    requestAnimationFrame(() => el.sheetBackdrop.classList.add("is-open"));
  }

  function closeSheet() {
    el.sheet.classList.remove("is-open");
    el.sheet.setAttribute("aria-hidden", "true");
    el.sheetBackdrop.classList.remove("is-open");
    window.setTimeout(() => {
      if (!el.sheet.classList.contains("is-open")) hide(el.sheetBackdrop);
    }, 280);
  }

  el.settingsBtn.addEventListener("click", openSheet);
  el.sheetClose.addEventListener("click", closeSheet);
  el.sheetBackdrop.addEventListener("click", closeSheet);

  document.addEventListener("keydown", (event) => {
    if (event.key === "Escape") {
      if (state.arranging) {
        exitArrangeMode();
      } else if (!el.takeover.classList.contains("is-hidden")) {
        closeTakeover();
      } else if (el.sheet.classList.contains("is-open")) {
        closeSheet();
      }
    }
  });

  function applyLayout() {
    const root = document.documentElement.style;
    root.setProperty("--stick-l-scale", String(settings.sizeStickL / 100));
    root.setProperty("--dpad-scale", String(settings.sizeDpad / 100));
    root.setProperty("--stick-r-scale", String(settings.sizeStickR / 100));
    root.setProperty("--face-scale", String(settings.sizeFace / 100));
    root.setProperty("--shoulder-scale", String(settings.sizeShoulder / 100));
    root.setProperty("--stack-gap", `${settings.stackGap}px`);
    fitLayout();
    applyPositions();
    applyScales();
  }

  function moveNodes() {
    return $$("[data-move]", el.gamepad);
  }

  function scalableNodes() {
    return $$("[data-move]", el.gamepad);
  }

  function scaleKeyForNode(node) {
    const btn = node.dataset.button;
    const ctrl = node.dataset.control;
    const move = node.dataset.move;
    if (btn === "y" || btn === "x" || btn === "b" || btn === "a") {
      return FACE_SCALE_KEY;
    }
    if (move === "dpad" || move === "stickL" || move === "stickR" || move === "utility") {
      return move;
    }
    if (btn) {
      const map = { lb: "lb", rb: "rb", l3: "l3", back: "view", start: "menu", guide: "guide", r3: "r3" };
      return map[btn];
    }
    if (ctrl) {
      const map = { lt: "lt", rt: "rt" };
      return map[ctrl];
    }
    return null;
  }

  function applyScales() {
    for (const node of scalableNodes()) {
      const key = scaleKeyForNode(node);
      if (key === FACE_SCALE_KEY) {
        // Face buttons are scaled as one cluster below, never one by one.
        node.style.transform = "";
        node.style.transformOrigin = "";
        delete node.dataset.scale;
        continue;
      }
      const scale = key ? settings.scales[key] : undefined;
      if (!scale || scale === 100) {
        node.style.transform = "";
        node.style.transformOrigin = "";
        delete node.dataset.scale;
        continue;
      }
      const s = scale / 100;
      node.style.transform = `scale(${s})`;
      node.style.transformOrigin = "center";
      node.dataset.scale = s.toFixed(2);
    }

    const faceCluster = $(".face", el.gamepad);
    if (!faceCluster) return;
    const faceScale = settings.scales[FACE_SCALE_KEY];
    if (!faceScale || faceScale === 100) {
      faceCluster.style.removeProperty("--face-arrange-scale");
      delete faceCluster.dataset.scale;
      return;
    }
    // Resize the cluster through layout instead of transform: the diamond
    // grows around its own centre and keeps its place in the pad.
    faceCluster.style.setProperty("--face-arrange-scale", String(faceScale / 100));
    faceCluster.dataset.scale = (faceScale / 100).toFixed(2);
  }

  // Saved positions are fractions of the pad area, so a layout built in one
  // orientation still fits after rotating the phone or changing sizes.
  function applyPositions() {
    const nodes = moveNodes();
    if (!nodes.length) return;
    const pad = el.gamepad.getBoundingClientRect();
    if (pad.width < 1 || pad.height < 1) return;

    // Capture natural (unscaled) sizes on first run so scaling always
    // multiplies from the original, not a previously scaled size.
    for (const node of nodes) {
      if (!node.dataset.baseW) {
        const computed = getComputedStyle(node);
        node.dataset.baseW = computed.width;
        node.dataset.baseH = computed.height;
      }
    }

    for (const node of nodes) node.style.translate = "none";
    void el.gamepad.offsetHeight;

    for (const node of nodes) {
      const pos = settings.positions[node.dataset.move];
      if (!pos) {
        node.style.translate = "";
        continue;
      }
      node.style.translate = `${(pos.x * pad.width).toFixed(2)}px ${(pos.y * pad.height).toFixed(2)}px`;
    }

    // Face buttons are one group: a single shared position keeps the diamond
    // together no matter which of A, B, X or Y was dragged.
    const facePos = FACE_MOVE_KEYS.map((k) => settings.positions[k]).find(Boolean);
    if (facePos) {
      for (const k of FACE_MOVE_KEYS) settings.positions[k] = { ...facePos };
      for (const node of nodes) {
        if (FACE_MOVE_KEYS.includes(node.dataset.move)) {
          node.style.translate = `${(facePos.x * pad.width).toFixed(2)}px ${(facePos.y * pad.height).toFixed(2)}px`;
        }
      }
    }

    // A moved control can push past the pad edge. Clamp each control (and the
    // face cluster as one unit) so nothing becomes unreachable.
    const groups = [];
    for (const node of nodes) {
      const key = node.dataset.move;
      if (FACE_MOVE_KEYS.includes(key)) continue;
      groups.push({ nodes: [node], keys: [key] });
    }
    const faceNodes = nodes.filter((node) => FACE_MOVE_KEYS.includes(node.dataset.move));
    if (faceNodes.length) groups.push({ nodes: faceNodes, keys: FACE_MOVE_KEYS });

    for (const group of groups) {
      const pos = settings.positions[group.keys[0]];
      if (!pos) continue;
      const boxes = group.nodes.map((node) => node.getBoundingClientRect());
      const left = Math.min(...boxes.map((box) => box.left));
      const right = Math.max(...boxes.map((box) => box.right));
      const top = Math.min(...boxes.map((box) => box.top));
      const bottom = Math.max(...boxes.map((box) => box.bottom));
      const width = right - left;
      const height = bottom - top;
      let dx = 0;
      let dy = 0;
      if (width <= pad.width) {
        if (left < pad.left) dx = pad.left - left;
        else if (right > pad.right) dx = pad.right - right;
      } else {
        dx = pad.left + pad.width / 2 - (left + width / 2);
      }
      if (height <= pad.height) {
        if (top < pad.top) dy = pad.top - top;
        else if (bottom > pad.bottom) dy = pad.bottom - bottom;
      } else {
        dy = pad.top + pad.height / 2 - (top + height / 2);
      }
      if (Math.abs(dx) < 0.5 && Math.abs(dy) < 0.5) continue;
      const nextX = round(pos.x + dx / pad.width);
      const nextY = round(pos.y + dy / pad.height);
      for (const key of group.keys) {
        settings.positions[key] = { x: nextX, y: nextY };
        const node = group.nodes.find((n) => n.dataset.move === key);
        if (node) {
          node.style.translate = `${(nextX * pad.width).toFixed(2)}px ${(nextY * pad.height).toFixed(2)}px`;
        }
      }
    }
  }

  // If the chosen sizes are taller than the screen, shrink the whole pad a
  // little instead of letting the D-pad slide under the shoulder buttons.
  function fitLayout() {
    const root = document.documentElement.style;
    root.setProperty("--fit-scale", "1");
    // Clear moved controls so the fit measures the real, untranslated layout.
    for (const node of moveNodes()) node.style.translate = "none";
    // Force a layout pass so the reset scale is reflected in the measurements.
    void el.gamepad.offsetHeight;

    const sides = [document.querySelector(".side-left"), document.querySelector(".side-right")];
    let overflow = 0;
    let sideHeight = 0;
    for (const side of sides) {
      if (!side) continue;
      const box = side.getBoundingClientRect();
      const first = side.firstElementChild?.getBoundingClientRect();
      if (!first) continue;
      overflow = Math.max(overflow, box.top - first.top);
      sideHeight = Math.max(sideHeight, box.height);
    }
    if (overflow <= 0.5 || sideHeight <= 0) return;

    let fit = clamp((sideHeight - 1) / (sideHeight + overflow), 0.5, 1);
    root.setProperty("--fit-scale", String(fit));

    // Shrinking the shoulders also frees vertical room; refine once.
    const side = sides[0];
    if (side) {
      void el.gamepad.offsetHeight;
      const box = side.getBoundingClientRect();
      const first = side.firstElementChild?.getBoundingClientRect();
      if (first) {
        const residual = box.top - first.top;
        if (residual > 0.5 && box.height > 0) {
          fit = clamp(fit * ((box.height - 1) / (box.height + residual)), 0.5, 1);
          root.setProperty("--fit-scale", String(fit));
        }
      }
    }
  }

  /* ---------- arrange mode ---------- */

  function enterArrangeMode() {
    if (state.arranging) return;
    if (!canPlay()) {
      showToast("Join a player first, then arrange the pad.");
      return;
    }
    releaseAllInputs(true);
    closeSheet();
    state.arranging = true;
    state.selectedMove = null;
    document.body.classList.add("is-arranging");
    show(el.arrangeBar);
    hide(el.arrangeResize);
    applyPositions();
    haptic(10);
  }

  function exitArrangeMode() {
    if (!state.arranging) return;
    endArrangeDrag();
    state.arranging = false;
    state.selectedMove = null;
    document.body.classList.remove("is-arranging");
    hide(el.arrangeBar);
    hide(el.arrangeResize);
    applyLayout();
    saveSettings();
    haptic(10);
  }

  function beginArrangeDrag(event) {
    if (!state.arranging) return;
    if (event.pointerType === "mouse" && event.button !== 0) return;
    event.preventDefault();
    event.stopPropagation();
    if (state.arrangeDrag) return;

    const target = event.target instanceof Element
      ? event.target.closest("[data-move]")
      : null;
    if (!target || !el.gamepad.contains(target)) return;
    const key = target.dataset.move;
    if (!key) return;

    const pad = el.gamepad.getBoundingClientRect();
    const rect = target.getBoundingClientRect();
    const pos = settings.positions[key] || { x: 0, y: 0 };

    // Face buttons move together as one group
    const isFace = FACE_MOVE_KEYS.includes(key);
    const faceNodes = isFace
      ? FACE_MOVE_KEYS.map((k) => $(`[data-move="${k}"]`, el.gamepad)).filter(Boolean)
      : [target];

    state.arrangeDrag = {
      key,
      node: target,
      id: event.pointerId,
      startX: event.clientX,
      startY: event.clientY,
      originX: pos.x,
      originY: pos.y,
      rectLeft: rect.left,
      rectTop: rect.top,
      rectWidth: rect.width,
      rectHeight: rect.height,
      pad,
      moved: false,
      isFace,
      faceNodes,
    };
    haptic(5);
  }

  function moveArrangeDrag(event) {
    const drag = state.arrangeDrag;
    if (!drag || event.pointerId !== drag.id) return;
    event.preventDefault();
    const pad = drag.pad;
    if (pad.width < 1 || pad.height < 1) return;

    let dx = event.clientX - drag.startX;
    let dy = event.clientY - drag.startY;
    if (!drag.moved && Math.hypot(dx, dy) < 3) return;

    drag.moved = true;
    drag.node.classList.add("is-dragging");
    try {
      drag.node.setPointerCapture(event.pointerId);
    } catch {
      /* ignore */
    }

    const left = drag.rectLeft + dx;
    const top = drag.rectTop + dy;
    const clampedLeft = drag.rectWidth <= pad.width
      ? clamp(left, pad.left, pad.right - drag.rectWidth)
      : pad.left + (pad.width - drag.rectWidth) / 2;
    const clampedTop = drag.rectHeight <= pad.height
      ? clamp(top, pad.top, pad.bottom - drag.rectHeight)
      : pad.top + (pad.height - drag.rectHeight) / 2;
    dx = clampedLeft - drag.rectLeft;
    dy = clampedTop - drag.rectTop;

    const nextX = clamp(drag.originX + dx / pad.width, -2, 2);
    const nextY = clamp(drag.originY + dy / pad.height, -2, 2);
    const pos = { x: round(nextX), y: round(nextY) };

    if (drag.isFace) {
      // Move all face buttons together
      for (const f of drag.faceNodes) {
        const fkey = f.dataset.move;
        settings.positions[fkey] = pos;
        f.style.translate = `${(pos.x * pad.width).toFixed(2)}px ${(pos.y * pad.height).toFixed(2)}px`;
      }
    } else {
      settings.positions[drag.key] = pos;
      drag.node.style.translate = `${(pos.x * pad.width).toFixed(2)}px ${(pos.y * pad.height).toFixed(2)}px`;
    }
  }

  function endArrangeDrag(event) {
    const drag = state.arrangeDrag;
    if (!drag) return;
    if (event && event.pointerId !== undefined && event.pointerId !== drag.id) return;
    state.arrangeDrag = null;
    drag.node.classList.remove("is-dragging");
    try {
      if (drag.node.hasPointerCapture?.(drag.id)) {
        drag.node.releasePointerCapture(drag.id);
      }
    } catch {
      /* ignore */
    }
    if (drag.moved) {
      applyPositions();
      saveSettings();
    } else {
      // Tap (no drag) → select this control for resizing
      selectControlForResize(drag.key, drag.node);
    }
  }

  function setupArrangeMode() {
    el.arrangeOpen.addEventListener("click", enterArrangeMode);
    el.arrangeDone.addEventListener("click", exitArrangeMode);
    el.arrangeReset.addEventListener("click", () => {
      settings.positions = {};
      settings.scales = {};
      for (const node of moveNodes()) {
        delete node.dataset.scale;
        node.classList.remove("is-resize-selected");
      }
      state.selectedMove = null;
      hide(el.arrangeResize);
      applyLayout();
      saveSettings();
      haptic(12);
    });
    el.arrangeResizeSlider.addEventListener("input", () => {
      if (!state.selectedMove) return;
      const scale = clamp(Number(el.arrangeResizeSlider.value) || 100, 40, 200);
      settings.scales[state.selectedMove] = scale;
      el.arrangeResizeValue.textContent = `${Math.round(scale)}%`;
      applyScales();
      applyPositions();
      saveSettings();
    });
    el.arrangeResizeClose.addEventListener("click", () => {
      state.selectedMove = null;
      hide(el.arrangeResize);
      for (const node of moveNodes()) node.classList.remove("is-resize-selected");
      haptic(5);
    });
    el.gamepad.addEventListener("pointerdown", beginArrangeDrag, true);
    window.addEventListener("pointermove", moveArrangeDrag, { passive: false });
    window.addEventListener("pointerup", endArrangeDrag);
    window.addEventListener("pointercancel", endArrangeDrag);
    window.addEventListener("blur", () => endArrangeDrag());
  }

  function selectControlForResize(key, node) {
    if (!state.arranging) return;
    const isFace = FACE_MOVE_KEYS.includes(key);
    const scaleKey = isFace ? FACE_SCALE_KEY : key;
    state.selectedMove = scaleKey;
    const scale = settings.scales[scaleKey] || 100;
    el.arrangeResizeSlider.value = String(scale);
    el.arrangeResizeValue.textContent = `${Math.round(scale)}%`;
    const labels = {
      lt: "LT", lb: "LB", rt: "RT", rb: "RB",
      dpad: "D-pad", stickL: "Left stick", stickR: "Right stick",
      face: "All face buttons", utility: "Utility row",
      l3: "L3", view: "View", guide: "Guide", menu: "Menu", r3: "R3",
    };
    el.arrangeResizeLabel.textContent = labels[scaleKey] || scaleKey;
    show(el.arrangeResize);
    // Highlight the whole face group when any face button is selected.
    for (const n of moveNodes()) {
      const selected = isFace
        ? FACE_MOVE_KEYS.includes(n.dataset.move)
        : n === node;
      n.classList.toggle("is-resize-selected", selected);
    }
    haptic(7);
  }

  function applySettingsToUi() {
    el.haptics.checked = settings.haptics;
    el.lowLatency.checked = settings.lowLatency;
    el.deadzone.value = String(settings.deadzone);
    el.deadzoneValue.textContent = `${Math.round(settings.deadzone)}%`;
    el.invertY.checked = settings.invertY;
    el.digitalTriggers.checked = settings.digitalTriggers;
    el.sizeStickL.value = String(settings.sizeStickL);
    el.sizeStickLValue.textContent = `${Math.round(settings.sizeStickL)}%`;
    el.sizeDpad.value = String(settings.sizeDpad);
    el.sizeDpadValue.textContent = `${Math.round(settings.sizeDpad)}%`;
    el.sizeStickR.value = String(settings.sizeStickR);
    el.sizeStickRValue.textContent = `${Math.round(settings.sizeStickR)}%`;
    el.sizeFace.value = String(settings.sizeFace);
    el.sizeFaceValue.textContent = `${Math.round(settings.sizeFace)}%`;
    el.sizeShoulder.value = String(settings.sizeShoulder);
    el.sizeShoulderValue.textContent = `${Math.round(settings.sizeShoulder)}%`;
    el.stackGap.value = String(settings.stackGap);
    el.stackGapValue.textContent = `${Math.round(settings.stackGap)} px`;
    syncControllerBgUi();
    syncLookUi();
    syncMapUi();
    applyLayout();
    syncPlayAidsUi();
  }

  function syncPlayAidsUi() {
    el.stickyToggle.checked = settings.stickyButtons.enabled === true;
    el.turboRate.value = String(settings.turboRate);
    el.turboValue.textContent = settings.turboRate > 0 ? `${settings.turboRate} Hz` : "Off";
    for (const chip of $$(".theme-chip", el.stickCurveGrid)) {
      const active = chip.dataset.curve === settings.stickCurve;
      chip.classList.toggle("is-selected", active);
      chip.setAttribute("aria-pressed", String(active));
    }
  }

  function bindSizeSlider(input, valueEl, key) {
    input.addEventListener("input", () => {
      settings[key] = clamp(Number(input.value) || 100, 60, SIZE_MAX[key] ?? 130);
      valueEl.textContent = `${Math.round(settings[key])}%`;
      applyLayout();
      saveSettings();
    });
  }

  el.haptics.addEventListener("change", () => {
    settings.haptics = el.haptics.checked;
    saveSettings();
    if (settings.haptics) haptic(12);
  });

  el.lowLatency.addEventListener("change", () => {
    settings.lowLatency = el.lowLatency.checked;
    saveSettings();
  });

  el.deadzone.addEventListener("input", () => {
    settings.deadzone = clamp(Number(el.deadzone.value) || 0, 0, 30);
    el.deadzoneValue.textContent = `${Math.round(settings.deadzone)}%`;
    saveSettings();
  });

  el.invertY.addEventListener("change", () => {
    settings.invertY = el.invertY.checked;
    saveSettings();
  });

  el.digitalTriggers.addEventListener("change", () => {
    settings.digitalTriggers = el.digitalTriggers.checked;
    saveSettings();
  });

  el.themeGrid.addEventListener("click", (event) => {
    const chip = event.target instanceof Element ? event.target.closest(".theme-chip") : null;
    if (!chip || !el.themeGrid.contains(chip)) return;
    const theme = chip.dataset.theme;
    if (!theme) return;
    settings.theme = theme;
    saveSettings();
    syncLookUi();
    haptic(7);
  });

  function applyCustomAccent() {
    settings.customAccent = normalizeHex(el.accentColor.value);
    settings.theme = "custom";
    saveSettings();
    syncLookUi();
  }

  el.accentColor.addEventListener("input", applyCustomAccent);
  el.accentColor.addEventListener("change", applyCustomAccent);

  setupSegment(el.ledStyle);
  setupSegment(el.analogStyle);

  el.lookReset.addEventListener("click", () => {
    settings.theme = DEFAULTS.theme;
    settings.customAccent = DEFAULTS.customAccent;
    settings.ledStyle = DEFAULTS.ledStyle;
    settings.analogStyle = DEFAULTS.analogStyle;
    settings.digitalTriggers = DEFAULTS.digitalTriggers;
    applySettingsToUi();
    saveSettings();
    haptic(12);
  });

  el.mapReset.addEventListener("click", () => {
    settings.map = { ...DEFAULT_MAP };
    syncMapUi();
    saveSettings();
    haptic(12);
  });

  bindSizeSlider(el.sizeStickL, el.sizeStickLValue, "sizeStickL");
  bindSizeSlider(el.sizeDpad, el.sizeDpadValue, "sizeDpad");
  bindSizeSlider(el.sizeStickR, el.sizeStickRValue, "sizeStickR");
  bindSizeSlider(el.sizeFace, el.sizeFaceValue, "sizeFace");
  bindSizeSlider(el.sizeShoulder, el.sizeShoulderValue, "sizeShoulder");

  el.stackGap.addEventListener("input", () => {
    settings.stackGap = clamp(Number(el.stackGap.value) || 0, 0, 28);
    el.stackGapValue.textContent = `${Math.round(settings.stackGap)} px`;
    applyLayout();
    saveSettings();
  });

  el.layoutReset.addEventListener("click", () => {
    settings.sizeStickL = DEFAULTS.sizeStickL;
    settings.sizeDpad = DEFAULTS.sizeDpad;
    settings.sizeStickR = DEFAULTS.sizeStickR;
    settings.sizeFace = DEFAULTS.sizeFace;
    settings.sizeShoulder = DEFAULTS.sizeShoulder;
    settings.stackGap = DEFAULTS.stackGap;
    settings.positions = {};
    settings.scales = {};
    settings.controllerBg = DEFAULTS.controllerBg;
    for (const node of moveNodes()) {
      delete node.dataset.scale;
    }
    applySettingsToUi();
    saveSettings();
    haptic(12);
  });

  function dismissRotate() {
    state.rotateDismissed = true;
    try {
      sessionStorage.setItem("duopad.rotateDismissed", "1");
    } catch {
      /* ignore */
    }
    hide(el.rotate);
  }

  el.rotateDismiss.addEventListener("click", dismissRotate);

  function checkOrientation() {
    const portrait = window.matchMedia("(orientation: portrait)").matches;
    if (portrait && !state.rotateDismissed) {
      show(el.rotate);
    } else {
      hide(el.rotate);
    }
  }

  window.addEventListener("orientationchange", () => {
    window.setTimeout(checkOrientation, 250);
  });
  window.addEventListener("resize", checkOrientation);
  window.addEventListener("resize", applyLayout);

  /* ---------- sticks ---------- */

  function setupStick(stickEl, axis) {
    const knob = $(".stick-knob", stickEl);
    let pointerId = null;
    let radius = 1;
    let settleTimer = 0;

    const moveKnob = (x, y, animate) => {
      window.clearTimeout(settleTimer);
      if (animate) {
        knob.style.transition = "transform 150ms cubic-bezier(0.22, 1, 0.36, 1)";
        settleTimer = window.setTimeout(() => {
          knob.style.transition = "none";
        }, 170);
      } else {
        knob.style.transition = "none";
      }
      knob.style.transform = `translate(${x.toFixed(2)}px, ${y.toFixed(2)}px)`;
    };

    const apply = (clientX, clientY) => {
      const rect = stickEl.getBoundingClientRect();
      const centerX = rect.left + rect.width / 2;
      const centerY = rect.top + rect.height / 2;
      let dx = clientX - centerX;
      let dy = clientY - centerY;
      const length = Math.hypot(dx, dy);
      if (length > radius) {
        dx = (dx / length) * radius;
        dy = (dy / length) * radius;
      }
      const nx = dx / radius;
      const ny = dy / radius;
      const magnitude = Math.min(1, Math.hypot(nx, ny));
      const dz = settings.deadzone / 100;
      let scale = 0;
      if (magnitude > dz && magnitude > 0.0001) {
        scale = Math.min(1, (magnitude - dz) / (1 - dz)) / magnitude;
      }
      sticks[axis].x = clampAxis(nx * scale);
      sticks[axis].y = clampAxis(-ny * scale);
      moveKnob(dx, dy, false);
    };

    const reset = () => {
      pointerId = null;
      sticks[axis].x = 0;
      sticks[axis].y = 0;
      sticks[axis].active = false;
      stickEl.classList.remove("is-active");
      moveKnob(0, 0, true);
    };
    resetters.push(reset);

    stickEl.addEventListener("pointerdown", (event) => {
      if (!canPlay() || pointerId !== null) return;
      if (event.pointerType === "mouse" && event.button !== 0) return;
      pointerId = event.pointerId;
      sticks[axis].active = true;
      stickEl.classList.add("is-active");
      const rect = stickEl.getBoundingClientRect();
      radius = Math.max(16, (Math.min(rect.width, rect.height) - knob.offsetWidth) / 2 - 2);
      try {
        stickEl.setPointerCapture(event.pointerId);
      } catch {
        /* pointer capture is best effort */
      }
      apply(event.clientX, event.clientY);
      event.preventDefault();
    });

    stickEl.addEventListener("pointermove", (event) => {
      if (pointerId === null || event.pointerId !== pointerId) return;
      apply(event.clientX, event.clientY);
      event.preventDefault();
    });

    const end = (event) => {
      if (pointerId === null) return;
      if (event && event.pointerId !== undefined && event.pointerId !== pointerId) return;
      const id = pointerId;
      reset();
      try {
        if (stickEl.hasPointerCapture?.(id)) stickEl.releasePointerCapture(id);
      } catch {
        /* ignore */
      }
    };

    stickEl.addEventListener("pointerup", end);
    stickEl.addEventListener("pointercancel", end);
    stickEl.addEventListener("lostpointercapture", end);
  }

  /* ---------- D-pad ---------- */

  function setupDpad(dpad) {
    const arrows = {
      up: $(".arrow-up", dpad),
      down: $(".arrow-down", dpad),
      left: $(".arrow-left", dpad),
      right: $(".arrow-right", dpad),
    };
    let pointerId = null;

    const setDirs = (up, down, left, right) => {
      buttons.dpad =
        (up ? BTN.up : 0) |
        (down ? BTN.down : 0) |
        (left ? BTN.left : 0) |
        (right ? BTN.right : 0);
      arrows.up.classList.toggle("is-active", up);
      arrows.down.classList.toggle("is-active", down);
      arrows.left.classList.toggle("is-active", left);
      arrows.right.classList.toggle("is-active", right);
      dpad.classList.toggle("is-active", up || down || left || right);
    };

    const apply = (clientX, clientY) => {
      const rect = dpad.getBoundingClientRect();
      const dx = clientX - (rect.left + rect.width / 2);
      const dy = clientY - (rect.top + rect.height / 2);
      const threshold = rect.width * 0.15;
      setDirs(dy < -threshold, dy > threshold, dx < -threshold, dx > threshold);
    };

    const reset = () => {
      pointerId = null;
      setDirs(false, false, false, false);
    };
    resetters.push(reset);

    dpad.addEventListener("pointerdown", (event) => {
      if (!canPlay() || pointerId !== null) return;
      if (event.pointerType === "mouse" && event.button !== 0) return;
      pointerId = event.pointerId;
      try {
        dpad.setPointerCapture(event.pointerId);
      } catch {
        /* ignore */
      }
      apply(event.clientX, event.clientY);
      haptic(6);
      event.preventDefault();
    });

    dpad.addEventListener("pointermove", (event) => {
      if (pointerId === null || event.pointerId !== pointerId) return;
      apply(event.clientX, event.clientY);
      event.preventDefault();
    });

    const end = (event) => {
      if (pointerId === null) return;
      if (event && event.pointerId !== undefined && event.pointerId !== pointerId) return;
      const id = pointerId;
      reset();
      try {
        if (dpad.hasPointerCapture?.(id)) dpad.releasePointerCapture(id);
      } catch {
        /* ignore */
      }
    };

    dpad.addEventListener("pointerup", end);
    dpad.addEventListener("pointercancel", end);
    dpad.addEventListener("lostpointercapture", end);
  }

  /* ---------- buttons ---------- */

  function setupButtons() {
    for (const control of $$("[data-button]")) {
      const name = control.dataset.button;
      const bit = BTN[name];
      if (!bit) continue;
      let pointerId = null;

      const press = (event) => {
        if (!canPlay() || pointerId !== null) return;
        if (event.pointerType === "mouse" && event.button !== 0) return;
        pointerId = event.pointerId;

        if (settings.stickyButtons.enabled === true && state.stickyState[name]) {
          // Already sticky-active: release it
          state.stickyState[name] = false;
          buttons.touch &= ~bit;
          control.classList.remove("is-active", "is-sticky");
        } else {
          buttons.touch |= bit;
          control.classList.add("is-active");
          if (settings.stickyButtons.enabled === true) {
            state.stickyState[name] = true;
            control.classList.add("is-sticky");
          }
        }
        try {
          control.setPointerCapture(event.pointerId);
        } catch {
          /* ignore */
        }
        haptic(7);
        event.preventDefault();
      };

      const release = (event) => {
        if (pointerId === null) return;
        if (event && event.pointerId !== undefined && event.pointerId !== pointerId) return;
        const id = pointerId;
        pointerId = null;
        // If sticky mode is on and this button is sticky-held, do not clear on release.
        if (!(settings.stickyButtons.enabled === true && state.stickyState[name] === true)) {
          buttons.touch &= ~bit;
          control.classList.remove("is-active");
        }
        try {
          if (control.hasPointerCapture?.(id)) control.releasePointerCapture(id);
        } catch {
          /* ignore */
        }
      };

      control.addEventListener("pointerdown", press);
      control.addEventListener("pointerup", release);
      control.addEventListener("pointercancel", release);
      control.addEventListener("lostpointercapture", release);

      resetters.push(() => {
        pointerId = null;
        state.stickyState[name] = false;
        buttons.touch &= ~bit;
        control.classList.remove("is-active", "is-sticky");
      });
    }
  }

  /* ---------- analog triggers ---------- */

  function setupTrigger(trigger, axis) {
    const fillValue = $(".trigger-value", trigger);
    let pointerId = null;
    let startY = 0;
    let height = 1;

    const setValue = (value) => {
      const next = clamp(Number.isFinite(value) ? value : 0, 0, 1);
      triggers[axis] = next;
      trigger.style.setProperty("--fill", next.toFixed(3));
      trigger.classList.toggle("is-active", next > 0.005);
      if (fillValue) fillValue.textContent = `${Math.round(next * 100)}%`;
    };

    const reset = () => {
      pointerId = null;
      setValue(0);
    };
    resetters.push(reset);

    trigger.addEventListener("pointerdown", (event) => {
      if (!canPlay() || pointerId !== null) return;
      if (event.pointerType === "mouse" && event.button !== 0) return;
      pointerId = event.pointerId;
      startY = event.clientY;
      height = Math.max(24, trigger.getBoundingClientRect().height);
      try {
        trigger.setPointerCapture(event.pointerId);
      } catch {
        /* ignore */
      }
      setValue(1);
      haptic(5);
      event.preventDefault();
    });

    trigger.addEventListener("pointermove", (event) => {
      if (pointerId === null || event.pointerId !== pointerId) return;
      if (settings.digitalTriggers) {
        event.preventDefault();
        return;
      }
      const travel = startY - event.clientY;
      setValue(1 - travel / (height * 1.15));
      event.preventDefault();
    });

    const end = (event) => {
      if (pointerId === null) return;
      if (event && event.pointerId !== undefined && event.pointerId !== pointerId) return;
      const id = pointerId;
      reset();
      try {
        if (trigger.hasPointerCapture?.(id)) trigger.releasePointerCapture(id);
      } catch {
        /* ignore */
      }
    };

    trigger.addEventListener("pointerup", end);
    trigger.addEventListener("pointercancel", end);
    trigger.addEventListener("lostpointercapture", end);
  }

  /* ---------- input composition ---------- */

  function applyMappedAction(action, value, output, analogSource) {
    if (action === "lt" || action === "rt") {
      output[action] = Math.max(output[action], value);
      return;
    }
    const bit = BTN[action];
    if (bit && (!analogSource || value >= 0.45)) output.bits |= bit;
  }

  function applyStickCurve(value) {
    const sign = value < 0 ? -1 : 1;
    const mag = Math.abs(value);
    let curved;
    if (settings.stickCurve === "exponential") {
      curved = mag * mag;
    } else if (settings.stickCurve === "s-curve") {
      curved = mag * mag * (3 - 2 * mag);
    } else {
      curved = mag; // linear
    }
    return sign * curved;
  }

  function buildInput() {
    const keys = heldKeys;
    const keyLeftX = (keys.has("KeyD") ? 1 : 0) - (keys.has("KeyA") ? 1 : 0);
    const keyLeftY = (keys.has("KeyW") ? 1 : 0) - (keys.has("KeyS") ? 1 : 0);
    const keyRightX = (keys.has("ArrowRight") ? 1 : 0) - (keys.has("ArrowLeft") ? 1 : 0);
    const keyRightY = (keys.has("ArrowUp") ? 1 : 0) - (keys.has("ArrowDown") ? 1 : 0);

    let lx = sticks.l.active ? applyStickCurve(sticks.l.x) : keyLeftX;
    let ly = sticks.l.active ? applyStickCurve(sticks.l.y) : keyLeftY;
    let rx = sticks.r.active ? applyStickCurve(sticks.r.x) : keyRightX;
    let ry = sticks.r.active ? applyStickCurve(sticks.r.y) : keyRightY;
    if (settings.invertY) ry = -ry;

    let ltSource = triggers.lt;
    let rtSource = triggers.rt;
    if (keys.has("Digit1")) ltSource = 1;
    if (keys.has("Digit3")) rtSource = 1;

    let sourceBits = buttons.touch | buttons.dpad;
    for (const [code, bit] of Object.entries(KEY_BITS)) {
      if (keys.has(code)) sourceBits |= bit;
    }

    const output = { lt: 0, rt: 0, bits: 0 };
    for (const source of MAP_SOURCES) {
      const bit = BTN[source];
      if (!bit || (sourceBits & bit) === 0) continue;
      applyMappedAction(settings.map[source] || source, 1, output, false);
    }
    if (ltSource > 0) applyMappedAction(settings.map.lt || "lt", ltSource, output, true);
    if (rtSource > 0) applyMappedAction(settings.map.rt || "rt", rtSource, output, true);

    return {
      lx: round(clampAxis(lx)),
      ly: round(clampAxis(ly)),
      rx: round(clampAxis(rx)),
      ry: round(clampAxis(ry)),
      lt: round(clamp(output.lt, 0, 1)),
      rt: round(clamp(output.rt, 0, 1)),
      b: output.bits >>> 0,
    };
  }

  function sendInputIfChanged() {
    if (!canPlay()) return;
    const pad = buildInput();
    const payload = JSON.stringify({ type: "input", ...pad });
    const unchanged = payload === state.lastSent;
    const now = performance.now();

    const holding = pad.bits !== 0 || pad.lt > 0 || pad.rt > 0;
    if (!holding) {
      state.lastTurboAt = 0;
    }

    // Turbo rapid-fire: re-send held input at the turbo rate so you don't
    // have to tap repeatedly (great for sprint or rapid actions).
    if (settings.turboRate > 0 && holding) {
      const interval = 1000 / settings.turboRate;
      if (now - (state.lastTurboAt || 0) < interval) return;
      state.lastTurboAt = now;
    } else {
      // Even when nothing moves, a 20 Hz keepalive stops some phones from
      // putting their Wi-Fi radio to sleep between packets.
      if (unchanged && (!settings.lowLatency || now - state.lastInputSentAt < 50)) return;
      if (unchanged && state.ws && state.ws.bufferedAmount > 2048) return;
    }

    if (send({ type: "input", ...pad })) {
      state.lastSent = payload;
      state.lastInputSentAt = now;
      state.sendCount += 1;
    }
  }

  function releaseAllInputs(sendNeutral = false) {
    for (const reset of resetters) reset();
    buttons.touch = 0;
    buttons.dpad = 0;
    state.stickyState = {};
    for (const control of $$("[data-button]")) {
      control.classList.remove("is-active", "is-sticky");
    }
    heldKeys.clear();
    state.lastTurboAt = 0;
    state.lastSent = "";
    if (sendNeutral) sendInputIfChanged();
  }

  function frame() {
    sendInputIfChanged();
    window.requestAnimationFrame(frame);
  }

  function startRateMeter() {
    state.rateTimer = window.setInterval(() => {
      const rate = state.sendCount;
      state.sendCount = 0;
      el.sheetRate.textContent = canPlay() ? `${rate} Hz` : "—";
    }, 1000);
  }

  /* ---------- keyboard test keys ---------- */

  function isTypingTarget(target) {
    if (!target || !(target instanceof Element)) return false;
    return Boolean(target.closest("input, textarea, select, [contenteditable='true']"));
  }

  window.addEventListener("keydown", (event) => {
    if (event.repeat || !canPlay()) return;
    if (state.arranging) return;
    if (el.sheet.classList.contains("is-open")) return;
    if (isTypingTarget(event.target)) return;
    if (!HINT_KEYS.has(event.code)) return;
    event.preventDefault();
    heldKeys.add(event.code);
  });

  window.addEventListener("keyup", (event) => {
    if (!heldKeys.has(event.code)) return;
    if (HINT_KEYS.has(event.code)) event.preventDefault();
    heldKeys.delete(event.code);
  });

  window.addEventListener("blur", () => {
    releaseAllInputs(true);
  });

  document.addEventListener("visibilitychange", () => {
    if (document.hidden) {
      releaseAllInputs(true);
    } else if (!state.ws) {
      connect();
    }
  });

  document.addEventListener("contextmenu", (event) => {
    if (event.target instanceof Element && event.target.closest("#gamepad")) {
      event.preventDefault();
    }
  });

  document.addEventListener("gesturestart", (event) => {
    event.preventDefault();
  });

  /* ---------- boot ---------- */

  try {
    state.rotateDismissed = sessionStorage.getItem("duopad.rotateDismissed") === "1";
  } catch {
    state.rotateDismissed = false;
  }

  buildMapUi();
  applySettingsToUi();
  setupArrangeMode();
  setupStick($("#stick-l"), "l");
  setupStick($("#stick-r"), "r");
  setupDpad($("#dpad"));
  setupButtons();
  setupTrigger($("#lt"), "lt");
  setupTrigger($("#rt"), "rt");
  startRateMeter();
  setConnection("linking");
  renderSeats();
  updateSeatBadge();
  checkOrientation();
  connect();
  window.requestAnimationFrame(frame);
})();
