package com.duopad.controller

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.duopad.controller.databinding.ActivityMainBinding
import com.google.gson.Gson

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

    private const val PREFS = "duopad_controller_prefs"
    private const val KEY_HOST = "pc_host"
    private const val KEY_PORT = "pc_port"
    private const val DEFAULT_HOST = "192.168.137.1"
    private const val DEFAULT_PORT = "8080"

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
        binding.btnSettings.setOnClickListener {
            startActivity(Intent(this@MainActivity, SettingsActivity::class.java))
        }

        // Connect to WebSocket using saved settings
        val host = prefs.getString(KEY_HOST, DEFAULT_HOST)
        val port = prefs.getString(KEY_PORT, DEFAULT_PORT).toIntOrNull() ?: 8080
        connectWebSocket(host, port)

        gamepad.onInputListener = { pad ->
            ws?.sendInput(pad)
        }
    }

    private fun connectWebSocket(host: String, port: Int) {
        setStatus("connecting")
        ws = DuoPadWebSocket.get(host, port, object : DuoPadWebSocket.WebSocketCallback {
            override fun onConnected() = runOnUiThread { setStatus("connected") }

            override fun onDisconnected() = runOnUiThread {
                setStatus("disconnected")
                currentSlot = null
                updateSeatUI()
                updateButtons()
                gamepad.setConnection(false, null)
                gamepad.clearInput()
            }

            override fun onFailure(e: Exception?) = runOnUiThread {
                setStatus("disconnected")
                gamepad.setConnection(false, null)
            }

            override fun onWelcome(clientId: Long, seats: List<SeatView>) {
                this@MainActivity.clientId = clientId
                runOnUiThread {
                    updateSeats(seats)
                    gamepad.setConnection(true, currentSlot)
                }
            }

            override fun onLobby(seats: List<SeatView>) = runOnUiThread {
                updateSeats(seats)
            }

            override fun onJoined(slot: Int) = runOnUiThread {
                currentSlot = slot
                setStatus("connected")
                updateSeatUI()
                updateButtons()
                gamepad.setConnection(true, slot)
                gamepad.startInputLoop()
            }

            override fun onRejected(slot: Int, reason: String, seats: List<SeatView>) = runOnUiThread {
                updateSeats(seats)
                if (reason == "seat_taken") {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Seat in use")
                        .setMessage("Another phone is controlling Player $slot. Take over?")
                        .setPositiveButton("Take over") { _, _ ->
                            connectAndJoin(slot, true)
                        }
                        .setNegativeButton("Cancel") { _, _ -> }
                        .show()
                }
            }

            override fun onLeft() = runOnUiThread {
                currentSlot = null
                updateSeatUI()
                updateButtons()
                gamepad.setConnection(true, null)
                gamepad.clearInput()
            }

            override fun onKicked(slot: Int, clientId: Long) = runOnUiThread {
                if (this.clientId == clientId) {
                    currentSlot = null
                    updateSeatUI()
                    updateButtons()
                    gamepad.setConnection(true, null)
                    gamepad.clearInput()
                }
            }

            override fun onRumble(slot: Int, weak: Int, strong: Int, led: Int) {
                if (currentSlot == slot) {
                    runOnUiThread { gamepad.rumble(weak, strong) }
                }
            }

            override fun onPong(id: Long, clientMs: Double, serverMs: Long) = Unit
        })
    }

    private fun connectAndJoin(slot: Int, force: Boolean) {
        val host = prefs.getString(KEY_HOST, DEFAULT_HOST)
        val port = prefs.getString(KEY_PORT, DEFAULT_PORT).toIntOrNull() ?: 8080
        if (ws == null) {
            connectWebSocket(host, port)
            // Wait briefly for welcome before joining
            Handler(Looper.getMainLooper()).postDelayed({
                ws?.sendJoin(slot, force)
            }, 400)
        } else {
            ws?.sendJoin(slot, force)
        }
    }

    private fun leaveSeat() {
        currentSlot = null
        ws?.sendLeave()
        updateSeatUI()
        updateButtons()
        gamepad.setConnection(true, null)
        gamepad.clearInput()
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
            "connecting" -> getString(R.string.status_connecting) to android.graphics.Color.parseColor("#ffb74d")
            "connected" -> getString(R.string.status_connected) to android.graphics.Color.parseColor("#43e9ff")
            else -> getString(R.string.status_disconnected) to android.graphics.Color.parseColor("#ff4d4d")
        }
        tvStatus.text = text
        tvStatus.setBackgroundColor(android.graphics.Color.argb(135, Color.red(color), Color.green(color), Color.blue(color)))
    }

    override fun onDestroy() {
        gamepad.stopInputLoop()
        ws?.close()
        DuoPadWebSocket.release()
        super.onDestroy()
    }

    override fun onPause() {
        super.onPause()
        gamepad.stopInputLoop()
    }

    override fun onResume() {
        super.onResume()
        if (currentSlot != null) gamepad.startInputLoop()
    }

    companion object {
        fun start(context: Context) {
            val intent = Intent(context, MainActivity::class.java)
            intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }
}
