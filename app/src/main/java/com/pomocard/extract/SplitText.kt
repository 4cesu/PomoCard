package com.pomocard.extract

const val PART_LENGTH = 8_000

/** Cuts text into parts of at most [limit] characters, at line breaks where possible, else between sentences or words. */
fun splitText(text: String, limit: Int = PART_LENGTH): List<String> {
    val parts = mutableListOf<String>()
    var rest = text.trim()
    while (rest.length > limit) {
        val window = rest.substring(0, limit)
        val cut = listOf("\n\n", "\n", ". ", " ").firstNotNullOfOrNull { mark ->
            window.lastIndexOf(mark).takeIf { it > limit / 2 }?.plus(mark.length)
        } ?: limit
        parts += rest.substring(0, cut).trim()
        rest = rest.substring(cut).trim()
    }
    return (parts + rest).filter(String::isNotEmpty)
}
