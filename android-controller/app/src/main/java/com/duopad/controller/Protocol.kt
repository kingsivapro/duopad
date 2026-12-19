package com.duopad.controller

// Button bitmask — kept in sync with DuoPad Rust bridge (protocol.rs)
object Buttons {
    const val BTN_A = 1 shl 0
    const val BTN_B = 1 shl 1
    const val BTN_X = 1 shl 2
    const val BTN_Y = 1 shl 3
    const val BTN_LB = 1 shl 4
    const val BTN_RB = 1 shl 5
    const val BTN_BACK = 1 shl 6   // View
    const val BTN_START = 1 shl 7  // Menu
    const val BTN_GUIDE = 1 shl 8
    const val BTN_L3 = 1 shl 9
    const val BTN_R3 = 1 shl 10
    const val BTN_DPAD_UP = 1 shl 11
    const val BTN_DPAD_DOWN = 1 shl 12
    const val BTN_DPAD_LEFT = 1 shl 13
    const val BTN_DPAD_RIGHT = 1 shl 14
}

// Outgoing messages (client -> server) match ClientMessage in protocol.rs (snake_case).
// Gson serializes the `type` property from the base class so each message is tagged.
sealed class ClientMessage(val type: String) {
    data class Join(val slot: Int, val force: Boolean = false) : ClientMessage("join")

    object Leave : ClientMessage("leave")

    data class Input(
        val lx: Float,
        val ly: Float,
        val rx: Float,
        val ry: Float,
        val lt: Float,
        val rt: Float,
        val b: Int
    ) : ClientMessage("input")

    data class Ping(
        val id: Long,
        val t: Double = System.currentTimeMillis().toDouble() / 1000.0
    ) : ClientMessage("ping")
}

// Incoming messages (server -> client) match ServerMessage in protocol.rs (snake_case).
// Field names intentionally mirror the JSON keys so Gson maps them directly.
sealed class ServerMessage {
    data class Welcome(val client_id: Long, val seats: List<SeatView>) : ServerMessage()

    data class Lobby(val seats: List<SeatView>) : ServerMessage()

    data class Joined(val slot: Int) : ServerMessage()

    data class Rejected(val slot: Int, val reason: String, val seats: List<SeatView>) : ServerMessage()

    object Left : ServerMessage()

    data class Kicked(val slot: Int, val client_id: Long) : ServerMessage()

    data class Rumble(val slot: Int, val weak: Int, val strong: Int, val led: Int) : ServerMessage()

    data class Pong(val id: Long, val client_ms: Double, val server_ms: Long) : ServerMessage()
}

data class SeatView(val slot: Int, val connected: Boolean)

// Current controller input state, sanitized like the Rust bridge
data class PadInput(
    var lx: Float = 0f,
    var ly: Float = 0f,
    var rx: Float = 0f,
    var ry: Float = 0f,
    var lt: Float = 0f,
    var rt: Float = 0f,
    var b: Int = 0
) {
    fun sanitize(): PadInput {
        lx = cleanAxis(lx)
        ly = cleanAxis(ly)
        rx = cleanAxis(rx)
        ry = cleanAxis(ry)
        lt = cleanTrigger(lt)
        rt = cleanTrigger(rt)
        b = b and 0x7fff
        return this
    }

    fun isNeutral(): Boolean =
        lx == 0f && ly == 0f && rx == 0f && ry == 0f && lt == 0f && rt == 0f && b == 0

    companion object {
        private fun cleanAxis(v: Float): Float = if (v.isFinite()) v.coerceIn(-1f, 1f) else 0f
        private fun cleanTrigger(v: Float): Float = if (v.isFinite()) v.coerceIn(0f, 1f) else 0f
    }
}
