package com.example.controller_phone

import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager

/**
 * Lifecycle owner for the LAN screen-sharing host. Kept as a top-level singleton in the app
 * module so [com.example.voice_control_plugin.VoiceControlPlugin] can drive it via reflection
 * (the same mechanism it uses to reach [PhoneControlAccessibilityService]).
 *
 * The actual capture is started from [ScreenShareService] (a mediaProjection foreground service),
 * which supplies the [MediaProjection] — this ordering is required on Android 14+.
 */
object LocalHostManager {
    private const val TAG = "LocalHostManager"

    private var encoder: ScreenEncoder? = null
    private var server: LocalStreamServer? = null
    private var nsd: HostNsdHelper? = null

    // The projection + a SINGLE persistent virtual display are retained for the whole session so the
    // viewer can change encode quality mid-stream: on [setQuality] we swap only the encoder codec and
    // repoint this display's surface. Releasing/recreating the display would invalidate the
    // MediaProjection on some devices ("Invalid media projection").
    private var projectionRef: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var deviceWidth = 0
    private var deviceHeight = 0
    private var deviceDpi = 0

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            Log.w(TAG, "MediaProjection stopped by system")
            stop()
        }
    }

    @Volatile private var runningPort: Int = -1
    @Volatile private var lastError: String? = null

    // Default encode quality (used until the viewer requests something else).
    private const val DEFAULT_MAX_DIM = 900
    private const val DEFAULT_BITRATE = 2_000_000
    private const val ENCODE_FPS = 30

    @JvmStatic
    fun isRunning(): Boolean = runningPort > 0

    @JvmStatic
    fun getPort(): Int = runningPort

    @JvmStatic
    fun getLastError(): String? = lastError

    @JvmStatic
    fun setError(message: String?) {
        lastError = message
    }

    /**
     * Starts screen capture, the TCP stream server, and NSD advertisement using [projection].
     * @return the bound TCP port, or -1 on failure (see [getLastError]).
     */
    @JvmStatic
    fun start(context: Context, projection: MediaProjection): Int {
        if (isRunning()) return runningPort
        lastError = null

        return try {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val display = wm.defaultDisplay
            val metrics = DisplayMetrics()
            display.getRealMetrics(metrics)
            val width = metrics.widthPixels
            val height = metrics.heightPixels
            val dpi = metrics.densityDpi
            val rotation = display.rotation

            // Keep it around for the single-shot accessibility-screenshot fallback too.
            PhoneControlAccessibilityService.mediaProjection = projection

            // Retain for mid-stream quality changes requested by the viewer.
            projectionRef = projection
            deviceWidth = width
            deviceHeight = height
            deviceDpi = dpi

            // Encode at a reduced resolution for lower latency/bandwidth on LAN. META still carries
            // the FULL device resolution (below) so viewer touch coordinates map correctly; the
            // scale is uniform so aspect ratio is preserved.
            val encDims = encodeDims(DEFAULT_MAX_DIM)

            val enc = ScreenEncoder(
                encDims.first, encDims.second,
                bitrate = DEFAULT_BITRATE, frameRate = ENCODE_FPS,
            )
            val srv = LocalStreamServer(enc, width, height, rotation)
            srv.start() // starts the encoder codec + creates its input surface

            // One persistent virtual display, pointed at the encoder's input surface. NOTE: must NOT
            // use VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY — that stops it mirroring the screen.
            projection.registerCallback(projectionCallback, Handler(Looper.getMainLooper()))
            virtualDisplay = projection.createVirtualDisplay(
                "LocalStreamDisplay",
                encDims.first, encDims.second, dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC,
                enc.inputSurface, null, null,
            )

            val nsdHelper = HostNsdHelper(context.applicationContext)
            nsdHelper.register(srv.port, deviceName())

            encoder = enc
            server = srv
            nsd = nsdHelper
            runningPort = srv.port
            Log.d(TAG, "Local host started on port $runningPort")
            runningPort
        } catch (e: Exception) {
            lastError = "${e.javaClass.simpleName}: ${e.message}"
            Log.e(TAG, "start failed: $lastError", e)
            stop()
            -1
        }
    }

    /**
     * Reconfigures encode quality (resolution cap / bitrate) requested by the viewer. Swaps only the
     * encoder codec and repoints the persistent virtual display's surface — the display, projection,
     * TCP server, sockets, and NSD all stay alive, so there is no reconnect and META (device size,
     * hence touch mapping) is unchanged.
     */
    @JvmStatic
    fun setQuality(maxDim: Int, bitrate: Int) {
        val vd = virtualDisplay ?: return
        val srv = server ?: return
        try {
            val clampedMax = maxDim.coerceIn(240, 2000)
            val clampedBitrate = bitrate.coerceIn(300_000, 12_000_000)
            val dims = encodeDims(clampedMax)

            // Detach the display from the old encoder's surface, then stop the old codec.
            vd.surface = null
            encoder?.stop()

            // Build + start the new codec, hand it to the server, and point the display at it.
            val newEnc = ScreenEncoder(
                dims.first, dims.second,
                bitrate = clampedBitrate, frameRate = ENCODE_FPS,
            )
            srv.attachEncoder(newEnc)
            vd.resize(dims.first, dims.second, deviceDpi)
            vd.surface = newEnc.inputSurface
            encoder = newEnc
            Log.d(TAG, "quality set: ${dims.first}x${dims.second} @ ${clampedBitrate}bps")
        } catch (e: Exception) {
            Log.e(TAG, "setQuality failed: ${e.message}")
        }
    }

    /** Scales the device resolution down so its longer side is at most [maxDim]; keeps aspect + even. */
    private fun encodeDims(maxDim: Int): Pair<Int, Int> {
        val longer = maxOf(deviceWidth, deviceHeight)
        val scale = if (longer > maxDim) maxDim.toFloat() / longer else 1f
        val w = (deviceWidth * scale).toInt() and 1.inv()
        val h = (deviceHeight * scale).toInt() and 1.inv()
        return Pair(w, h)
    }

    @JvmStatic
    fun stop() {
        try { nsd?.unregister() } catch (_: Exception) {}
        // Unregister the callback before releasing the display so the release doesn't re-enter stop().
        try { projectionRef?.unregisterCallback(projectionCallback) } catch (_: Exception) {}
        try { virtualDisplay?.surface = null } catch (_: Exception) {}
        try { virtualDisplay?.release() } catch (_: Exception) {}
        try { server?.stop() } catch (_: Exception) {}
        // server.stop() already stops the encoder, but guard against partial init.
        try { encoder?.stop() } catch (_: Exception) {}
        nsd = null
        server = null
        encoder = null
        virtualDisplay = null
        projectionRef = null
        deviceWidth = 0
        deviceHeight = 0
        deviceDpi = 0
        runningPort = -1
        Log.d(TAG, "Local host stopped")
    }

    private fun deviceName(): String {
        val model = Build.MODEL ?: "Android"
        val manufacturer = Build.MANUFACTURER ?: ""
        return if (model.startsWith(manufacturer, ignoreCase = true)) model
        else "$manufacturer $model".trim()
    }
}
