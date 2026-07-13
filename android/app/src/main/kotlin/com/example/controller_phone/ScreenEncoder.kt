package com.example.controller_phone

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Bundle
import android.util.Log
import android.view.Surface
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * H.264 hardware encoder fed by a [MediaCodec] input [Surface].
 *
 * This class owns ONLY the codec — not the [android.media.projection.MediaProjection] or the
 * [android.hardware.display.VirtualDisplay]. The owner ([LocalHostManager]) creates a single
 * persistent VirtualDisplay and points it at [inputSurface]. That lets the encoder be swapped
 * (resolution / bitrate change) by just repointing the display's surface, WITHOUT releasing and
 * recreating the VirtualDisplay — on some devices releasing the display invalidates the
 * MediaProjection ("Invalid media projection"), which would kill the stream.
 *
 * Frames (and the one-time codec config / SPS+PPS) are delivered through [listener] on the
 * encoder's own drain thread.
 */
class ScreenEncoder(
    private val width: Int,
    private val height: Int,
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

    /** The surface the VirtualDisplay must render into. Valid between [start] and [stop]. */
    var inputSurface: Surface? = null
        private set

    private var thread: Thread? = null
    private val running = AtomicBoolean(false)

    @Volatile private var configBytes: ByteArray? = null
    @Volatile private var listener: Listener? = null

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
        inputSurface = encoder.createInputSurface()
        encoder.start()
        codec = encoder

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
        try { codec?.stop() } catch (_: Exception) {}
        try { codec?.release() } catch (_: Exception) {}
        codec = null
        try { inputSurface?.release() } catch (_: Exception) {}
        inputSurface = null
        listener = null
        configBytes = null
        Log.d(TAG, "ScreenEncoder stopped")
    }

    companion object {
        private const val TAG = "ScreenEncoder"
    }
}
