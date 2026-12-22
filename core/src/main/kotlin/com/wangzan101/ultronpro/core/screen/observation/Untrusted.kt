package com.wangzan101.ultronpro.core.screen.observation

import com.wangzan101.ultronpro.core.model.takeWhole

/**
 * Untrusted content (webpage text and script results, network responses, other AI answers, words in the platform) are fixed tags when they are passed to the model.
 * Only apply it once where you can create this observation and write the tool results. It will not be applied for subsequent cropping and compression. The meaning of the mark will be stated once in the system prompt word.
 * The closing tag in the text is escaped, and the text cannot be closed at this level in advance. What is recorded in the ledger is the original text without markings.
 */
object Untrusted {
    const val OPEN = "<untrusted>"
    const val CLOSE = "</untrusted>"
    const val OVERHEAD = 2 + OPEN.length + CLOSE.length

    /** Set the mark; empty is returned as is. */
    fun wrap(text: String): String = if (text.isEmpty()) text else "$OPEN\n" + text.replace(CLOSE, "<\\/untrusted>") + "\n$CLOSE"

    /** Sets the tags with the source, `<untrusted source="…">` (such as the query results for small applications); empty returns as you are. */
    fun wrap(text: String, source: String): String =
        if (text.isEmpty()) text else "<untrusted source=\"${source.replace("\"", "&quot;")}\">\n" + text.replace(CLOSE, "<\\/untrusted>") + "\n$CLOSE"

    /** The entire field after wrapping must still meet the upper limit of the length declared by the tool; when the cut point falls in the middle of the emoji, one space is returned. */
    fun wrapWithin(text: String, maxChars: Int): String {
        require(maxChars >= OVERHEAD)
        val escaped = text.replace(CLOSE, "<\\/untrusted>")
        return if (escaped.isEmpty()) escaped else "$OPEN\n${escaped.takeWhole(maxChars - OVERHEAD)}\n$CLOSE"
    }
}
