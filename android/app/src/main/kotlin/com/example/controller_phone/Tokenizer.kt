package com.example.controller_phone

import java.text.Normalizer

/**
 * Cuts text into the numbered word pieces the comparing model was trained on (BERT, lower case).
 * It must cut exactly like the training code, which TokenizerTest checks against its output.
 */
class Tokenizer(pieces: List<String>) {
    private val ids = pieces.withIndex().associate { (id, piece) -> piece to id }
    private val unknown = ids.getValue("[UNK]")
    private val start = ids.getValue("[CLS]")
    private val end = ids.getValue("[SEP]")

    fun encode(text: String): LongArray {
        val found = words(text).flatMap(::pieces).take(MAX_TOKENS - 2)
        return (listOf(start) + found + end).map { it.toLong() }.toLongArray()
    }

    /** Lower-case words without accents; every punctuation mark and Chinese character is its own word. */
    private fun words(text: String): List<String> {
        val spaced = StringBuilder()
        Normalizer.normalize(text, Normalizer.Form.NFD).lowercase().codePoints().forEach { c ->
            when {
                Character.isWhitespace(c) || Character.isSpaceChar(c) -> spaced.append(' ')
                Character.getType(c) == Character.NON_SPACING_MARK.toInt() -> {}
                Character.isISOControl(c) || Character.getType(c) == Character.FORMAT.toInt() -> {}
                isPunctuation(c) || Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN ->
                    spaced.append(' ').appendCodePoint(c).append(' ')
                else -> spaced.appendCodePoint(c)
            }
        }
        return spaced.split(' ').filter { it.isNotEmpty() }
    }

    private fun isPunctuation(c: Int): Boolean =
        c in 33..47 || c in 58..64 || c in 91..96 || c in 123..126 || Character.getType(c).toByte() in PUNCTUATION

    /** The longest known pieces from left to right; pieces after the first are stored with "##". */
    private fun pieces(word: String): List<Int> {
        if (word.length > 100) return listOf(unknown)
        val found = mutableListOf<Int>()
        var from = 0
        while (from < word.length) {
            val prefix = if (from == 0) "" else "##"
            val to = (word.length downTo from + 1).firstOrNull { prefix + word.substring(from, it) in ids }
                ?: return listOf(unknown)
            found += ids.getValue(prefix + word.substring(from, to))
            from = to
        }
        return found
    }

    companion object {
        private const val MAX_TOKENS = 64
        private val PUNCTUATION = setOf(
            Character.CONNECTOR_PUNCTUATION, Character.DASH_PUNCTUATION, Character.START_PUNCTUATION,
            Character.END_PUNCTUATION, Character.INITIAL_QUOTE_PUNCTUATION, Character.FINAL_QUOTE_PUNCTUATION,
            Character.OTHER_PUNCTUATION,
        )
    }
}
