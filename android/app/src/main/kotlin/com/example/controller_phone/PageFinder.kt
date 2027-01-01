package com.example.controller_phone

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.res.AssetManager

/** A page that can be opened. [about] says what it is for and may be empty. */
data class Page(val app: String, val title: String, val about: String)

/** [fit] is how close the page is to the sentence; 1 means the same. */
data class Fit(val page: Page, val fit: Float)

/**
 * Finds the page a sentence is about, on the phone itself. The model turns every text into a point,
 * and texts with a similar meaning get points close together. It is trained in training/train_match.py.
 */
class PageFinder(assets: AssetManager) {
    private val tokenizer = Tokenizer(assets.open("matcher-vocab.txt").bufferedReader().readLines())
    private val environment = OrtEnvironment.getEnvironment().apply { setTelemetry(false) } // nothing leaves the phone
    private val session = environment.createSession(assets.open("matcher.onnx").use { it.readBytes() }, OrtSession.SessionOptions())
    private val points = HashMap<String, FloatArray>() // pages keep their points, so only the sentence is new

    /** All [pages], best fit first. */
    @Synchronized
    fun rank(text: String, pages: List<Page>): List<Fit> {
        val said = point(text)
        return pages.map { page ->
            val texts = listOfNotNull(page.title, "${page.title}. ${page.about}".takeIf { page.about.isNotEmpty() })
            Fit(page, texts.maxOf { closeness(said, points.getOrPut(it) { point(it) }) })
        }.sortedByDescending { it.fit }
    }

    private fun point(text: String): FloatArray {
        val ids = tokenizer.encode(text)
        OnnxTensor.createTensor(environment, arrayOf(ids)).use { input ->
            OnnxTensor.createTensor(environment, arrayOf(LongArray(ids.size) { 1 })).use { mask ->
                session.run(mapOf("input_ids" to input, "attention_mask" to mask)).use { result ->
                    @Suppress("UNCHECKED_CAST")
                    return (result[0].value as Array<FloatArray>)[0]
                }
            }
        }
    }

    private fun closeness(a: FloatArray, b: FloatArray): Float {
        var sum = 0f
        for (i in a.indices) sum += a[i] * b[i]
        return sum
    }

    companion object {
        // Both chosen on the practice apps in training/, not on the exam.
        private const val LIMIT = 0.25f // below this, no page is about the sentence
        private const val MARGIN = 0.1f // closer together than this, ask which page is meant

        /** One page to open, two to choose from, or none. [ranked] must have the best fit first. */
        fun decide(ranked: List<Fit>): List<Page> = when {
            ranked.isEmpty() || ranked[0].fit < LIMIT -> emptyList()
            ranked.size > 1 && ranked[0].fit - ranked[1].fit < MARGIN -> ranked.take(2).map { it.page }
            else -> listOf(ranked[0].page)
        }
    }
}
