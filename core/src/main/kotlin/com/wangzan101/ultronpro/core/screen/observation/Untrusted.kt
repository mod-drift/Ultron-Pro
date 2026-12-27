package com.wangzan101.ultronpro.core.screen.observation

import com.wangzan101.ultronpro.core.model.takeWhole

/**
 * Untrustworthy content (webpage body and script results, web responses, answers from other AI, words from channels) is a fixed tag set when handed over to the model.
 * Only apply the observation and writing tool results once in the capability section; afterwards, crop and compression will no longer be applied; The meaning of the mark is stated once in the system prompt.
 * The end mark in the main text was evaporate, so the main text couldn't close this layer in advance. The ledger records the original text without any markings.
 */
object Untrusted {
    const val OPEN = "<untrusted>"
    const val CLOSE = "</untrusted>"
    const val OVERHEAD = 2 + OPEN.length + CLOSE.length

    /** Put on the mark; Returns empty as is. */
    fun wrap(text: String): String = if (text.isEmpty()) text else "$OPEN\n" + text.replace(CLOSE, "<\\/untrusted>") + "\n$CLOSE"

    /** Apply attribution tags `<untrusted source="…">` (such as query results from small apps); Returns empty as is. */
    fun wrap(text: String, source: String): String =
        if (text.isEmpty()) text else "<untrusted source=\"${source.replace("\"", "&quot;")}\">\n" + text.replace(CLOSE, "<\\/untrusted>") + "\n$CLOSE"

    /** The entire field after the package must still meet the length limit declared by the tool; When the tangent point falls in the middle of the emoji, it moves back one space. */
    fun wrapWithin(text: String, maxChars: Int): String {
        require(maxChars >= OVERHEAD)
        val escaped = text.replace(CLOSE, "<\\/untrusted>")
        return if (escaped.isEmpty()) escaped else "$OPEN\n${escaped.takeWhole(maxChars - OVERHEAD)}\n$CLOSE"
    }
}
