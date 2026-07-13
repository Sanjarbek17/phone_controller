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

    @Volatile private var runningPort: Int = -1
    @Volatile private var lastError: String? = null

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

            // Encode at a reduced resolution for lower latency/bandwidth on LAN. META still carries
            // the FULL device resolution (below) so viewer touch coordinates map correctly; the
            // scale is uniform so aspect ratio is preserved.
            val maxDim = 900
            val longer = maxOf(width, height)
            val scale = if (longer > maxDim) maxDim.toFloat() / longer else 1f
            val encW = (width * scale).toInt() and 1.inv()
            val encH = (height * scale).toInt() and 1.inv()

            val enc = ScreenEncoder(projection, encW, encH, dpi, bitrate = 2_000_000)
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

    @JvmStatic
    fun stop() {
        try { nsd?.unregister() } catch (_: Exception) {}
        try { server?.stop() } catch (_: Exception) {}
        // server.stop() already stops the encoder, but guard against partial init.
        try { encoder?.stop() } catch (_: Exception) {}
        nsd = null
        server = null
        encoder = null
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
