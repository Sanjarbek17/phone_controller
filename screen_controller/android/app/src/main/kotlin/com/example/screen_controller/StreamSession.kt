package com.example.screen_controller

import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import io.flutter.plugin.common.EventChannel
import org.json.JSONObject

/**
 * Coordinates the three moving parts of the viewer: the platform-view [Surface], the
 * [StreamClient] network connection, and the [H264Decoder]. A decoder is (re)created once the
 * surface, codec config, and META dimensions are all available.
 *
 * Events (connection state, META) are forwarded to Dart through an [EventChannel.EventSink].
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
    private var metaWidth = 0
    private var metaHeight = 0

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
        metaWidth = 0
        metaHeight = 0
    }

    fun sendInput(json: String) {
        client?.sendInput(json)
    }

    // ── StreamClient.Listener (network thread) ────────────────────────────────

    override fun onMeta(json: String) {
        try {
            val obj = JSONObject(json)
            synchronized(this) {
                metaWidth = obj.optInt("width", metaWidth)
                metaHeight = obj.optInt("height", metaHeight)
                maybeStartDecoder()
            }
        } catch (e: Exception) {
            Log.e(TAG, "onMeta parse failed: ${e.message}")
        }
        emit(mapOf("type" to "meta", "data" to json))
    }

    @Synchronized
    override fun onVideoConfig(config: ByteArray) {
        configData = config
        // A new config means a new stream parameters set — rebuild the decoder.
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
        val s = surface
        val config = configData
        if (decoder != null || s == null || config == null || metaWidth <= 0 || metaHeight <= 0) {
            return
        }
        try {
            // Size the texture to the video so the Flutter Texture widget shows correct dimensions.
            surfaceTexture?.setDefaultBufferSize(metaWidth, metaHeight)
            val d = H264Decoder(s, metaWidth, metaHeight, config)
            d.start()
            decoder = d
            // We may have missed the host's initial keyframe (surface arrived late); ask for one.
            sendInput("{\"action\":\"keyframe\"}")
        } catch (e: Exception) {
            Log.e(TAG, "failed to start decoder: ${e.message}")
        }
    }

    private fun emit(event: Map<String, Any?>) {
        main.post {
            try { eventSink?.success(event) } catch (e: Exception) {
                Log.e(TAG, "emit failed: ${e.message}")
            }
        }
    }
}
