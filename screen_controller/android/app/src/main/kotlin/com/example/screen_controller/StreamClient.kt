package com.example.screen_controller

import android.util.Log
import java.io.BufferedInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors

/**
 * Connects to a host's [LAN stream server] and reads the framed protocol:
 *   `[1 byte channel][4 byte big-endian length][payload]`.
 *
 * META / VIDEO_CONFIG / VIDEO frames are handed to [listener]; INPUT frames are sent back to the
 * host via [sendInput].
 */
class StreamClient(
    private val host: String,
    private val port: Int,
    private val listener: Listener,
) {
    interface Listener {
        fun onMeta(json: String)
        fun onVideoConfig(config: ByteArray)
        fun onVideo(data: ByteArray, isKeyFrame: Boolean)
        fun onConnected()
        fun onDisconnected(reason: String?)
    }

    @Volatile private var socket: Socket? = null
    @Volatile private var out: DataOutputStream? = null
    private var readThread: Thread? = null
    @Volatile private var running = false
    private val writeLock = Any()
    // Socket writes must not run on the main thread (NetworkOnMainThreadException). sendInput() is
    // invoked from the Flutter platform-channel thread, so writes are offloaded here.
    private val sendExecutor = Executors.newSingleThreadExecutor()

    fun connect() {
        if (running) return
        running = true
        readThread = Thread({ run() }, "StreamClientRead").also { it.start() }
    }

    private fun run() {
        try {
            val s = Socket()
            s.tcpNoDelay = true
            s.connect(InetSocketAddress(host, port), 8000)
            socket = s
            out = DataOutputStream(s.getOutputStream())
            listener.onConnected()

            val input = BufferedInputStream(s.getInputStream())
            val header = ByteArray(5)
            while (running) {
                if (!readFully(input, header, 5)) break
                val channel = header[0].toInt() and 0xFF
                val len = ((header[1].toInt() and 0xFF) shl 24) or
                    ((header[2].toInt() and 0xFF) shl 16) or
                    ((header[3].toInt() and 0xFF) shl 8) or
                    (header[4].toInt() and 0xFF)
                if (len < 0 || len > MAX_FRAME) break
                val payload = ByteArray(len)
                if (!readFully(input, payload, len)) break

                when (channel) {
                    CH_META -> listener.onMeta(String(payload, Charsets.UTF_8))
                    CH_VIDEO_CONFIG -> listener.onVideoConfig(payload)
                    CH_VIDEO -> {
                        if (payload.isNotEmpty()) {
                            val isKey = payload[0].toInt() == 1
                            val au = payload.copyOfRange(1, payload.size)
                            listener.onVideo(au, isKey)
                        }
                    }
                }
            }
            listener.onDisconnected(null)
        } catch (e: Exception) {
            Log.e(TAG, "connection error: ${e.message}")
            if (running) listener.onDisconnected(e.message)
        } finally {
            cleanup()
        }
    }

    /** Sends an INPUT control frame (JSON) back to the host. */
    fun sendInput(json: String) {
        val payload = json.toByteArray(Charsets.UTF_8)
        sendExecutor.execute {
            val stream = out ?: return@execute
            try {
                synchronized(writeLock) {
                    stream.writeByte(CH_INPUT)
                    stream.writeInt(payload.size)
                    stream.write(payload)
                    stream.flush()
                }
            } catch (e: Exception) {
                Log.e(TAG, "sendInput failed: ${e.message}")
            }
        }
    }

    fun disconnect() {
        running = false
        sendExecutor.shutdownNow()
        cleanup()
    }

    private fun cleanup() {
        try { socket?.close() } catch (_: Exception) {}
        socket = null
        out = null
    }

    companion object {
        private const val TAG = "StreamClient"
        const val CH_META = 0
        const val CH_VIDEO_CONFIG = 1
        const val CH_VIDEO = 2
        const val CH_INPUT = 3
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
