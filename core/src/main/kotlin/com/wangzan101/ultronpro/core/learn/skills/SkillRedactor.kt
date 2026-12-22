package com.wangzan101.ultronpro.core.learn.skills

import com.wangzan101.ultronpro.core.learn.memory.NumberText
import com.wangzan101.ultronpro.core.miniapp.PageValues

/**
 * Remove the specific value of this time when precipitating skills: the content in quotation marks in the target and answer, a numerical string of more than 2 digits, and the amount;
 * When drafting, the original screen text quoted by the verification and the text entered this time are also regarded as specific values. Chinese names are not recognized—relying on quotation marks to identify users.
 * All text should be written in the same way (NFKC; Chinese numerals and separated numerals are combined into a string of Arabic numerals), and comparison and replacement should be based on the same caliber.
 */
object SkillRedactor {
    const val PLACEHOLDER = "<Parameters>"

    private val QUOTED = listOf("「", "」", "『", "』", "“", "”", "\"", "\"", "‘", "’", "《", "》")
        .chunked(2).map { (open, close) -> Regex(Regex.escape(open) + "([^" + Regex.escape(close) + "\\n]+)" + Regex.escape(close)) }
    private val AMOUNT = Regex("[¥$]\\s*\\d+(?:\\.\\d+)?|\\d+(?:\\.\\d+)?\\s*(?:Dollar|Dollars|Blocks|Ten thousand dollars.|Thousand|United States dollars)")
    private val DIGITS = Regex("\\d{2,}")
    private val ONLY_DIGITS = Regex("\\d+")
    private val PIECE_SPLIT = Regex("[\\s,.:;!?、。·]+")
    /** These lines in the draft header are identifiers, numbers (run number, package name) are not scanned; only exempt within the header. */
    private val KEEP_LINES = Regex("^(?:name|apps|packages|domains|learned_from|source):")

    /**
     * Key used for comparison: press the original word (remove the mark of the page value of the small application, see [PageValues]), the value in the quotation marks and the copy copied by the model will be recognized as the same.
     * Only used for key calculation; [redact], [scrubNumbers] returned words (the drafting request must be handed over to the model) are retained as tags, and the page value export is still packaged as data.
     */
    fun norm(s: String): String = PageValues.plain(NumberText.collapse(s))

    fun literals(goal: String, criteria: List<String>): Set<String> {
        val out = LinkedHashSet<String>()
        fun quoted(t: String) = QUOTED.forEach { re -> re.findAll(t).forEach { out += it.groupValues[1].trim() } }
        val g = norm(goal)
        quoted(g)
        out += numbers(g)
        criteria.map(::norm).forEach(::quoted)
        return keep(out)
    }

    /**
     * The entire text (check the original screen text quoted and the entered text) together with the numbers, amounts, and paragraphs cut by blanks and punctuation are counted as specific values
     * The name of the person in the "King Xiaoming: See you tomorrow" is changed.
     */
    fun textLiterals(texts: List<String>): Set<String> =
        keep(texts.map(::norm).flatMap { t -> listOf(t.trim()) + numbers(t) + t.split(PIECE_SPLIT) })

    /**
     * Long first, so that the short value does not break the long value; the pure number changes only the whole number ( "12" does not move "12306").
     * Click on the original text to change it to the marked ([PageValues.replace]): The placeholder is the ULTRON-PRO's own word, and the other page values are shown.
     */
    fun redact(md: String, literals: Set<String>): String {
        var out = NumberText.collapse(md)
        for (lit in keep(literals.map(::norm)).sortedByDescending { it.length }) {
            val re = if (ONLY_DIGITS.matches(lit)) Regex("(?<!\\d)" + lit + "(?!\\d)") else Regex(Regex.escape(lit))
            out = PageValues.replace(out, re, ours = true) { PLACEHOLDER }
        }
        return out
    }

    /**
     * Scan the full text of the draft again: replace all remaining amounts and numeric strings with more than 2 digits (the order number, phone number, and price are mostly the values ​​this time);
     * [keepDigits] is the number that comes with the App name (appears in the name and alias of the built-in skill), which is reserved.
     */
    fun scrubNumbers(md: String, keepDigits: Set<String>): String {
        // Recognize, find numbers, change in marked words (see [redact])
        val lines = NumberText.collapse(md).lines()
        val words = lines.map(PageValues::plain)
        val frontEnd = if (words.firstOrNull()?.trimEnd() == "---") (1 until words.size).firstOrNull { words[it].trimEnd() == "---" } ?: -1 else -1
        return lines.mapIndexed { i, line ->
            if (i in 1 until frontEnd && KEEP_LINES.containsMatchIn(words[i])) line
            else PageValues.replace(PageValues.replace(line, AMOUNT, ours = true) { m -> if (m.value.filter(Char::isDigit) in keepDigits) m.value else PLACEHOLDER }, DIGITS, ours = true) { m ->
                if (m.value in keepDigits) m.value else PLACEHOLDER
            }
        }.joinToString("\n")
    }

    private fun numbers(t: String) = AMOUNT.findAll(t).map { it.value.trim() } + DIGITS.findAll(t).map { it.value }

    // The change of the value of a word will mess up the text (Mom); the number is not limited
    private fun keep(values: Iterable<String>) =
        values.map { it.trim() }.filter { it.isNotEmpty() && (it.length >= 2 || ONLY_DIGITS.matches(it)) }.toSet()
}
