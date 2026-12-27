package com.wangzan101.ultronpro.core.learn.skills

import com.wangzan101.ultronpro.core.learn.memory.NumberText
import com.wangzan101.ultronpro.core.miniapp.PageValues

/**
 * When securing skills, remove the specific values for this time: the content in quotation marks in the target and answer, a string of numbers with two or more digits, and the amount;
 * During drafting, the original text on the screen and the text entered this time are also considered specific values. Chinese personal names are not used for recognition—relying on quotation marks to review the user.
 * All characters should first be unified in their writing style (NFKC; Chinese numerals, separated digits combined into a string of Arabic numerals), comparison and substitution are made using the same standard.
 */
object SkillRedactor {
    const val PLACEHOLDER = "<parameter>"

    private val QUOTED = listOf("「", "」", "『", "』", "“", "”", "\"", "\"", "‘", "’", "《", "》")
        .chunked(2).map { (open, close) -> Regex(Regex.escape(open) + "([^" + Regex.escape(close) + "\\n]+)" + Regex.escape(close)) }
    private val AMOUNT = Regex("[\u00a5$]\\s*\\d+(?:\\.\\d+)?|\\d+(?:\\.\\d+)?\\s*(?:\u5143|\u5757\u94b1|\u5757|\u4e07\u5143|\u4e07|\u7f8e\u5143)")
    private val DIGITS = Regex("\\d{2,}")
    private val ONLY_DIGITS = Regex("\\d+")
    private val PIECE_SPLIT = Regex("[\\s,.:;!?\u3001\u3002\u00b7]+")
    /** The lines at the head of the draft are identifiers, without sweeping numbers (run number, package name); Only exempt within the head. */
    private val KEEP_LINES = Regex("^(?:name|apps|packages|domains|learned_from|source):")

    /**
     * Key for comparison: Press the original word (remove the tags from the app page values, see [PageValues]), only the value in quotes and the copy copied by the model will recognize the same one.
     * Only used for key calculations; [redact], [[[scrubNumbers] The returned text (drafting requests must be submitted to the model) retain the markup, and the page value exit is still wrapped as data.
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
     * The entire paragraph (the original text cited on the screen, the input text) along with the numbers, amounts, and paragraphs cut by spaces and punctuation are counted as concrete values
     * (If a person's name appears alone in 'Wang Xiaoming: See you tomorrow,' it should also be replaced.)
     */
    fun textLiterals(texts: List<String>): Set<String> =
        keep(texts.map(::norm).flatMap { t -> listOf(t.trim()) + numbers(t) + t.split(PIECE_SPLIT) })

    /**
     * Replace the long ones first to prevent the short value from splitting the long value; Pure numbers only replace the entire segment ('12' does not change '12306').
     * Find by original word, replace in the tagged word ([PageValues.replace]): placeholders are ULTRON-PRO's own words; other page values are still labeled.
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
     * Scan the entire draft again: replace all remaining amounts and strings of numbers of two or more characters (tracking numbers, phone numbers, and prices are mostly the values for this time);
     * [keepDigits] is the number that comes with the app's name (the name of the built-in skill or the alias), which is retained.
     */
    fun scrubNumbers(md: String, keepDigits: Set<String>): String {
        // Recognize the original characters and find the numbers, then replace them within the marked characters (see [redact])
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

    // Replacing a single character's value will disrupt the text ("Ma" or "Number"); Pure numbers are not subject to this restriction
    private fun keep(values: Iterable<String>) =
        values.map { it.trim() }.filter { it.isNotEmpty() && (it.length >= 2 || ONLY_DIGITS.matches(it)) }.toSet()
}
