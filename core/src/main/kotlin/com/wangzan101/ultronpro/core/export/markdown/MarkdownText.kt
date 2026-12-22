package com.wangzan101.ultronpro.core.export.markdown

import java.net.URLEncoder

/** Escape when exporting Markdown: ordinary text is treated as plain text, and link destinations are processed separately. */
internal object MarkdownText {
    private val SPECIAL = setOf('\\', '`', '*', '_', '[', ']', '<', '>', '|', '#', '!', '~')

    /** Named entities references (&amp;, &copy;) are decoded by rendering; # in the number references has been converted, without care. */
    private val NAMED_ENTITY = Regex("&[A-Za-z][A-Za-z0-9]*;")

    private fun needsEscape(text: String, i: Int): Boolean =
        text[i] in SPECIAL || (text[i] == '&' && NAMED_ENTITY.matchesAt(text, i))

    /**
     * Plain text such as user original words, titles, and descriptions: escapes will be interpreted by Markdown as structural or HTML characters.
     * Pairs of ~~ will be interpreted as strikethroughs and whole character set escapes. There is also a whole line structure at the beginning of the line:
     * -/+ open list, continuous =/- lift the previous line into a setext title, number +. or) open an ordered list, the first character of the line must be escaped.
     */
    fun plain(text: String): String = buildString(text.length) {
        var lineStart = true
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (ch == '\n' || ch == '\r') {
                append(ch)
                i++
                lineStart = true
                continue
            }
            if (lineStart) {
                lineStart = false
                // CommonMark still opens a list/setext block with up to three
                // leading spaces; four spaces are an indented code block, where
                // escaping the marker would change the literal code text.
                var marker = i
                while (marker < text.length && marker - i < 4 && text[marker] == ' ') marker++
                if (marker - i <= 3) {
                    while (i < marker) { append(' '); i++ }
                    if (i < text.length) {
                        val markerChar = text[i]
                        if (markerChar == '-' || markerChar == '+' || markerChar == '=') {
                            append('\\')
                            append(markerChar)
                            i++
                            continue
                        }
                        if (markerChar in '0'..'9') {
                            var j = i
                            while (j < text.length && text[j] in '0'..'9') j++
                            if (j < text.length && (text[j] == '.' || text[j] == ')')) {
                                append(text, i, j)
                                append('\\')
                                append(text[j])
                                i = j + 1
                                continue
                            }
                        }
                        if (needsEscape(text, i)) append('\\')
                        append(markerChar)
                        i++
                        if (markerChar == '\n' || markerChar == '\r') lineStart = true
                        continue
                    }
                    continue
                }
            }
            if (needsEscape(text, i)) append('\\')
            append(ch)
            i++
        }
    }

    /** Inline code: Use a fence longer than the longest backtick string in the content, and the backtick marks in the content will not end early. */
    fun codeSpan(text: String): String {
        val longest = Regex("`+").findAll(text).maxOfOrNull { it.value.length } ?: 0
        val fence = "`".repeat(maxOf(1, longest + 1))
        return "$fence$text$fence"
    }

    /** Only http/https is allowed; wrapped in angle brackets to prevent brackets/spaces in the address from ending the link early. */
    fun destination(url: String): String? {
        val trimmed = url.trim()
        if (!trimmed.startsWith("http://", ignoreCase = true) && !trimmed.startsWith("https://", ignoreCase = true)) return null
        val safe = trimmed.replace("<", "%3C").replace(">", "%3E").replace("\r", "").replace("\n", "%0A")
        return "<$safe>"
    }

    /** Asset path in the package: The file name is encoded by UTF-8 percent sign, brackets, etc. will not jump out of the link. */
    fun assetPath(fileName: String): String = "assets/" + URLEncoder.encode(fileName, "UTF-8").replace("+", "%20")

    /** Tool output may contain strings of backticks of any length; the fence must be at least one more than the longest string. */
    fun codeFence(text: String): String {
        val longest = Regex("`+").findAll(text).maxOfOrNull { it.value.length } ?: 0
        return "`".repeat(maxOf(3, longest + 1))
    }

    /**
     * The answer text remains in Markdown, but HTML outside the fenced code block is not released as it is:
     * Model output may be guided by web page content, and the exported file may be opened by other renderers.
     * The fence only recognizes 0-3 space indentation (CommonMark); `<` in inline code is not processed to avoid changing the code display.
     */
    fun safeHtml(text: String): String {
        val out = StringBuilder(text.length)
        var fenceChar: Char? = null
        var fenceLength = 0
        for (line in text.lineSequence()) {
            val trimmed = line.dropWhile { it == ' ' }
            val indent = line.length - trimmed.length
            val current = fenceChar
            if (current == null) {
                val open = openingFence(trimmed, indent)
                if (open != null) {
                    fenceChar = open.first
                    fenceLength = open.second
                    out.append(line).append('\n')
                } else {
                    out.append(escapeInlineHtml(line)).append('\n')
                }
            } else if (closesFence(trimmed, indent, current, fenceLength)) {
                fenceChar = null
                fenceLength = 0
                out.append(line).append('\n')
            } else {
                out.append(line).append('\n')
            }
        }
        return out.toString().trimEnd('\n')
    }

    private fun openingFence(trimmed: String, indent: Int): Pair<Char, Int>? {
        if (indent > 3 || trimmed.isEmpty()) return null
        val ch = trimmed[0]
        if (ch != '`' && ch != '~') return null
        var length = 0
        while (length < trimmed.length && trimmed[length] == ch) length++
        if (length < 3) return null
        // The info string in the anti-thrust fence cannot be re-referenced without an inverted sign, otherwise it is not a fence and cannot be used to turn it off.
        if (ch == '`' && '`' in trimmed.substring(length)) return null
        return ch to length
    }

    private fun closesFence(trimmed: String, indent: Int, ch: Char, length: Int): Boolean {
        if (indent > 3) return false
        var n = 0
        while (n < trimmed.length && trimmed[n] == ch) n++
        return n >= length && trimmed.substring(n).isBlank()
    }

    /** `<` in inline code is retained as it is; `<` outside the code is escaped to avoid forming HTML tags. */
    private fun escapeInlineHtml(line: String): String {
        val out = StringBuilder(line.length)
        var i = 0
        while (i < line.length) {
            if (line[i] == '`') {
                var run = 1
                while (i + run < line.length && line[i + run] == '`') run++
                val marker = "`".repeat(run)
                val close = line.indexOf(marker, i + run)
                if (close >= 0) {
                    out.append(line, i, close + run)
                    i = close + run
                    continue
                }
            }
            val ch = line[i]
            if (ch == '<') out.append("&lt;") else out.append(ch)
            i++
        }
        return out.toString()
    }
}
