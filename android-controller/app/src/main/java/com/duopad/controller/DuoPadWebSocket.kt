package com.duopad.controller

import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

/**
 * Manages the WebSocket connection to the DuoPad PC bridge.
 *
 * Protocol (matches Rust bridge protocol.rs / ws.rs):
 *   ws://<host>:<port>/ws
 *   Client -> Server: join, leave, input, ping  (JSON, snake_case, tagged by "type")
 *   Server -> Client: welcome, lobby, joined, rejected, left, kicked, rumble, pong
 */
class DuoPadWebSocket private constructor(
    private val host: String,
    private val port: Int,
    private val callback: WebSocketCallback
) {

    interface WebSocketCallback {
        fun onWelcome(clientId: Long, seats: List<SeatView>)
        fun onLobby(seats: List<SeatView>)
        fun onJoined(slot: Int)
        fun onRejected(slot: Int, reason: String, seats: List<SeatView>)
        fun onLeft()
        fun onKicked(slot: Int, clientId: Long)
        fun onRumble(slot: Int, weak: Int, strong: Int, led: Int)
        fun onPong(id: Long, clientMs: Double, serverMs: Long)
        fun onConnected()
        fun onDisconnected()
        fun onFailure(e: Exception?)
    }

    private val gson: Gson = GsonBuilder().create()
    private val tag = "DuoPadWebSocket"
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(30, TimeUnit.SECONDS)
        .build()

    private var webSocket: WebSocket? = null
    private var isClosed = false

    // Ping keepalive
    private val pingThread = HandlerThread("DuoPadPing").apply { start() }
    private val pingHandler = Handler(pingThread.looper)
    private var pingId = 0L
    private val pingRunnable: Runnable = {
        while (!isClosed) {
            try {
                Thread.sleep(1000)
                pingId++
                val t = SystemClock.elapsedRealtime() / 1000.0
                sendPing(pingId, t)
            } catch (e: InterruptedException) {
                break
            } catch (e: Exception) {
                Log.w(tag, "ping error", e)
            }
        }
    }

    fun connect() {
        isClosed = false
        val url = "ws://$host:$port/ws"
        Log.d(tag, "Connecting to $url")
        val request = Request.Builder().url(url).build()
        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                Log.d(tag, "WebSocket opened")
                callback.onConnected()
                pingHandler.post(pingRunnable)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                Log.v(tag, "RX: $text")
                try {
                    val obj = com.google.gson.JsonParser.parseString(text).asJsonObject
                    val type = obj.get("type").asString
                    when (type) {
                        "welcome" -> {
                            val m = gson.fromJson(text, Welcome::class.java)
                            callback.onWelcome(m.client_id, m.seats)
                        }
                        "lobby" -> {
                            val m = gson.fromJson(text, Lobby::class.java)
                            callback.onLobby(m.seats)
                        }
                        "joined" -> {
                            val m = gson.fromJson(text, Joined::class.java)
                            callback.onJoined(m.slot)
                        }
                        "rejected" -> {
                            val m = gson.fromJson(text, Rejected::class.java)
                            callback.onRejected(m.slot, m.reason, m.seats)
                        }
                        "left" -> callback.onLeft()
                        "kicked" -> {
                            val m = gson.fromJson(text, Kicked::class.java)
                            callback.onKicked(m.slot, m.client_id)
                        }
                        "rumble" -> {
                            val m = gson.fromJson(text, Rumble::class.java)
                            callback.onRumble(m.slot, m.weak, m.strong, m.led)
                        }
                        "pong" -> {
                            val m = gson.fromJson(text, Pong::class.java)
                            callback.onPong(m.id, m.client_ms, m.server_ms)
                        }
                        else -> Log.w(tag, "Unknown message type: $type")
                    }
                } catch (e: Exception) {
                    Log.w(tag, "Failed to parse message: $text", e)
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                Log.d(tag, "WebSocket closing: code=$code reason=$reason")
                webSocket.close(code, reason)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                Log.d(tag, "WebSocket closed: code=$code reason=$reason")
                isClosed = true
                pingHandler.removeCallbacks(pingRunnable)
                callback.onDisconnected()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                Log.e(tag, "WebSocket failure", t)
                isClosed = true
                pingHandler.removeCallbacks(pingRunnable)
                callback.onFailure(t)
            }
        })
    }

    fun sendJoin(slot: Int, force: Boolean) {
        send(ClientMessage.Join(slot, force))
    }

    fun sendLeave() {
        send(ClientMessage.Leave)
    }

    fun sendInput(input: PadInput) {
        send(ClientMessage.Input(input.lx, input.ly, input.rx, input.ry, input.lt, input.rt, input.b))
    }

    fun sendPing(id: Long, t: Double) {
        send(ClientMessage.Ping(id, t))
    }

    private fun send(message: ClientMessage) {
        val json = gson.toJson(message)
        Log.v(tag, "TX: $json")
        webSocket?.send(json)
    }

    fun close() {
        isClosed = true
        pingHandler.removeCallbacks(pingRunnable)
        webSocket?.close(1000, "client close")
        webSocket = null
    }

    companion object {
        @Volatile private var instance: DuoPadWebSocket? = null
        private val lock = Any()

        fun get(host: String, port: Int, callback: WebSocketCallback): DuoPadWebSocket {
            return synchronized(lock) {
                instance ?: run {
                    instance = DuoPadWebSocket(host, port, callback)
                    instance!!
                }
            }
        }

        fun release() {
            synchronized(lock) {
                instance?.close()
                instance = null
            }
        }
    }
}
