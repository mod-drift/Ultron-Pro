package com.wangzan101.ultronpro.core.agent

/**
 * What about the attachments to the user's words?:Message ends with each Annex 1 line 'Attack:/workspace/inbox/<Name>(<Size>)」,These lines are in dialogue and given tasks.
 * The dialogue page thus draws the attachments into photo cells and document cards (AttachmentMessage for app); language tips, language checks and memories for answers, and quotations for skills do not count in these lines (see [UserWords]).
 * Messages in old conversations are also written this way.
 */
object AttachmentLines {
    private const val PREFIX = "Annex"

    /** The name can be bracketed ( "Reports (1).csv"): size only the last pair of brackets "numbers + B/KB/MB"; path is under /workspace in the sandbox. */
    private val LINE = Regex("^Annex:(/workspace/.+)\\((\\d+(?:\\.\\d+)? (?:B|KB|MB))\\)$")

    /** The unopened sentence: [files] is the path to each attachment and the size of the message ( "2 KB"), in the order in which it appears; [words] is outside the attachment line (to remove the initial and end blank). */
    data class Parsed(val files: List<Pair<String, String>>, val words: String)

    fun sizeLabel(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        // When rounded, you will reach 1024 KB, press MB
        bytes < 1024 * 1024 - 512 -> "${(bytes + 512) / 1024} KB"
        else -> String.format(java.util.Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0))
    }

    fun composeBytes(text: String, files: List<Pair<String, Long>>): String =
        compose(text, files.map { (path, bytes) -> path to sizeLabel(bytes) })

    fun line(path: String, size: String): String = "$PREFIX$path($size)"

    /** The words come first, and each attachment has a line after it; when the words are empty, there are only attachment lines. */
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

    /** After removing the attachment line; it will be returned without the attachment line. */
    fun words(text: String): String = parse(text).let { if (it.files.isEmpty()) text else it.words }
}
