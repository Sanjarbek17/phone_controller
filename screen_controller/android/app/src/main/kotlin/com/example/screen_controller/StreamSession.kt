package com.example.screen_controller

import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import io.flutter.plugin.common.EventChannel

/**
 * Coordinates the three moving parts of the viewer: the platform-view [Surface], the
 * [StreamClient] network connection, and the [H264Decoder]. A decoder is (re)created once the
 * surface and codec config are both available.
 *
 * Events (connection state, META, video errors) are forwarded to Dart through an [EventChannel.EventSink].
 */
object StreamSession : StreamClient.Listener {
    private const val TAG = "StreamSession"
    private val main = Handler(Looper.getMainLooper())

    @Volatile var eventSink: EventChannel.EventSink? = null

    private var surface: Surface? = null
    private var surfaceTexture: SurfaceTexture? = null
    private var client: StreamClient? = null
    private var decoder: H264Decoder? = null
    private var configData: ByteArray? = null

    // ── Video texture lifecycle ───────────────────────────────────────────────

    @Synchronized
    fun setSurface(s: Surface, texture: SurfaceTexture?) {
        surface = s
        surfaceTexture = texture
        maybeStartDecoder()
    }

    @Synchronized
    fun clearSurface() {
        surface = null
        surfaceTexture = null
        decoder?.stop()
        decoder = null
    }

    // ── Connection control (from MethodChannel) ───────────────────────────────

    @Synchronized
    fun connect(host: String, port: Int) {
        disconnect()
        val c = StreamClient(host, port, this)
        client = c
        c.connect()
    }

    @Synchronized
    fun disconnect() {
        client?.disconnect()
        client = null
        decoder?.stop()
        decoder = null
        configData = null
    }

    fun sendInput(json: String) {
        client?.sendInput(json)
    }

    // ── StreamClient.Listener (network thread) ────────────────────────────────

    /** META is the host's screen size: Dart needs it for touch mapping, the decoder does not. */
    override fun onMeta(json: String) {
        emit(mapOf("type" to "meta", "data" to json))
    }

    @Synchronized
    override fun onVideoConfig(config: ByteArray) {
        // The host repeats the config for every viewer that connects; only a new one needs a rebuild.
        if (decoder != null && configData.contentEquals(config)) return
        configData = config
        decoder?.stop()
        decoder = null
        maybeStartDecoder()
    }

    override fun onVideo(data: ByteArray, isKeyFrame: Boolean) {
        decoder?.submit(data, isKeyFrame)
    }

    override fun onConnected() {
        emit(mapOf("type" to "state", "connected" to true))
    }

    override fun onDisconnected(reason: String?) {
        synchronized(this) {
            decoder?.stop()
            decoder = null
        }
        emit(mapOf("type" to "state", "connected" to false, "reason" to (reason ?: "")))
    }

    // ── Internals ─────────────────────────────────────────────────────────────

    private fun maybeStartDecoder() {
        val s = surface ?: return
        val config = configData ?: return
        if (decoder != null) return
        val size = SpsParser.parse(config)
        if (size == null) {
            reportVideoError("unreadable video config from the host")
            return
        }
        try {
            surfaceTexture?.setDefaultBufferSize(size.width, size.height)
            val d = H264Decoder(s, size.width, size.height, config, ::reportVideoError)
            d.start()
            decoder = d
            emit(mapOf("type" to "video"))
            // We may have missed the host's initial keyframe (surface arrived late); ask for one.
            sendInput("{\"action\":\"keyframe\"}")
        } catch (e: Exception) {
            reportVideoError("${size.width}x${size.height}: ${H264Decoder.describe(e)}")
        }
    }

    /** Shown by the stream page, so a phone that can't decode doesn't just stay black. */
    private fun reportVideoError(reason: String) {
        Log.e(TAG, "video error: $reason")
        emit(mapOf("type" to "video", "error" to reason))
    }

    private fun emit(event: Map<String, Any?>) {
        main.post {
            try { eventSink?.success(event) } catch (e: Exception) {
                Log.e(TAG, "emit failed: ${e.message}")
            }
        }
    }
}
