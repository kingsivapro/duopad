package com.duopad.controller

import kotlin.math.roundToInt

/**
 * Wire format matching the Rust bridge (duopad/src/protocol.rs).
 * All messages use a tagged "type" field with snake_case keys.
 * No Gson dependency — simple JSON strings are built/parsed manually.
 */

// ── Button bitmask (must match Rust bridge: bits 0..14 only) ──
const val BTN_A = 1 shl 0
const val BTN_B = 1 shl 1
const val BTN_X = 1 shl 2
const val BTN_Y = 1 shl 3
const val BTN_LB = 1 shl 4
const val BTN_RB = 1 shl 5
const val BTN_BACK = 1 shl 6
const val BTN_START = 1 shl 7
const val BTN_GUIDE = 1 shl 8
const val BTN_L3 = 1 shl 9
const val BTN_R3 = 1 shl 10
const val BTN_DPAD_UP = 1 shl 11
const val BTN_DPAD_DOWN = 1 shl 12
const val BTN_DPAD_LEFT = 1 shl 13
const val BTN_DPAD_RIGHT = 1 shl 14

// Pseudo ids used only for on-screen trigger controls (never sent in `b`).
const val BTN_LT = 1 shl 15
const val BTN_RT = 1 shl 16

/** Rust sanitizer keeps only bits 0..14. */
const val BUTTON_MASK = 0x7fff

data class ButtonDef(val label: String, val bit: Int)

object Buttons {
    /** The 15 real gamepad buttons accepted by the Rust bridge. */
    val ALL_BUTTONS = listOf(
        ButtonDef("A", BTN_A),
        ButtonDef("B", BTN_B),
        ButtonDef("X", BTN_X),
        ButtonDef("Y", BTN_Y),
        ButtonDef("LB", BTN_LB),
        ButtonDef("RB", BTN_RB),
        ButtonDef("View", BTN_BACK),
        ButtonDef("Menu", BTN_START),
        ButtonDef("Guide", BTN_GUIDE),
        ButtonDef("L3", BTN_L3),
        ButtonDef("R3", BTN_R3),
        ButtonDef("D-Pad Up", BTN_DPAD_UP),
        ButtonDef("D-Pad Down", BTN_DPAD_DOWN),
        ButtonDef("D-Pad Left", BTN_DPAD_LEFT),
        ButtonDef("D-Pad Right", BTN_DPAD_RIGHT),
    )

    fun labelForBit(bit: Int): String =
        ALL_BUTTONS.firstOrNull { it.bit == bit }?.label ?: "None"

    fun shortLabelForBit(bit: Int): String = when (bit) {
        BTN_A -> "A"
        BTN_B -> "B"
        BTN_X -> "X"
        BTN_Y -> "Y"
        BTN_LB -> "LB"
        BTN_RB -> "RB"
        BTN_BACK -> "View"
        BTN_START -> "Menu"
        BTN_GUIDE -> "Guide"
        BTN_L3 -> "L3"
        BTN_R3 -> "R3"
        BTN_DPAD_UP -> "▲"
        BTN_DPAD_DOWN -> "▼"
        BTN_DPAD_LEFT -> "◀"
        BTN_DPAD_RIGHT -> "▶"
        else -> "—"
    }

    fun bitForLabel(label: String): Int =
        ALL_BUTTONS.firstOrNull { it.label == label }?.bit ?: 0
}

// ── Shared ──

data class SeatView(val slot: Int, val connected: Boolean)

data class PadInput(
    val lx: Float = 0f,
    val ly: Float = 0f,
    val rx: Float = 0f,
    val ry: Float = 0f,
    val lt: Float = 0f,
    val rt: Float = 0f,
    val b: Int = 0
)

enum class Theme { DUO, AURORA, EMBER, ACID, VIOLET, ICE, MONO, CUSTOM }

enum class StickResponse { LINEAR, EXPONENTIAL, S_CURVE }

enum class LEDStyle { GLOW, SOLID, RING, PULSE, OFF }

data class CustomRect(val x: Float, val y: Float, val w: Float, val h: Float)

data class PlayerPrefs(
    var pcIp: String = "192.168.137.1",
    var port: Int = 8080,
    var seat: Int = 1,
    var forceTakeover: Boolean = false,
    var lowLatency: Boolean = true,
    var stickResponse: StickResponse = StickResponse.LINEAR,
    var digitalTriggers: Boolean = false,
    var turbo: Boolean = false,
    var turboRate: Int = 12,
    var stickyButtons: Boolean = false,
    var theme: Theme = Theme.DUO,
    var buttonLedStyle: LEDStyle = LEDStyle.GLOW,
    var analogLedStyle: String = "halo",
    var customLayout: Map<ControlType, CustomRect> = emptyMap(),
    var customMapping: Map<ControlType, Int> = emptyMap(),
    var customAccentColor: String = "#22E4FF"
)

enum class ControlType {
    LEFT_STICK, RIGHT_STICK, LT, RT,
    BTN_A, BTN_B, BTN_X, BTN_Y,
    BTN_LB, BTN_RB, BTN_BACK, BTN_START,
    BTN_GUIDE, BTN_L3, BTN_R3,
    DPAD_UP, DPAD_DOWN, DPAD_LEFT, DPAD_RIGHT;

    val displayName: String
        get() = when (this) {
            LEFT_STICK -> "Left Stick"
            RIGHT_STICK -> "Right Stick"
            LT -> "Left Trigger (LT)"
            RT -> "Right Trigger (RT)"
            BTN_A -> "A"
            BTN_B -> "B"
            BTN_X -> "X"
            BTN_Y -> "Y"
            BTN_LB -> "LB"
            BTN_RB -> "RB"
            BTN_BACK -> "View"
            BTN_START -> "Menu"
            BTN_GUIDE -> "Guide"
            BTN_L3 -> "L3"
            BTN_R3 -> "R3"
            DPAD_UP -> "D-Pad Up"
            DPAD_DOWN -> "D-Pad Down"
            DPAD_LEFT -> "D-Pad Left"
            DPAD_RIGHT -> "D-Pad Right"
        }

    /** Short label painted on the control. */
    val shortLabel: String
        get() = when (this) {
            LEFT_STICK, RIGHT_STICK -> ""
            LT -> "LT"
            RT -> "RT"
            BTN_A -> "A"
            BTN_B -> "B"
            BTN_X -> "X"
            BTN_Y -> "Y"
            BTN_LB -> "LB"
            BTN_RB -> "RB"
            BTN_BACK -> "View"
            BTN_START -> "Menu"
            BTN_GUIDE -> "Guide"
            BTN_L3 -> "L3"
            BTN_R3 -> "R3"
            DPAD_UP -> "▲"
            DPAD_DOWN -> "▼"
            DPAD_LEFT -> "◀"
            DPAD_RIGHT -> "▶"
        }

    /** Default wire button bit, or null for sticks/triggers. */
    val defaultBit: Int?
        get() = when (this) {
            // Must not reference the top-level BTN_* constants here: inside ControlType
            // those names resolve to this enum's own entries.
            BTN_A -> 1 shl 0
            BTN_B -> 1 shl 1
            BTN_X -> 1 shl 2
            BTN_Y -> 1 shl 3
            BTN_LB -> 1 shl 4
            BTN_RB -> 1 shl 5
            BTN_BACK -> 1 shl 6
            BTN_START -> 1 shl 7
            BTN_GUIDE -> 1 shl 8
            BTN_L3 -> 1 shl 9
            BTN_R3 -> 1 shl 10
            DPAD_UP -> 1 shl 11
            DPAD_DOWN -> 1 shl 12
            DPAD_LEFT -> 1 shl 13
            DPAD_RIGHT -> 1 shl 14
            else -> null
        }

    /** Controls that can be remapped to any Xbox button. */
    val isRemappable: Boolean
        get() = defaultBit != null || this == LT || this == RT

    val isStick: Boolean
        get() = this == LEFT_STICK || this == RIGHT_STICK

    val isTrigger: Boolean
        get() = this == LT || this == RT
}

val REMAPPABLE_CONTROLS: List<ControlType> = listOf(
    ControlType.BTN_A, ControlType.BTN_B, ControlType.BTN_X, ControlType.BTN_Y,
    ControlType.BTN_LB, ControlType.BTN_RB,
    ControlType.LT, ControlType.RT,
    ControlType.BTN_BACK, ControlType.BTN_START, ControlType.BTN_GUIDE,
    ControlType.BTN_L3, ControlType.BTN_R3,
    ControlType.DPAD_UP, ControlType.DPAD_DOWN, ControlType.DPAD_LEFT, ControlType.DPAD_RIGHT
)

val ALL_CONTROLS: List<ControlType> = listOf(
    ControlType.LEFT_STICK, ControlType.RIGHT_STICK,
    ControlType.LT, ControlType.RT,
    ControlType.BTN_A, ControlType.BTN_B, ControlType.BTN_X, ControlType.BTN_Y,
    ControlType.BTN_LB, ControlType.BTN_RB,
    ControlType.BTN_BACK, ControlType.BTN_START, ControlType.BTN_GUIDE,
    ControlType.BTN_L3, ControlType.BTN_R3,
    ControlType.DPAD_UP, ControlType.DPAD_DOWN, ControlType.DPAD_LEFT, ControlType.DPAD_RIGHT
)

fun applyStickResponse(value: Float, response: StickResponse): Float {
    val v = value.coerceIn(-1f, 1f)
    return when (response) {
        StickResponse.LINEAR -> v
        StickResponse.EXPONENTIAL -> v * v * v
        StickResponse.S_CURVE -> {
            val t = kotlin.math.abs(v)
            val shaped = 3f * t * t - 2f * t * t * t
            if (v >= 0f) shaped else -shaped
        }
    }
}

/** JSON body of a client `input` message. Sanitizes values exactly like Rust. */
fun PadInput.toJson(): String {
    fun axis(v: Float): Float = if (v.isFinite()) v.coerceIn(-1f, 1f) else 0f
    fun trig(v: Float): Float = if (v.isFinite()) v.coerceIn(0f, 1f) else 0f
    // 4 decimal places is finer than any stick/trigger needs and keeps input frames tiny.
    fun r4(v: Float): Float = (v * 10000f).roundToInt() / 10000f

    val sb = StringBuilder(112)
    sb.append("{\"type\":\"input\",\"lx\":").append(r4(axis(lx)))
        .append(",\"ly\":").append(r4(axis(ly)))
        .append(",\"rx\":").append(r4(axis(rx)))
        .append(",\"ry\":").append(r4(axis(ry)))
        .append(",\"lt\":").append(r4(trig(lt)))
        .append(",\"rt\":").append(r4(trig(rt)))
        .append(",\"b\":").append(b and BUTTON_MASK)
        .append('}')
    return sb.toString()
}

// ── Simple JSON (no Gson) ──
object SimpleJson {
    fun escape(s: String): String = buildString(s.length) {
        for (c in s) {
            when (c) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                else -> if (c.code < 0x20) append(String.format("\\u%04x", c.code)) else append(c)
            }
        }
    }

    fun encode(map: Map<String, Any?>): String = encodeValue(map)

    fun encodeArray(list: List<Any?>): String = encodeValue(list)

    private fun isBadNumber(n: Number): Boolean =
        (n is Double && !n.isFinite()) || (n is Float && !n.isFinite())

    fun encodeValue(v: Any?): String = when (v) {
        null -> "null"
        is String -> "\"${escape(v)}\""
        is Boolean -> v.toString()
        is Number -> if (isBadNumber(v)) "0" else v.toString()
        is Map<*, *> -> "{" + v.entries.joinToString(",") { (k, value) ->
            "\"${escape(k.toString())}\":${encodeValue(value)}"
        } + "}"
        is Iterable<*> -> "[" + v.joinToString(",") { encodeValue(it) } + "]"
        is Array<*> -> "[" + v.joinToString(",") { encodeValue(it) } + "]"
        else -> "\"${escape(v.toString())}\""
    }

    /** Very light JSON parser: objects, arrays, strings, numbers, booleans, null. */
    class Parser(private val json: String, private var pos: Int = 0) {
        private fun skipWhitespace() {
            while (pos < json.length && json[pos].isWhitespace()) pos++
        }

        private fun peek(): Char = if (pos < json.length) json[pos] else '\u0000'

        fun parse(): Any? {
            skipWhitespace()
            return when (peek()) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't', 'f' -> parseBoolean()
                'n' -> parseNull()
                else -> parseNumber()
            }
        }

        private fun parseObject(): Map<String, Any?> {
            val map = mutableMapOf<String, Any?>()
            pos++ // skip {
            skipWhitespace()
            if (peek() == '}') { pos++; return map }
            while (true) {
                skipWhitespace()
                if (pos >= json.length) return map
                val key = parseString()
                skipWhitespace()
                if (peek() == ':') pos++
                val value = parse()
                map[key] = value
                skipWhitespace()
                when (peek()) {
                    ',' -> { pos++; continue }
                    '}' -> { pos++; return map }
                    else -> return map
                }
            }
        }

        private fun parseArray(): List<Any?> {
            val list = mutableListOf<Any?>()
            pos++ // skip [
            skipWhitespace()
            if (peek() == ']') { pos++; return list }
            while (true) {
                skipWhitespace()
                if (pos >= json.length) return list
                list.add(parse())
                skipWhitespace()
                when (peek()) {
                    ',' -> { pos++; continue }
                    ']' -> { pos++; return list }
                    else -> return list
                }
            }
        }

        private fun parseString(): String {
            if (peek() != '"') return ""
            pos++ // skip opening "
            val sb = StringBuilder()
            while (pos < json.length) {
                val c = json[pos]
                pos++
                if (c == '"') return sb.toString()
                if (c == '\\') {
                    if (pos < json.length) {
                        val esc = json[pos]
                        pos++
                        when (esc) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 <= json.length) {
                                    val hex = json.substring(pos, pos + 4)
                                    val code = hex.toIntOrNull(16)
                                    if (code != null) {
                                        sb.append(code.toChar())
                                        pos += 4
                                    }
                                }
                            }
                            else -> sb.append(esc)
                        }
                    }
                } else {
                    sb.append(c)
                }
            }
            return sb.toString()
        }

        private fun parseNumber(): Any? {
            val start = pos
            while (pos < json.length) {
                val c = json[pos]
                if (c.isDigit() || c == '.' || c == '-' || c == '+' || c == 'e' || c == 'E') pos++ else break
            }
            if (pos == start) { pos++; return null }
            val num = json.substring(start, pos)
            return if (num.contains(".") || num.contains("e") || num.contains("E")) {
                num.toDoubleOrNull()
            } else {
                num.toLongOrNull() ?: num.toDoubleOrNull()
            }
        }

        private fun parseBoolean(): Any? {
            if (json.startsWith("true", pos)) { pos += 4; return true }
            if (json.startsWith("false", pos)) { pos += 5; return false }
            pos++
            return null
        }

        private fun parseNull(): Any? {
            if (json.startsWith("null", pos)) pos += 4 else pos++
            return null
        }
    }

    fun decode(json: String): Any? = Parser(json).parse()
}

// ── Map access helpers (JSON parser yields Long/Double, never Int/Float) ──
fun Map<*, *>.jInt(key: String, def: Int = 0): Int = (this[key] as? Number)?.toInt() ?: def
fun Map<*, *>.jLong(key: String, def: Long = 0L): Long = (this[key] as? Number)?.toLong() ?: def
fun Map<*, *>.jFloat(key: String, def: Float = 0f): Float = (this[key] as? Number)?.toFloat() ?: def
fun Map<*, *>.jDouble(key: String, def: Double = 0.0): Double = (this[key] as? Number)?.toDouble() ?: def
fun Map<*, *>.jBool(key: String, def: Boolean = false): Boolean = this[key] as? Boolean ?: def
fun Map<*, *>.jStr(key: String, def: String = ""): String = this[key] as? String ?: def
