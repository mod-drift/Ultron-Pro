package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.model.takeWhole

/**
 * The user quotes the first message: who is quoted in the front line of the line (fixed English, the model can read it; dialogue page recognizes the line) and the first line of the line is used to read the line
 * And then each line starts with a quote, and the empty line is followed by the user's words this time
 * ```
 * > [Quoting your earlier reply]
 * > There will be light rain tomorrow morning...
 *
 * Do you need to bring an umbrella?
 * ```
 * This sentence is saved as it is in the dialogue and handed over to the task (new tasks and interruptions are the same). This is what the model sees; accordingly, the dialogue page draws the quoted content as a small piece of light color above the bubble.
 * The quoted paragraph: Language prompts and language checks of answers are not counted; quotations of memory and skills are only counted when they quote what the user himself said (see [UserWords]). The words in the old conversation do not have this line and are displayed as they are.
 */
object QuoteMessage {
    /** Whose words are quoted: ULTRON-PRO’s answer is still the user’s own words. */
    enum class From(val header: String) {
        UltronPro("> [Quoting your earlier reply]"),
        You("> [Quoting my earlier message]"),
    }

    /** The most important quotes are given to the model, with more than one cut, and the words "..." added at the end. */
    const val MAX_CHARS = 1000

    /** Serial line ">1. Original" in multi-number format; prefix to the note line. */
    private val ITEM = Regex("(\\d+)\\. (.*)")
    private const val NOTE_MARK = "Notes:"

    data class Quote(val from: From, val text: String)

    /** Split sentence: [quote] is the quoted one (null if not quoted), [words] is what the user said this time (the original words if not quoted). */
    data class Parsed(val quote: Quote?, val words: String)

    /** A selected quotation in the same reply: [text] is the original text of the quotation, [note] is the comment written by the user for this paragraph (if not, it is an empty string). */
    data class AnnotatedQuote(val text: String, val note: String = "")

    /** Multiple quotations selected in the same reply (maybe only one). */
    data class Quotes(val from: From, val items: List<AnnotatedQuote>)

    /** Split sentence: [quotes] is a multi-paragraph quotation (no citation is null), [words] is what the user said this time. */
    data class ParsedQuotes(val quotes: Quotes?, val words: String)

    /** Quoted: remove the initial blanks and overtook [max] and add "..." */
    fun clip(text: String, max: Int = MAX_CHARS): String {
        val t = text.trim()
        return if (t.length <= max) t else t.takeWhole(max).trimEnd() + "…"
    }

    /**
     * Quotes come first, words come after; when there are no quotes or the quoted content is empty, it is the original words. The quoted content is cut off by [max] (the user quotes in the input box is [MAX_CHARS];
     * The front desk does not cut off when handing over the complete results of one task to another).
     */
    fun compose(quote: Quote?, words: String, max: Int = MAX_CHARS): String {
        val body = quote?.let { clip(it.text, max) }?.takeIf { it.isNotEmpty() } ?: return words
        val block = (listOf(quote.from.header) + body.lines().map { if (it.isBlank()) ">" else "> $it" }).joinToString("\n")
        return if (words.isEmpty()) block else "$block\n\n$words"
    }

    /**
     * Multiple quotations come first, words come last: when there is only one paragraph and no comments, the old single format is used (consistent with the old version of [compose] byte by byte);
     * Otherwise, it is written as a numbered block - each line "> serial number. Original text" with multiple lines of quotations and indentation in 4 cells, and the comment line starts with "Note: " .
     * Citation is cumulatively truncated by [max]: the remaining quota from the previous paragraph will be given to the next paragraph.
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

    /** A word to break it down: Compatible with the old single bar format and multi-segment numbering format. */
    fun parseQuotes(text: String): ParsedQuotes {
        val lines = text.lines()
        val from = From.entries.firstOrNull { it.header == lines.firstOrNull()?.trim() }
            ?: return ParsedQuotes(null, text)
        val body = lines.drop(1)
        val itemLines = body.count { it.startsWith("> ") && ITEM.matches(it.substring(2)) }
        val hasNote = body.any {
            it.startsWith("> ") && it.substring(2).trimStart(' ').startsWith(NOTE_MARK)
        }
        // Only one line, without comment, may be the first line in the old single format, starting with "1. " ; read in the old format without losing the serial number.
        // The old single-line quote is used as an aid line if it is itself a numbered list (T2 lines "N."), and is in the same bytes as the new multi-paragraph number format, which can only be read in multiple paragraphs - serial numbers are kept as entries, list text; similarly, the line starting with the quote "Note: " is used as an aid line. The format itself is a non-misterial mode.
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

    /** After removing the reference; return without reference as it is. */
    fun words(text: String): String = parse(text).words
}
