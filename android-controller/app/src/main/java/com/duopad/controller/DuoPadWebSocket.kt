package com.duopad.controller

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import kotlin.random.Random

/**
 * Minimal RFC 6455 WebSocket client built on java.net.Socket (no OkHttp dependency).
 * Handles the DuoPad JSON protocol over ws://<host>:<port>/ws.
 *
 * Listener callbacks are invoked on background threads — post to the main thread
 * before touching UI.
 */
class DuoPadWebSocket private constructor(
    private val listener: Listener
) {

    interface Listener {
        fun onConnected(clientId: Long, seats: Array<SeatView>)
        fun onDisconnected()
        fun onConnectionFailed(error: String)
        fun onLobby(seats: Array<SeatView>)
        fun onJoined(slot: Int)
        fun onRejected(slot: Int, reason: String, seats: Array<SeatView>)
        fun onLeft()
        fun onKicked(slot: Int, kickedClientId: Long)
        fun onRumble(slot: Int, weak: Int, strong: Int, led: Int)
        fun onPong(latencyMs: Double, serverMs: Long)
        fun onTelemetry(pads: Array<PadInput>)
    }

    companion object {
        fun create(listener: Listener): DuoPadWebSocket = DuoPadWebSocket(listener)
    }

    private val lock = Any()
    private val writeLock = Any()

    // All socket writes run here: callers include the UI thread, and Android
    // forbids network I/O on the main thread (NetworkOnMainThreadException).
    private val writer = Executors.newSingleThreadExecutor { r ->
        Thread(r, "DuoPadWS-Write").apply { isDaemon = true }
    }

    @Volatile private var running = false
    @Volatile private var session = 0

    private var socket: Socket? = null
    private var input: BufferedInputStream? = null
    private var output: BufferedOutputStream? = null
    private var readThread: Thread? = null
    private var fragment = ByteArrayOutputStream()

    fun connect(host: String, port: Int) {
        closeInternal(notify = false)
        val mySession = synchronized(lock) {
            session++
            running = true
            session
        }

        thread(name = "DuoPadWS-Connect") {
            val sock = Socket()
            try {
                synchronized(lock) {
                    if (mySession != session || !running) {
                        try { sock.close() } catch (_: Exception) {}
                        return@thread
                    }
                    socket = sock
                }
                sock.connect(InetSocketAddress(host, port), 5000)
                sock.tcpNoDelay = true
                sock.soTimeout = 5000

                val inp = BufferedInputStream(sock.getInputStream())
                val out = BufferedOutputStream(sock.getOutputStream())

                // ── HTTP upgrade handshake ──
                val key = generateWebSocketKey()
                val request = buildString {
                    append("GET /ws HTTP/1.1\r\n")
                    append("Host: ").append(host).append(':').append(port).append("\r\n")
                    append("Upgrade: websocket\r\n")
                    append("Connection: Upgrade\r\n")
                    append("Sec-WebSocket-Key: ").append(key).append("\r\n")
                    append("Sec-WebSocket-Version: 13\r\n")
                    append("\r\n")
                }
                out.write(request.toByteArray(Charsets.US_ASCII))
                out.flush()

                val statusLine = readHeaderBlock(inp)
                if (statusLine == null || !statusLine.contains(" 101")) {
                    throw IllegalStateException("WebSocket upgrade failed: ${statusLine ?: "no response"}")
                }

                synchronized(lock) {
                    if (mySession != session || socket !== sock) {
                        try { sock.close() } catch (_: Exception) {}
                        return@thread
                    }
                    input = inp
                    output = out
                }
                sock.soTimeout = 0 // blocking reads; closing the socket unblocks them

                val reader = thread(name = "DuoPadWS-Read") {
                    readLoop(mySession, sock, inp)
                }
                synchronized(lock) {
                    if (mySession == session) readThread = reader else reader.interrupt()
                }
            } catch (e: Exception) {
                if (mySession == session) {
                    closeInternal(notify = false)
                    listener.onConnectionFailed(e.message ?: "Connection failed")
                } else {
                    try { sock.close() } catch (_: Exception) {}
                }
            }
        }
    }

    /** Reads HTTP response headers byte-by-byte (no read-ahead) and returns the status line. */
    private fun readHeaderBlock(inp: InputStream): String? {
        val sb = StringBuilder()
        var matched = 0
        while (true) {
            val b = inp.read()
            if (b < 0) return null
            val c = b.toChar()
            sb.append(c)
            matched = when {
                (matched == 0 || matched == 2) && c == '\r' -> matched + 1
                (matched == 1 || matched == 3) && c == '\n' -> matched + 1
                else -> if (c == '\r') 1 else 0
            }
            if (matched == 4) break
            if (sb.length > 16 * 1024) return null
        }
        return sb.lineSequence().firstOrNull()?.trim()
    }

    private fun readFully(inp: InputStream, buf: ByteArray, off: Int, len: Int) {
        var read = 0
        while (read < len) {
            val n = inp.read(buf, off + read, len - read)
            if (n < 0) throw java.io.EOFException("Socket closed")
            read += n
        }
    }

    private fun readLoop(mySession: Int, sock: Socket, inp: BufferedInputStream) {
        try {
            while (running && mySession == session) {
                val b1 = inp.read()
                if (b1 < 0) break
                val b2 = inp.read()
                if (b2 < 0) break

                val fin = (b1 and 0x80) != 0
                val opcode = b1 and 0x0F
                val masked = (b2 and 0x80) != 0
                var length = (b2 and 0x7F).toLong()
                if (length == 126L) {
                    length = ((inp.read() shl 8) or inp.read()).toLong()
                } else if (length == 127L) {
                    var l = 0L
                    repeat(8) { l = (l shl 8) or inp.read().toLong() }
                    length = l
                }
                if (length < 0 || length > 4_000_000L) break

                val maskKey = if (masked) {
                    val m = ByteArray(4)
                    readFully(inp, m, 0, 4)
                    m
                } else null

                val payload = ByteArray(length.toInt())
                if (payload.isNotEmpty()) readFully(inp, payload, 0, payload.size)
                if (maskKey != null) {
                    for (i in payload.indices) {
                        payload[i] = ((payload[i].toInt() xor maskKey[i and 3].toInt()) and 0xFF).toByte()
                    }
                }

                when (opcode) {
                    0x0, 0x1, 0x2 -> {
                        if (opcode != 0x0) fragment.reset()
                        fragment.write(payload)
                        if (fin) {
                            val text = String(fragment.toByteArray(), Charsets.UTF_8)
                            fragment.reset()
                            if (opcode != 0x2 && mySession == session) dispatch(text)
                        }
                    }
                    0x8 -> { // Close
                        sendFrame(0x8, ByteArray(0))
                        break
                    }
                    0x9 -> sendFrame(0xA, payload) // Ping → Pong
                    0xA -> { /* Pong handled by protocol pong message */ }
                }
            }
        } catch (_: Exception) {
            // Socket closed or connection lost
        } finally {
            if (mySession == session) {
                closeInternal(notify = true)
            } else {
                try { sock.close() } catch (_: Exception) {}
            }
        }
    }

    private fun closeInternal(notify: Boolean) {
        val shouldNotify: Boolean
        val s: Socket?
        synchronized(lock) {
            shouldNotify = notify && running
            running = false
            session++
            s = socket
            socket = null
            input = null
            output = null
            readThread = null
        }
        try { s?.close() } catch (_: Exception) {}
        if (shouldNotify) {
            try { listener.onDisconnected() } catch (_: Exception) {}
        }
    }

    // ── Dispatch ──

    private fun dispatch(json: String) {
        val parsed = try {
            SimpleJson.decode(json) as? Map<*, *>
        } catch (_: Exception) {
            null
        } ?: return

        try {
            when (parsed.jStr("type")) {
                "welcome" -> listener.onConnected(parsed.jLong("client_id"), parseSeats(parsed["seats"]))
                "lobby" -> listener.onLobby(parseSeats(parsed["seats"]))
                "joined" -> listener.onJoined(parsed.jInt("slot"))
                "rejected" -> listener.onRejected(parsed.jInt("slot"), parsed.jStr("reason"), parseSeats(parsed["seats"]))
                "left" -> listener.onLeft()
                "kicked" -> listener.onKicked(parsed.jInt("slot"), parsed.jLong("client_id"))
                "rumble" -> listener.onRumble(
                    parsed.jInt("slot"),
                    parsed.jInt("weak"),
                    parsed.jInt("strong"),
                    parsed.jInt("led")
                )
                "pong" -> {
                    val clientMs = parsed.jDouble("client_ms")
                    val now = System.currentTimeMillis().toDouble()
                    val serverMs = parsed.jLong("server_ms")
                    // Clock skew only matters if both are on the same clock; clamp for the RTT display.
                    val rtt = if (clientMs > 0.0) (now - clientMs).coerceIn(0.0, 60_000.0) else 0.0
                    listener.onPong(rtt, serverMs)
                }
                "telemetry" -> {
                    val list = parsed["pads"] as? List<*> ?: emptyList<Any?>()
                    val pads = list.mapNotNull { item ->
                        val p = item as? Map<*, *> ?: return@mapNotNull null
                        PadInput(
                            p.jFloat("lx"),
                            p.jFloat("ly"),
                            p.jFloat("rx"),
                            p.jFloat("ry"),
                            p.jFloat("lt"),
                            p.jFloat("rt"),
                            p.jInt("b") and BUTTON_MASK
                        )
                    }.toTypedArray()
                    listener.onTelemetry(pads)
                }
            }
        } catch (_: Exception) {
            // Ignore malformed packets
        }
    }

    private fun parseSeats(value: Any?): Array<SeatView> {
        val list = value as? List<*> ?: return emptyArray()
        return list.mapNotNull { item ->
            val m = item as? Map<*, *> ?: return@mapNotNull null
            SeatView(slot = m.jInt("slot"), connected = m.jBool("connected"))
        }.toTypedArray()
    }

    // ── Sending ──

    fun sendJson(json: String) {
        sendFrame(0x1, json.toByteArray(Charsets.UTF_8))
    }

    private fun sendFrame(opcode: Int, payload: ByteArray) {
        // Build the complete frame (pure computation) before handing it to the writer.
        val len = payload.size
        val frame = ByteArrayOutputStream(len + 14)
        frame.write(0x80 or opcode) // FIN + opcode
        when {
            len <= 125 -> frame.write(0x80 or len)
            len <= 65535 -> {
                frame.write(0x80 or 126)
                frame.write((len shr 8) and 0xFF)
                frame.write(len and 0xFF)
            }
            else -> {
                frame.write(0x80 or 127)
                for (i in 7 downTo 0) frame.write(((len.toLong() shr (i * 8)) and 0xFF).toInt())
            }
        }
        // Client frames MUST be masked (RFC 6455 §5.3).
        val key = ByteArray(4)
        Random.nextBytes(key)
        frame.write(key)
        for (i in 0 until len) {
            frame.write(((payload[i].toInt() xor key[i and 3].toInt()) and 0xFF))
        }
        val bytes = frame.toByteArray()
        val mySession = synchronized(lock) { session }

        writer.execute {
            synchronized(writeLock) {
                // Drop frames queued for a socket that has since been replaced/closed.
                val out: OutputStream = synchronized(lock) {
                    if (mySession == session) output else null
                } ?: return@execute
                try {
                    out.write(bytes)
                    out.flush()
                } catch (e: Exception) {
                    // Read loop will notice a dead socket and call onDisconnected.
                    android.util.Log.w("DuoPadWS", "send failed: ${e.message}")
                }
            }
        }
    }

    fun join(slot: Int, force: Boolean) {
        sendJson(SimpleJson.encode(mapOf(
            "type" to "join",
            "slot" to slot,
            "force" to force
        )))
    }

    fun leave() {
        sendJson(SimpleJson.encode(mapOf("type" to "leave")))
    }

    fun ping(id: Long, clientMs: Double) {
        sendJson(SimpleJson.encode(mapOf(
            "type" to "ping",
            "id" to id,
            "t" to clientMs
        )))
    }

    fun disconnect() {
        closeInternal(notify = true)
    }

    private fun generateWebSocketKey(): String {
        val bytes = ByteArray(16)
        Random.nextBytes(bytes)
        return android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
    }
}
