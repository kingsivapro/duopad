package com.duopad.controller

/**
 * Holds the current input state for one player.
 * Generates PadInput JSON to send over WebSocket.
 */
class InputState {

    // Analog sticks (-1..1)
    var lx: Float = 0f
    var ly: Float = 0f
    var rx: Float = 0f
    var ry: Float = 0f

    // Triggers (0..1)
    var lt: Float = 0f
    var rt: Float = 0f

    // Button bitmask
    var buttons: Int = 0

    /** Last time input changed, for low-latency keepalive */
    var lastChangeMs: Long = 0

    fun setStick(side: String, x: Float, y: Float, response: StickResponse) {
        when (side) {
            "left" -> {
                lx = applyStickResponse(x, response)
                ly = applyStickResponse(y, response)
            }
            "right" -> {
                rx = applyStickResponse(x, response)
                ry = applyStickResponse(y, response)
            }
        }
        lastChangeMs = System.currentTimeMillis()
    }

    fun setTrigger(side: String, value: Float, digital: Boolean) {
        val v = if (digital && value > 0.1f) 1f else value.coerceIn(0f, 1f)
        when (side) {
            "left" -> lt = v
            "right" -> rt = v
        }
        lastChangeMs = System.currentTimeMillis()
    }

    fun setButton(bit: Int, pressed: Boolean) {
        if (pressed) {
            buttons = buttons or bit
        } else {
            buttons = buttons and bit.inv()
        }
        lastChangeMs = System.currentTimeMillis()
    }

    fun setAllButtons(bitmask: Int) {
        buttons = bitmask
        lastChangeMs = System.currentTimeMillis()
    }

    fun reset() {
        lx = 0f; ly = 0f; rx = 0f; ry = 0f
        lt = 0f; rt = 0f; buttons = 0
    }

    fun toPadInput(): PadInput {
        return PadInput(lx, ly, rx, ry, lt, rt, buttons)
    }

    fun toJson(): String = toPadInput().toJson()

    fun isNeutral(): Boolean {
        return lx == 0f && ly == 0f && rx == 0f && ry == 0f &&
            lt == 0f && rt == 0f && buttons == 0
    }
}

/**
 * Turbo (rapid-fire) state machine.
 * When a button is held and turbo is on, it auto-repeats at the given rate.
 */
class TurboState {
    private val lastToggle = mutableMapOf<Int, Long>()
    var isActive = false
    var rateHz: Int = 12

    fun shouldFire(bit: Int, now: Long, held: Boolean): Boolean {
        if (!isActive || !held) return false
        val intervalMs = (1000.0 / rateHz).toLong()
        val last = lastToggle.getOrDefault(bit, 0L)
        if (now - last >= intervalMs) {
            lastToggle[bit] = now
            return true
        }
        return false
    }

    fun release(bit: Int) {
        lastToggle.remove(bit)
    }

    fun releaseAll() {
        lastToggle.clear()
    }
}

/**
 * Sticky button state: tap once to hold, tap again to release.
 */
class StickyState {
    private val active = mutableSetOf<Int>()

    fun toggle(bit: Int) {
        if (active.contains(bit)) {
            active.remove(bit)
        } else {
            active.add(bit)
        }
    }

    fun releaseAll() {
        active.clear()
    }

    fun isActive(bit: Int): Boolean = active.contains(bit)

    fun getActiveBits(): Int {
        var bits = 0
        for (bit in active) {
            bits = bits or bit
        }
        return bits
    }
}
