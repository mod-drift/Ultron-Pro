package com.wangzan101.ultronpro.core.frontdesk

/** Coordinate Forms: Common [x,y], (x,y) and their full-width variants in interface trees/click positions; bounds are two adjacent pairs, peeled one by one. */
private val COORDINATE_PATTERN = Regex("""[\[\(\uff08\u3010]\s*\d+\s*[,\uff0c\u3001]\s*\d+\s*[\]\)\uff09\u3011]""")

private val WHITESPACE_RUN = Regex("""\s+""")

/**
 * Strip away the coordinates (for the machine to see, but have no meaning for people), and gather the blank spaces into a single line. The app name, contact, and title in quotation marks are the important content, so keep them as they are.
 */
fun stripDetails(text: String): String =
    WHITESPACE_RUN.replace(COORDINATE_PATTERN.replace(text, ""), " ").trim()

/** A line of progress notes becomes a line in the front desk: the exact words of the task, removing only coordinates and closing them into a single line, without truncating the word count; Contains null when not a character. */
fun deskLine(narration: String?): String? =
    narration?.let(::stripDetails)?.ifBlank { null }
