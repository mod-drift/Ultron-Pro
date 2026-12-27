package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.model.takeWhole

/**
 * How to write when a message is quoted in a user's sentence: the very first line indicates who quoted it (fixed English, the model understands at a glance; The talk page recognizes this line),
 * Next, each line starting with ">" is the content of the introduction, and after a blank line, the user's current statement is shown. For example
 * ```
 * > [Quoting your earlier reply]
 * > Light rain tomorrow morning......
 *
 * Do you need to bring an umbrella?
 * ```
 * This sentence is stored as is in the dialogue and handed over to the task (both new tasks and interjections). This is exactly what the model sees; The conversation page then draws the quoted content as a small light patch above the bubble.
 * The passage that leads to: language prompts and language checks for answers do not count; Memory and skill citations only count when quoting words the user has said themselves (see [UserWords]). In the old dialogue, this line is not present; it displays as is.
 */
object QuoteMessage {
    /** Whose words are being quoted: ULTRON-PRO's answer, or what users themselves have said. */
    enum class From(val header: String) {
        UltronPro("> [Quoting your earlier reply]"),
        You("> [Quoting my earlier message]"),
    }

    /** The quoted content can be assigned to the model at most this many words; if there are too much, it should be truncated and appended with "..." at the end. */
    const val MAX_CHARS = 1000

    /** In the multi-segment numbering format, "> 1. The serial number line of the original text; Prefix of the comment line. */
    private val ITEM = Regex("(\\d+)\\. (.*)")
    private const val NOTE_MARK = "\u6279\u6ce8\uff1a"

    data class Quote(val from: From, val text: String)

    /** A broken sentence: [quote] is the quoted line (not quoted as null), [words] is what the user said this time (without quotation, the original sentence). */
    data class Parsed(val quote: Quote?, val words: String)

    /** A selected quote in the same reply: [text] is the original quote, [note] is the user's comment on this paragraph (if not, it's an empty thread). */
    data class AnnotatedQuote(val text: String, val note: String = "")

    /** Multiple quotes selected in the same reply (or possibly only one paragraph). */
    data class Quotes(val from: From, val items: List<AnnotatedQuote>)

    /** A broken sentence: [quotes] is a multi-paragraph quote (not quoted as null), [words] is what the user said this time. */
    data class ParsedQuotes(val quotes: Quotes?, val words: String)

    /** Quoted content: Remove the leading and trailing spaces, truncate beyond [max], and add "...". */
    fun clip(text: String, max: Int = MAX_CHARS): String {
        val t = text.trim()
        return if (t.length <= max) t else t.takeWhole(max).trimEnd() + "…"
    }

    /**
     * Quotes come first, words follow; If the content is empty without quotation or quotation, it is considered the original statement. The content of the citation is segmented as [max] (when the user cits an item in the input box, it is [MAX_CHARS];
     * The front desk does not intercept when handing over the complete results of one task to another).
     */
    fun compose(quote: Quote?, words: String, max: Int = MAX_CHARS): String {
        val body = quote?.let { clip(it.text, max) }?.takeIf { it.isNotEmpty() } ?: return words
        val block = (listOf(quote.from.header) + body.lines().map { if (it.isBlank()) ">" else "> $it" }).joinToString("\n")
        return if (words.isEmpty()) block else "$block\n\n$words"
    }

    /**
     * Multiple citations first, words after: when there is only one paragraph without annotations, the old single-entry format is used (consistent with the old byte-byte version of [compose]);
     * Otherwise, write it as a numbered block—each paragraph is a line of "> serial number. Original text," multi-line quotations are indented by 4 spaces for continuation and comments, with the comment line beginning with "Comment:".
     * Citations are truncated by [max]]: only the remaining quota from the previous segment is given to the next segment.
     */
    fun compose(quotes: Quotes, words: String, max: Int = MAX_CHARS): String {
        val single = quotes.items.singleOrNull()
        if (single != null && single.note.isBlank()) {
            return compose(Quote(quotes.from, single.text), words, max)
        }
        var remaining = max
        val kept = mutableListOf<AnnotatedQuote>()
        for (item in quotes.items) {
            val t = item.text.trim()
            if (t.isEmpty()) continue
            if (remaining <= 0) break
            kept += AnnotatedQuote(clip(item.text, remaining), item.note.trim())
            remaining -= t.length
        }
        if (kept.isEmpty()) return words
        val block = buildString {
            append(quotes.from.header)
            var i = 0
            for (item in kept) {
                i++
                val lines = item.text.lines()
                append('\n').append("> ").append(i).append(". ").append(lines.first())
                for (l in lines.drop(1)) {
                    append('\n').append(if (l.isBlank()) ">" else ">    $l")
                }
                if (item.note.isNotBlank()) {
                    append('\n').append(">    ").append(NOTE_MARK).append(item.note)
                }
            }
        }
        return if (words.isEmpty()) block else "$block\n\n$words"
    }

    fun parse(text: String): Parsed {
        val lines = text.lines()
        val from = From.entries.firstOrNull { it.header == lines.firstOrNull()?.trim() } ?: return Parsed(null, text)
        var i = 1
        val quoted = mutableListOf<String>()
        while (i < lines.size && lines[i].startsWith(">")) {
            quoted += lines[i].removePrefix(">").removePrefix(" ")
            i++
        }
        return Parsed(Quote(from, quoted.joinToString("\n").trim()), lines.drop(i).joinToString("\n").trim())
    }

    /** In short: compatible with the old single-line format and multi-segment numbering formats. */
    fun parseQuotes(text: String): ParsedQuotes {
        val lines = text.lines()
        val from = From.entries.firstOrNull { it.header == lines.firstOrNull()?.trim() }
            ?: return ParsedQuotes(null, text)
        val body = lines.drop(1)
        val itemLines = body.count { it.startsWith("> ") && ITEM.matches(it.substring(2)) }
        val hasNote = body.any {
            it.startsWith("> ") && it.substring(2).trimStart(' ').startsWith(NOTE_MARK)
        }
        // A line with only one line without comments may be because the first line in the old single-entry format happens to be marked with "1." Beginning; Read it in the old format, without missing the serial number.
        // Tradeoff: If the old single-entry citation itself is a numbered list (≥ 2 "N." lines), the same as the new multi-paragraph numbering format, byte by byte, it can only be read as a multi-paragraph number—the serial number is retained as the entry number and list text; Similarly, lines starting with "Comment:" in the citation itself are also treated as comment lines. The format itself has no means of disambiguation.
        if (itemLines < 2 && !hasNote) {
            val p = parse(text)
            return ParsedQuotes(p.quote?.let { Quotes(it.from, listOf(AnnotatedQuote(it.text))) }, p.words)
        }
        val items = mutableListOf<AnnotatedQuote>()
        var textLines = mutableListOf<String>()
        var note = ""
        var started = false
        var wordsFrom = -1
        for ((idx, line) in body.withIndex()) {
            when {
                line == ">" -> if (started) textLines += ""
                line.startsWith("> ") -> {
                    val rest = line.substring(2)
                    when {
                        ITEM.matches(rest) -> {
                            if (started) items += AnnotatedQuote(textLines.joinToString("\n").trim(), note)
                            textLines = mutableListOf(ITEM.matchEntire(rest)!!.groupValues[2])
                            note = ""
                            started = true
                        }
                        rest.startsWith(" ") -> {
                            val content = rest.trimStart(' ')
                            if (content.startsWith(NOTE_MARK)) note = content.removePrefix(NOTE_MARK)
                            else if (started) textLines += content
                        }
                        else -> {
                            wordsFrom = idx
                            break
                        }
                    }
                }
                else -> {
                    wordsFrom = idx
                    break
                }
            }
        }
        if (started) items += AnnotatedQuote(textLines.joinToString("\n").trim(), note)
        val words = if (wordsFrom >= 0) body.drop(wordsFrom).joinToString("\n").trim() else ""
        return ParsedQuotes(if (items.isEmpty()) null else Quotes(from, items), words)
    }

    /** Remove the quoted words; Returns unreferenced as is. */
    fun words(text: String): String = parse(text).words
}
