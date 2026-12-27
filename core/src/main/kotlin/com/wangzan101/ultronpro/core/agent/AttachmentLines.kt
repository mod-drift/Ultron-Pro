package com.wangzan101.ultronpro.core.agent

/**
 * How to write attachments in user messages: At the end of the message, each attachment is a line "Attachment: /workspace/inbox/<Name>(<Size>)", and these lines are saved in the conversation and assigned to the task.
 * The chat page then draws attachments into photo grids and file cards (AttachmentMessage in the app); Language prompts, language checks and memorization of responses, and skill quotations do not count in these lines (see [UserWords]).
 * The messages in old conversations are written in this way.
 */
object AttachmentLines {
    private const val PREFIX = "Attachments:"

    /** Names can include parentheses ("Report (1).csv"): only the last pair of parentheses in "number + B/KB/MB" is recognized; The path is under /workspace in the sandbox. */
    private val LINE = Regex("^(?:\u9644\u4ef6|Attachments):(/workspace/.+)\\((\\d+(?:\\.\\d+)? (?:B|KB|MB))\\)$")

    /** A broken sentence: [files] is the path of each attachment and the size of the message ("2 KB"), in order of appearance; [words] is outside the attachment line (remove the leading and trailing spaces). */
    data class Parsed(val files: List<Pair<String, String>>, val words: String)

    fun sizeLabel(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        // Rounding to 1024 KB, write it in MB instead
        bytes < 1024 * 1024 - 512 -> "${(bytes + 512) / 1024} KB"
        else -> String.format(java.util.Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0))
    }

    fun composeBytes(text: String, files: List<Pair<String, Long>>): String =
        compose(text, files.map { (path, bytes) -> path to sizeLabel(bytes) })

    fun line(path: String, size: String): String = "$PREFIX$path($size)"

    /** Words come first, each attachment follows with a line; When the speech is empty, only attachment lines are available. */
    fun compose(text: String, files: List<Pair<String, String>>): String =
        (listOf(text).filter { it.isNotEmpty() } + files.map { (p, s) -> line(p, s) }).joinToString("\n")

    fun parse(text: String): Parsed {
        val files = mutableListOf<Pair<String, String>>()
        val rest = mutableListOf<String>()
        for (l in text.lines()) {
            val m = LINE.matchEntire(l.trim())
            if (m != null) files += m.groupValues[1] to m.groupValues[2] else rest += l
        }
        if (files.isEmpty()) return Parsed(emptyList(), text.trim())
        return Parsed(files, rest.joinToString("\n").trim())
    }

    /** If you remove the attachment line; Returns as is without attachment rows. */
    fun words(text: String): String = parse(text).let { if (it.files.isEmpty()) text else it.words }
}
