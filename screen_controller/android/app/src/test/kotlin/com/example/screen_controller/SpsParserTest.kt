package com.example.screen_controller

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpsParserTest {
    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    /** Config captured from the ASUS ZS620KL (1440x2560 screen) sharing at "600 px" quality. */
    @Test
    fun readsEncodedSizeNotScreenSize() {
        val config = hex("000000016764001eacb40a826fcb2905060606d0a1350000000168ee06e2c0")
        assertEquals(VideoSize(336, 600), SpsParser.parse(config))
    }

    @Test
    fun configWithoutSpsIsNull() {
        assertNull(SpsParser.parse(hex("0000000168ee06e2c0")))
        assertNull(SpsParser.parse(ByteArray(0)))
    }

    @Test
    fun truncatedSpsIsNull() {
        assertNull(SpsParser.parse(hex("000000016764001eac")))
    }
}
