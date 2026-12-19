package com.duopad.controller

import android.Manifest
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.duopad.controller.databinding.ActivityMainBinding
import com.google.gson.Gson
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var gamepad: GamepadView
    private lateinit var tvStatus: TextView
    private lateinit var tvSeat: TextView

    private lateinit var prefs: SharedPreferences
    private lateinit var gson: Gson

    private var ws: DuoPadWebSocket? = null
    private var clientId: Long = -1
    private var currentSlot: Int? = null
    private var desiredSlot: Int? = null

    private var currentHost: String = ""
    private var currentPort: Int = 0
    private var welcomed: Boolean = false
    private var connectionGeneration: Int = 0
    private var reconnectScheduled: Boolean = false
    private var destroyed: Boolean = false

    private val mainHandler = Handler(Looper.getMainLooper())

    private val reconnectRunnable = Runnable {
        reconnectScheduled = false
        if (destroyed) return@Runnable
        val host = prefs.getString(KEY_HOST, DEFAULT_HOST) ?: DEFAULT_HOST
        val port = prefs.getString(KEY_PORT, DEFAULT_PORT)?.toIntOrNull() ?: 8080
        connectWebSocket(host, port)
    }

    private val scanLauncher = registerForActivityResult(ScanContract()) { result ->
        val contents = result.contents
        if (!contents.isNullOrBlank()) {
            applyScannedQr(contents)
        }
    }

    private val cameraPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                openScanner()
            } else {
                Toast.makeText(this, R.string.scan_permission_needed, Toast.LENGTH_LONG).show()
            }
        }

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        gamepad = binding.gamepadView
        tvStatus = binding.tvStatus
        tvSeat = binding.tvSeat
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        gson = Gson()

        binding.btnTakeP1.setOnClickListener { connectAndJoin(1, false) }
        binding.btnTakeP2.setOnClickListener { connectAndJoin(2, false) }
        binding.btnLeave.setOnClickListener { leaveSeat() }
        binding.btnScan.setOnClickListener { startQrScan() }
        binding.btnSettings.setOnClickListener {
            startActivity(Intent(this@MainActivity, SettingsActivity::class.java))
        }

        // Keep the connection alive while the app is minimized.
        startKeepAlive()
        requestNotificationPermissionIfNeeded()

        // Connect to WebSocket using saved settings
        val host = prefs.getString(KEY_HOST, DEFAULT_HOST) ?: DEFAULT_HOST
        val port = prefs.getString(KEY_PORT, DEFAULT_PORT)?.toIntOrNull() ?: 8080
        connectWebSocket(host, port)

        gamepad.onInputListener = { pad ->
            ws?.sendInput(pad)
        }
    }

    private fun startKeepAlive() {
        try {
            KeepAliveService.start(this)
        } catch (e: Exception) {
            Log.w(TAG, "Could not start keep-alive service", e)
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun connectWebSocket(host: String, port: Int) {
        mainHandler.removeCallbacks(reconnectRunnable)
        reconnectScheduled = false
        currentHost = host
        currentPort = port
        welcomed = false
        currentSlot = null
        updateSeatUI()
        updateButtons()

        val generation = ++connectionGeneration
        DuoPadWebSocket.release()
        setStatus("connecting")
        gamepad.setConnection(false, null)
        gamepad.clearInput()

        val socket = DuoPadWebSocket.get(host, port, createCallback(generation))
        ws = socket
        socket.connect()
    }

    private fun createCallback(generation: Int): DuoPadWebSocket.WebSocketCallback {
        return object : DuoPadWebSocket.WebSocketCallback {
            private fun active(): Boolean = generation == connectionGeneration && !destroyed

            override fun onConnected() = runOnUiThread {
                if (active()) setStatus("connected")
            }

            override fun onDisconnected() = runOnUiThread {
                if (active()) handleSocketLost()
            }

            override fun onFailure(e: Throwable?) = runOnUiThread {
                if (active()) handleSocketLost()
            }

            override fun onWelcome(clientId: Long, seats: List<SeatView>) {
                if (!active()) return
                this@MainActivity.clientId = clientId
                runOnUiThread {
                    if (!active()) return@runOnUiThread
                    welcomed = true
                    setStatus("connected")
                    updateSeats(seats)
                    gamepad.setConnection(true, currentSlot)
                    val wanted = desiredSlot
                    if (currentSlot == null && wanted != null) {
                        ws?.sendJoin(wanted, true)
                    }
                }
            }

            override fun onLobby(seats: List<SeatView>) = runOnUiThread {
                if (active()) updateSeats(seats)
            }

            override fun onJoined(slot: Int) = runOnUiThread {
                if (!active()) return@runOnUiThread
                currentSlot = slot
                desiredSlot = slot
                setStatus("connected")
                updateSeatUI()
                updateButtons()
                gamepad.setConnection(true, slot)
                gamepad.startInputLoop()
            }

            override fun onRejected(slot: Int, reason: String, seats: List<SeatView>) = runOnUiThread {
                if (!active()) return@runOnUiThread
                updateSeats(seats)
                desiredSlot = null
                if (reason == "seat_taken") {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Seat in use")
                        .setMessage("Another phone is controlling Player $slot. Take over?")
                        .setPositiveButton("Take over") { _, _ ->
                            desiredSlot = slot
                            connectAndJoin(slot, true)
                        }
                        .setNegativeButton("Cancel") { _, _ ->
                            desiredSlot = null
                        }
                        .show()
                }
            }

            override fun onLeft() = runOnUiThread {
                if (!active()) return@runOnUiThread
                currentSlot = null
                desiredSlot = null
                updateSeatUI()
                updateButtons()
                gamepad.setConnection(true, null)
                gamepad.clearInput()
            }

            override fun onKicked(slot: Int, clientId: Long) = runOnUiThread {
                if (!active()) return@runOnUiThread
                if (this@MainActivity.clientId == clientId) {
                    currentSlot = null
                    desiredSlot = null
                    updateSeatUI()
                    updateButtons()
                    gamepad.setConnection(true, null)
                    gamepad.clearInput()
                }
            }

            override fun onRumble(slot: Int, weak: Int, strong: Int, led: Int) {
                if (active() && currentSlot == slot) {
                    runOnUiThread { gamepad.rumble(weak, strong) }
                }
            }

            override fun onPong(id: Long, clientMs: Double, serverMs: Long) = Unit
        }
    }

    private fun handleSocketLost() {
        setStatus("disconnected")
        welcomed = false
        currentSlot = null
        updateSeatUI()
        updateButtons()
        gamepad.setConnection(false, null)
        gamepad.clearInput()
        scheduleReconnect()
    }

    private fun scheduleReconnect() {
        if (destroyed || reconnectScheduled) return
        reconnectScheduled = true
        mainHandler.postDelayed(reconnectRunnable, RECONNECT_DELAY_MS)
    }

    private fun connectAndJoin(slot: Int, force: Boolean) {
        desiredSlot = slot
        val host = prefs.getString(KEY_HOST, DEFAULT_HOST) ?: DEFAULT_HOST
        val port = prefs.getString(KEY_PORT, DEFAULT_PORT)?.toIntOrNull() ?: 8080
        if (ws == null || host != currentHost || port != currentPort) {
            connectWebSocket(host, port)
            return
        }
        if (welcomed) {
            ws?.sendJoin(slot, force)
        }
        // If not welcomed yet, onWelcome() sends the join as soon as the socket opens.
    }

    private fun leaveSeat() {
        desiredSlot = null
        currentSlot = null
        ws?.sendLeave()
        updateSeatUI()
        updateButtons()
        gamepad.setConnection(true, null)
        gamepad.clearInput()
    }

    private fun startQrScan() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            openScanner()
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun openScanner() {
        try {
            val options = ScanOptions()
                .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                .setPrompt(getString(R.string.scan_prompt))
                .setBeepEnabled(false)
                .setOrientationLocked(false)
                .setBarcodeImageEnabled(false)
            scanLauncher.launch(options)
        } catch (e: Exception) {
            Log.w(TAG, "QR scanner failed to open", e)
            Toast.makeText(this, R.string.scan_unavailable, Toast.LENGTH_LONG).show()
        }
    }

    private fun applyScannedQr(raw: String) {
        val parsed = parseHostPort(raw)
        if (parsed == null) {
            Toast.makeText(this, R.string.scan_invalid, Toast.LENGTH_LONG).show()
            return
        }
        val (host, port) = parsed
        prefs.edit()
            .putString(KEY_HOST, host)
            .putString(KEY_PORT, port.toString())
            .apply()
        Toast.makeText(this, getString(R.string.scan_connecting, host, port), Toast.LENGTH_SHORT)
            .show()
        desiredSlot = null
        currentSlot = null
        updateSeatUI()
        updateButtons()
        connectWebSocket(host, port)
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
        val looksLikeHost = host == "localhost" || host.contains('.') || host.contains(':')
        if (!looksLikeHost) return null
        val port = uri.port.takeIf { it in 1..65535 } ?: 8080
        return host to port
    }

    private fun updateSeats(seats: List<SeatView>) {
        val s1 = seats.firstOrNull { it.slot == 1 }?.connected ?: false
        val s2 = seats.firstOrNull { it.slot == 2 }?.connected ?: false
        binding.btnTakeP1.isEnabled = !s1 || currentSlot == 1
        binding.btnTakeP2.isEnabled = !s2 || currentSlot == 2
    }

    private fun updateSeatUI() {
        val text = when {
            currentSlot == 1 -> getString(R.string.status_seat_p1)
            currentSlot == 2 -> getString(R.string.status_seat_p2)
            else -> getString(R.string.status_seat_unassigned)
        }
        tvSeat.text = text
    }

    private fun updateButtons() {
        val hasSeat = currentSlot != null
        binding.btnLeave.isEnabled = hasSeat
    }

    private fun setStatus(state: String) {
        val (text, color) = when (state) {
            "connecting" -> getString(R.string.status_connecting) to Color.parseColor("#ffb74d")
            "connected" -> getString(R.string.status_connected) to Color.parseColor("#43e9ff")
            else -> getString(R.string.status_disconnected) to Color.parseColor("#ff4d4d")
        }
        tvStatus.text = text
        tvStatus.setBackgroundColor(
            Color.argb(135, Color.red(color), Color.green(color), Color.blue(color))
        )
    }

    override fun onDestroy() {
        destroyed = true
        mainHandler.removeCallbacksAndMessages(null)
        gamepad.stopInputLoop()
        ws?.close()
        DuoPadWebSocket.release()
        ws = null
        KeepAliveService.stop(this)
        super.onDestroy()
    }

    override fun onPause() {
        super.onPause()
        gamepad.stopInputLoop()
    }

    override fun onResume() {
        super.onResume()
        // Make sure the keep-alive service is still running after returning.
        startKeepAlive()
        val host = prefs.getString(KEY_HOST, DEFAULT_HOST) ?: DEFAULT_HOST
        val port = prefs.getString(KEY_PORT, DEFAULT_PORT)?.toIntOrNull() ?: 8080
        if (host != currentHost || port != currentPort) {
            // Settings were edited or a new QR was applied while paused.
            desiredSlot = null
            connectWebSocket(host, port)
        }
        if (currentSlot != null) gamepad.startInputLoop()
    }

    companion object {
        private const val TAG = "DuoPad"
        private const val PREFS = "duopad_controller_prefs"
        private const val KEY_HOST = "pc_host"
        private const val KEY_PORT = "pc_port"
        private const val DEFAULT_HOST = "192.168.137.1"
        private const val DEFAULT_PORT = "8080"
        private const val RECONNECT_DELAY_MS = 2500L

        fun start(context: Context) {
            val intent = Intent(context, MainActivity::class.java)
            intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }
}
