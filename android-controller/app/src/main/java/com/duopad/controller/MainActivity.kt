package com.duopad.controller

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.duopad.controller.databinding.ActivityMainBinding
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

class MainActivity : AppCompatActivity(), DuoPadWebSocket.Listener {

    private lateinit var binding: ActivityMainBinding
    private lateinit var webSocket: DuoPadWebSocket
    private lateinit var gamepadView: GamepadView
    private val handler = Handler(Looper.getMainLooper())

    private val qrScanLauncher = registerForActivityResult(ScanContract()) { result ->
        val contents = result.contents
        if (!contents.isNullOrBlank()) handleScannedQr(contents)
    }

    private val cameraPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                openQrScanner()
            } else {
                Toast.makeText(this, R.string.scan_permission_needed, Toast.LENGTH_LONG).show()
            }
        }

    // State
    private var clientId: Long = 0
    private var mySeat: Int = 0
    private var isConnected: Boolean = false
    private var lastInput: PadInput = PadInput()
    private var pingId: Long = 0
    private var prefs: PlayerPrefs = PlayerPrefs()
    private var connectedHost: String = ""
    private var connectedPort: Int = 0

    // Play aids
    private var turboEnabled: Boolean = false
    private var turboRateHz: Int = 12
    private var stickyEnabled: Boolean = false
    private val stickyState = StickyState()
    private val turboHeld = mutableSetOf<Int>()

    // Lobby occupancy
    private val seatOccupied = BooleanArray(2) { false }

    // Fullscreen play mode (active while this phone holds a seat)
    private var playMode: Boolean = false
    private val playBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (mySeat != 0) releaseSeat()
        }
    }

    private val turboTicker = object : Runnable {
        override fun run() {
            if (isConnected && mySeat != 0 && turboEnabled && turboHeld.isNotEmpty()) {
                sendInput(lastInput)
            }
            handler.postDelayed(this, 16L)
        }
    }

    // Analog motion is coalesced to ~125Hz (the bridge's pad poll rate) while digital
    // taps/releases are sent immediately, so the WebSocket queue never builds lag.
    private val inputMinIntervalMs = 8L
    private var pendingMotionInput: PadInput? = null
    private var motionPumpScheduled = false
    private var lastInputSendUptimeMs = 0L
    private val motionPump = object : Runnable {
        override fun run() {
            motionPumpScheduled = false
            val pending = pendingMotionInput ?: return
            pendingMotionInput = null
            if (!isConnected || mySeat == 0) return
            lastInputSendUptimeMs = SystemClock.uptimeMillis()
            sendInput(pending)
        }
    }

    private val pingTicker = object : Runnable {
        override fun run() {
            if (isConnected) {
                pingId++
                webSocket.ping(pingId, System.currentTimeMillis().toDouble())
            }
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onBackPressedDispatcher.addCallback(this, playBackCallback)

        PreferencesManager.init(this)
        prefs = PreferencesManager.load()

        webSocket = DuoPadWebSocket.create(this)

        gamepadView = binding.gamepadView
        gamepadView.onInputChanged = { input, immediate ->
            lastInput = input
            submitInput(input, immediate)
        }
        gamepadView.onButtonPressed = { bit, pressed ->
            onButtonEvent(bit, pressed)
        }

        setupClickListeners()
        applyPrefsToGamepad()
        updateSeatUI()
        updateLobbyIndicators()

        if (prefs.pcIp.isNotBlank()) {
            connect(prefs.pcIp, prefs.port)
        }
        handler.postDelayed(turboTicker, 16L)
        handler.postDelayed(pingTicker, 1000L)
    }

    override fun onResume() {
        super.onResume()
        PreferencesManager.init(this)
        prefs = PreferencesManager.load()
        applyPrefsToGamepad()
        updateSeatUI()
        if (mySeat != 0) setPlayMode(true)
        applyWindowFullscreen(playMode)

        // Reconnect automatically if the PC address changed in Settings while connected.
        val newHost = prefs.pcIp.trim()
        if (newHost.isNotBlank() && (newHost != connectedHost || prefs.port != connectedPort) &&
            (isConnected || connectedHost.isNotEmpty())
        ) {
            connect(newHost, prefs.port)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && playMode) {
            window.decorView.post { if (playMode && hasWindowFocus()) applyWindowFullscreen(true) }
        }
    }

    /** Enter/leave dedicated play mode: pad fills the screen, system bars + lobby chrome hidden. */
    private fun setPlayMode(enabled: Boolean) {
        if (playMode == enabled) return
        playMode = enabled
        binding.headerBar.visibility = if (enabled) View.GONE else View.VISIBLE
        binding.seatBar.visibility = if (enabled) View.GONE else View.VISIBLE
        binding.gamepadView.panelFrameVisible = !enabled
        playBackCallback.isEnabled = enabled
        applyWindowFullscreen(enabled)
    }

    private fun applyWindowFullscreen(fullscreen: Boolean) {
        WindowCompat.setDecorFitsSystemWindows(window, !fullscreen)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = if (fullscreen) {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                } else {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
                }
            }
        }
        if (fullscreen) {
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun setupClickListeners() {
        binding.btnConnect.setOnClickListener { showConnectDialog() }
        binding.btnScanQr.setOnClickListener { startQrScanner() }
        binding.btnPlayer1.setOnClickListener { takeSeat(1) }
        binding.btnPlayer2.setOnClickListener { takeSeat(2) }
        binding.btnRelease.setOnClickListener { releaseSeat() }
        binding.btnSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        binding.btnCustomize.setOnClickListener {
            startActivity(Intent(this, CustomizationActivity::class.java))
        }
    }

    private fun themedColors(seat: Int): Pair<Int, Int> = when (prefs.theme) {
        Theme.DUO -> if (seat == 2) {
            Color.parseColor("#FF5C7A") to Color.parseColor("#FFB020")
        } else {
            Color.parseColor("#22E4FF") to Color.parseColor("#FF2DA8")
        }
        Theme.AURORA -> Color.parseColor("#34D399") to Color.parseColor("#22D3EE")
        Theme.EMBER -> Color.parseColor("#FB923C") to Color.parseColor("#EF4444")
        Theme.ACID -> Color.parseColor("#A3E635") to Color.parseColor("#22C55E")
        Theme.VIOLET -> Color.parseColor("#A78BFA") to Color.parseColor("#E879F9")
        Theme.ICE -> Color.parseColor("#7DD3FC") to Color.parseColor("#38BDF8")
        Theme.MONO -> Color.parseColor("#E5E7EB") to Color.parseColor("#9CA3AF")
        Theme.CUSTOM -> parseColorSafe(prefs.customAccentColor, "#22E4FF") to Color.parseColor("#FF2DA8")
    }

    private fun parseColorSafe(hex: String, fallback: String): Int =
        try { Color.parseColor(hex) } catch (_: Exception) { Color.parseColor(fallback) }

    private fun applyPrefsToGamepad() {
        gamepadView.stickResponse = prefs.stickResponse
        gamepadView.digitalTriggers = prefs.digitalTriggers
        gamepadView.customAccentColor = prefs.customAccentColor
        gamepadView.buttonLedStyle = prefs.buttonLedStyle
        gamepadView.analogLedStyle = prefs.analogLedStyle
        gamepadView.customLayout = prefs.customLayout
        gamepadView.customMapping = prefs.customMapping

        turboEnabled = prefs.turbo
        turboRateHz = prefs.turboRate.coerceIn(1, 30)
        stickyEnabled = prefs.stickyButtons

        val (primary, secondary) = themedColors(if (mySeat == 0) 1 else mySeat)
        gamepadView.setThemeColors(primary, secondary)
    }

    // ── Connection ──

    private fun showConnectDialog() {
        val view = layoutInflater.inflate(R.layout.dialog_connect, null)
        val editIp = view.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.edit_ip)
        val editPort = view.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.edit_port)
        editIp.setText(prefs.pcIp)
        editPort.setText(prefs.port.toString())

        AlertDialog.Builder(this)
            .setTitle(R.string.connect_to_pc)
            .setView(view)
            .setPositiveButton(R.string.save) { _, _ ->
                val ip = editIp.text.toString().trim()
                val port = editPort.text.toString().trim().toIntOrNull()?.coerceIn(1, 65535) ?: 8080
                if (ip.isBlank()) {
                    Toast.makeText(this, R.string.error_cannot_connect, Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                prefs.pcIp = ip
                prefs.port = port
                PreferencesManager.save(prefs)
                connect(ip, port)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun startQrScanner() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            openQrScanner()
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun openQrScanner() {
        try {
            val options = ScanOptions()
                .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                .setPrompt(getString(R.string.scan_prompt))
                .setBeepEnabled(false)
                .setOrientationLocked(false)
                .setBarcodeImageEnabled(false)
            qrScanLauncher.launch(options)
        } catch (_: Exception) {
            Toast.makeText(this, R.string.scan_unavailable, Toast.LENGTH_LONG).show()
        }
    }

    private fun handleScannedQr(raw: String) {
        val parsed = parseHostPort(raw)
        if (parsed == null) {
            Toast.makeText(this, R.string.scan_invalid, Toast.LENGTH_LONG).show()
            return
        }
        val (host, port) = parsed
        prefs.pcIp = host
        prefs.port = port
        PreferencesManager.save(prefs)
        Toast.makeText(this, getString(R.string.scan_connecting, host, port), Toast.LENGTH_SHORT).show()
        connect(host, port)
    }

    /** Accepts DuoPad QR URLs (/play, /install), host:port, or bare hosts. */
    private fun parseHostPort(raw: String): Pair<String, Int>? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        val withScheme = if (text.contains("://")) text else "http://$text"
        val uri = try {
            Uri.parse(withScheme)
        } catch (_: Exception) {
            null
        } ?: return null
        val host = uri.host?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (host != "localhost" && !host.contains('.') && !host.contains(':')) return null
        val port = uri.port.takeIf { it in 1..65535 } ?: 8080
        return host to port
    }

    private fun connect(host: String, port: Int) {
        cancelPendingInput()
        val cleanHost = host.trim()
        connectedHost = cleanHost
        connectedPort = port
        isConnected = false
        binding.statusText.text = getString(R.string.connecting)
        webSocket.connect(cleanHost, port)
    }

    private fun takeSeat(slot: Int) {
        if (!isConnected) {
            Toast.makeText(this, "Not connected to PC", Toast.LENGTH_SHORT).show()
            return
        }
        webSocket.join(slot, prefs.forceTakeover)
    }

    private fun releaseSeat() {
        if (mySeat == 0) return
        cancelPendingInput()
        webSocket.leave()
        mySeat = 0
        stickyState.releaseAll()
        turboHeld.clear()
        lastInput = PadInput()
        gamepadView.resetState()
        gamepadView.setConnected(false)
        gamepadView.setSeat(1)
        applyPrefsToGamepad()
        updateSeatUI()
        setPlayMode(false)
    }

    // ── Play aids ──

    private fun onButtonEvent(bit: Int, pressed: Boolean) {
        if (bit == 0) return
        if (stickyEnabled && pressed) {
            stickyState.toggle(bit)
        }
        if (turboEnabled) {
            if (pressed) turboHeld.add(bit) else turboHeld.remove(bit)
        }
    }

    private fun cancelPendingInput() {
        pendingMotionInput = null
        if (motionPumpScheduled) {
            handler.removeCallbacks(motionPump)
            motionPumpScheduled = false
        }
    }

    /**
     * Tap/button/release events ([immediate] = true) go out right away. Stick and
     * trigger motion is rate-limited to ~125Hz with a trailing update, keeping the
     * wire queue empty so latency stays low and stick motion stays smooth.
     */
    private fun submitInput(input: PadInput, immediate: Boolean) {
        if (!isConnected || mySeat == 0) {
            pendingMotionInput = null
            return
        }
        if (immediate) {
            cancelPendingInput()
            lastInputSendUptimeMs = SystemClock.uptimeMillis()
            sendInput(input)
            return
        }
        pendingMotionInput = input
        val now = SystemClock.uptimeMillis()
        val elapsed = now - lastInputSendUptimeMs
        if (elapsed >= inputMinIntervalMs) {
            cancelPendingInput()
            lastInputSendUptimeMs = now
            sendInput(input)
        } else if (!motionPumpScheduled) {
            motionPumpScheduled = true
            handler.postDelayed(motionPump, inputMinIntervalMs - elapsed)
        }
    }

    private fun sendInput(input: PadInput) {
        if (!isConnected || mySeat == 0) return

        var buttons = input.b and BUTTON_MASK

        // Turbo rapid-fire: alternate held buttons on/off at the configured rate.
        if (turboEnabled && turboHeld.isNotEmpty()) {
            var heldMask = 0
            for (bit in turboHeld) heldMask = heldMask or bit
            heldMask = heldMask and BUTTON_MASK
            buttons = buttons and heldMask.inv()
            val interval = (1000L / turboRateHz.coerceAtLeast(1)).coerceAtLeast(1L)
            if ((System.currentTimeMillis() / interval) % 2L == 0L) {
                buttons = buttons or heldMask
            }
        }

        // Sticky buttons: stay latched until tapped again.
        if (stickyEnabled) {
            buttons = buttons or (stickyState.getActiveBits() and BUTTON_MASK)
        }

        webSocket.sendJson(
            PadInput(input.lx, input.ly, input.rx, input.ry, input.lt, input.rt, buttons).toJson()
        )
    }

    // ── UI helpers ──

    private fun updateSeatUI() {
        val p1Mine = mySeat == 1
        val p2Mine = mySeat == 2

        binding.btnPlayer1.isEnabled = isConnected && !p1Mine && (!seatOccupied[0] || prefs.forceTakeover)
        binding.btnPlayer2.isEnabled = isConnected && !p2Mine && (!seatOccupied[1] || prefs.forceTakeover)
        binding.btnRelease.isEnabled = mySeat != 0

        binding.btnPlayer1.text = when {
            p1Mine -> "P1 (You)"
            seatOccupied[0] -> "P1 Taken"
            else -> "Take Player 1"
        }
        binding.btnPlayer2.text = when {
            p2Mine -> "P2 (You)"
            seatOccupied[1] -> "P2 Taken"
            else -> "Take Player 2"
        }

        binding.seatIndicator.text = if (mySeat != 0) "Seat: Player $mySeat" else "No Seat"
        val color = when (mySeat) {
            1 -> themedColors(1).first
            2 -> themedColors(2).first
            else -> getColor(R.color.text_secondary)
        }
        binding.seatIndicator.setTextColor(color)
    }

    private fun updateLobbyIndicators() {
        binding.seatP1Indicator.text = if (seatOccupied[0]) "● P1" else "○ P1"
        binding.seatP2Indicator.text = if (seatOccupied[1]) "● P2" else "○ P2"
        binding.seatP1Indicator.setTextColor(getColor(if (seatOccupied[0]) R.color.accent_p1 else R.color.text_secondary))
        binding.seatP2Indicator.setTextColor(getColor(if (seatOccupied[1]) R.color.accent_p2 else R.color.text_secondary))
    }

    private fun updateSeats(seats: Array<SeatView>) {
        if (seats.isEmpty()) return
        for (s in seats) {
            val idx = s.slot - 1
            if (idx in 0..1) seatOccupied[idx] = s.connected
        }
        updateLobbyIndicators()
        updateSeatUI()
    }

    private fun showConnectedUi(connectedNow: Boolean) {
        binding.cardConnect.visibility = if (connectedNow) View.GONE else View.VISIBLE
        binding.cardGamepad.visibility = if (connectedNow) View.VISIBLE else View.GONE
    }

    // ── DuoPadWebSocket.Listener (background threads) ──

    override fun onConnected(clientId: Long, seats: Array<SeatView>) {
        this.clientId = clientId
        isConnected = true
        handler.post {
            binding.statusText.text = getString(R.string.connected)
            showConnectedUi(true)
            updateSeats(seats)
            updateSeatUI()
            gamepadView.setConnected(true)
            Toast.makeText(this, "Connected to PC", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onDisconnected() {
        val wasSeated = mySeat
        isConnected = false
        mySeat = 0
        handler.post {
            binding.statusText.text = getString(R.string.disconnected)
            binding.latencyText.text = "-- ms"
            showConnectedUi(false)
            seatOccupied[0] = false
            seatOccupied[1] = false
            updateLobbyIndicators()
            if (wasSeated != 0) {
                Toast.makeText(this, "Disconnected from PC", Toast.LENGTH_SHORT).show()
            }
            cancelPendingInput()
            stickyState.releaseAll()
            turboHeld.clear()
            gamepadView.resetState()
            gamepadView.setConnected(false)
            updateSeatUI()
            setPlayMode(false)
        }
    }

    override fun onConnectionFailed(error: String) {
        isConnected = false
        mySeat = 0
        handler.post {
            binding.statusText.text = getString(R.string.error_cannot_connect)
            showConnectedUi(false)
            updateSeatUI()
            cancelPendingInput()
            setPlayMode(false)
            Toast.makeText(this, getString(R.string.error_check_firewall), Toast.LENGTH_LONG).show()
        }
    }

    override fun onLobby(seats: Array<SeatView>) {
        handler.post { updateSeats(seats) }
    }

    override fun onJoined(slot: Int) {
        mySeat = slot
        seatOccupied[slot - 1] = true
        prefs.seat = slot
        PreferencesManager.save(prefs)
        handler.post {
            cancelPendingInput()
            lastInputSendUptimeMs = 0L
            stickyState.releaseAll()
            turboHeld.clear()
            lastInput = PadInput()
            gamepadView.resetState()
            gamepadView.setSeat(slot)
            applyPrefsToGamepad()
            gamepadView.setConnected(true)
            updateLobbyIndicators()
            updateSeatUI()
            setPlayMode(true)
            Toast.makeText(this, "Joined as Player $slot", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onRejected(slot: Int, reason: String, seats: Array<SeatView>) {
        handler.post {
            if (mySeat == slot) mySeat = 0
            updateSeats(seats)
            val msg = when (reason) {
                "seat_taken" -> "Player $slot is already taken by another phone"
                "invalid_slot" -> "Invalid seat $slot"
                else -> "Seat $slot rejected: $reason"
            }
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onLeft() {
        val prevSeat = mySeat
        mySeat = 0
        if (prevSeat in 1..2) seatOccupied[prevSeat - 1] = false
        handler.post {
            cancelPendingInput()
            stickyState.releaseAll()
            turboHeld.clear()
            lastInput = PadInput()
            gamepadView.resetState()
            gamepadView.setConnected(false)
            updateLobbyIndicators()
            updateSeatUI()
            setPlayMode(false)
        }
    }

    override fun onKicked(slot: Int, kickedClientId: Long) {
        if (mySeat == slot && kickedClientId == clientId) {
            mySeat = 0
            handler.post {
                cancelPendingInput()
                stickyState.releaseAll()
                turboHeld.clear()
                gamepadView.resetState()
                gamepadView.setConnected(false)
                updateSeatUI()
                setPlayMode(false)
                Toast.makeText(this, "You were kicked from Player $slot", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onRumble(slot: Int, weak: Int, strong: Int, led: Int) {
        if (mySeat == slot) {
            handler.post { gamepadView.vibrate(weak, strong) }
        }
    }

    override fun onPong(latencyMs: Double, serverMs: Long) {
        handler.post {
            if (isConnected) {
                binding.latencyText.text = "${latencyMs.toInt().coerceAtLeast(0)} ms"
            }
        }
    }

    override fun onTelemetry(pads: Array<PadInput>) {
        // PC dashboard telemetry — not needed on the controller.
    }

    override fun onDestroy() {
        // Disconnect first so any synchronous onDisconnected callback is queued
        // before we purge the handler below.
        webSocket.disconnect()
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
