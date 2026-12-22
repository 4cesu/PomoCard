package com.pomocard.study

import java.text.Normalizer

private val ACCENTS = Regex("[\\u0300-\\u036F]")
private val GAPS = Regex("[\\s\\u2010-\\u2015-]+")
private val ARTICLE = Regex("^(the|an|a) ")
private const val EDGES = " .,;:!?\"'()[]\u201C\u201D\u2018\u2019"

/**
 * Whether a typed answer matches the card. Capitals, accents, spacing, outer punctuation and a leading
 * "the" don't matter. Spelling does: one letter can be the whole difference, as in ileum and ilium.
 */
fun sameAnswer(typed: String, answer: String) = typed.plain() == answer.plain()

private fun String.plain(): String {
    val text = Normalizer.normalize(this, Normalizer.Form.NFKD).replace(ACCENTS, "").lowercase().trim { it in EDGES }
    // A minus sign in front of a number stays; a hyphen between words is only a gap.
    val sign = if (text.firstOrNull() in setOf('-', '\u2212')) "-" else ""
    return sign + text.replace(GAPS, " ").trim().trimStart('\u2212').replace(ARTICLE, "")
}
