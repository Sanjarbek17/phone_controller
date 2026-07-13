package com.example.screen_controller

import android.media.MediaCodec
import android.media.MediaFormat
import android.util.Log
import android.view.Surface
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Hardware H.264 decoder that renders directly onto a [Surface] (from the platform view).
 *
 * Configured with the SPS/PPS codec-specific data received from the host. Access units are fed
 * via [submit]; frames before the first key frame are dropped since the decoder cannot start
 * mid-GOP.
 */
class H264Decoder(
    private val surface: Surface,
    width: Int,
    height: Int,
    private val configData: ByteArray,
) {
    private var codec: MediaCodec? = null
    private val running = AtomicBoolean(false)
    private var outputThread: Thread? = null
    private var sawKeyFrame = false
    private var pts = 0L

    private val w = width
    private val h = height

    fun start() {
        if (running.get()) return
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
            setByteBuffer("csd-0", ByteBuffer.wrap(configData))
        }
        val decoder = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        decoder.configure(format, surface, null, 0)
        decoder.start()
        codec = decoder
        running.set(true)
        outputThread = Thread({ drainOutput(decoder) }, "H264DecoderOut").also { it.start() }
        Log.d(TAG, "decoder started ${w}x$h")
    }

    private fun drainOutput(decoder: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        try {
            while (running.get()) {
                val index = decoder.dequeueOutputBuffer(info, 10_000)
                when {
                    index >= 0 -> decoder.releaseOutputBuffer(index, true) // render to surface
                    index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED ->
                        Log.d(TAG, "output format: ${decoder.outputFormat}")
                    else -> { /* try again later */ }
                }
            }
        } catch (e: Exception) {
            if (running.get()) Log.e(TAG, "drainOutput error: ${e.message}")
        }
    }

    /** Feed one encoded access unit. Returns false if the decoder is not running. */
    fun submit(data: ByteArray, isKeyFrame: Boolean): Boolean {
        val decoder = codec ?: return false
        if (!running.get()) return false
        if (!sawKeyFrame) {
            if (!isKeyFrame) return true // wait for the first I-frame
            sawKeyFrame = true
        }
        return try {
            val index = decoder.dequeueInputBuffer(10_000)
            if (index < 0) return true // no buffer available; drop this unit
            val buffer = decoder.getInputBuffer(index) ?: return true
            buffer.clear()
            buffer.put(data)
            val flags = if (isKeyFrame) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
            decoder.queueInputBuffer(index, 0, data.size, pts, flags)
            pts += 1_000_000L / 30
            true
        } catch (e: Exception) {
            Log.e(TAG, "submit error: ${e.message}")
            false
        }
    }

    fun stop() {
        if (!running.getAndSet(false)) return
        try { outputThread?.join(300) } catch (_: InterruptedException) {}
        outputThread = null
        try { codec?.stop() } catch (_: Exception) {}
        try { codec?.release() } catch (_: Exception) {}
        codec = null
        sawKeyFrame = false
        Log.d(TAG, "decoder stopped")
    }

    companion object {
        private const val TAG = "H264Decoder"
    }
}
