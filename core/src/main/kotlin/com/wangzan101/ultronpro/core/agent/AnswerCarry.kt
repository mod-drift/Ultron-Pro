package com.wangzan101.ultronpro.core.agent

/**
 * On the interface where the tool calls the writing text, only the progress of one step is displayed; the next step is replaced. Sometimes the model writes the entire answer paragraph (table, checklist) here,
 * The closing sentence only says, "The above table lists it...": Users, answer verification, and answers obtained through channels all lack the main text.
 * A segment written on the call is a structured body text ([isBody]: at least two table rows or list entries), so record it first;
 * When submitting the final answer, the content is not in the answer ([merge]), so it is submitted together before the answer.
 * Only recognizes structure, not line count or length: write two or three lines of progress notes on call ("Settings enabled). Now check the results." ) It's very common, that's not part of the answer.
 */
internal object AnswerCarry {
    /** The body should have at least this many rows, table rows, or list entries. */
    private const val MIN_ROWS = 2
    /** Markdown table rows, or unordered/ordered list entries. */
    private val ROW = Regex("^\\s*(\\|.*\\||[-*\u2022]\\s+\\S|\\d+(\\.\\s+|[\u3001)]\\s*)\\S)")
    /** When judging whether the answer contains that main text, a line should have at least this many characters to compare (lines that are too short are everywhere). */
    private const val MIN_LINE = 6
    private val NON_TEXT = Regex("[^\\p{L}\\p{N}]+")

    fun isBody(text: String?): Boolean = text.orEmpty().lines().count { ROW.containsMatchIn(it) } >= MIN_ROWS

    /** [carried] is the most recent text written on call; If more than half of the content is already in the answer, hand it over as is. [[answer] */
    fun merge(carried: String?, answer: String): String {
        val body = carried?.trim()?.takeIf { isBody(it) } ?: return answer
        val lines = body.lines().map { it.replace(NON_TEXT, "") }.filter { it.length >= MIN_LINE }
        val plain = answer.replace(NON_TEXT, "")
        if (lines.isEmpty() || lines.count { it in plain } * 2 >= lines.size) return answer
        return body + "\n\n" + answer.trim()
    }
}
