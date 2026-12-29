package com.example.screen_controller

/** Picture size of an H.264 stream, after cropping. */
data class VideoSize(val width: Int, val height: Int)

/**
 * Reads the picture size out of the SPS in a stream's codec config (Annex B, SPS + PPS).
 *
 * The host encodes at a reduced resolution, so META (the host's full screen size, used for touch
 * mapping) says nothing about the size of the video. The SPS is the only place that does.
 */
object SpsParser {
    private const val NAL_SPS = 7

    // Profiles whose SPS carries the chroma/bit-depth/scaling-list block (H.264 7.3.2.1.1).
    private val HIGH_PROFILES = setOf(100, 110, 122, 244, 44, 83, 86, 118, 128, 138, 139, 134, 135)

    /** Returns null when [config] holds no readable SPS. */
    fun parse(config: ByteArray): VideoSize? = try {
        findSps(config)?.let { parseSps(BitReader(it)) }
    } catch (_: IndexOutOfBoundsException) {
        null // truncated SPS
    }

    /** The SPS payload after its NAL header byte, with emulation-prevention bytes removed. */
    private fun findSps(b: ByteArray): ByteArray? {
        var i = 0
        while (i + 3 < b.size) {
            if (!isStartCode(b, i)) {
                i++
                continue
            }
            val nal = i + 3
            if (b[nal].toInt() and 0x1F == NAL_SPS) {
                var end = nal + 1
                while (end < b.size && !isStartCode(b, end)) end++
                return unescape(b, nal + 1, end)
            }
            i = nal
        }
        return null
    }

    private fun isStartCode(b: ByteArray, i: Int) =
        i + 2 < b.size && b[i].toInt() == 0 && b[i + 1].toInt() == 0 && b[i + 2].toInt() == 1

    private fun unescape(b: ByteArray, from: Int, to: Int): ByteArray {
        val out = ArrayList<Byte>(to - from)
        var zeros = 0
        for (i in from until to) {
            val v = b[i].toInt()
            if (zeros >= 2 && v == 3) {
                zeros = 0
                continue
            }
            zeros = if (v == 0) zeros + 1 else 0
            out.add(b[i])
        }
        return out.toByteArray()
    }

    private fun parseSps(r: BitReader): VideoSize? {
        val profile = r.bits(8)
        r.bits(16) // constraint flags + level
        r.ue() // seq_parameter_set_id
        var chroma = 1
        var separatePlanes = false
        if (profile in HIGH_PROFILES) {
            chroma = r.ue()
            if (chroma == 3) separatePlanes = r.flag()
            r.ue() // bit_depth_luma_minus8
            r.ue() // bit_depth_chroma_minus8
            r.flag() // qpprime_y_zero_transform_bypass_flag
            if (r.flag()) {
                for (i in 0 until if (chroma != 3) 8 else 12) {
                    if (r.flag()) skipScalingList(r, if (i < 6) 16 else 64)
                }
            }
        }
        r.ue() // log2_max_frame_num_minus4
        when (r.ue()) { // pic_order_cnt_type
            0 -> r.ue()
            1 -> {
                r.flag()
                r.se()
                r.se()
                repeat(r.ue()) { r.se() }
            }
        }
        r.ue() // max_num_ref_frames
        r.flag() // gaps_in_frame_num_value_allowed_flag
        val mbWidth = r.ue() + 1
        val mapHeight = r.ue() + 1
        val frameMbsOnly = r.flag()
        if (!frameMbsOnly) r.flag() // mb_adaptive_frame_field_flag
        r.flag() // direct_8x8_inference_flag

        val fields = if (frameMbsOnly) 1 else 2
        var width = mbWidth * 16
        var height = mapHeight * 16 * fields
        if (r.flag()) {
            val left = r.ue()
            val right = r.ue()
            val top = r.ue()
            val bottom = r.ue()
            val subsampled = !separatePlanes
            val unitX = if (subsampled && (chroma == 1 || chroma == 2)) 2 else 1
            val unitY = (if (subsampled && chroma == 1) 2 else 1) * fields
            width -= (left + right) * unitX
            height -= (top + bottom) * unitY
        }
        return if (width > 0 && height > 0) VideoSize(width, height) else null
    }

    private fun skipScalingList(r: BitReader, size: Int) {
        var last = 8
        var next = 8
        repeat(size) {
            if (next != 0) next = (last + r.se() + 256) % 256
            if (next != 0) last = next
        }
    }

    private class BitReader(private val b: ByteArray) {
        private var pos = 0

        fun flag() = bits(1) == 1

        fun bits(n: Int): Int {
            var v = 0
            repeat(n) {
                v = (v shl 1) or ((b[pos shr 3].toInt() shr (7 - (pos and 7))) and 1)
                pos++
            }
            return v
        }

        /** Unsigned Exp-Golomb. */
        fun ue(): Int {
            var zeros = 0
            while (!flag()) if (++zeros > 31) throw IndexOutOfBoundsException("bad Exp-Golomb code")
            return (1 shl zeros) - 1 + bits(zeros)
        }

        /** Signed Exp-Golomb. */
        fun se(): Int {
            val k = ue()
            return if (k and 1 == 1) (k + 1) / 2 else -(k / 2)
        }
    }
}
