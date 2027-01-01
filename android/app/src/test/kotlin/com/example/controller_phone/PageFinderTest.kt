package com.example.controller_phone

import org.json.JSONArray
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class PageFinderTest {
    private fun fits(vararg fits: Float) = fits.mapIndexed { i, fit -> Fit(Page("app", "page $i", ""), fit) }
    private fun decide(vararg fits: Float) = PageFinder.decide(fits(*fits)).map { it.title }

    @Test
    fun `opens a clear winner, asks when two are close, and does nothing when none fits`() {
        assertEquals(listOf("page 0"), decide(0.7f, 0.4f))
        assertEquals(listOf("page 0", "page 1"), decide(0.5f, 0.45f, 0.44f))
        assertEquals(emptyList<String>(), decide(0.2f, 0.01f))
        assertEquals(listOf("page 0"), decide(0.6f))
        assertEquals(emptyList<String>(), decide())
    }

    /** tokens.json is written by training/export_match.py with the original tokenizer. */
    @Test
    fun `cuts text exactly like the training code`() {
        val tokenizer = Tokenizer(File("src/main/assets/matcher-vocab.txt").readLines())
        val cases = JSONArray(File("src/test/resources/tokens.json").readText())
        for (i in 0 until cases.length()) {
            val case = cases.getJSONObject(i)
            val ids = case.getJSONArray("ids")
            val text = case.getString("text")
            assertArrayEquals(text, LongArray(ids.length()) { ids.getLong(it) }, tokenizer.encode(text))
        }
    }
}
