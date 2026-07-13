package com.example.controller_phone

import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Captures the screen via [MediaProjection] and encodes it to an H.264 elementary stream
 * using a hardware [MediaCodec] encoder fed by a [VirtualDisplay].
 *
 * Frames (and the one-time codec config / SPS+PPS) are delivered through [listener] on the
 * encoder's own thread. The consumer ([LocalStreamServer]) is responsible for fan-out to clients.
 */
class ScreenEncoder(
    private val projection: MediaProjection,
    private val width: Int,
    private val height: Int,
    private val dpi: Int,
    private val bitrate: Int = 6_000_000,
    private val frameRate: Int = 30,
) {
    interface Listener {
        /** Called once (and again on new clients via [requestConfig]) with SPS+PPS codec data. */
        fun onConfig(config: ByteArray)
        /** Called for every encoded access unit. */
        fun onFrame(data: ByteArray, isKeyFrame: Boolean)
    }

    private var codec: MediaCodec? = null
    private var inputSurface: Surface? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var thread: Thread? = null
    private val running = AtomicBoolean(false)

    @Volatile private var configBytes: ByteArray? = null
    @Volatile private var listener: Listener? = null

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            Log.w(TAG, "MediaProjection stopped by system")
            stop()
        }
    }

    fun start(listener: Listener) {
        if (running.get()) return
        this.listener = listener

        // Encoders must be aligned; round dimensions down to even numbers.
        val w = width and 1.inv()
        val h = height and 1.inv()

        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
            setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface,
            )
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, frameRate)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
            // On a static screen the VirtualDisplay pushes no new buffers, so the encoder would
            // emit nothing and a freshly-connected viewer would see black. This makes the encoder
            // re-emit the last frame after 100ms of no input, keeping the stream live. NOTE: this
            // key requires a Long — setInteger is silently ignored.
            setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000L)
        }

        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val surface = encoder.createInputSurface()
        encoder.start()
        codec = encoder
        inputSurface = surface

        projection.registerCallback(projectionCallback, Handler(Looper.getMainLooper()))
        // NOTE: must NOT use VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY — that tells the display to show
        // only its own content and NOT mirror the screen, so the encoder surface stays empty.
        virtualDisplay = projection.createVirtualDisplay(
            "LocalStreamDisplay",
            w, h, dpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC,
            surface, null, null,
        )

        running.set(true)
        thread = Thread({ drainLoop(encoder) }, "ScreenEncoderDrain").also { it.start() }
        Log.d(TAG, "ScreenEncoder started ${w}x$h @ ${frameRate}fps ${bitrate}bps")
    }

    private fun drainLoop(encoder: MediaCodec) {
        val bufferInfo = MediaCodec.BufferInfo()
        try {
            while (running.get()) {
                val index = encoder.dequeueOutputBuffer(bufferInfo, 10_000)
                if (index < 0) continue

                val outputBuffer: ByteBuffer? = encoder.getOutputBuffer(index)
                if (outputBuffer != null && bufferInfo.size > 0) {
                    outputBuffer.position(bufferInfo.offset)
                    outputBuffer.limit(bufferInfo.offset + bufferInfo.size)
                    val bytes = ByteArray(bufferInfo.size)
                    outputBuffer.get(bytes)

                    if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                        configBytes = bytes
                        listener?.onConfig(bytes)
                    } else {
                        val isKey = bufferInfo.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                        listener?.onFrame(bytes, isKey)
                    }
                }
                encoder.releaseOutputBuffer(index, false)

                if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        } catch (e: Exception) {
            if (running.get()) Log.e(TAG, "drainLoop error: ${e.message}")
        }
    }

    /** Re-send SPS/PPS (if known) and force a keyframe — used when a new client connects. */
    fun requestConfig() {
        configBytes?.let { listener?.onConfig(it) }
        requestKeyframe()
    }

    fun requestKeyframe() {
        try {
            codec?.setParameters(Bundle().apply {
                putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
            })
        } catch (e: Exception) {
            Log.w(TAG, "requestKeyframe failed: ${e.message}")
        }
    }

    fun stop() {
        if (!running.getAndSet(false)) return
        try { thread?.join(500) } catch (_: InterruptedException) {}
        thread = null
        try { virtualDisplay?.release() } catch (_: Exception) {}
        virtualDisplay = null
        try { codec?.stop() } catch (_: Exception) {}
        try { codec?.release() } catch (_: Exception) {}
        codec = null
        try { inputSurface?.release() } catch (_: Exception) {}
        inputSurface = null
        try { projection.unregisterCallback(projectionCallback) } catch (_: Exception) {}
        listener = null
        configBytes = null
        Log.d(TAG, "ScreenEncoder stopped")
    }

    companion object {
        private const val TAG = "ScreenEncoder"
    }
}
