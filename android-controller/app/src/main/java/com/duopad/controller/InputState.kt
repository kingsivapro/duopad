package com.duopad.controller

/**
 * Tracks the live input state (sticks, triggers, buttons) and notifies a listener
 * whenever it changes so the WebSocket input stream can be updated.
 */
class InputState {
    private val pad = PadInput()
    private var listener: ((PadInput) -> Unit)? = null
    private var lastNeutral = true

    fun setListener(listener: (PadInput) -> Unit) {
        this.listener = listener
    }

    // ---- Stick tracking ----
    fun setLeftStick(x: Float, y: Float) {
        pad.lx = x
        pad.ly = y
        notifyIfChanged()
    }

    fun setRightStick(x: Float, y: Float) {
        pad.rx = x
        pad.ry = y
        notifyIfChanged()
    }

    // ---- Triggers ----
    fun setLeftTrigger(v: Float) {
        pad.lt = v
        notifyIfChanged()
    }

    fun setRightTrigger(v: Float) {
        pad.rt = v
        notifyIfChanged()
    }

    // ---- Buttons ----
    fun press(button: Int) {
        pad.b = pad.b or button
        notifyIfChanged()
    }

    fun release(button: Int) {
        pad.b = pad.b and (button.inv())
        notifyIfChanged()
    }

    fun isPressed(button: Int): Boolean = (pad.b and button) != 0

    // ---- Neutral reset (called when the WebSocket connection drops) ----
    fun clear() {
        pad.lx = 0f; pad.ly = 0f; pad.rx = 0f; pad.ry = 0f
        pad.lt = 0f; pad.rt = 0f; pad.b = 0
        lastNeutral = true
        listener?.invoke(pad)
    }

    private fun notifyIfChanged() {
        val neutral = pad.isNeutral()
        // Always notify on non-neutral changes; neutral only once to avoid spam
        if (!neutral || !lastNeutral) {
            lastNeutral = neutral
            listener?.invoke(pad)
        }
    }

    fun getPad(): PadInput = pad
}
