package com.wangzan101.ultronpro.core.agent

/**
 *Reply to the tool calls leaked in the text: Some inference services occasionally fail to parse the tool calls of the model, and the calls are returned as text.
 * Such a reply is not an answer and cannot be handed over to the user.
 *
 * Only common tool call tags are recognized, and a certain tool name (whole word) of ULTRON-PRO must appear after the tag: these formats themselves are not counted in the answer.
 * Only judge, not parse or execute the calls in the text.
 */
internal object LeakedToolCall {
    /** Tags commonly used when calling model writing tools. */
    private val MARKERS = listOf(
        "<tool_call>", "<function=",
        "<|python_tag|>",
        "[TOOL_CALLS]",
        "<｜tool▁calls▁begin｜>", "<｜tool▁call▁begin｜>",
        "<|tool_calls_section_begin|>", "<|tool_call_begin|>",
    )

    /**
     * [text] omits the tool name returned when calling a tool in [toolNames]; it is null if not.
     * Only look at the tool name that appears after the first call mark, and take the first one: words with the same name as the tool such as wait and find in the words before the mark are not counted.
     */
    fun find(text: String, toolNames: Collection<String>): String? {
        val start = MARKERS.mapNotNull { m -> text.indexOf(m).takeIf { it >= 0 } }.minOrNull() ?: return null
        return toolNames.filter { it.isNotEmpty() }
            .mapNotNull { name -> wholeWord(name).find(text, start)?.let { name to it.range.first } }
            .minByOrNull { it.second }?.first
    }

    private fun wholeWord(name: String) = Regex("(?<![A-Za-z0-9_])" + Regex.escape(name) + "(?![A-Za-z0-9_])")
}
