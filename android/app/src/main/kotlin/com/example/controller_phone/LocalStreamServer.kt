package com.example.controller_phone

import android.util.Log
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.DataOutputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList

/**
 * TCP server that streams the H.264 elementary stream produced by [ScreenEncoder] to any number
 * of LAN clients, and receives INPUT control frames that are dispatched to the running
 * accessibility service.
 *
 * Wire format — every message is `[1 byte channel][4 byte big-endian length][payload]`:
 *   META (0)          host->viewer  JSON {width,height,rotation}
 *   VIDEO_CONFIG (1)  host->viewer  SPS+PPS codec-specific data
 *   VIDEO (2)         host->viewer  [1 byte keyframe flag][H.264 access unit]
 *   INPUT (3)         viewer->host  JSON control command
 *   REPLY (4)         host->viewer  JSON answer to a [REPLY_ACTIONS] command
 */
class LocalStreamServer(
    private var encoder: ScreenEncoder,
    private val width: Int,
    private val height: Int,
    private val rotation: Int,
    preferredPort: Int = 7845,
) : ScreenEncoder.Listener {

    private val clients = CopyOnWriteArrayList<ClientConnection>()
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    @Volatile private var running = false
    @Volatile private var configBytes: ByteArray? = null

    var port: Int = preferredPort
        private set

    fun start() {
        val socket = bindPort(port)
        serverSocket = socket
        port = socket.localPort
        running = true
        encoder.start(this)
        acceptThread = Thread({ acceptLoop(socket) }, "LocalStreamAccept").also { it.start() }
        Log.d(TAG, "LocalStreamServer listening on :$port")
    }

    private fun bindPort(preferred: Int): ServerSocket {
        // Try the preferred port, then let the OS choose if it is taken.
        return try {
            ServerSocket(preferred)
        } catch (e: Exception) {
            Log.w(TAG, "port $preferred busy, using ephemeral: ${e.message}")
            ServerSocket(0)
        }
    }

    private fun acceptLoop(socket: ServerSocket) {
        while (running) {
            val client = try {
                socket.accept()
            } catch (e: Exception) {
                if (running) Log.e(TAG, "accept failed: ${e.message}")
                break
            }
            handleNewClient(client)
        }
    }

    private fun handleNewClient(socket: Socket) {
        try {
            socket.tcpNoDelay = true
        } catch (_: Exception) {}
        val conn = ClientConnection(socket)
        clients.add(conn)
        Log.d(TAG, "client connected ${socket.inetAddress?.hostAddress}; total=${clients.size}")

        // Send META immediately.
        val meta = JSONObject()
            .put("width", width)
            .put("height", height)
            .put("rotation", rotation)
            .toString()
        conn.send(CH_META, meta.toByteArray(Charsets.UTF_8))

        // Send codec config + force a keyframe so this client can decode right away.
        configBytes?.let { conn.send(CH_VIDEO_CONFIG, it) }
        encoder.requestConfig()

        // Reader thread for INPUT frames from this client.
        Thread({ readLoop(conn) }, "LocalStreamRead").start()
    }

    private fun readLoop(conn: ClientConnection) {
        val input = BufferedInputStream(conn.socket.getInputStream())
        val header = ByteArray(5)
        try {
            while (running && !conn.socket.isClosed) {
                if (!readFully(input, header, 5)) break
                val channel = header[0].toInt() and 0xFF
                val len = ((header[1].toInt() and 0xFF) shl 24) or
                    ((header[2].toInt() and 0xFF) shl 16) or
                    ((header[3].toInt() and 0xFF) shl 8) or
                    (header[4].toInt() and 0xFF)
                if (len < 0 || len > MAX_FRAME) break
                val payload = ByteArray(len)
                if (!readFully(input, payload, len)) break
                if (channel == CH_INPUT) {
                    dispatchInput(conn, String(payload, Charsets.UTF_8))
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "read loop ended: ${e.message}")
        } finally {
            // A viewer that drops mid-gesture must not leave a finger stuck down on the host.
            PhoneControlAccessibilityService.instance?.cancelAllTouches()
            removeClient(conn)
        }
    }

    private fun dispatchInput(conn: ClientConnection, json: String) {
        try {
            val obj = JSONObject(json)
            val action = obj.optString("action")

            // Actions that don't need the accessibility service.
            when (action) {
                "quality" -> {
                    LocalHostManager.setQuality(obj.optInt("maxDim"), obj.optInt("bitrate"))
                    return
                }
                "keyframe" -> {
                    encoder.requestKeyframe()
                    return
                }
            }

            val service = PhoneControlAccessibilityService.instance
            if (service == null) {
                Log.w(TAG, "input dropped: accessibility service not connected")
                if (action in REPLY_ACTIONS) {
                    val error = JSONObject().put("error", "accessibility service is off")
                    conn.send(CH_REPLY, error.toString().toByteArray(Charsets.UTF_8))
                }
                return
            }
            when (action) {
                "touch" -> service.dispatchTouch(
                    obj.optInt("id"),
                    obj.optString("phase"),
                    obj.optDouble("x").toFloat(),
                    obj.optDouble("y").toFloat(),
                )
                "tap" -> service.performTap(
                    obj.optDouble("x").toFloat(),
                    obj.optDouble("y").toFloat(),
                )
                "swipe" -> service.performSwipe(
                    obj.optDouble("x1").toFloat(),
                    obj.optDouble("y1").toFloat(),
                    obj.optDouble("x2").toFloat(),
                    obj.optDouble("y2").toFloat(),
                    obj.optLong("duration", 300L),
                )
                "back" -> service.performBack()
                "home" -> service.performHome()
                "recents" -> service.performRecents()
                "text" -> service.inputText(obj.optString("text"))
                "screen" -> conn.send(CH_REPLY, service.getScreenContent().toByteArray(Charsets.UTF_8))
                "click" -> {
                    val clicked = service.clickByLabel(obj.optString("label"))
                    conn.send(CH_REPLY, JSONObject().put("clicked", clicked).toString().toByteArray(Charsets.UTF_8))
                }
                "record" -> {
                    if (obj.optBoolean("on")) service.startMapRecording() else service.stopMapRecording()
                    conn.send(CH_REPLY, service.getMaps().toByteArray(Charsets.UTF_8))
                }
                "maps" -> conn.send(CH_REPLY, service.getMaps().toByteArray(Charsets.UTF_8))
                "goto" -> conn.send(
                    CH_REPLY,
                    service.goToScreen(obj.optString("app"), obj.optString("screen")).toByteArray(Charsets.UTF_8),
                )
                else -> Log.w(TAG, "unknown action: $json")
            }
        } catch (e: Exception) {
            Log.e(TAG, "dispatchInput failed: ${e.message}")
        }
    }

    /**
     * Attaches a freshly-built [ScreenEncoder] (new resolution/bitrate) as the video source without
     * dropping the TCP connections. The caller ([LocalHostManager]) owns stopping the previous
     * encoder and repointing the VirtualDisplay at the new [ScreenEncoder.inputSurface]. The new
     * encoder emits fresh codec config, which is broadcast to every client so their decoders
     * rebuild automatically. META (device size) is unchanged, so touch mapping holds.
     */
    fun attachEncoder(newEncoder: ScreenEncoder) {
        encoder = newEncoder
        configBytes = null
        newEncoder.start(this)
        newEncoder.requestKeyframe()
        Log.d(TAG, "encoder attached")
    }

    // ── ScreenEncoder.Listener ────────────────────────────────────────────────

    override fun onConfig(config: ByteArray) {
        configBytes = config
        broadcast(CH_VIDEO_CONFIG, config)
    }

    override fun onFrame(data: ByteArray, isKeyFrame: Boolean) {
        // Prefix a single keyframe flag byte so the decoder knows what it's holding.
        val payload = ByteArray(data.size + 1)
        payload[0] = if (isKeyFrame) 1 else 0
        System.arraycopy(data, 0, payload, 1, data.size)
        broadcast(CH_VIDEO, payload)
    }

    private fun broadcast(channel: Int, payload: ByteArray) {
        for (c in clients) {
            if (!c.send(channel, payload)) removeClient(c)
        }
    }

    private fun removeClient(conn: ClientConnection) {
        if (clients.remove(conn)) {
            conn.close()
            Log.d(TAG, "client removed; total=${clients.size}")
        }
    }

    fun stop() {
        running = false
        encoder.stop()
        try { serverSocket?.close() } catch (_: Exception) {}
        serverSocket = null
        for (c in clients) c.close()
        clients.clear()
        Log.d(TAG, "LocalStreamServer stopped")
    }

    /** A single connected viewer; writes are serialized per-connection. */
    private class ClientConnection(val socket: Socket) {
        private val out = DataOutputStream(socket.getOutputStream())
        private val lock = Any()

        fun send(channel: Int, payload: ByteArray): Boolean {
            return try {
                synchronized(lock) {
                    out.writeByte(channel)
                    out.writeInt(payload.size)
                    out.write(payload)
                    out.flush()
                }
                true
            } catch (e: Exception) {
                false
            }
        }

        fun close() {
            try { socket.close() } catch (_: Exception) {}
        }
    }

    companion object {
        private const val TAG = "LocalStreamServer"
        const val CH_META = 0
        const val CH_VIDEO_CONFIG = 1
        const val CH_VIDEO = 2
        const val CH_INPUT = 3
        const val CH_REPLY = 4
        private val REPLY_ACTIONS = setOf("screen", "click", "record", "maps", "goto")
        private const val MAX_FRAME = 8 * 1024 * 1024

        private fun readFully(input: BufferedInputStream, buf: ByteArray, len: Int): Boolean {
            var read = 0
            while (read < len) {
                val n = input.read(buf, read, len - read)
                if (n < 0) return false
                read += n
            }
            return true
        }
    }
}
