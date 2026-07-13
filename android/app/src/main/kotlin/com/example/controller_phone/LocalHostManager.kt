package com.example.controller_phone

import android.content.Context
import android.media.projection.MediaProjection
import android.os.Build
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

    // Retained so the viewer can reconfigure encode quality mid-stream (see [setQuality]).
    private var projectionRef: MediaProjection? = null
    private var deviceWidth = 0
    private var deviceHeight = 0
    private var deviceDpi = 0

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
                projection, encDims.first, encDims.second, dpi,
                bitrate = DEFAULT_BITRATE, frameRate = ENCODE_FPS,
            )
            val srv = LocalStreamServer(enc, width, height, rotation)
            srv.start()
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
     * Reconfigures the live encoder to a new resolution cap / bitrate requested by the viewer.
     * Rebuilds the encoder + virtual display but keeps the TCP server, sockets, and NSD alive.
     */
    @JvmStatic
    fun setQuality(maxDim: Int, bitrate: Int) {
        val projection = projectionRef ?: return
        val srv = server ?: return
        try {
            val clampedMax = maxDim.coerceIn(240, 2000)
            val clampedBitrate = bitrate.coerceIn(300_000, 12_000_000)
            val dims = encodeDims(clampedMax)
            val newEnc = ScreenEncoder(
                projection, dims.first, dims.second, deviceDpi,
                bitrate = clampedBitrate, frameRate = ENCODE_FPS,
            )
            srv.swapEncoder(newEnc)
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
        try { server?.stop() } catch (_: Exception) {}
        // server.stop() already stops the encoder, but guard against partial init.
        try { encoder?.stop() } catch (_: Exception) {}
        nsd = null
        server = null
        encoder = null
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
