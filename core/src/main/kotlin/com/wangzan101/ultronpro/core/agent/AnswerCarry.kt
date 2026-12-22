package com.wangzan101.ultronpro.core.agent

/**
 * The text interface written with the tool call only displays the progress description of one step and replaces it with the next step. Models sometimes write entire responses (tables, lists) here,
 * The last sentence says, "The table above contains...": the text is missing from the user, the answers check and the answers obtained in the channel.
 * If the text written with the call is a structured text ([isBody]: at least two table rows or list items), write it down first;
 * When submitting the final answer, there is no ([merge]) in the content of the answer. It should be submitted before the answer.
 * Only the structure does not recognize the number of lines, length: it is common to write a statement of progress for two or three rows ( "Open settings. Check results now " ), which is not part of the answer.
 */
internal object AnswerCarry {
    /** The body text must have at least this many table rows or list items. */
    private const val MIN_ROWS = 2
    /** Markdown table rows, or unordered/ordered list items. */
    private val ROW = Regex("^\\s*(\\|.*\\||[-*•]\\s+\\S|\\d+(\\.\\s+|[、)]\\s*)\\S)")
    /** When judging whether there is that text in the answer, a line must have at least this many words (too short lines can be found everywhere). */
    private const val MIN_LINE = 6
    private val NON_TEXT = Regex("[^\\p{L}\\p{N}]+")

    fun isBody(text: String?): Boolean = text.orEmpty().lines().count { ROW.containsMatchIn(it) } >= MIN_ROWS

    /** [carried] is the latest text written with the call; more than half of its content lines are already in the answer. Hand over [answer] as it is. */
    fun merge(carried: String?, answer: String): String {
        val body = carried?.trim()?.takeIf { isBody(it) } ?: return answer
        val lines = body.lines().map { it.replace(NON_TEXT, "") }.filter { it.length >= MIN_LINE }
        val plain = answer.replace(NON_TEXT, "")
        if (lines.isEmpty() || lines.count { it in plain } * 2 >= lines.size) return answer
        return body + "\n\n" + answer.trim()
    }
}
