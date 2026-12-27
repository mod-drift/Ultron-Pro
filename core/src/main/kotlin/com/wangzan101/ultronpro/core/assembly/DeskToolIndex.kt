package com.wangzan101.ultronpro.core.assembly

import com.wangzan101.ultronpro.core.model.takeWhole
import com.wangzan101.ultronpro.core.prompt.Prompts
import com.wangzan101.ultronpro.core.tool.AgentTool

/**
 * Task tool index visible at the front end: tools usable for a task, grouped by ability (same order as [allTools]).
 * Directly generated from the tool statement, with add, delete, rename, and change explanations automatically followed, no need to copy a separate copy.
 *
 * The index is located on the assembly floor: the front desk side (core/frontdesk). By convention, capability is not recognized, but here several capabilities are recognized simultaneously.
 * The front-end prompt [com.wangzan101.ultronpro.core.frontdesk.DeskPrompt.user] is passed in by the caller.
 *
 * For a certain task, the tool in hand is calculated at the start according to its own [com.wangzan101.ultronpro.core.tool.ToolDispatcher.definitions] value,
 * The front end does not have a specific task; it uses the full set of declarations [allTools] (which is the source of definitions): this is "what can be done",
 * The specific number of items you get for a given task is determined by your own settings.
 *
 * Each group only provides a brief description of the entry tool (calling it brings out the entire group), and only lists the rest by name: all instructions cost three to four thousand tokens,
 * Every front-end request comes with an unfair token (see #1092 for one or two thousand tokens). The short description of the entrance is taken 'prompts/entries/<Tool name>.md'
 * The first sentence is the same as the one you see when the backend task is in the group.
 *
 * The same toolsheet always generates the same word: the system prompt prefix is stable, and prompt cache is unaffected.
 */
object DeskToolIndex {
    /** This section is knowledge, not a tool that the front desk can adjust; The title reiterates this point. */
    private const val HEADING = "Work tools (what a task you dispatch can use; you cannot call them yourself):"

    /** A one-sentence explanation is at most this long; The short entry notes are all very short; here to avoid writing longer later. */
    private const val MAX_LINE_CHARS = 300

    /**
     * The descriptions of each ability in the index. When adding new abilities, the test will point out which ones are missing; If missed, the capability ID will be returned, and there will be no heading.
     * The capability ID is shown in the constants of each capability (mobile, web, sandbox, ......), while the core tools themselves do not have capability IDs (null).
     */
    private val LABELS: Map<String?, String> = mapOf(
        null to "General (task basics: questions, memory, knowledge, web search, scheduling, ULTRON-PRO itself)",
        "phone" to "Phone (apps on the phone's virtual display)",
        "web" to "Web (ULTRON-PRO's built-in browser)",
        "sandbox" to "Linux sandbox (shell, files, scripts)",
        "audio" to "Audio (speech and sound files)",
        "transcribe" to "Transcription",
        "image" to "Images",
        "video" to "Video",
        "miniapp" to "Mini apps",
        "root" to "Root commands (rooted phones only)",
        "calls" to "Phone calls",
        "phonedata" to "Phone data (SMS, contacts, calendar, health, files)",
        "device_files" to "Device folders (folders the user granted)",
        "channel_owner" to "Owner chat push: WeChat / Telegram / Discord / Slack (only when the task is asked to send to the user)",
    )

    /** Whole paragraph index; Generated the first time it is used, and then byte by byte is the same. It is for other modules, so it is public. */
    val text: String by lazy { render(allTools()) }

    /** Calculate according to [tools] (test with other tools); Groups are grouped according to the order in which abilities first appear. */
    internal fun render(tools: List<AgentTool>): String {
        val groups = LinkedHashMap<String?, MutableList<AgentTool>>()
        tools.forEach { groups.getOrPut(it.capability) { mutableListOf() } += it }
        return buildString {
            append(HEADING)
            groups.forEach { (capability, members) ->
                append("\n\n").append(label(capability)).append(':')
                members.forEach { tool ->
                    append("\n- ").append(tool.name)
                    entryLine(tool)?.let { append(" — ").append(it) }
                }
            }
        }
    }

    /** Testing and verifying each ability has a clear statement. */
    internal fun label(capability: String?): String = LABELS[capability] ?: capability ?: "Other"

    internal fun knownCapabilities(): Set<String?> = LABELS.keys

    /** Entry tools with its brief instructions; Other tools are listed only by name. */
    private fun entryLine(tool: AgentTool): String? =
        if (tool.entry == null) null else firstSentence(Prompts.entry(tool.name))

    /** The first sentence: If there is no period or similar ending, the entire paragraph (still not exceeding [MAX_LINE_CHARS]). */
    private fun firstSentence(text: String): String {
        val sentence = SENTENCE.find(text)?.groupValues?.get(1) ?: text
        val line = sentence.replace(WHITESPACE, " ").trim()
        if (line.length <= MAX_LINE_CHARS) return line
        val cut = line.takeWhole(MAX_LINE_CHARS)
        return cut.substringBeforeLast(' ', cut).trimEnd() + "…"
    }

    /** Periods, question marks, and exclamation marks are followed by blank spaces or endings; Points in decimals and paths do not count. */
    private val SENTENCE = Regex("""^(.+?[.!?])(?:\s|$)""", RegexOption.DOT_MATCHES_ALL)
    private val WHITESPACE = Regex("""\s+""")
}
