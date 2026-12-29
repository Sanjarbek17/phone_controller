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
 * Configured with the SPS/PPS codec-specific data received from the host. [width] x [height] must be
 * the size of the video itself, not of the host's screen: a decoder refuses to start for a size
 * above its limit, however small the actual frames are. Access units are fed via [submit]; frames
 * before the first key frame are dropped since the decoder cannot start mid-GOP.
 */
class H264Decoder(
    private val surface: Surface,
    private val width: Int,
    private val height: Int,
    private val configData: ByteArray,
    private val onError: (String) -> Unit,
) {
    private var codec: MediaCodec? = null
    private val running = AtomicBoolean(false)
    private var outputThread: Thread? = null
    private var sawKeyFrame = false
    private var pts = 0L

    fun start() {
        if (running.get()) return
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setByteBuffer("csd-0", ByteBuffer.wrap(configData))
        }
        val decoder = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        try {
            decoder.configure(format, surface, null, 0)
            decoder.start()
        } catch (e: Exception) {
            decoder.release()
            throw e
        }
        codec = decoder
        running.set(true)
        outputThread = Thread({ drainOutput(decoder) }, "H264DecoderOut").also { it.start() }
        Log.d(TAG, "decoder started ${width}x$height (${decoder.name})")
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
            if (running.get()) {
                Log.e(TAG, "drainOutput error: ${e.message}")
                onError(describe(e))
            }
        }
    }

    /**
     * Feed one encoded access unit. Waits for a free input buffer: skipping a unit would leave every
     * later one undecodable until the next key frame, which a host with a still screen never sends.
     */
    fun submit(data: ByteArray, isKeyFrame: Boolean) {
        val decoder = codec ?: return
        if (!sawKeyFrame && !isKeyFrame) return // wait for the first I-frame
        try {
            var index = -1
            while (index < 0) {
                if (!running.get()) return
                index = decoder.dequeueInputBuffer(10_000)
            }
            val buffer = decoder.getInputBuffer(index) ?: return
            buffer.clear()
            buffer.put(data)
            val flags = if (isKeyFrame) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
            decoder.queueInputBuffer(index, 0, data.size, pts, flags)
            pts += 1_000_000L / 30
            sawKeyFrame = true
        } catch (e: Exception) {
            if (running.get()) {
                Log.e(TAG, "submit error: ${e.message}")
                onError(describe(e))
            }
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

        /** Codec exceptions often carry no message, so always include the type. */
        fun describe(e: Exception): String =
            listOfNotNull(e.javaClass.simpleName, e.message?.ifBlank { null }).joinToString(": ")
    }
}
