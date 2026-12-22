package com.wangzan101.ultronpro.core.frontdesk

/** Coordinate form: Common [x, y], (x, y) and their full-width variants in the interface tree/click position; bounds are two adjacent pairs, peeled off one by one. */
private val COORDINATE_PATTERN = Regex("""[\[\(（【]\s*\d+\s*[,，、]\s*\d+\s*[\]\)）】]""")

private val WHITESPACE_RUN = Regex("""\s+""")

/**
 * Peel off the coordinates (for machines to see, not interesting to humans), and collapse the blanks into one line. The App name, contact person, and title in quotation marks are the important content, so leave them as they are.
 */
fun stripDetails(text: String): String =
    WHITESPACE_RUN.replace(COORDINATE_PATTERN.replace(text, ""), " ").trim()

/** A sentence of progress description becomes a line in the front desk: the original words written by the task, only the coordinates are removed, and one line is collected, without cutting off the word count; if there are no words, it is null. */
fun deskLine(narration: String?): String? =
    narration?.let(::stripDetails)?.ifBlank { null }
