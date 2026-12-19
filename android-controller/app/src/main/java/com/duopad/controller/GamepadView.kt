package com.duopad.controller

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Canvas-rendered neon gamepad matching the high-precision reference HUD:
 * glowing rounded triggers/bumpers, concentric guide target, round colored
 * face buttons, circular D-pad, circular thumbstick wells with neon halos
 * and subtle L3/R3 chips.
 *
 * All touch output goes through [onInputChanged] as a [PadInput] with the
 * final (possibly remapped) button bitmask. [onButtonPressed] reports
 * resolved button bits for sticky/turbo post-processing in MainActivity.
 */
class GamepadView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    companion object {
        /**
         * Normalized layout (0..1 within the pad panel) used when no custom layout entry exists.
         * Right stick + ABXY cluster intentionally stay at their existing positions.
         */
        val DEFAULT_LAYOUT: Map<ControlType, CustomRect> = linkedMapOf(
            // Top corners: glowing LT / RT squircle triggers
            ControlType.LT to CustomRect(0.018f, 0.025f, 0.100f, 0.225f),
            ControlType.RT to CustomRect(0.882f, 0.025f, 0.100f, 0.225f),

            // Bumper pills under the triggers
            ControlType.BTN_LB to CustomRect(0.018f, 0.290f, 0.100f, 0.082f),
            ControlType.BTN_RB to CustomRect(0.882f, 0.290f, 0.100f, 0.082f),

            // Center: large target Guide ring + small View / Menu circles
            ControlType.BTN_GUIDE to CustomRect(0.468f, 0.040f, 0.064f, 0.205f),
            ControlType.BTN_BACK to CustomRect(0.459f, 0.280f, 0.036f, 0.100f),
            ControlType.BTN_START to CustomRect(0.505f, 0.280f, 0.036f, 0.100f),

            // Left side: stick + tight circular D-pad + subtle L3 chip
            ControlType.LEFT_STICK to CustomRect(0.050f, 0.340f, 0.190f, 0.500f),
            ControlType.DPAD_UP to CustomRect(0.304f, 0.4516f, 0.062f, 0.140f),
            ControlType.DPAD_DOWN to CustomRect(0.304f, 0.7184f, 0.062f, 0.140f),
            ControlType.DPAD_LEFT to CustomRect(0.2624f, 0.585f, 0.062f, 0.140f),
            ControlType.DPAD_RIGHT to CustomRect(0.3456f, 0.585f, 0.062f, 0.140f),
            ControlType.BTN_L3 to CustomRect(0.105f, 0.865f, 0.090f, 0.085f),

            // Right side: compact, evenly spaced face diamond + right stick (stick position kept)
            ControlType.BTN_Y to CustomRect(0.6119f, 0.4398f, 0.068f, 0.154f),
            ControlType.BTN_X to CustomRect(0.5619f, 0.5530f, 0.068f, 0.154f),
            ControlType.BTN_B to CustomRect(0.6619f, 0.5530f, 0.068f, 0.154f),
            ControlType.BTN_A to CustomRect(0.6119f, 0.6662f, 0.068f, 0.154f),
            ControlType.RIGHT_STICK to CustomRect(0.760f, 0.340f, 0.190f, 0.500f),
            ControlType.BTN_R3 to CustomRect(0.810f, 0.865f, 0.090f, 0.085f)
        )

        private val BUTTON_CONTROLS = listOf(
            ControlType.BTN_A, ControlType.BTN_B, ControlType.BTN_X, ControlType.BTN_Y,
            ControlType.BTN_LB, ControlType.BTN_RB,
            ControlType.BTN_BACK, ControlType.BTN_START, ControlType.BTN_GUIDE,
            ControlType.BTN_L3, ControlType.BTN_R3,
            ControlType.DPAD_UP, ControlType.DPAD_DOWN, ControlType.DPAD_LEFT, ControlType.DPAD_RIGHT
        )

        private val FACE_COLORS = mapOf(
            ControlType.BTN_A to 0xFF4ADE80.toInt(),
            ControlType.BTN_B to 0xFFFF4F6D.toInt(),
            ControlType.BTN_X to 0xFF3FA2FF.toInt(),
            ControlType.BTN_Y to 0xFFFFC93C.toInt()
        )

        private val DPAD_CONTROLS = listOf(
            ControlType.DPAD_UP, ControlType.DPAD_DOWN, ControlType.DPAD_LEFT, ControlType.DPAD_RIGHT
        )
        private val DPAD_SET = DPAD_CONTROLS.toSet()
        private val STICK_CONTROLS = listOf(ControlType.LEFT_STICK, ControlType.RIGHT_STICK)
        private val TRIGGER_CONTROLS = listOf(ControlType.LT, ControlType.RT)
        private val SIDE_KEYS = listOf("left", "right")
        private const val PRESS_BLOOM_MS = 460L
        private const val STICK_SMOOTH_TAU_MS = 46f
        private const val TRIGGER_ATTACK_TAU_MS = 34f
        private const val TRIGGER_RELEASE_TAU_MS = 72f
        private val CIRCULAR_CONTROLS = listOf(
            ControlType.BTN_GUIDE, ControlType.BTN_BACK, ControlType.BTN_START,
            ControlType.BTN_A, ControlType.BTN_B, ControlType.BTN_X, ControlType.BTN_Y
        )
        private val RECT_CONTROLS = listOf(
            ControlType.LT, ControlType.RT, ControlType.BTN_LB, ControlType.BTN_RB,
            ControlType.BTN_L3, ControlType.BTN_R3
        )

        private val C_BG = 0xFF04070D.toInt()
        private val C_PANEL_TOP = 0xFF081923.toInt()
        private val C_PANEL_BOTTOM = 0xFF03090F.toInt()
        private val C_PANEL_BORDER = 0xFF1D4356.toInt()
        private val C_TRIGGER_TOP = 0xFF0D1F2B.toInt()
        private val C_TRIGGER_BOTTOM = 0xFF040B12.toInt()
        private val C_FACE_CENTER = 0xFF122532.toInt()
        private val C_FACE_MID = 0xFF07121A.toInt()
        private val C_FACE_EDGE = 0xFF030A0F.toInt()
        private val C_STEEL = 0xFF263D4E.toInt()
        private val C_STEEL_LIGHT = 0xFF3A5468.toInt()
        private val C_TEXT = 0xFFFFFFFF.toInt()
        private val C_TEXT_DIM = 0xFF7E9AB0.toInt()
        private val C_ICON = 0xFFD7E4EE.toInt()
        private val C_DARK = 0xFF04070D.toInt()
        private val C_VIOLET = 0xFFA66BFF.toInt()
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val padRect = RectF()
    private val tmpRect = RectF()
    private val bloomRect = RectF()
    private val arcRect = RectF()
    private val chipRect = RectF()
    private val boldFace: Typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    private val blackFace: Typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)

    // ── State ──
    private var seat: Int = 1
    private var connected: Boolean = false
    private var playerColor: Int = Color.parseColor("#22E4FF")
    private var secondaryColor: Int = Color.parseColor("#FF2DA8")

    private val activePointers = mutableMapOf<Int, PointerInfo>()
    private val stickState = mutableMapOf<String, PointF>()
    private val triggerState = mutableMapOf<String, Float>()

    // ── Touch geometry / draw caches ──
    private val density = resources.displayMetrics.density
    private val hitSlop = 10f * density
    private val minHitRadius = 26f * density
    private val dpadCentreDeadzone = 8f * density
    private val hitRects = HashMap<ControlType, RectF>()
    private val hitRadii = HashMap<ControlType, Float>()
    private val dpadHit = RectF()
    private val shaderCache = HashMap<ControlType, ControlShaders>()
    private val pressGlow = HashMap<ControlType, Float>()
    private val pressBloomStartMs = HashMap<ControlType, Long>()
    private val prevPressed = HashSet<ControlType>()
    private var lastGlowTickMs = 0L
    private var pressFrameMs = 0L

    // Smooth purely-visual stick/trigger followers (wire input stays instant).
    private val stickSmooth = HashMap<String, PointF>()
    private val triggerSmooth = HashMap<String, Float>()
    private var analogSmoothLastMs = 0L

    private class ControlShaders {
        var face: Shader? = null
        var well: Shader? = null
        var recess: Shader? = null
        var thumb: Shader? = null
        var vertical: Shader? = null
        var sheen: Shader? = null
    }

    private fun shadersFor(ctrl: ControlType): ControlShaders =
        shaderCache.getOrPut(ctrl) { ControlShaders() }

    // ── Callbacks ──
    /** Fired on every pad state change; the Boolean is true for immediate tap/release events. */
    var onInputChanged: ((PadInput, Boolean) -> Unit)? = null
    var onButtonPressed: ((Int, Boolean) -> Unit)? = null

    // ── Configuration ──
    var stickResponse: StickResponse = StickResponse.LINEAR
    var digitalTriggers: Boolean = false

    var customAccentColor: String = "#22E4FF"
        set(value) { field = value; invalidate() }

    var buttonLedStyle: LEDStyle = LEDStyle.GLOW
        set(value) { field = value; invalidate() }

    var analogLedStyle: String = "halo"
        set(value) { field = value; invalidate() }

    /** When false, draws controls straight on the background with no rounded panel frame (fullscreen play). */
    var panelFrameVisible: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var customLayout: Map<ControlType, CustomRect> = emptyMap()
        set(value) {
            field = value
            rebuildLayout()
        }

    var customMapping: Map<ControlType, Int> = emptyMap()
        set(value) {
            field = value
            invalidate()
        }

    // ── Geometry ──
    private val controlRects = mutableMapOf<ControlType, RectF>()

    private class PointerInfo(var control: ControlType)

    init {
        stickState["left"] = PointF()
        stickState["right"] = PointF()
        triggerState["left"] = 0f
        triggerState["right"] = 0f
        stickSmooth["left"] = PointF()
        stickSmooth["right"] = PointF()
        triggerSmooth["left"] = 0f
        triggerSmooth["right"] = 0f
        setSeat(1)
    }

    // ── Public control API ──

    fun setSeat(s: Int) {
        seat = s
        playerColor = if (s == 2) Color.parseColor("#FF5C7A") else Color.parseColor("#22E4FF")
        secondaryColor = if (s == 2) Color.parseColor("#FFB020") else Color.parseColor("#FF2DA8")
        invalidate()
    }

    fun setConnected(c: Boolean) {
        connected = c
        invalidate()
    }

    fun setThemeColors(primary: Int, secondary: Int) {
        playerColor = primary
        secondaryColor = secondary
        invalidate()
    }

    /** Resolved wire button bit for a digital control, applying custom remaps. */
    fun resolvedBit(type: ControlType): Int =
        customMapping[type] ?: type.defaultBit ?: 0

    /** Clears all touches/sticks/triggers (e.g. when leaving a seat). */
    fun resetState() {
        val pressedControls = activePointers.values.map { it.control }.filter { !it.isStick && !it.isTrigger }
        activePointers.clear()
        pressGlow.clear()
        pressBloomStartMs.clear()
        prevPressed.clear()
        lastGlowTickMs = 0L
        analogSmoothLastMs = 0L
        stickState["left"]?.set(0f, 0f)
        stickState["right"]?.set(0f, 0f)
        stickSmooth["left"]?.set(0f, 0f)
        stickSmooth["right"]?.set(0f, 0f)
        triggerState["left"] = 0f
        triggerState["right"] = 0f
        triggerSmooth["left"] = 0f
        triggerSmooth["right"] = 0f
        for (ctrl in pressedControls) onButtonPressed?.invoke(resolvedBit(ctrl), false)
        invalidate()
    }

    /** Pulses the pad with a vibration; called for incoming `rumble` messages. */
    fun vibrate(weak: Int, strong: Int) {
        val vibrator = ContextCompat.getSystemService(context, Vibrator::class.java) ?: return
        val intensity = maxOf(weak, strong)
        if (intensity <= 0) {
            vibrator.cancel()
            return
        }
        val millis = (70L + intensity.coerceIn(0, 255) * 250L / 255L)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val amplitude = (intensity.coerceIn(0, 100) * 255 / 100).coerceIn(1, 255)
            vibrator.vibrate(VibrationEffect.createOneShot(millis, amplitude))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(millis)
        }
    }

    // ── Layout ──

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        calculateLayout(w, h)
    }

    private fun rebuildLayout() {
        if (width > 0 && height > 0) {
            calculateLayout(width, height)
            invalidate()
        }
    }

    private fun calculateLayout(w: Int, h: Int) {
        val wf = w.toFloat()
        val hf = h.toFloat()
        val padW = wf * 0.94f
        val padH = hf * 0.90f
        val padLeft = (wf - padW) / 2f
        val padTop = (hf - padH) / 2f
        padRect.set(padLeft, padTop, padLeft + padW, padTop + padH)

        controlRects.clear()
        for (ctrl in ALL_CONTROLS) {
            val norm = customLayout[ctrl] ?: DEFAULT_LAYOUT[ctrl] ?: continue
            val x = norm.x.coerceIn(0f, 0.98f)
            val y = norm.y.coerceIn(0f, 0.98f)
            val cw = norm.w.coerceIn(0.02f, 1f - x)
            val ch = norm.h.coerceIn(0.02f, 1f - y)
            controlRects[ctrl] = RectF(
                padLeft + x * padW,
                padTop + y * padH,
                padLeft + (x + cw) * padW,
                padTop + (y + ch) * padH
            )
        }

        rebuildHitAreas()
        shaderCache.clear()
        if (w > 0 && h > 0) updateGestureExclusion(w, h)
    }

    /**
     * Generous invisible touch zones: every control is padded by ~10dp (and small
     * buttons get at least a 52dp touch diameter) so fast thumbs do not need to
     * hit the painted neon outline precisely. The D-pad is one sliding cluster.
     */
    private fun rebuildHitAreas() {
        hitRects.clear()
        hitRadii.clear()
        for (ctrl in ALL_CONTROLS) {
            val r = controlRects[ctrl] ?: continue
            when {
                ctrl in STICK_CONTROLS -> {
                    hitRadii[ctrl] = min(r.width(), r.height()) / 2f + hitSlop * 0.5f
                }
                ctrl in DPAD_SET -> { /* covered by the shared D-pad cluster below */ }
                ctrl in CIRCULAR_CONTROLS -> {
                    hitRadii[ctrl] = max(circleRadius(r) * 1.08f + hitSlop, minHitRadius)
                }
                else -> {
                    val hr = RectF(r)
                    hr.inset(-hitSlop, -hitSlop)
                    hitRects[ctrl] = hr
                }
            }
        }
        var first = true
        for (ctrl in DPAD_CONTROLS) {
            val r = controlRects[ctrl] ?: continue
            if (first) {
                dpadHit.set(r)
                first = false
            } else {
                dpadHit.union(r)
            }
        }
        if (first) dpadHit.setEmpty() else dpadHit.inset(-hitSlop, -hitSlop)
    }

    /** Keeps edge swipes on the controls from being stolen by Android's back/home gestures. */
    private fun updateGestureExclusion(w: Int, h: Int) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val rects = ArrayList<Rect>(ALL_CONTROLS.size)
        val pad = (hitSlop * 0.5f).toInt()
        for (ctrl in ALL_CONTROLS) {
            val r = controlRects[ctrl] ?: continue
            val out = Rect()
            r.roundOut(out)
            out.inset(-pad, -pad)
            if (out.intersect(0, 0, w, h)) rects.add(out)
        }
        systemGestureExclusionRects = rects
    }

    // ── Color / style helpers ──

    private fun glowColor(color: Int, alpha: Float): Int =
        Color.argb((255f * alpha.coerceIn(0f, 1f)).toInt(), Color.red(color), Color.green(color), Color.blue(color))

    private fun blend(c1: Int, c2: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        return Color.rgb(
            (Color.red(c1) * (1f - k) + Color.red(c2) * k).toInt(),
            (Color.green(c1) * (1f - k) + Color.green(c2) * k).toInt(),
            (Color.blue(c1) * (1f - k) + Color.blue(c2) * k).toInt()
        )
    }

    private fun pulseAlpha(): Float {
        val t = System.currentTimeMillis() / 1000.0 * 2.3
        return 0.15f + 0.85f * ((sin(t) + 1.0) / 2.0).toFloat()
    }

    private fun buttonStyle(): String = when (buttonLedStyle) {
        LEDStyle.GLOW -> "glow"
        LEDStyle.SOLID -> "solid"
        LEDStyle.RING -> "ring"
        LEDStyle.PULSE -> "pulse"
        LEDStyle.OFF -> "off"
    }

    private fun analogStyle(): String = when (analogLedStyle) {
        "halo", "glow" -> "glow"
        "solid" -> "solid"
        "ring" -> "ring"
        "pulse" -> "pulse"
        "dynamic" -> "dynamic"
        else -> "off"
    }

    /** Shared neon outline for circles; style is one of glow/solid/ring/pulse/off. */
    private fun neonCircle(
        canvas: Canvas,
        cx: Float, cy: Float, radius: Float,
        color: Int, width: Float, strength: Float,
        style: String, pulse: Float, haloScale: Float = 1f
    ) {
        val s = strength.coerceIn(0f, 1f)
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.BUTT
        when (style) {
            "off" -> {
                paint.strokeWidth = width
                paint.color = C_STEEL
                canvas.drawCircle(cx, cy, radius, paint)
            }
            "solid" -> {
                paint.strokeWidth = width * 1.35f
                paint.color = glowColor(color, 0.95f * s)
                canvas.drawCircle(cx, cy, radius, paint)
            }
            "ring" -> {
                paint.strokeWidth = width * 1.12f
                paint.color = glowColor(color, 0.95f * s)
                canvas.drawCircle(cx, cy, radius, paint)
            }
            else -> {
                val p = if (style == "pulse") (0.25f + 0.75f * pulse) else 1f
                val gs = (s * p).coerceIn(0f, 1f)
                if (gs > 0.01f) {
                    // Feathered multi-layer bloom: overlapping wide strokes melt into one soft edge.
                    paint.strokeWidth = width + 34f * haloScale
                    paint.color = glowColor(color, 0.035f * gs)
                    canvas.drawCircle(cx, cy, radius, paint)
                    paint.strokeWidth = width + 24f * haloScale
                    paint.color = glowColor(color, 0.060f * gs)
                    canvas.drawCircle(cx, cy, radius, paint)
                    paint.strokeWidth = width + 15f * haloScale
                    paint.color = glowColor(color, 0.110f * gs)
                    canvas.drawCircle(cx, cy, radius, paint)
                    paint.strokeWidth = width + 8f * haloScale
                    paint.color = glowColor(color, 0.200f * gs)
                    canvas.drawCircle(cx, cy, radius, paint)
                    paint.strokeWidth = width * 2.0f
                    paint.color = glowColor(color, 0.300f * gs)
                    canvas.drawCircle(cx, cy, radius, paint)
                    paint.strokeWidth = width * 1.15f
                    paint.color = glowColor(color, 0.560f * gs)
                    canvas.drawCircle(cx, cy, radius, paint)
                    paint.strokeWidth = width * 0.62f
                    paint.color = glowColor(color, 0.860f * gs)
                    canvas.drawCircle(cx, cy, radius, paint)
                }
            }
        }
    }

    /** Shared neon outline for rounded rects. */
    private fun neonRoundRect(
        canvas: Canvas,
        r: RectF, radius: Float,
        color: Int, width: Float, strength: Float,
        style: String, pulse: Float, haloScale: Float = 1f
    ) {
        val s = strength.coerceIn(0f, 1f)
        paint.style = Paint.Style.STROKE
        when (style) {
            "off" -> {
                paint.strokeWidth = width
                paint.color = C_STEEL
                canvas.drawRoundRect(r, radius, radius, paint)
            }
            "solid" -> {
                paint.strokeWidth = width * 1.35f
                paint.color = glowColor(color, 0.95f * s)
                canvas.drawRoundRect(r, radius, radius, paint)
            }
            "ring" -> {
                paint.strokeWidth = width * 1.12f
                paint.color = glowColor(color, 0.95f * s)
                canvas.drawRoundRect(r, radius, radius, paint)
            }
            else -> {
                val p = if (style == "pulse") (0.25f + 0.75f * pulse) else 1f
                val gs = (s * p).coerceIn(0f, 1f)
                if (gs > 0.01f) {
                    // Feathered multi-layer bloom (same soft falloff as circles).
                    paint.strokeWidth = width + 34f * haloScale
                    paint.color = glowColor(color, 0.035f * gs)
                    canvas.drawRoundRect(r, radius, radius, paint)
                    paint.strokeWidth = width + 24f * haloScale
                    paint.color = glowColor(color, 0.060f * gs)
                    canvas.drawRoundRect(r, radius, radius, paint)
                    paint.strokeWidth = width + 15f * haloScale
                    paint.color = glowColor(color, 0.110f * gs)
                    canvas.drawRoundRect(r, radius, radius, paint)
                    paint.strokeWidth = width + 8f * haloScale
                    paint.color = glowColor(color, 0.200f * gs)
                    canvas.drawRoundRect(r, radius, radius, paint)
                    paint.strokeWidth = width * 2.0f
                    paint.color = glowColor(color, 0.300f * gs)
                    canvas.drawRoundRect(r, radius, radius, paint)
                    paint.strokeWidth = width * 1.15f
                    paint.color = glowColor(color, 0.560f * gs)
                    canvas.drawRoundRect(r, radius, radius, paint)
                    paint.strokeWidth = width * 0.62f
                    paint.color = glowColor(color, 0.860f * gs)
                    canvas.drawRoundRect(r, radius, radius, paint)
                }
            }
        }
    }

    private fun applyTextPaint(size: Float, color: Int, typeface: Typeface) {
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.textAlign = Paint.Align.CENTER
        paint.typeface = typeface
        paint.textSize = size
        paint.letterSpacing = 0f
        paint.strokeCap = Paint.Cap.BUTT
        paint.strokeJoin = Paint.Join.MITER
        paint.color = color
    }

    private fun fitTextSize(text: String, base: Float, maxWidth: Float, minSize: Float = 10f): Float {
        if (text.isEmpty()) return base
        val measured = paint.measureText(text)
        if (measured > maxWidth && measured > 0f) {
            return (base * maxWidth / measured).coerceAtLeast(minSize)
        }
        return base
    }

    private fun drawCenteredText(canvas: Canvas, text: String, cx: Float, cy: Float, size: Float, color: Int, typeface: Typeface) {
        applyTextPaint(size, color, typeface)
        val fm = paint.fontMetrics
        canvas.drawText(text, cx, cy - (fm.ascent + fm.descent) / 2f, paint)
    }

    private fun remapDot(canvas: Canvas, x: Float, y: Float, radius: Float = 4.5f) {
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = C_BG
        canvas.drawCircle(x, y, radius + 1.8f, paint)
        paint.color = playerColor
        canvas.drawCircle(x, y, radius, paint)
    }

    private fun circleRadius(r: RectF): Float = min(r.width(), r.height()) * 0.46f

    // ── Drawing ──

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        if (controlRects.isEmpty()) calculateLayout(width, height)

        val nowMs = SystemClock.uptimeMillis()
        pressFrameMs = nowMs
        val glowAnimating = updatePressAnimations(nowMs)
        val analogMoving = updateAnalogVisuals(nowMs)
        val pulse = pulseAlpha()

        // Background
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = C_BG
        canvas.drawRect(0f, 0f, w, h, paint)

        // Panel with dark cyan-tinted gradient (omitted in fullscreen play mode)
        if (panelFrameVisible) {
            val panelRadius = (padRect.height() * 0.055f).coerceIn(18f, 46f)
            paint.shader = LinearGradient(
                0f, padRect.top, 0f, padRect.bottom,
                C_PANEL_TOP, C_PANEL_BOTTOM, Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(padRect, panelRadius, panelRadius, paint)
            paint.shader = null

            // Neon panel border
            paint.style = Paint.Style.STROKE
            if (connected) {
                paint.strokeWidth = 16f
                paint.color = glowColor(playerColor, 0.05f)
                canvas.drawRoundRect(padRect, panelRadius, panelRadius, paint)
                paint.strokeWidth = 8f
                paint.color = glowColor(playerColor, 0.12f)
                canvas.drawRoundRect(padRect, panelRadius, panelRadius, paint)
                paint.strokeWidth = 3f
                paint.color = glowColor(playerColor, 0.72f)
                canvas.drawRoundRect(padRect, panelRadius, panelRadius, paint)
            } else {
                paint.strokeWidth = 2.2f
                paint.color = C_PANEL_BORDER
                canvas.drawRoundRect(padRect, panelRadius, panelRadius, paint)
            }
        }

        drawSticks(canvas, pulse)
        drawTriggers(canvas, pulse)
        drawButtons(canvas, pulse)
        drawPressBlooms(canvas)

        if (glowAnimating || analogMoving || (analogStyle() != "off" && hasActiveAnalog()) ||
            buttonLedStyle == LEDStyle.PULSE || analogLedStyle == "pulse"
        ) {
            postInvalidateOnAnimation()
        }
    }

    /** Smooths visual followers only; input samples on the wire stay immediate. */
    private fun updateAnalogVisuals(nowMs: Long): Boolean {
        val dtMs = if (analogSmoothLastMs == 0L) 16f else (nowMs - analogSmoothLastMs).coerceIn(0L, 48L).toFloat()
        analogSmoothLastMs = nowMs
        var moving = false
        for (side in SIDE_KEYS) {
            val target = stickState[side] ?: continue
            val disp = stickSmooth.getOrPut(side) { PointF() }
            val k = 1f - exp(-dtMs / STICK_SMOOTH_TAU_MS)
            val nx = disp.x + (target.x - disp.x) * k
            val ny = disp.y + (target.y - disp.y) * k
            if (abs(target.x - nx) < 0.002f) disp.x = target.x else { disp.x = nx; moving = true }
            if (abs(target.y - ny) < 0.002f) disp.y = target.y else { disp.y = ny; moving = true }

            val trigTarget = triggerState[side] ?: 0f
            val trigDisp = triggerSmooth[side] ?: 0f
            val tau = if (trigTarget > trigDisp) TRIGGER_ATTACK_TAU_MS else TRIGGER_RELEASE_TAU_MS
            val kt = 1f - exp(-dtMs / tau)
            val nt = trigDisp + (trigTarget - trigDisp) * kt
            if (abs(trigTarget - nt) < 0.0015f) {
                triggerSmooth[side] = trigTarget
            } else {
                triggerSmooth[side] = nt
                moving = true
            }
        }
        return moving
    }

    private fun hasActiveAnalog(): Boolean {
        for (side in SIDE_KEYS) {
            val p = stickSmooth[side] ?: stickState[side]
            if (p != null && (abs(p.x) > 0.02f || abs(p.y) > 0.02f)) return true
            val trig = max(triggerState[side] ?: 0f, triggerSmooth[side] ?: 0f)
            if (trig > 0.015f) return true
        }
        return false
    }

    // ── Triggers (LT / RT) ──

    private fun drawTriggers(canvas: Canvas, pulse: Float) {
        val style = analogStyle()
        val live = style != "off"
        val pulseScale = if (style == "pulse") (0.35f + 0.65f * pulse) else 1f
        for (ctrl in TRIGGER_CONTROLS) {
            val r = controlRects[ctrl] ?: continue
            val side = if (ctrl == ControlType.LT) "left" else "right"
            val raw = triggerState[side] ?: 0f
            val value = (triggerSmooth[side] ?: raw).coerceIn(0f, 1f)
            val accent = if (side == "left") playerColor else secondaryColor
            val radius = min(r.width(), r.height()) * 0.42f
            val strength = if (connected) 1f else 0.4f
            val fillTop = r.bottom - r.height() * value

            paint.shader = null
            paint.alpha = 255
            paint.style = Paint.Style.FILL

            // Soft halo spreads outside the trigger as it is pulled (base drawn after masks the interior).
            if (live && value > 0.02f) {
                pressedRoundRectGlow(canvas, r, radius, accent, value * 0.86f * strength * pulseScale)
                paint.shader = null
                paint.alpha = 255
                paint.style = Paint.Style.FILL
            }

            // Dark squircle base (gradient cached until the layout changes)
            val cs = shadersFor(ctrl)
            paint.shader = cs.vertical ?: LinearGradient(
                0f, r.top, 0f, r.bottom,
                C_TRIGGER_TOP, C_TRIGGER_BOTTOM, Shader.TileMode.CLAMP
            ).also { cs.vertical = it }
            canvas.drawRoundRect(r, radius, radius, paint)
            paint.shader = null

            // Analog pull fill rising from the bottom (smoothed visual follower)
            if (value > 0.004f) {
                canvas.save()
                path.reset()
                path.addRoundRect(r, radius, radius, Path.Direction.CW)
                canvas.clipPath(path)
                paint.style = Paint.Style.FILL
                paint.color = glowColor(accent, 0.15f + 0.17f * value)
                canvas.drawRect(r.left, fillTop, r.right, r.bottom, paint)
                // Moving light bands inside the liquid fill.
                val bandT = pressFrameMs / 1000f
                val fillH = (r.bottom - fillTop).coerceAtLeast(1f)
                val phase1 = (bandT * 1.7f) % 1f
                val phase2 = (phase1 + 0.5f) % 1f
                val waveH = (fillH * 0.30f).coerceAtLeast(4f)
                paint.color = glowColor(accent, 0.11f * (0.35f + 0.65f * value))
                val y1 = r.bottom - fillH * phase1
                canvas.drawRect(r.left, y1 - waveH * 0.5f, r.right, y1 + waveH * 0.5f, paint)
                paint.color = glowColor(accent, 0.07f * (0.35f + 0.65f * value))
                val y2 = r.bottom - fillH * phase2
                canvas.drawRect(r.left, y2 - waveH * 0.4f, r.right, y2 + waveH * 0.4f, paint)
                // Bright leading edge with soft halo.
                paint.color = glowColor(accent, 0.35f)
                canvas.drawRect(r.left, fillTop, r.right, fillTop + 7f, paint)
                paint.color = glowColor(accent, 0.78f)
                canvas.drawRect(r.left, fillTop, r.right, fillTop + 3.4f, paint)
                paint.color = glowColor(Color.WHITE, 0.45f)
                canvas.drawRect(r.left, fillTop, r.right, fillTop + 1.5f, paint)
                canvas.restore()
            }

            // Glowing rim follows the selected analog LED style
            neonRoundRect(
                canvas, r, radius, accent, 3.2f,
                if (raw > 0.05f) 1f else 0.92f, style, pulse, haloScale = 0.95f
            )

            // Dynamic style: travelling energy sparks inside the pulled region.
            if (style == "dynamic" && value > 0.01f) {
                val sparkCount = 3
                val t = pressFrameMs / 1000f
                paint.shader = null
                paint.style = Paint.Style.FILL
                for (i in 0 until sparkCount) {
                    val ph = ((t * (0.7f + 0.35f * value) + i / sparkCount.toFloat()) % 1f)
                    val sy = r.bottom - (r.bottom - fillTop) * ph
                    val sx = r.centerX() + sin((t * 2.1f + i * 2.2f)) * r.width() * 0.28f
                    paint.color = glowColor(Color.WHITE, 0.55f * (1f - ph) * value)
                    canvas.drawCircle(sx, sy, 2.2f + 1.4f * (1f - ph), paint)
                }
            }

            // Label + percentage / remap hint
            val base = ctrl.shortLabel
            val mapped = customMapping[ctrl]
            val mainSize = (r.height() * 0.30f).coerceIn(22f, 54f)
            paint.typeface = blackFace
            paint.textSize = mainSize
            val fitted = fitTextSize(base, mainSize, r.width() - 34f, 18f)
            val sub = when {
                mapped != null -> "→ ${Buttons.shortLabelForBit(mapped)}"
                raw > 0.04f -> "${(raw * 100).toInt()}%"
                else -> null
            }
            val mainCy = if (sub != null) r.centerY() - fitted * 0.20f else r.centerY()
            val mainColor = if (raw > 0.60f) C_DARK else (if (connected) accent else glowColor(accent, 0.65f))
            drawCenteredText(canvas, base, r.centerX(), mainCy, fitted, mainColor, blackFace)
            if (sub != null) {
                val subColor = if (raw > 0.60f) C_DARK else glowColor(accent, 0.95f)
                drawCenteredText(canvas, sub, r.centerX(), mainCy + fitted * 0.66f, fitted * 0.42f, subColor, boldFace)
            }
            if (mapped != null) {
                remapDot(canvas, r.right - radius * 0.62f, r.top + radius * 0.62f, 4.5f)
            }
        }
    }

    // ── Analog sticks ──

    private fun drawSticks(canvas: Canvas, pulse: Float) {
        val style = analogStyle()
        val dynamic = style == "dynamic"
        val tSec = pressFrameMs / 1000f
        for (ctrl in STICK_CONTROLS) {
            val r = controlRects[ctrl] ?: continue
            val side = if (ctrl == ControlType.LEFT_STICK) "left" else "right"
            val cx = r.centerX()
            val cy = r.centerY()
            val baseR = min(r.width(), r.height()) / 2f * 0.92f
            val travel = baseR * 0.45f
            val thumbR = baseR * 0.45f
            val accent = if (side == "left") playerColor else secondaryColor
            val rawPos = stickState[side] ?: PointF()
            val pos = stickSmooth[side] ?: rawPos
            val mag = sqrt(pos.x * pos.x + pos.y * pos.y).coerceIn(0f, 1f)
            val active = mag > 0.012f
            val strength = if (connected) 1f else 0.4f
            val cs = shadersFor(ctrl)
            val liveBoost = if (dynamic) (0.55f + 0.45f * mag).coerceIn(0f, 1f) else 1f
            val tx = cx + pos.x * travel
            val ty = cy - pos.y * travel
            val seed = if (side == "left") 2 else 7

            paint.alpha = 255
            paint.shader = null
            paint.style = Paint.Style.FILL

            // Mild smoke bloom licking around the well while the stick is deflected.
            if (dynamic && active) {
                smokeBloom(canvas, cx, cy, baseR + 8f, accent, 0.052f * mag * strength, tSec, seed)
                paint.alpha = 255
                paint.style = Paint.Style.FILL
            }

            // Outer well disk
            paint.alpha = 255
            paint.style = Paint.Style.FILL
            paint.shader = cs.well ?: RadialGradient(
                cx, cy, baseR,
                intArrayOf(0xFF15242F.toInt(), 0xFF0A141D.toInt(), 0xFF040B11.toInt()),
                floatArrayOf(0f, 0.66f, 1f), Shader.TileMode.CLAMP
            ).also { cs.well = it }
            canvas.drawCircle(cx, cy, baseR, paint)
            paint.shader = null

            if (style == "solid") {
                paint.style = Paint.Style.FILL
                paint.color = glowColor(accent, 0.10f * strength)
                canvas.drawCircle(cx, cy, baseR * 0.97f, paint)
            }

            // Neon halo around the well (dynamic style breathes brighter with deflection)
            val rimStrength = ((if (dynamic) 0.62f + 0.38f * mag else 1f) * strength).coerceIn(0f, 1f)
            neonCircle(
                canvas, cx, cy, baseR - 2.5f, accent, 3.4f, rimStrength, style, pulse,
                haloScale = 1.35f + if (dynamic) 0.35f * mag else 0f
            )
            paint.alpha = 255

            if (style != "off") {
                // Inner bezel ring
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 3f
                paint.color = glowColor(C_STEEL, 0.95f)
                canvas.drawCircle(cx, cy, baseR * 0.82f, paint)

                // Recessed well
                paint.style = Paint.Style.FILL
                paint.shader = cs.recess ?: RadialGradient(
                    cx, cy, baseR * 0.74f,
                    intArrayOf(0xFF0E1C26.toInt(), 0xFF071018.toInt(), 0xFF02070B.toInt()),
                    floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP
                ).also { cs.recess = it }
                canvas.drawCircle(cx, cy, baseR * 0.76f, paint)
                paint.shader = null

                // Subtle accent guide ring
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 2.2f
                paint.color = glowColor(accent, 0.22f * strength)
                canvas.drawCircle(cx, cy, baseR * 0.62f, paint)

                // Live analog energy, clipped to the recess so the bezel stays crisp.
                if (active) {
                    canvas.save()
                    path.reset()
                    path.addCircle(cx, cy, baseR * 0.76f, Path.Direction.CW)
                    canvas.clipPath(path)

                    if (dynamic) {
                        // Soft directional energy wash pulled toward the tilt.
                        paint.style = Paint.Style.FILL
                        paint.color = glowColor(accent, 0.065f * mag * strength)
                        canvas.drawCircle(
                            cx + (tx - cx) * 0.40f, cy + (ty - cy) * 0.40f,
                            baseR * (0.52f + 0.20f * mag), paint
                        )
                        // Smoky wake trailing behind the thumb.
                        for (i in 3 downTo 1) {
                            val f = i / 4f
                            val wx = cx + (tx - cx) * (0.25f + 0.65f * f)
                            val wy = cy + (ty - cy) * (0.25f + 0.65f * f)
                            val ox = sin(tSec * 2.1f + i * 1.9f + seed) * baseR * 0.035f
                            val oy = cos(tSec * 1.8f + i * 2.3f + seed) * baseR * 0.035f
                            paint.color = glowColor(accent, (0.034f + 0.024f * f) * mag * strength)
                            canvas.drawCircle(wx + ox, wy + oy, thumbR * (0.55f + 0.40f * f), paint)
                            paint.color = glowColor(accent, (0.024f + 0.018f * f) * mag * strength)
                            canvas.drawCircle(wx - ox * 0.6f, wy - oy * 0.6f, thumbR * (0.85f + 0.30f * f), paint)
                        }
                        // Expanding soft pulse rings drifting out from the centre.
                        paint.style = Paint.Style.STROKE
                        val cycle = (tSec * (0.85f + 0.85f * mag) + if (side == "right") 0.5f else 0f) % 1f
                        val pr = baseR * (0.22f + 0.54f * cycle)
                        val pa = (1f - cycle) * 0.24f * mag * strength
                        paint.strokeWidth = 10f
                        paint.color = glowColor(accent, pa * 0.30f)
                        canvas.drawCircle(cx, cy, pr, paint)
                        paint.strokeWidth = 2.8f
                        paint.color = glowColor(accent, pa * 0.95f)
                        canvas.drawCircle(cx, cy, pr, paint)
                        // Orbiting energy arcs.
                        val arcR = baseR * 0.69f
                        arcRect.set(cx - arcR, cy - arcR, cx + arcR, cy + arcR)
                        val spin = tSec * (1.5f + 2.4f * mag) + if (side == "right") PI.toFloat() else 0f
                        paint.strokeCap = Paint.Cap.ROUND
                        for (k in 0 until 2) {
                            val startDeg = Math.toDegrees((spin + k * PI).toDouble()).toFloat()
                            val sweepDeg = 34f + 86f * mag
                            paint.strokeWidth = 9f + 4f * mag
                            paint.color = glowColor(accent, 0.08f * liveBoost * strength)
                            canvas.drawArc(arcRect, startDeg, sweepDeg, false, paint)
                            paint.strokeWidth = 3.6f
                            paint.color = glowColor(accent, 0.42f * liveBoost * strength)
                            canvas.drawArc(arcRect, startDeg, sweepDeg, false, paint)
                            paint.strokeWidth = 1.5f
                            paint.color = glowColor(Color.WHITE, 0.30f * mag * strength)
                            canvas.drawArc(arcRect, startDeg + sweepDeg * 0.15f, sweepDeg * 0.50f, false, paint)
                        }
                        paint.strokeCap = Paint.Cap.BUTT
                    } else {
                        // Mild cloud wisp trailing the thumb on the other live styles.
                        paint.style = Paint.Style.FILL
                        paint.color = glowColor(accent, 0.05f * mag * strength)
                        canvas.drawCircle(
                            cx + (tx - cx) * 0.45f, cy + (ty - cy) * 0.45f,
                            baseR * (0.34f + 0.12f * mag), paint
                        )
                    }
                    canvas.restore()
                    paint.style = Paint.Style.FILL
                    paint.alpha = 255
                }

                // Directional magnitude meter hugging the guide ring: grows and follows the tilt.
                if (active) {
                    paint.style = Paint.Style.STROKE
                    paint.strokeCap = Paint.Cap.ROUND
                    val guideR = baseR * 0.62f
                    arcRect.set(cx - guideR, cy - guideR, cx + guideR, cy + guideR)
                    val dirDeg = Math.toDegrees(atan2((-pos.y).toDouble(), pos.x.toDouble())).toFloat()
                    val sweepDeg = 300f * mag
                    val startDeg = dirDeg - sweepDeg / 2f
                    paint.strokeWidth = 7f
                    paint.color = glowColor(accent, 0.10f * strength)
                    canvas.drawArc(arcRect, startDeg, sweepDeg, false, paint)
                    paint.strokeWidth = 3.0f
                    paint.color = glowColor(accent, 0.68f * strength)
                    canvas.drawArc(arcRect, startDeg, sweepDeg, false, paint)
                    paint.strokeWidth = 1.2f
                    paint.color = glowColor(Color.WHITE, 0.42f * mag * strength)
                    canvas.drawArc(arcRect, startDeg + sweepDeg * 0.08f, sweepDeg * 0.84f, false, paint)
                    // Bright bead at the leading tip of the arc.
                    val tipRad = Math.toRadians((startDeg + sweepDeg).toDouble())
                    val tipX = cx + cos(tipRad).toFloat() * guideR
                    val tipY = cy + sin(tipRad).toFloat() * guideR
                    paint.style = Paint.Style.FILL
                    paint.color = glowColor(accent, 0.85f * strength)
                    canvas.drawCircle(tipX, tipY, 3.6f, paint)
                    paint.color = glowColor(Color.WHITE, 0.85f)
                    canvas.drawCircle(tipX, tipY, 1.6f, paint)
                    paint.strokeCap = Paint.Cap.BUTT
                }
            } else {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 2.6f
                paint.color = glowColor(C_STEEL, 0.9f)
                canvas.drawCircle(cx, cy, baseR * 0.76f, paint)
            }

            // Thumb glow (smoothed follower position)
            if (active && style != "off") {
                val p = if (style == "pulse") (0.30f + 0.70f * pulse) else 1f
                neonCircle(
                    canvas, tx, ty, thumbR + 2f, accent, 2.6f,
                    (0.85f * strength * p * liveBoost).coerceIn(0f, 1f),
                    if (style == "solid" || style == "ring") "ring" else "glow", pulse,
                    haloScale = 0.55f + if (dynamic) 0.35f * mag else 0f
                )
                paint.alpha = 255
            }

            // Thumb body with offset highlight. Shader is anchored at (0,0) and reused
            // for every thumb position via canvas translation (no per-frame allocations).
            val thumbShader = cs.thumb ?: RadialGradient(
                -thumbR * 0.30f, -thumbR * 0.32f, thumbR * 1.65f,
                intArrayOf(0xFF3B4855.toInt(), 0xFF1D2731.toInt(), 0xFF0A1016.toInt()),
                floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP
            ).also { cs.thumb = it }
            canvas.save()
            canvas.translate(tx, ty)
            paint.style = Paint.Style.FILL
            paint.shader = thumbShader
            canvas.drawCircle(0f, 0f, thumbR, paint)
            canvas.restore()
            paint.shader = null

            // Thumb rim
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2.6f
            paint.color = if (style == "off") glowColor(C_STEEL_LIGHT, 0.85f)
                else glowColor(blend(C_STEEL_LIGHT, accent, 0.35f + (if (dynamic) 0.35f * mag else 0f)), 0.95f)
            canvas.drawCircle(tx, ty, thumbR - 1.3f, paint)

            // Inner dimple + center dot
            paint.strokeWidth = 2f
            paint.color = glowColor(Color.WHITE, 0.06f)
            canvas.drawCircle(tx, ty, thumbR * 0.56f, paint)

            paint.style = Paint.Style.FILL
            if (active && style != "off") {
                paint.color = glowColor(accent, (0.22f + (if (dynamic) 0.10f * mag else 0f)) * strength)
                canvas.drawCircle(tx, ty, thumbR * 0.26f, paint)
                paint.color = glowColor(accent, 0.95f)
                canvas.drawCircle(tx, ty, thumbR * (0.12f + (if (dynamic) 0.03f * mag else 0f)), paint)
            } else {
                paint.color = glowColor(accent, if (style == "off") 0.15f else 0.55f * strength)
                canvas.drawCircle(tx, ty, thumbR * 0.11f, paint)
            }
        }
    }

    /** Low-alpha layered puffs by @effect: soft smoke bloom wrapping a neon shape. */
    private fun smokeBloom(
        canvas: Canvas,
        cx: Float, cy: Float, radius: Float,
        accent: Int, alpha: Float, tSec: Float, seed: Int
    ) {
        if (alpha <= 0.002f) return
        paint.shader = null
        paint.style = Paint.Style.FILL
        for (i in 0 until 6) {
            val ang = (i * 60f + seed * 37f) * (PI.toFloat() / 180f) + sin(tSec * 1.3f + i * 1.7f + seed) * 0.18f
            val dist = radius * (0.28f + 0.13f * ((i + seed) % 3))
            val px = cx + cos(ang) * dist
            val py = cy + sin(ang) * dist
            val puffR = radius * (0.40f + 0.08f * (i % 2))
            val ox = cos(ang + 1.1f) * puffR * 0.22f
            val oy = sin(ang + 1.1f) * puffR * 0.22f
            paint.color = glowColor(accent, alpha * 0.55f)
            canvas.drawCircle(px, py, puffR * 1.35f, paint)
            paint.color = glowColor(accent, alpha * 0.85f)
            canvas.drawCircle(px + ox, py + oy, puffR * 0.85f, paint)
            paint.color = glowColor(accent, alpha * 1.05f)
            canvas.drawCircle(px - ox * 0.8f, py - oy * 0.8f, puffR * 0.46f, paint)
        }
    }

    // ── Digital controls ──

    private fun isControlPressed(ctrl: ControlType): Boolean {
        for (info in activePointers.values) {
            if (info.control == ctrl) return true
        }
        return false
    }

    private fun pressAmount(ctrl: ControlType): Float = pressGlow[ctrl] ?: 0f

    private fun hasPressVisual(ctrl: ControlType): Boolean =
        isControlPressed(ctrl) || (pressGlow[ctrl] ?: 0f) > 0.001f

    /**
     * Advances the smooth press-glow envelope per button. Touch-down ignites fast
     * (snappy feedback) and release melts away softly, while a held button keeps
     * a gentle breathing halo. Returns true while another frame is needed.
     */
    private fun updatePressAnimations(nowMs: Long): Boolean {
        val dtMs = if (lastGlowTickMs == 0L) 16f else (nowMs - lastGlowTickMs).coerceIn(0L, 48L).toFloat()
        lastGlowTickMs = nowMs
        var keepAnimating = false
        for (ctrl in BUTTON_CONTROLS) {
            val pressedNow = isControlPressed(ctrl)
            val wasPressed = ctrl in prevPressed
            if (pressedNow && !wasPressed) {
                pressBloomStartMs[ctrl] = nowMs
            }
            if (pressedNow) prevPressed.add(ctrl) else if (wasPressed) prevPressed.remove(ctrl)

            val target = if (pressedNow) 1f else 0f
            val cur = pressGlow[ctrl] ?: 0f
            if (cur == target) {
                if (target > 0f) keepAnimating = true
                continue
            }
            val tau = if (target > cur) 38f else 82f
            val k = 1f - exp(-dtMs / tau)
            var next = cur + (target - cur) * k
            if (abs(next - target) < 0.015f) next = target
            if (next <= 0f) pressGlow.remove(ctrl) else pressGlow[ctrl] = next
            keepAnimating = true
        }
        if (pressBloomStartMs.isNotEmpty()) {
            val iterator = pressBloomStartMs.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                if (nowMs - entry.value >= PRESS_BLOOM_MS) iterator.remove() else keepAnimating = true
            }
        }
        return keepAnimating
    }

    private fun isRemapped(ctrl: ControlType): Boolean {
        val def = ctrl.defaultBit ?: return false
        return resolvedBit(ctrl) != def
    }

    private fun outputLabel(ctrl: ControlType, base: String): String =
        if (isRemapped(ctrl)) Buttons.shortLabelForBit(resolvedBit(ctrl)) else base

    private fun drawButtons(canvas: Canvas, pulse: Float) {
        val style = buttonStyle()
        val strength = if (connected) 1f else 0.4f
        // Two passes: resting buttons first, anything glowing drawn on top so its halo is never clipped.
        for (pass in 0 until 2) {
            val drawOnTop = pass == 1
            for (ctrl in BUTTON_CONTROLS) {
                if (hasPressVisual(ctrl) != drawOnTop) continue
                val r = controlRects[ctrl] ?: continue
                when (ctrl) {
                    ControlType.BTN_A, ControlType.BTN_B, ControlType.BTN_X, ControlType.BTN_Y ->
                        drawFaceButton(canvas, ctrl, r, pulse, strength, style)
                    ControlType.DPAD_UP, ControlType.DPAD_DOWN, ControlType.DPAD_LEFT, ControlType.DPAD_RIGHT ->
                        drawDpadButton(canvas, ctrl, r, pulse, strength, style)
                    ControlType.BTN_LB, ControlType.BTN_RB ->
                        drawBumperButton(canvas, ctrl, r, pulse, strength, style)
                    ControlType.BTN_GUIDE ->
                        drawGuideButton(canvas, r, pulse, strength, style)
                    ControlType.BTN_BACK, ControlType.BTN_START ->
                        drawMiniButton(canvas, ctrl, r, pulse, strength, style)
                    ControlType.BTN_L3, ControlType.BTN_R3 ->
                        drawChipButton(canvas, ctrl, r)
                    else -> {}
                }
            }
        }
    }

    /** Accent color used for a button's press bloom. */
    private fun accentForControl(ctrl: ControlType): Int = when (ctrl) {
        ControlType.BTN_A, ControlType.BTN_B, ControlType.BTN_X, ControlType.BTN_Y -> FACE_COLORS[ctrl] ?: playerColor
        ControlType.BTN_LB -> C_VIOLET
        ControlType.BTN_RB -> playerColor
        ControlType.BTN_BACK, ControlType.BTN_START -> blend(C_ICON, playerColor, 0.25f)
        else -> playerColor
    }

    /**
     * Mild smoke-like light bloom emitted around a button on touch-down: soft layered
     * puffs + a feather-light expanding halo that fade over PRESS_BLOOM_MS, echoing the
     * neon outline without overpowering the button face or its pressed color.
     */
    private fun drawPressBlooms(canvas: Canvas) {
        if (pressBloomStartMs.isEmpty()) return
        val now = pressFrameMs
        for (ctrl in BUTTON_CONTROLS) {
            val start = pressBloomStartMs[ctrl] ?: continue
            val age = now - start
            if (age < 0L || age >= PRESS_BLOOM_MS) continue
            val r = controlRects[ctrl] ?: continue
            val t = age.toFloat() / PRESS_BLOOM_MS
            val rem = 1f - t
            val ease = 1f - rem * rem * rem
            val fade = rem * rem
            val softFade = fade * (0.45f + 0.55f * rem)
            val flash = rem * rem * rem * rem
            val accent = accentForControl(ctrl)
            val seed = ctrl.ordinal

            paint.shader = null
            paint.alpha = 255

            if (ctrl in DPAD_SET || ctrl in CIRCULAR_CONTROLS) {
                val cx = r.centerX()
                val cy = r.centerY()
                val radius = circleRadius(r)

                // Brief inner flash as the button ignites.
                paint.style = Paint.Style.FILL
                paint.color = glowColor(accent, 0.14f * flash)
                canvas.drawCircle(cx, cy, radius * (1.02f + 0.18f * ease), paint)

                // Slow smoke puffs wrapping the rim.
                for (i in 0 until 7) {
                    val ang = (i * (360f / 7f) + seed * 29f) * (PI.toFloat() / 180f) + t * 0.45f
                    val drift = radius * (0.82f + 0.38f * ease + 0.08f * ((i + seed) % 3))
                    val px = cx + cos(ang) * drift
                    val py = cy + sin(ang) * drift
                    val pr = radius * (0.34f + 0.07f * ((i + seed) % 2)) * (0.85f + 0.30f * ease)
                    paint.color = glowColor(accent, 0.050f * softFade)
                    canvas.drawCircle(px, py, pr * 1.35f, paint)
                    paint.color = glowColor(accent, 0.070f * softFade)
                    canvas.drawCircle(px + cos(ang + 1.2f) * pr * 0.22f, py + sin(ang + 1.2f) * pr * 0.22f, pr * 0.82f, paint)
                    paint.color = glowColor(accent, 0.090f * softFade)
                    canvas.drawCircle(px - cos(ang + 1.2f) * pr * 0.15f, py - sin(ang + 1.2f) * pr * 0.15f, pr * 0.44f, paint)
                }

                // Feather-light neon echo ring drifting outward.
                paint.style = Paint.Style.STROKE
                paint.strokeCap = Paint.Cap.BUTT
                val ringR = radius * (1.02f + 0.52f * ease)
                paint.strokeWidth = radius * 0.42f * (1f - 0.35f * t)
                paint.color = glowColor(accent, 0.06f * fade)
                canvas.drawCircle(cx, cy, ringR, paint)
                paint.strokeWidth = radius * 0.20f * (1f - 0.25f * t)
                paint.color = glowColor(accent, 0.11f * fade)
                canvas.drawCircle(cx, cy, ringR, paint)
                paint.strokeWidth = radius * 0.075f
                paint.color = glowColor(accent, 0.19f * fade)
                canvas.drawCircle(cx, cy, ringR, paint)
            } else {
                val isChip = ctrl == ControlType.BTN_L3 || ctrl == ControlType.BTN_R3
                val corner: Float
                if (isChip) {
                    val chip = chipBounds(r)
                    bloomRect.set(chip)
                    corner = chip.height() / 2f
                } else {
                    bloomRect.set(r)
                    corner = r.height() / 2f
                }
                val base = min(bloomRect.width(), bloomRect.height())
                val cx = bloomRect.centerX()
                val cy = bloomRect.centerY()
                val halfW = bloomRect.width() / 2f
                val halfH = bloomRect.height() / 2f

                // Brief inner flash as the button ignites.
                paint.style = Paint.Style.FILL
                val flashPad = 4f + base * 0.08f * ease
                tmpRect.set(bloomRect.left - flashPad, bloomRect.top - flashPad, bloomRect.right + flashPad, bloomRect.bottom + flashPad)
                paint.color = glowColor(accent, 0.13f * flash)
                canvas.drawRoundRect(tmpRect, corner + flashPad, corner + flashPad, paint)

                // Slow smoke puffs tracing the pill / squircle silhouette.
                for (i in 0 until 8) {
                    val ang = (i * 45f + seed * 23f) * (PI.toFloat() / 180f) + t * 0.35f
                    val ex = halfW + base * (0.14f + 0.16f * ease)
                    val ey = halfH + base * (0.14f + 0.16f * ease)
                    val px = cx + cos(ang) * ex
                    val py = cy + sin(ang) * ey
                    val pr = base * (0.30f + 0.06f * ((i + seed) % 2)) * (0.85f + 0.28f * ease)
                    paint.color = glowColor(accent, 0.048f * softFade)
                    canvas.drawCircle(px, py, pr * 1.35f, paint)
                    paint.color = glowColor(accent, 0.068f * softFade)
                    canvas.drawCircle(px + cos(ang) * pr * 0.20f, py + sin(ang) * pr * 0.20f, pr * 0.82f, paint)
                    paint.color = glowColor(accent, 0.088f * softFade)
                    canvas.drawCircle(px - cos(ang) * pr * 0.14f, py - sin(ang) * pr * 0.14f, pr * 0.44f, paint)
                }

                // Feather-light rounded halo echo drifting outward.
                val pad = base * (0.05f + 0.26f * ease)
                tmpRect.set(bloomRect.left - pad, bloomRect.top - pad, bloomRect.right + pad, bloomRect.bottom + pad)
                val rr = corner + pad
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = base * 0.34f * (1f - 0.30f * t)
                paint.color = glowColor(accent, 0.055f * fade)
                canvas.drawRoundRect(tmpRect, rr, rr, paint)
                paint.strokeWidth = base * 0.16f * (1f - 0.25f * t)
                paint.color = glowColor(accent, 0.10f * fade)
                canvas.drawRoundRect(tmpRect, rr, rr, paint)
                paint.strokeWidth = (base * 0.055f).coerceAtLeast(2f)
                paint.color = glowColor(accent, 0.18f * fade)
                canvas.drawRoundRect(tmpRect, rr, rr, paint)
            }
        }
        paint.alpha = 255
        paint.style = Paint.Style.FILL
    }

    /** Soft feathered neon bloom behind a pressed circular button (drawn before its lit body). */
    private fun pressedCircleGlow(canvas: Canvas, cx: Float, cy: Float, radius: Float, accent: Int, amount: Float) {
        val g = amount.coerceIn(0f, 1f)
        if (g <= 0.001f) return
        // Slow, gentle breathing while held makes the glow feel alive instead of frozen.
        val breathe = 0.90f + 0.10f * sin(pressFrameMs / 1000.0 * 5.4).toFloat()
        val a = g * breathe

        paint.shader = null
        paint.alpha = 255
        paint.style = Paint.Style.FILL
        // Wide feathered halo fading smoothly into the dark background.
        paint.color = glowColor(accent, 0.06f * a)
        canvas.drawCircle(cx, cy, radius + radius * 0.56f + 12f, paint)
        paint.color = glowColor(accent, 0.10f * a)
        canvas.drawCircle(cx, cy, radius + radius * 0.34f + 7f, paint)
        paint.color = glowColor(accent, 0.14f * a)
        canvas.drawCircle(cx, cy, radius + radius * 0.16f + 3f, paint)

        // Soft rim bloom built from blended strokes (no hard banding).
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.BUTT
        paint.strokeJoin = Paint.Join.MITER
        paint.strokeWidth = radius * 0.80f
        paint.color = glowColor(accent, 0.07f * a)
        canvas.drawCircle(cx, cy, radius + radius * 0.07f, paint)
        paint.strokeWidth = radius * 0.50f
        paint.color = glowColor(accent, 0.15f * a)
        canvas.drawCircle(cx, cy, radius + radius * 0.04f, paint)
        paint.strokeWidth = radius * 0.26f
        paint.color = glowColor(accent, 0.32f * a)
        canvas.drawCircle(cx, cy, radius + 1.5f, paint)
        paint.strokeWidth = radius * 0.11f
        paint.color = glowColor(accent, 0.52f * a)
        canvas.drawCircle(cx, cy, radius, paint)
    }

    /** Pressed circular body: lit accent disc with a soft top sheen and crisp bright rim. */
    private fun pressedDiscBody(canvas: Canvas, ctrl: ControlType, cx: Float, cy: Float, radius: Float, accent: Int, amount: Float) {
        val g = amount.coerceIn(0f, 1f)
        if (g <= 0.001f) return
        paint.shader = null
        paint.alpha = 255
        paint.style = Paint.Style.FILL
        paint.color = glowColor(accent, g)
        canvas.drawCircle(cx, cy, radius + 1.5f, paint)

        val cs = shadersFor(ctrl)
        val sheen = cs.sheen ?: RadialGradient(
            -radius * 0.26f, -radius * 0.34f, radius * 1.55f,
            intArrayOf(0x55FFFFFF, 0x1FFFFFFF, 0x00FFFFFF),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP
        ).also { cs.sheen = it }
        canvas.save()
        canvas.translate(cx, cy)
        paint.shader = sheen
        paint.alpha = (255f * g).toInt().coerceIn(0, 255)
        canvas.drawCircle(0f, 0f, radius + 1.5f, paint)
        canvas.restore()
        paint.shader = null
        paint.alpha = 255

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.2f
        paint.color = glowColor(Color.WHITE, 0.55f * g)
        canvas.drawCircle(cx, cy, radius - 1.2f, paint)
        paint.strokeWidth = 1.2f
        paint.color = glowColor(Color.WHITE, 0.20f * g)
        canvas.drawCircle(cx, cy, radius * 0.86f, paint)
        paint.alpha = 255
    }

    /** Soft feathered neon bloom behind a pressed pill/squircle button (drawn before its lit body). */
    private fun pressedRoundRectGlow(canvas: Canvas, r: RectF, radius: Float, accent: Int, amount: Float) {
        val g = amount.coerceIn(0f, 1f)
        if (g <= 0.001f) return
        val breathe = 0.90f + 0.10f * sin(pressFrameMs / 1000.0 * 5.4).toFloat()
        val a = g * breathe
        paint.shader = null
        paint.alpha = 255
        paint.style = Paint.Style.FILL

        // Feathered outer halo.
        val base = min(r.width(), r.height())
        val spread = 17f + base * 0.12f
        paint.color = glowColor(accent, 0.06f * a)
        tmpRect.set(r.left - spread, r.top - spread, r.right + spread, r.bottom + spread)
        canvas.drawRoundRect(tmpRect, radius + spread, radius + spread, paint)
        val outer = spread * 0.66f
        paint.color = glowColor(accent, 0.10f * a)
        tmpRect.set(r.left - outer, r.top - outer, r.right + outer, r.bottom + outer)
        canvas.drawRoundRect(tmpRect, radius + outer, radius + outer, paint)
        val mid = spread * 0.34f
        paint.color = glowColor(accent, 0.14f * a)
        tmpRect.set(r.left - mid, r.top - mid, r.right + mid, r.bottom + mid)
        canvas.drawRoundRect(tmpRect, radius + mid, radius + mid, paint)

        // Soft blended rim bloom.
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.BUTT
        paint.strokeJoin = Paint.Join.MITER
        paint.strokeWidth = base * 0.76f
        paint.color = glowColor(accent, 0.07f * a)
        canvas.drawRoundRect(r, radius, radius, paint)
        paint.strokeWidth = base * 0.46f
        paint.color = glowColor(accent, 0.15f * a)
        canvas.drawRoundRect(r, radius, radius, paint)
        paint.strokeWidth = base * 0.24f
        paint.color = glowColor(accent, 0.32f * a)
        canvas.drawRoundRect(r, radius, radius, paint)
        paint.strokeWidth = base * 0.10f
        paint.color = glowColor(accent, 0.52f * a)
        canvas.drawRoundRect(r, radius, radius, paint)
        paint.alpha = 255
    }

    private fun drawFaceButton(canvas: Canvas, ctrl: ControlType, r: RectF, pulse: Float, strength: Float, style: String) {
        val cx = r.centerX()
        val cy = r.centerY()
        val radius = circleRadius(r)
        val accent = FACE_COLORS[ctrl] ?: playerColor
        val g = pressAmount(ctrl)
        val remapped = isRemapped(ctrl)

        // Resting face plate (always drawn); touched state cross-fades smoothly on top.
        val cs = shadersFor(ctrl)
        val shader = cs.face ?: RadialGradient(
            0f, -radius * 0.25f, radius * 1.5f,
            intArrayOf(C_FACE_CENTER, C_FACE_MID, C_FACE_EDGE),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
        ).also { cs.face = it }
        canvas.save()
        canvas.translate(cx, cy)
        paint.alpha = 255
        paint.style = Paint.Style.FILL
        paint.shader = shader
        canvas.drawCircle(0f, 0f, radius, paint)
        canvas.restore()
        paint.shader = null
        paint.color = glowColor(accent, 0.07f)
        canvas.drawCircle(cx, cy, radius * 0.82f, paint)
        neonCircle(canvas, cx, cy, radius - 2f, accent, 3.2f, 0.9f, style, pulse, haloScale = 0.95f)

        if (g > 0.001f) {
            pressedCircleGlow(canvas, cx, cy, radius, accent, g)
            pressedDiscBody(canvas, ctrl, cx, cy, radius, accent, g)
        }

        val label = if (remapped) Buttons.shortLabelForBit(resolvedBit(ctrl)) else ctrl.shortLabel
        paint.typeface = blackFace
        paint.textSize = radius * 0.88f
        val size = fitTextSize(label, radius * 0.88f, radius * 1.38f, 16f)
        drawCenteredText(canvas, label, cx, cy, size, blend(accent, C_DARK, g), blackFace)

        if (remapped) remapDot(canvas, cx + radius * 0.70f, cy - radius * 0.70f, 4.5f)
    }

    private fun drawDpadButton(canvas: Canvas, ctrl: ControlType, r: RectF, pulse: Float, strength: Float, style: String) {
        val cx = r.centerX()
        val cy = r.centerY()
        val radius = circleRadius(r)
        val accent = playerColor
        val g = pressAmount(ctrl)
        val remapped = isRemapped(ctrl)

        // Resting face plate; touch glow cross-fades on top (also smooths sliding around the D-pad).
        val cs = shadersFor(ctrl)
        val shader = cs.face ?: RadialGradient(
            0f, -radius * 0.20f, radius * 1.45f,
            intArrayOf(C_FACE_CENTER, C_FACE_MID, C_FACE_EDGE),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
        ).also { cs.face = it }
        canvas.save()
        canvas.translate(cx, cy)
        paint.alpha = 255
        paint.style = Paint.Style.FILL
        paint.shader = shader
        canvas.drawCircle(0f, 0f, radius, paint)
        canvas.restore()
        paint.shader = null
        neonCircle(canvas, cx, cy, radius - 2f, accent, 3f, 0.9f, style, pulse, haloScale = 0.85f)

        if (g > 0.001f) {
            pressedCircleGlow(canvas, cx, cy, radius, accent, g)
            pressedDiscBody(canvas, ctrl, cx, cy, radius, accent, g)
        }

        if (remapped) {
            val label = Buttons.shortLabelForBit(resolvedBit(ctrl))
            paint.typeface = blackFace
            paint.textSize = radius * 0.80f
            val size = fitTextSize(label, radius * 0.80f, radius * 1.35f, 14f)
            drawCenteredText(canvas, label, cx, cy, size, blend(accent, C_DARK, g), blackFace)
            remapDot(canvas, cx + radius * 0.68f, cy - radius * 0.68f, 4.2f)
        } else {
            // Glowing chevron arrow, rotated per direction
            val angle = when (ctrl) {
                ControlType.DPAD_UP -> 0f
                ControlType.DPAD_RIGHT -> 90f
                ControlType.DPAD_DOWN -> 180f
                else -> 270f
            }
            canvas.save()
            canvas.translate(cx, cy)
            canvas.rotate(angle)
            val s = radius * 0.36f
            path.reset()
            path.moveTo(-s, s * 0.52f)
            path.lineTo(0f, -s * 0.48f)
            path.lineTo(s, s * 0.52f)
            paint.shader = null
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = (radius * 0.17f).coerceIn(5f, 10f)
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeJoin = Paint.Join.ROUND
            paint.color = blend(accent, C_DARK, g)
            canvas.drawPath(path, paint)
            paint.strokeCap = Paint.Cap.BUTT
            paint.strokeJoin = Paint.Join.MITER
            canvas.restore()
        }
    }

    private fun drawBumperButton(canvas: Canvas, ctrl: ControlType, r: RectF, pulse: Float, strength: Float, style: String) {
        val accent = if (ctrl == ControlType.BTN_LB) C_VIOLET else playerColor
        val g = pressAmount(ctrl)
        val remapped = isRemapped(ctrl)
        val radius = r.height() / 2f

        val cs = shadersFor(ctrl)
        paint.alpha = 255
        paint.shader = cs.vertical ?: LinearGradient(
            0f, r.top, 0f, r.bottom,
            C_TRIGGER_TOP, C_TRIGGER_BOTTOM, Shader.TileMode.CLAMP
        ).also { cs.vertical = it }
        paint.style = Paint.Style.FILL
        canvas.drawRoundRect(r, radius, radius, paint)
        paint.shader = null
        neonRoundRect(canvas, r, radius, accent, 3f, 0.9f, style, pulse, haloScale = 0.75f)

        if (g > 0.001f) {
            pressedRoundRectGlow(canvas, r, radius, accent, g)
            paint.shader = null
            paint.alpha = 255
            paint.style = Paint.Style.FILL
            paint.color = glowColor(accent, g)
            canvas.drawRoundRect(r, radius, radius, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2.2f
            paint.color = glowColor(Color.WHITE, 0.58f * g)
            canvas.drawRoundRect(r, radius, radius, paint)
            val inset = min(r.width(), r.height()) * 0.11f
            tmpRect.set(r.left + inset, r.top + inset, r.right - inset, r.bottom - inset)
            paint.strokeWidth = 1.2f
            paint.color = glowColor(Color.WHITE, 0.18f * g)
            canvas.drawRoundRect(tmpRect, radius - inset, radius - inset, paint)
            paint.alpha = 255
        }

        val label = outputLabel(ctrl, ctrl.shortLabel)
        paint.typeface = blackFace
        paint.textSize = r.height() * 0.48f
        val size = fitTextSize(label, r.height() * 0.48f, r.width() - 28f, 15f)
        drawCenteredText(canvas, label, r.centerX(), r.centerY(), size, blend(accent, C_DARK, g), blackFace)
        if (remapped) remapDot(canvas, r.right - r.height() * 0.22f, r.top + r.height() * 0.22f, 3.8f)
    }

    private fun drawGuideButton(canvas: Canvas, r: RectF, pulse: Float, strength: Float, style: String) {
        val cx = r.centerX()
        val cy = r.centerY()
        val radius = circleRadius(r)
        val accent = playerColor
        val ctrl = ControlType.BTN_GUIDE
        val g = pressAmount(ctrl)
        val remapped = isRemapped(ctrl)

        val cs = shadersFor(ctrl)
        val shader = cs.face ?: RadialGradient(
            0f, 0f, radius,
            intArrayOf(C_FACE_CENTER, C_FACE_MID, C_FACE_EDGE),
            floatArrayOf(0f, 0.62f, 1f), Shader.TileMode.CLAMP
        ).also { cs.face = it }
        canvas.save()
        canvas.translate(cx, cy)
        paint.alpha = 255
        paint.style = Paint.Style.FILL
        paint.shader = shader
        canvas.drawCircle(0f, 0f, radius, paint)
        canvas.restore()
        paint.shader = null
        neonCircle(canvas, cx, cy, radius - 2.5f, accent, 3.4f, 0.93f, style, pulse, haloScale = 0.95f)

        if (g > 0.001f) {
            pressedCircleGlow(canvas, cx, cy, radius, accent, g)
            pressedDiscBody(canvas, ctrl, cx, cy, radius, accent, g)
        }

        val restMark = if (style == "off") C_TEXT_DIM else accent
        val markColor = blend(restMark, C_DARK, g)
        // Inner target ring
        paint.shader = null
        paint.alpha = 255
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.6f
        paint.color = glowColor(markColor, 0.8f)
        canvas.drawCircle(cx, cy, radius * 0.48f, paint)

        if (remapped) {
            val label = Buttons.shortLabelForBit(resolvedBit(ctrl))
            paint.typeface = blackFace
            paint.textSize = radius * 0.56f
            val size = fitTextSize(label, radius * 0.56f, radius * 0.9f, 14f)
            drawCenteredText(canvas, label, cx, cy, size, markColor, blackFace)
            remapDot(canvas, cx + radius * 0.68f, cy - radius * 0.68f, 4.2f)
        } else {
            paint.style = Paint.Style.FILL
            paint.color = glowColor(restMark, 0.25f * (1f - g))
            canvas.drawCircle(cx, cy, radius * (0.26f - 0.04f * g), paint)
            paint.color = markColor
            canvas.drawCircle(cx, cy, radius * (0.14f + 0.02f * g), paint)
        }
    }

    private fun drawMiniButton(canvas: Canvas, ctrl: ControlType, r: RectF, pulse: Float, strength: Float, style: String) {
        val cx = r.centerX()
        val cy = r.centerY()
        val radius = circleRadius(r)
        val accent = playerColor
        val ringColor = blend(C_ICON, playerColor, 0.25f)
        val g = pressAmount(ctrl)
        val remapped = isRemapped(ctrl)

        val cs = shadersFor(ctrl)
        val shader = cs.face ?: RadialGradient(
            0f, -radius * 0.2f, radius * 1.5f,
            intArrayOf(C_FACE_CENTER, C_FACE_MID, C_FACE_EDGE),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
        ).also { cs.face = it }
        canvas.save()
        canvas.translate(cx, cy)
        paint.alpha = 255
        paint.style = Paint.Style.FILL
        paint.shader = shader
        canvas.drawCircle(0f, 0f, radius, paint)
        canvas.restore()
        paint.shader = null
        neonCircle(canvas, cx, cy, radius - 1.8f, ringColor, 2.4f, 0.8f, style, pulse, haloScale = 0.65f)

        if (g > 0.001f) {
            pressedCircleGlow(canvas, cx, cy, radius, accent, g)
            pressedDiscBody(canvas, ctrl, cx, cy, radius, accent, g)
        }

        val restIcon = if (style == "off") C_TEXT_DIM else C_ICON
        val iconColor = blend(restIcon, C_DARK, g)
        if (remapped) {
            val label = Buttons.shortLabelForBit(resolvedBit(ctrl))
            paint.typeface = blackFace
            paint.textSize = radius * 0.9f
            val size = fitTextSize(label, radius * 0.9f, radius * 1.25f, 12f)
            drawCenteredText(canvas, label, cx, cy, size, iconColor, blackFace)
            remapDot(canvas, cx + radius * 0.70f, cy - radius * 0.70f, 3.8f)
            return
        }

        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        paint.color = iconColor
        if (ctrl == ControlType.BTN_BACK) {
            // Camera / View glyph: rounded rectangle + center dot
            val iw = radius * 0.92f
            val ih = radius * 0.68f
            tmpRect.set(cx - iw / 2f, cy - ih / 2f, cx + iw / 2f, cy + ih / 2f)
            paint.strokeWidth = radius * 0.13f
            canvas.drawRoundRect(tmpRect, radius * 0.18f, radius * 0.18f, paint)
            paint.style = Paint.Style.FILL
            canvas.drawCircle(cx, cy, radius * 0.16f, paint)
        } else {
            // Menu glyph: three horizontal lines
            val half = radius * 0.42f
            val gap = radius * 0.31f
            paint.strokeWidth = radius * 0.14f
            canvas.drawLine(cx - half, cy - gap, cx + half, cy - gap, paint)
            canvas.drawLine(cx - half, cy, cx + half, cy, paint)
            canvas.drawLine(cx - half, cy + gap, cx + half, cy + gap, paint)
        }
        paint.strokeCap = Paint.Cap.BUTT
        paint.strokeJoin = Paint.Join.MITER
    }

    private fun chipBounds(r: RectF): RectF {
        val chipH = min(r.height() * 0.62f, 38f).coerceAtLeast(22f)
        val chipW = min(r.width() * 0.55f, chipH * 2.7f).coerceAtLeast(chipH * 1.5f)
        val cx = r.centerX()
        val cy = r.centerY()
        chipRect.set(cx - chipW / 2f, cy - chipH / 2f, cx + chipW / 2f, cy + chipH / 2f)
        return chipRect
    }

    private fun drawChipButton(canvas: Canvas, ctrl: ControlType, r: RectF) {
        val chip = chipBounds(r)
        val radius = chip.height() / 2f
        val accent = playerColor
        val g = pressAmount(ctrl)
        val remapped = isRemapped(ctrl)
        paint.shader = null
        paint.alpha = 255

        paint.style = Paint.Style.FILL
        paint.color = 0xFF07131D.toInt()
        canvas.drawRoundRect(chip, radius, radius, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f
        paint.color = if (remapped) accent else C_STEEL
        canvas.drawRoundRect(chip, radius, radius, paint)

        if (g > 0.001f) {
            pressedRoundRectGlow(canvas, chip, radius, accent, g)
            paint.shader = null
            paint.alpha = 255
            paint.style = Paint.Style.FILL
            paint.color = glowColor(accent, g)
            canvas.drawRoundRect(chip, radius, radius, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.4f
            paint.color = glowColor(Color.WHITE, 0.58f * g)
            canvas.drawRoundRect(chip, radius, radius, paint)
            paint.alpha = 255
        }

        val label = outputLabel(ctrl, ctrl.shortLabel)
        paint.typeface = boldFace
        paint.textSize = chip.height() * 0.52f
        val size = fitTextSize(label, chip.height() * 0.52f, chip.width() - chip.height() * 0.7f, 10f)
        val restColor = if (remapped) accent else C_TEXT_DIM
        drawCenteredText(canvas, label, chip.centerX(), chip.centerY(), size, blend(restColor, C_DARK, g), boldFace)
        if (remapped) remapDot(canvas, chip.right - chip.height() * 0.35f, chip.top + chip.height() * 0.28f, 3.2f)
    }

    // ── Touch handling ──

    private fun rectScore(r: RectF, x: Float, y: Float): Float {
        val hw = r.width() * 0.5f
        val hh = r.height() * 0.5f
        if (hw <= 0f || hh <= 0f) return Float.MAX_VALUE
        return max(abs(x - r.centerX()) / hw, abs(y - r.centerY()) / hh)
    }

    /**
     * Picks the control whose visual centre is nearest (in normalised terms), using
     * the padded hit zones. This lets touch zones overlap slightly without ever
     * stealing a press from the button the thumb is actually on.
     */
    private fun hitTest(x: Float, y: Float): ControlType? {
        var best: ControlType? = null
        var bestScore = Float.MAX_VALUE

        for (ctrl in STICK_CONTROLS) {
            val r = controlRects[ctrl] ?: continue
            val hitR = hitRadii[ctrl] ?: continue
            val dx = x - r.centerX()
            val dy = y - r.centerY()
            val d2 = dx * dx + dy * dy
            if (d2 <= hitR * hitR) {
                val score = sqrt(d2) / hitR
                if (score < bestScore) {
                    bestScore = score
                    best = ctrl
                }
            }
        }

        if (!dpadHit.isEmpty && dpadHit.contains(x, y)) {
            val score = rectScore(dpadHit, x, y)
            if (score < bestScore) {
                bestScore = score
                best = dpadDirectionFrom(x, y, null)
            }
        }

        for (ctrl in CIRCULAR_CONTROLS) {
            val r = controlRects[ctrl] ?: continue
            val hitR = hitRadii[ctrl] ?: continue
            val dx = x - r.centerX()
            val dy = y - r.centerY()
            val d2 = dx * dx + dy * dy
            if (d2 <= hitR * hitR) {
                val score = sqrt(d2) / hitR
                if (score < bestScore) {
                    bestScore = score
                    best = ctrl
                }
            }
        }

        for (ctrl in RECT_CONTROLS) {
            val hr = hitRects[ctrl] ?: continue
            if (!hr.contains(x, y)) continue
            val score = rectScore(hr, x, y)
            if (score < bestScore) {
                bestScore = score
                best = ctrl
            }
        }
        return best
    }

    /** Dominant-axis D-pad direction from the cluster centre, with hysteresis for smooth rolling. */
    private fun dpadDirectionFrom(x: Float, y: Float, current: ControlType?): ControlType {
        if (dpadHit.isEmpty) return current ?: ControlType.DPAD_UP
        val dx = x - dpadHit.centerX()
        val dy = y - dpadHit.centerY()
        if (current != null && abs(dx) < dpadCentreDeadzone && abs(dy) < dpadCentreDeadzone) {
            return current
        }
        val horizontal = when (current) {
            ControlType.DPAD_LEFT, ControlType.DPAD_RIGHT -> abs(dx) * 0.90f >= abs(dy)
            ControlType.DPAD_UP, ControlType.DPAD_DOWN -> abs(dx) > abs(dy) * 1.12f
            else -> abs(dx) > abs(dy)
        }
        return if (horizontal) {
            if (dx < 0f) ControlType.DPAD_LEFT else ControlType.DPAD_RIGHT
        } else {
            if (dy <= 0f) ControlType.DPAD_UP else ControlType.DPAD_DOWN
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // Ask for unbatched touch samples so fast taps/motions register with minimum latency.
                requestUnbufferedDispatch(event)
                onPointerStart(event.getPointerId(0), event.getX(0), event.getY(0))
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                val index = event.actionIndex
                onPointerStart(event.getPointerId(index), event.getX(index), event.getY(index))
            }
            MotionEvent.ACTION_MOVE -> {
                var digitalChanged = false
                var analogMoved = false
                for (i in 0 until event.pointerCount) {
                    val id = event.getPointerId(i)
                    val info = activePointers[id] ?: continue
                    val ctrl = info.control
                    val x = event.getX(i)
                    val y = event.getY(i)
                    when {
                        ctrl.isStick -> {
                            updateStick(ctrl, x, y)
                            analogMoved = true
                        }
                        ctrl.isTrigger -> {
                            updateTrigger(ctrl, y)
                            analogMoved = true
                        }
                        ctrl in DPAD_SET -> {
                            val next = dpadDirectionFrom(x, y, ctrl)
                            if (next != ctrl) {
                                onButtonPressed?.invoke(resolvedBit(ctrl), false)
                                info.control = next
                                onButtonPressed?.invoke(resolvedBit(next), true)
                                digitalChanged = true
                            }
                        }
                    }
                }
                if (digitalChanged) sendInput(immediate = true)
                else if (analogMoved) sendInput(immediate = false)
                if (digitalChanged || analogMoved) invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val index = event.actionIndex
                onPointerEnd(event.getPointerId(index))
            }
            MotionEvent.ACTION_CANCEL -> {
                cancelAllTouches()
            }
        }
        return true
    }

    private fun onPointerStart(id: Int, x: Float, y: Float) {
        val ctrl = hitTest(x, y) ?: return
        activePointers[id] = PointerInfo(ctrl)
        parent?.requestDisallowInterceptTouchEvent(true)
        when {
            ctrl.isStick -> updateStick(ctrl, x, y)
            ctrl.isTrigger -> updateTrigger(ctrl, y)
            else -> onButtonPressed?.invoke(resolvedBit(ctrl), true)
        }
        sendInput(immediate = true)
        invalidate()
    }

    private fun onPointerEnd(id: Int) {
        val info = activePointers.remove(id) ?: return
        val ctrl = info.control
        when {
            ctrl == ControlType.LEFT_STICK -> stickState["left"]?.set(0f, 0f)
            ctrl == ControlType.RIGHT_STICK -> stickState["right"]?.set(0f, 0f)
            ctrl == ControlType.LT -> triggerState["left"] = 0f
            ctrl == ControlType.RT -> triggerState["right"] = 0f
            else -> onButtonPressed?.invoke(resolvedBit(ctrl), false)
        }
        if (activePointers.isEmpty()) parent?.requestDisallowInterceptTouchEvent(false)
        sendInput(immediate = true)
        invalidate()
    }

    private fun cancelAllTouches() {
        val pressedBits = activePointers.values
            .map { it.control }
            .filter { !it.isStick && !it.isTrigger }
            .map { resolvedBit(it) }
        activePointers.clear()
        parent?.requestDisallowInterceptTouchEvent(false)
        stickState["left"]?.set(0f, 0f)
        stickState["right"]?.set(0f, 0f)
        triggerState["left"] = 0f
        triggerState["right"] = 0f
        for (bit in pressedBits) onButtonPressed?.invoke(bit, false)
        sendInput(immediate = true)
        invalidate()
    }

    private fun updateStick(ctrl: ControlType, x: Float, y: Float) {
        val r = controlRects[ctrl] ?: return
        val cx = r.centerX()
        val cy = r.centerY()
        val maxR = min(r.width(), r.height()) / 2f * 0.86f
        var dx = (x - cx) / maxR
        var dy = (y - cy) / maxR
        val mag = sqrt(dx * dx + dy * dy)
        if (mag > 1f) {
            dx /= mag
            dy /= mag
        }
        // Wire convention: right is +x, up is +y.
        val shapedX = applyStickResponse(dx, stickResponse)
        val shapedY = applyStickResponse(-dy, stickResponse)
        val side = if (ctrl == ControlType.LEFT_STICK) "left" else "right"
        stickState[side]?.set(shapedX, shapedY)
    }

    private fun updateTrigger(ctrl: ControlType, y: Float) {
        val r = controlRects[ctrl] ?: return
        val value = if (digitalTriggers) 1f else ((r.bottom - y) / r.height()).coerceIn(0f, 1f)
        val side = if (ctrl == ControlType.LT) "left" else "right"
        triggerState[side] = value
    }

    /**
     * Builds the current pad state and notifies [onInputChanged]. [immediate] is
     * true for digital/tap events and releases (sent with zero extra delay) and
     * false for continuous stick/trigger motion (coalesced by the activity).
     */
    private fun sendInput(immediate: Boolean) {
        val l = stickState["left"] ?: PointF()
        val r = stickState["right"] ?: PointF()
        var buttons = 0

        for (info in activePointers.values) {
            val ctrl = info.control
            if (!ctrl.isStick && !ctrl.isTrigger) {
                buttons = buttons or resolvedBit(ctrl)
            }
        }

        // Optional digital output mapped onto triggers (LT/RT pulled past 50%).
        val ltValue = triggerState["left"] ?: 0f
        val rtValue = triggerState["right"] ?: 0f
        customMapping[ControlType.LT]?.let { if (ltValue > 0.5f) buttons = buttons or it }
        customMapping[ControlType.RT]?.let { if (rtValue > 0.5f) buttons = buttons or it }

        onInputChanged?.invoke(
            PadInput(
                lx = l.x,
                ly = l.y,
                rx = r.x,
                ry = r.y,
                lt = ltValue,
                rt = rtValue,
                b = buttons and BUTTON_MASK
            ),
            immediate
        )
    }
}
