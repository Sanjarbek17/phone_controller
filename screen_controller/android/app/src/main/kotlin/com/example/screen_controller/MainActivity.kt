package com.example.screen_controller

import android.view.Surface
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodChannel
import io.flutter.view.TextureRegistry

class MainActivity : FlutterActivity() {

    private var nsdHelper: ViewerNsdHelper? = null

    // Flutter texture used to display the decoded video (a plain Texture widget — NOT an
    // AndroidView platform view, which only forwards a single pointer and breaks multi-touch).
    private var textureRegistry: TextureRegistry? = null
    private var textureEntry: TextureRegistry.SurfaceTextureEntry? = null
    private var videoSurface: Surface? = null

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)

        textureRegistry = flutterEngine.renderer

        // Event channel: connection state, META, and discovered hosts → Dart.
        EventChannel(flutterEngine.dartExecutor.binaryMessenger, EVENT_CHANNEL)
            .setStreamHandler(object : EventChannel.StreamHandler {
                override fun onListen(arguments: Any?, events: EventChannel.EventSink?) {
                    StreamSession.eventSink = events
                }
                override fun onCancel(arguments: Any?) {
                    StreamSession.eventSink = null
                }
            })

        // Method channel: texture + discovery + connection + input control.
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, METHOD_CHANNEL)
            .setMethodCallHandler { call, result ->
                when (call.method) {
                    "createTexture" -> {
                        val id = createVideoTexture()
                        if (id == null) result.error("NO_TEXTURE", "texture registry unavailable", null)
                        else result.success(id)
                    }
                    "disposeTexture" -> {
                        releaseVideoTexture()
                        result.success(true)
                    }
                    "startDiscovery" -> {
                        startDiscovery()
                        result.success(true)
                    }
                    "stopDiscovery" -> {
                        nsdHelper?.stopDiscovery()
                        result.success(true)
                    }
                    "connect" -> {
                        val host = call.argument<String>("host") ?: ""
                        val port = call.argument<Int>("port") ?: 0
                        if (host.isEmpty() || port <= 0) {
                            result.error("BAD_ARGS", "host/port missing", null)
                        } else {
                            StreamSession.connect(host, port)
                            result.success(true)
                        }
                    }
                    "sendInput" -> {
                        val json = call.argument<String>("json") ?: ""
                        StreamSession.sendInput(json)
                        result.success(true)
                    }
                    "disconnect" -> {
                        StreamSession.disconnect()
                        result.success(true)
                    }
                    else -> result.notImplemented()
                }
            }
    }

    /** Creates a SurfaceTexture-backed [Surface], hands it to [StreamSession], and returns its id. */
    private fun createVideoTexture(): Long? {
        val reg = textureRegistry ?: return null
        releaseVideoTexture()
        val entry = reg.createSurfaceTexture()
        val surface = Surface(entry.surfaceTexture())
        textureEntry = entry
        videoSurface = surface
        StreamSession.setSurface(surface, entry.surfaceTexture())
        return entry.id()
    }

    private fun releaseVideoTexture() {
        StreamSession.clearSurface()
        videoSurface?.release()
        videoSurface = null
        textureEntry?.release()
        textureEntry = null
    }

    private fun startDiscovery() {
        val helper = nsdHelper ?: ViewerNsdHelper(applicationContext).also { nsdHelper = it }
        helper.onHostFound = { name, host, port ->
            runOnUiThread {
                StreamSession.eventSink?.success(
                    mapOf("type" to "host", "name" to name, "host" to host, "port" to port),
                )
            }
        }
        helper.startDiscovery()
    }

    override fun onDestroy() {
        nsdHelper?.stopDiscovery()
        StreamSession.disconnect()
        releaseVideoTexture()
        super.onDestroy()
    }

    companion object {
        private const val METHOD_CHANNEL = "screen_controller/native"
        private const val EVENT_CHANNEL = "screen_controller/events"
    }
}
