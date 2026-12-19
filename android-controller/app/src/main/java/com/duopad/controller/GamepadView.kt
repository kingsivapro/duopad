package com.duopad.controller

import android.content.Context
import android.graphics.*
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.AttributeSet
import android.util.SparseArray
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat

/**
 * Native gamepad UI rendered on a Canvas. Handles multi-touch for sticks, triggers,
 * d-pad, and buttons. Drives InputState and receives rumble callbacks.
 */
class GamepadView(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 24f
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val inputState = InputState()

    // Control regions
    private val stickLRect = RectF()
    private val stickRRect = RectF()
    private val dpadRect = RectF()
    private val faceRect = RectF()

    private val ltRect = RectF()
    private val lbRect = RectF()
    private val rtRect = RectF()
    private val rbRect = RectF()

    private val l3Rect = RectF()
    private val r3Rect = RectF()
    private val viewRect = RectF()
    private val menuRect = RectF()
    private val guideRect = RectF()

    // Active touches: pointerId -> control tag
    private val activeTouches = SparseArray<String>()

    // Stick knob offsets (-1..1)
    private var stickLx = 0f
    private var stickLy = 0f
    private var stickRx = 0f
    private var stickRy = 0f
    private var triggerL = 0f
    private var triggerR = 0f

    // Button pressed state
    private var pressedA = false
    private var pressedB = false
    private var pressedX = false
    private var pressedY = false
    private var pressedLB = false
    private var pressedRB = false
    private var pressedLT = false
    private var pressedRT = false
    private var pressedL3 = false
    private var pressedR3 = false
    private var pressedView = false
    private var pressedMenu = false
    private var pressedGuide = false
    private var pressedDpadUp = false
    private var pressedDpadDown = false
    private var pressedDpadLeft = false
    private var pressedDpadRight = false

    // Rumble state
    private var rumbleWeak = 0
    private var rumbleStrong = 0

    // Seat / connection UI
    private var seatSlot: Int? = null
    private var isConnected = false

    private var lastInputTime = 0L
    private val inputHandler = Handler(Looper.getMainLooper())
    private val inputRunnable = object : Runnable {
        override fun run() {
            sendInputFrame()
            inputHandler.postDelayed(this, 16) // ~60 Hz
        }
    }

    private var vibrator: Vibrator? = null

    constructor(context: Context) : this(context, null)

    init {
        vibrator = ContextCompat.getSystemService(context, Vibrator::class.java)
        inputState.setListener { pad ->
            // Not used directly; we poll at 60Hz via sendInputFrame
        }
        setFocusable(true)
    }

    fun setConnection(connected: Boolean, slot: Int?) {
        isConnected = connected
        seatSlot = slot
        postInvalidate()
    }

    fun startInputLoop() {
        inputHandler.removeCallbacks(inputRunnable)
        inputHandler.post(inputRunnable)
    }

    fun stopInputLoop() {
        inputHandler.removeCallbacks(inputRunnable)
    }

    fun clearInput() {
        inputState.clear()
        stickLx = 0f; stickLy = 0f; stickRx = 0f; stickRy = 0f
        triggerL = 0f; triggerR = 0f
        releaseAll()
        sendInputFrame()
    }

    // ---- Layout ----
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val cx = w / 2f
        val cy = h / 2f
        val minSide = minOf(w, h).toFloat()

        // Stick size
        val stickRadius = minSide * 0.13f

        // Left stick (bottom-left quadrant)
        stickLRect.set(cx * 0.28f - stickRadius, h - stickRadius * 2.2f - stickRadius,
            cx * 0.28f + stickRadius, h - stickRadius * 2.2f + stickRadius)

        // Right stick (bottom-right quadrant)
        stickRRect.set(w - cx * 0.28f - stickRadius, h - stickRadius * 2.2f - stickRadius,
            w - cx * 0.28f + stickRadius, h - stickRadius * 2.2f + stickRadius)

        // D-pad (mid-left)
        val dpadSize = minSide * 0.16f
        dpadRect.set(cx * 0.25f - dpadSize / 2, cy - dpadSize / 2,
            cx * 0.25f + dpadSize / 2, cy + dpadSize / 2)

        // Face buttons (mid-right, diamond)
        faceRect.set(w - cx * 0.25f - dpadSize / 2, cy - dpadSize / 2,
            w - cx * 0.25f + dpadSize / 2, cy + dpadSize / 2)

        // Top triggers/bumpers
        val topY = h * 0.08f
        val topH = minSide * 0.10f
        ltRect.set(w * 0.05f, topY, w * 0.05f + topH, topY + topH)
        lbRect.set(w * 0.22f, topY, w * 0.22f + topH * 0.7f, topY + topH)
        rtRect.set(w - w * 0.05f - topH, topY, w - w * 0.05f, topY + topH)
        rbRect.set(w - w * 0.22f - topH * 0.7f, topY, w - w * 0.22f, topY + topH)

        // Center utility buttons
        utilBtnSize = minSide * 0.085f
        val cy2 = topY + topH / 2f
        l3Rect.set(cx - utilBtnSize * 2.6f - utilBtnSize, cy2 - utilBtnSize / 2,
            cx - utilBtnSize * 2.6f + utilBtnSize, cy2 + utilBtnSize / 2)
        r3Rect.set(cx + utilBtnSize * 2.6f - utilBtnSize, cy2 - utilBtnSize / 2,
            cx + utilBtnSize * 2.6f + utilBtnSize, cy2 + utilBtnSize / 2)
        viewRect.set(cx - utilBtnSize * 1.3f - utilBtnSize, cy2 - utilBtnSize / 2,
            cx - utilBtnSize * 1.3f + utilBtnSize, cy2 + utilBtnSize / 2)
        menuRect.set(cx + utilBtnSize * 1.3f - utilBtnSize, cy2 - utilBtnSize / 2,
            cx + utilBtnSize * 1.3f + utilBtnSize, cy2 + utilBtnSize / 2)
        guideRect.set(cx - utilBtnSize / 2, cy2 - utilBtnSize * 1.1f,
            cx + utilBtnSize / 2, cy2 + utilBtnSize * 1.1f)
    }

    private var utilBtnSize = 40f

    // ---- Drawing ----
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(Color.parseColor("#04070d"))

        // Top shoulders
        drawTrigger(canvas, ltRect, "LT", triggerL, pressedLT)
        drawShoulder(canvas, lbRect, "LB", pressedLB)
        drawTrigger(canvas, rtRect, "RT", triggerR, pressedRT)
        drawShoulder(canvas, rbRect, "RB", pressedRB)

        // Left side: D-pad + stick
        drawDpad(canvas, dpadRect)
        drawStick(canvas, stickLRect, stickLx, stickLy, "MOVE")

        // Right side: stick + face buttons
        drawStick(canvas, stickRRect, stickRx, stickRy, "LOOK")
        drawFaceButtons(canvas, faceRect)

        // Center utility
        drawSmallButton(canvas, l3Rect, "L3", pressedL3)
        drawSmallButton(canvas, r3Rect, "R3", pressedR3)
        drawSmallButton(canvas, viewRect, "VIEW", pressedView)
        drawSmallButton(canvas, menuRect, "MENU", pressedMenu)
        drawGuide(canvas, guideRect, pressedGuide)

        // Seat indicator
        if (seatSlot != null) {
            paint.color = if (isConnected) Color.parseColor("#43e9ff") else Color.parseColor("#ff74b7")
            paint.style = Paint.Style.FILL
            canvas.drawCircle(width - 40f, 40f, 12f, paint)
        }
    }

    private fun drawStick(canvas: Canvas, rect: RectF, x: Float, y: Float, label: String) {
        val cx = rect.centerX()
        val cy = rect.centerY()
        val radius = rect.width() / 2f

        // Base
        paint.color = Color.parseColor("#1a1f2e")
        paint.style = Paint.Style.FILL
        canvas.drawCircle(cx, cy, radius, paint)
        paint.color = Color.parseColor("#2a3344")
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3f
        canvas.drawCircle(cx, cy, radius, paint)

        // Knob position
        val knobX = cx + x * radius * 0.6f
        val knobY = cy - y * radius * 0.6f // y inverted: up is negative

        // Glow
        paint.color = Color.parseColor("#43e9ff")
        paint.alpha = 60
        paint.style = Paint.Style.FILL
        canvas.drawCircle(knobX, knobY, radius * 0.35f, paint)
        paint.alpha = 255

        // Knob
        paint.color = Color.parseColor("#43e9ff")
        paint.style = Paint.Style.FILL
        canvas.drawCircle(knobX, knobY, radius * 0.3f, paint)

        // Label
        textPaint.color = Color.parseColor("#b0b8c8")
        canvas.drawText(label, cx, cy + radius + 20f, textPaint)
    }

    private fun drawTrigger(canvas: Canvas, rect: RectF, label: String, value: Float, pressed: Boolean) {
        paint.color = if (pressed) Color.parseColor("#43e9ff") else Color.parseColor("#1a1f2e")
        paint.style = Paint.Style.FILL
        canvas.drawRoundRect(rect, 8f, 8f, paint)

        // Fill level
        val fillHeight = rect.height() * value
        paint.color = if (pressed) Color.parseColor("#00b8e6") else Color.parseColor("#43e9ff")
        canvas.drawRoundRect(
            rect.left, rect.bottom - fillHeight, rect.right, rect.bottom,
            8f, 8f, paint
        )

        textPaint.color = Color.WHITE
        canvas.drawText(label, rect.centerX(), rect.centerY() + 8f, textPaint)
    }

    private fun drawShoulder(canvas: Canvas, rect: RectF, label: String, pressed: Boolean) {
        paint.color = if (pressed) Color.parseColor("#43e9ff") else Color.parseColor("#1a1f2e")
        paint.style = Paint.Style.FILL
        canvas.drawRoundRect(rect, 8f, 8f, paint)
        textPaint.color = Color.WHITE
        canvas.drawText(label, rect.centerX(), rect.centerY() + 8f, textPaint)
    }

    private fun drawDpad(canvas: Canvas, rect: RectF) {
        val cx = rect.centerX()
        val cy = rect.centerY()
        val s = rect.width() / 3f

        paint.color = Color.parseColor("#1a1f2e")
        paint.style = Paint.Style.FILL
        // Up
        canvas.drawRoundRect(RectF(cx - s / 2, cy - rect.height() / 2, cx + s / 2, cy - s / 2), 6f, 6f, paint)
        // Down
        canvas.drawRoundRect(RectF(cx - s / 2, cy + s / 2, cx + s / 2, cy + rect.height() / 2), 6f, 6f, paint)
        // Left
        canvas.drawRoundRect(RectF(cx - rect.width() / 2, cy - s / 2, cx - s / 2, cy + s / 2), 6f, 6f, paint)
        // Right
        canvas.drawRoundRect(RectF(cx + s / 2, cy - s / 2, cx + rect.width() / 2, cy + s / 2), 6f, 6f, paint)

        // Highlight pressed directions
        paint.color = Color.parseColor("#43e9ff")
        if (pressedDpadUp)    canvas.drawRoundRect(RectF(cx - s / 2, cy - rect.height() / 2, cx + s / 2, cy - s / 2), 6f, 6f, paint)
        if (pressedDpadDown)  canvas.drawRoundRect(RectF(cx - s / 2, cy + s / 2, cx + s / 2, cy + rect.height() / 2), 6f, 6f, paint)
        if (pressedDpadLeft)  canvas.drawRoundRect(RectF(cx - rect.width() / 2, cy - s / 2, cx - s / 2, cy + s / 2), 6f, 6f, paint)
        if (pressedDpadRight) canvas.drawRoundRect(RectF(cx + s / 2, cy - s / 2, cx + rect.width() / 2, cy + s / 2), 6f, 6f, paint)
    }

    private fun drawFaceButtons(canvas: Canvas, rect: RectF) {
        val cx = rect.centerX()
        val cy = rect.centerY()
        val r = rect.width() / 3.5f

        // Y (top)
        drawFaceBtn(canvas, cx, cy - r * 1.3f, r, "Y", pressedY, Color.parseColor("#ff74b7"))
        // X (left)
        drawFaceBtn(canvas, cx - r * 1.3f, cy, r, "X", pressedX, Color.parseColor("#43e9ff"))
        // B (right)
        drawFaceBtn(canvas, cx + r * 1.3f, cy, r, "B", pressedB, Color.parseColor("#ff4d4d"))
        // A (bottom)
        drawFaceBtn(canvas, cx, cy + r * 1.3f, r, "A", pressedA, Color.parseColor("#43e9ff"))
    }

    private fun drawFaceBtn(canvas: Canvas, x: Float, y: Float, r: Float, label: String, pressed: Boolean, baseColor: Int) {
        paint.color = if (pressed) baseColor else Color.parseColor("#1a1f2e")
        paint.style = Paint.Style.FILL
        canvas.drawCircle(x, y, r, paint)
        paint.color = if (pressed) baseColor else Color.parseColor("#2a3344")
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 4f
        canvas.drawCircle(x, y, r, paint)
        textPaint.color = Color.WHITE
        canvas.drawText(label, x, y + 8f, textPaint)
    }

    private fun drawSmallButton(canvas: Canvas, rect: RectF, label: String, pressed: Boolean) {
        paint.color = if (pressed) Color.parseColor("#43e9ff") else Color.parseColor("#1a1f2e")
        paint.style = Paint.Style.FILL
        canvas.drawRoundRect(rect, 6f, 6f, paint)
        textPaint.textSize = 18f
        textPaint.color = Color.WHITE
        canvas.drawText(label, rect.centerX(), rect.centerY() + 6f, textPaint)
        textPaint.textSize = 24f
    }

    private fun drawGuide(canvas: Canvas, rect: RectF, pressed: Boolean) {
        paint.color = if (pressed) Color.parseColor("#43e9ff") else Color.parseColor("#1a1f2e")
        paint.style = Paint.Style.FILL
        canvas.drawOval(rect, paint)
        textPaint.textSize = 20f
        textPaint.color = Color.WHITE
        canvas.drawText("XBOX", rect.centerX(), rect.centerY() + 6f, textPaint)
        textPaint.textSize = 24f
    }

    // ---- Touch handling ----
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val index = event.actionIndex
                val id = event.getPointerId(index)
                val x = event.getX(index)
                val y = event.getY(index)
                onTouchStart(id, x, y)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until event.pointerCount) {
                    val id = event.getPointerId(i)
                    val x = event.getX(i)
                    val y = event.getY(i)
                    onTouchMove(id, x, y)
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val index = event.actionIndex
                val id = event.getPointerId(index)
                onTouchEnd(id)
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                activeTouches.clear()
                resetAllSticksAndTriggers()
                releaseAll()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun onTouchStart(id: Int, x: Float, y: Float) {
        val tag = hitTest(x, y)
        activeTouches.put(id, tag)
        when (tag) {
            "STICK_L" -> { /* handled in move */ }
            "STICK_R" -> { /* handled in move */ }
            "TRIGGER_L" -> triggerL = 0f
            "TRIGGER_R" -> triggerR = 0f
            "BTN_A" -> { press(Buttons.BTN_A); pressedA = true }
            "BTN_B" -> { press(Buttons.BTN_B); pressedB = true }
            "BTN_X" -> { press(Buttons.BTN_X); pressedX = true }
            "BTN_Y" -> { press(Buttons.BTN_Y); pressedY = true }
            "BTN_LB" -> { press(Buttons.BTN_LB); pressedLB = true }
            "BTN_RB" -> { press(Buttons.BTN_RB); pressedRB = true }
            "BTN_L3" -> { press(Buttons.BTN_L3); pressedL3 = true }
            "BTN_R3" -> { press(Buttons.BTN_R3); pressedR3 = true }
            "BTN_VIEW" -> { press(Buttons.BTN_BACK); pressedView = true }
            "BTN_MENU" -> { press(Buttons.BTN_START); pressedMenu = true }
            "BTN_GUIDE" -> { press(Buttons.BTN_GUIDE); pressedGuide = true }
            "DPAD_UP" -> { press(Buttons.BTN_DPAD_UP); pressedDpadUp = true }
            "DPAD_DOWN" -> { press(Buttons.BTN_DPAD_DOWN); pressedDpadDown = true }
            "DPAD_LEFT" -> { press(Buttons.BTN_DPAD_LEFT); pressedDpadLeft = true }
            "DPAD_RIGHT" -> { press(Buttons.BTN_DPAD_RIGHT); pressedDpadRight = true }
        }
        postInvalidate()
    }

    private fun onTouchMove(id: Int, x: Float, y: Float) {
        val tag = activeTouches.get(id)
        when (tag) {
            "STICK_L" -> {
                val cx = stickLRect.centerX()
                val cy = stickLRect.centerY()
                val radius = stickLRect.width() / 2f
                val dx = ((x - cx) / radius).coerceIn(-1f, 1f)
                val dy = -((y - cy) / radius).coerceIn(-1f, 1f) // up is negative
                stickLx = dx
                stickLy = dy
                applyDeadzone(stickLx, stickLy, true)
            }
            "STICK_R" -> {
                val cx = stickRRect.centerX()
                val cy = stickRRect.centerY()
                val radius = stickRRect.width() / 2f
                val dx = ((x - cx) / radius).coerceIn(-1f, 1f)
                val dy = -((y - cy) / radius).coerceIn(-1f, 1f)
                stickRx = dx
                stickRy = dy
                applyDeadzone(stickRx, stickRy, false)
            }
            "TRIGGER_L" -> {
                triggerL = (1f - (y - ltRect.top) / ltRect.height()).coerceIn(0f, 1f)
            }
            "TRIGGER_R" -> {
                triggerR = (1f - (y - rtRect.top) / rtRect.height()).coerceIn(0f, 1f)
            }
            "DPAD_UP" -> {
                pressedDpadUp = y < dpadRect.centerY()
                pressedDpadDown = false
                pressedDpadLeft = false
                pressedDpadRight = false
                updateDpadBits()
            }
            "DPAD_DOWN" -> {
                pressedDpadDown = y > dpadRect.centerY()
                pressedDpadUp = false
                pressedDpadLeft = false
                pressedDpadRight = false
                updateDpadBits()
            }
            "DPAD_LEFT" -> {
                pressedDpadLeft = x < dpadRect.centerX()
                pressedDpadRight = false
                pressedDpadUp = false
                pressedDpadDown = false
                updateDpadBits()
            }
            "DPAD_RIGHT" -> {
                pressedDpadRight = x > dpadRect.centerX()
                pressedDpadLeft = false
                pressedDpadUp = false
                pressedDpadDown = false
                updateDpadBits()
            }
        }
        postInvalidate()
    }

    private fun onTouchEnd(id: Int) {
        val tag = activeTouches.get(id)
        activeTouches.remove(id)
        when (tag) {
            "STICK_L" -> { stickLx = 0f; stickLy = 0f }
            "STICK_R" -> { stickRx = 0f; stickRy = 0f }
            "TRIGGER_L" -> triggerL = 0f
            "TRIGGER_R" -> triggerR = 0f
            "BTN_A" -> { release(Buttons.BTN_A); pressedA = false }
            "BTN_B" -> { release(Buttons.BTN_B); pressedB = false }
            "BTN_X" -> { release(Buttons.BTN_X); pressedX = false }
            "BTN_Y" -> { release(Buttons.BTN_Y); pressedY = false }
            "BTN_LB" -> { release(Buttons.BTN_LB); pressedLB = false }
            "BTN_RB" -> { release(Buttons.BTN_RB); pressedRB = false }
            "BTN_L3" -> { release(Buttons.BTN_L3); pressedL3 = false }
            "BTN_R3" -> { release(Buttons.BTN_R3); pressedR3 = false }
            "BTN_VIEW" -> { release(Buttons.BTN_BACK); pressedView = false }
            "BTN_MENU" -> { release(Buttons.BTN_START); pressedMenu = false }
            "BTN_GUIDE" -> { release(Buttons.BTN_GUIDE); pressedGuide = false }
            "DPAD_UP" -> { pressedDpadUp = false; updateDpadBits() }
            "DPAD_DOWN" -> { pressedDpadDown = false; updateDpadBits() }
            "DPAD_LEFT" -> { pressedDpadLeft = false; updateDpadBits() }
            "DPAD_RIGHT" -> { pressedDpadRight = false; updateDpadBits() }
        }
        postInvalidate()
    }

    private fun hitTest(x: Float, y: Float): String {
        // Check sticks first (largest regions)
        if (inCircle(x, y, stickLRect.centerX(), stickLRect.centerY(), stickLRect.width() / 2f * 1.3f))
            return "STICK_L"
        if (inCircle(x, y, stickRRect.centerX(), stickRRect.centerY(), stickRRect.width() / 2f * 1.3f))
            return "STICK_R"

        // Triggers
        if (ltRect.contains(x, y)) return "TRIGGER_L"
        if (rtRect.contains(x, y)) return "TRIGGER_R"

        // Shoulders
        if (lbRect.contains(x, y)) return "BTN_LB"
        if (rbRect.contains(x, y)) return "BTN_RB"

        // D-pad
        if (dpadRect.contains(x, y)) {
            val cx = dpadRect.centerX()
            val cy = dpadRect.centerY()
            val dx = Math.abs(x - cx)
            val dy = Math.abs(y - cy)
            if (dx > dy) {
                return if (x < cx) "DPAD_LEFT" else "DPAD_RIGHT"
            } else {
                return if (y < cy) "DPAD_UP" else "DPAD_DOWN"
            }
        }

        // Face buttons
        val faceCx = faceRect.centerX()
        val faceCy = faceRect.centerY()
        val r = faceRect.width() / 3.5f * 1.5f
        if (inCircle(x, y, faceCx, faceCy - r, r)) return "BTN_Y"
        if (inCircle(x, y, faceCx - r, faceCy, r)) return "BTN_X"
        if (inCircle(x, y, faceCx + r, faceCy, r)) return "BTN_B"
        if (inCircle(x, y, faceCx, faceCy + r, r)) return "BTN_A"

        // Center utility
        if (l3Rect.contains(x, y)) return "BTN_L3"
        if (r3Rect.contains(x, y)) return "BTN_R3"
        if (viewRect.contains(x, y)) return "BTN_VIEW"
        if (menuRect.contains(x, y)) return "BTN_MENU"
        if (guideRect.contains(x, y)) return "BTN_GUIDE"

        return "NONE"
    }

    private fun inCircle(x: Float, y: Float, cx: Float, cy: Float, r: Float): Boolean {
        val dx = x - cx
        val dy = y - cy
        return dx * dx + dy * dy <= r * r
    }

    private fun applyDeadzone(x: Float, y: Float, isLeft: Boolean) {
        val deadzone = 0.15f
        var nx = x
        var ny = y
        val mag = Math.hypot(nx.toDouble(), ny.toDouble()).toFloat()
        if (mag < deadzone) {
            nx = 0f; ny = 0f
        } else {
            val scale = (mag - deadzone) / (1f - deadzone)
            nx = nx * scale / mag
            ny = ny * scale / mag
        }
        if (isLeft) { stickLx = nx; stickLy = ny } else { stickRx = nx; stickRy = ny }
    }

    private fun updateDpadBits() {
        var b = inputState.getPad().b
        b = b and (Buttons.BTN_DPAD_UP.inv())
        b = b and (Buttons.BTN_DPAD_DOWN.inv())
        b = b and (Buttons.BTN_DPAD_LEFT.inv())
        b = b and (Buttons.BTN_DPAD_RIGHT.inv())
        if (pressedDpadUp) b = b or Buttons.BTN_DPAD_UP
        if (pressedDpadDown) b = b or Buttons.BTN_DPAD_DOWN
        if (pressedDpadLeft) b = b or Buttons.BTN_DPAD_LEFT
        if (pressedDpadRight) b = b or Buttons.BTN_DPAD_RIGHT
        inputState.getPad().b = b
    }

    private fun press(bit: Int) {
        inputState.press(bit)
    }

    private fun release(bit: Int) {
        inputState.release(bit)
    }

    private fun releaseAll() {
        pressedA = false; pressedB = false; pressedX = false; pressedY = false
        pressedLB = false; pressedRB = false
        pressedL3 = false; pressedR3 = false
        pressedView = false; pressedMenu = false; pressedGuide = false
        pressedDpadUp = false; pressedDpadDown = false; pressedDpadLeft = false; pressedDpadRight = false
    }

    private fun resetAllSticksAndTriggers() {
        stickLx = 0f; stickLy = 0f; stickRx = 0f; stickRy = 0f
        triggerL = 0f; triggerR = 0f
    }

    // ---- Send input at 60Hz ----
    private fun sendInputFrame() {
        val pad = inputState.getPad()
        pad.lx = stickLx
        pad.ly = stickLy
        pad.rx = stickRx
        pad.ry = stickRy
        pad.lt = triggerL
        pad.rt = triggerR
        // Merge button bits from state
        pad.b = inputState.getPad().b
        pad.sanitize()

        // Send via callback
        onInputListener?.let { it(pad) }
    }

    var onInputListener: ((PadInput) -> Unit)? = null

    // ---- Rumble ----
    fun rumble(weak: Int, strong: Int) {
        rumbleWeak = weak
        rumbleStrong = strong
        val vibe = if (strong > weak) strong else weak
        if (vibe > 0 && vibrator != null) {
            val duration = 150L
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                vibrator?.vibrate(VibrationEffect.createOneShot(duration, vibe.coerceIn(0, 255)))
            } else {
                vibrator?.vibrate(duration)
            }
        }
        postInvalidateDelayed(150)
    }
}
