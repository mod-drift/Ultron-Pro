package com.wangzan101.ultronpro.core.agent

/**
 * Reply to the tool call that slipped out in the main text: Some inference services occasionally fail to parse the model's tool calls, and the calls are returned as text.
 * Such a reply is not an answer and should not be given to the user.
 *
 * Only common tool call tags are accepted, and the tag must be followed by a certain ULTRON-PRO tool name (full word): the answer says these formats themselves do not count.
 * Only judge, not parse, or execute calls in the text.
 */
internal object LeakedToolCall {
    /** Commonly used tags when calling the model write tool. */
    private val MARKERS = listOf(
        "<tool_call>", "<function=",
        "<|python_tag|>",
        "[TOOL_CALLS]",
        "<｜tool▁calls▁begin｜>", "<｜tool▁call▁begin｜>",
        "<|tool_calls_section_begin|>", "<|tool_call_begin|>",
    )

    /**
     * [text] omits the tool name when calling a tool in [toolNames]; Not null.
     * Just look at the tool name that appears after the first call tag, and take the one at the front: words like wait or find that share the tool's name before the tag don't count.
     */
    fun find(text: String, toolNames: Collection<String>): String? {
        val start = MARKERS.mapNotNull { m -> text.indexOf(m).takeIf { it >= 0 } }.minOrNull() ?: return null
        return toolNames.filter { it.isNotEmpty() }
            .mapNotNull { name -> wholeWord(name).find(text, start)?.let { name to it.range.first } }
            .minByOrNull { it.second }?.first
    }

    private fun wholeWord(name: String) = Regex("(?<![A-Za-z0-9_])" + Regex.escape(name) + "(?![A-Za-z0-9_])")
}
