package com.wangzan101.ultronpro.core.agent

import java.lang.Character.UnicodeScript

/**
 * Whether the language of the final answer follows the user: according to the number of writing systems (Unicode characters) to which the letters belong, without looking at the model or vocabulary. Pure function.
 *
 * Texts are classified into the idiom family: Chinese characters and kana are counted together. If there are enough kana (at least accounting for these two kinds [KANA_SHARE]), it is counted as Japanese, otherwise it is counted as Chinese; Hangul is Korean;
 * Latin, Cyrillic, Arabic and other other scripts are in their own family. Numbers, punctuation, white space, and markdown symbols are not letters.
 *
 * Be fair across texts: Chinese and Japanese do not use spaces to segment words. One kanji (kana) is roughly one word, and the number of words is calculated; other texts that use spaces to segment words are based on the number of words.
 * (letters of the same text are counted together as one word), not according to the number of letters, otherwise one English word will be filled with several Chinese characters. Latin and Cyrillic words without lowercase letters
 * (GB, OS, model abbreviation) are mostly units and abbreviations, not counted.
 *
 * Not included in the answer: codes in various quotation marks (""""), brackets (() and ()), counter-quotes, web sites, point-bracket labels.
 * Most of these are copied from the original text or marked-up original text, which should have been retained. In addition, there is only one string of words of the same language family in one line (or one box separated by |,,).
 * And when it does not exceed [NAME_UNITS] units, it is not counted as a name or label (an App name in a list, a cell in a table): answers that only list foreign names will not be judged as having changed the language.
 *
 * The change of language is to be satisfied: the user's sentence is at least [MIN_USER_UNITS] units, answering the remaining text is at least [MIN_ANSWER_UNITS] units, and the user's sentence is not only about [MIN_ANSWER_UNITS] units, but about the text of the article is about to be filled with a new text
 * The language community that answered most was at least [MISMATCH_SHARE] and was not the language community that most users had.
 */
internal object ReplyLanguage {
    const val MIN_USER_UNITS = 3
    const val MIN_ANSWER_UNITS = 20
    const val MISMATCH_SHARE = 0.6
    const val NAME_UNITS = 6
    const val KANA_SHARE = 0.1

    /** Language family; [display] is a statement written to the model. */
    data class Family(val display: String)

    val CHINESE = Family("Chinese")
    val JAPANESE = Family("Japanese")
    val KOREAN = Family("Korean")

    /** Answer [answer] The language and user line. [user] The language community. */
    data class Mismatch(val answer: Family, val user: Family)

    /** The text of the answer is clearly not the language of the user ' s sentence; otherwise (or too few words) is null. */
    fun mismatch(user: String, answer: String): Mismatch? {
        val u = units(user, skipNames = false)
        val a = units(stripQuoted(answer), skipNames = true)
        val uTotal = u.values.sum()
        val aTotal = a.values.sum()
        if (uTotal < MIN_USER_UNITS || aTotal < MIN_ANSWER_UNITS) return null
        val userFamily = u.maxBy { it.value }.key
        val (answerFamily, count) = a.maxBy { it.value }
        if (count < aTotal * MISMATCH_SHARE || answerFamily == userFamily) return null
        return Mismatch(answerFamily, userFamily)
    }

    /** The number of units of each language family in text [text] (see class description); [skipNames] does not count lines or cells with only a string of short words. */
    fun units(text: String, skipNames: Boolean): Map<Family, Int> {
        val cells = text.split(CELL).map { cell -> runsOf(cell).filter { it.units > 0 } }
        val counted = (if (skipNames) cells.filterNot { it.size == 1 && it[0].units <= NAME_UNITS } else cells).flatten()
        val han = counted.filter { it.key == HAN }.sumOf { it.units }
        val kana = counted.filter { it.key == KANA }.sumOf { it.units }
        val cjk = if (kana > 0 && kana >= (han + kana) * KANA_SHARE) JAPANESE else CHINESE
        val out = LinkedHashMap<Family, Int>()
        for (r in counted) {
            val family = when (r.key) {
                HAN, KANA -> cjk
                UnicodeScript.HANGUL.name -> KOREAN
                else -> Family(r.key.lowercase().replaceFirstChar(Char::uppercaseChar) + " script")
            }
            out[family] = (out[family] ?: 0) + r.units
        }
        return out
    }

    /** Remove the content, URL, and tags in quotes, brackets, and backticks in the answer (the brackets can be enclosed, and both inside and outside are removed). */
    fun stripQuoted(text: String): String {
        var s = FENCE.replace(text, " ")
        for (r in listOf(INLINE_CODE, URL, TAG, QUOTES)) s = r.replace(s, " ")
        while (true) {
            val next = PARENS.replace(s, " ")
            if (next == s) return s
            s = next
        }
    }

    /** A string of connected words of the same text: [key] is the text (kanji and kana are recorded separately before merging), [units] is the number of units. */
    private data class Run(val key: String, var units: Int)

    /**
     * Divide a grid into strings: letters of the same text are counted as the same string if they are separated only by spaces, hyphens, apostrophes, and combining symbols (or letters that do not belong to any type of text).
     * One unit for each character of Kanji and Kana; one unit for each word of other characters. Latin and Cyrillic words without lowercase letters are not counted.
     */
    private fun runsOf(cell: String): List<Run> {
        val out = mutableListOf<Run>()
        var current: Run? = null
        val word = StringBuilder()
        fun endWord() {
            val r = current
            if (word.isNotEmpty() && r != null && countsAsWord(word)) r.units++
            word.clear()
        }
        var i = 0
        while (i < cell.length) {
            val cp = cell.codePointAt(i)
            i += Character.charCount(cp)
            val type = Character.getType(cp)
            if (type == Character.NON_SPACING_MARK.toInt() || type == Character.COMBINING_SPACING_MARK.toInt()) continue
            // The letters that don't belong to any type of text
            if (Character.isLetter(cp) && UnicodeScript.of(cp).let { it == UnicodeScript.COMMON || it == UnicodeScript.INHERITED }) continue
            if (Character.isLetter(cp)) {
                val key = keyOf(cp)
                if (current?.key != key) { endWord(); current = Run(key, 0).also { out += it } }
                if (key == HAN || key == KANA) current!!.units++ else word.appendCodePoint(cp)
            } else if (cp == ' '.code || cp == '-'.code || cp == '\''.code || cp == '’'.code) {
                endWord()
            } else {
                endWord()
                current = null
            }
        }
        endWord()
        return out
    }

    private fun countsAsWord(word: CharSequence): Boolean {
        val script = UnicodeScript.of(Character.codePointAt(word, 0))
        if (script != UnicodeScript.LATIN && script != UnicodeScript.CYRILLIC) return true
        return word.codePoints().anyMatch(Character::isLowerCase)
    }

    private fun keyOf(cp: Int): String = when (val s = UnicodeScript.of(cp)) {
        UnicodeScript.HAN -> HAN
        UnicodeScript.HIRAGANA, UnicodeScript.KATAKANA -> KANA
        else -> s.name
    }

    private const val HAN = "HAN"
    private const val KANA = "KANA"

    /** Rows, table cells, and parallel items separated by commas are each one cell. */
    private val CELL = Regex("[\\n|、]")
    private val FENCE = Regex("```[\\s\\S]*?```")
    private val INLINE_CODE = Regex("`[^`\\n]*`")
    private val URL = Regex("(?i)\\b(?:https?://|www\\.)\\S+")
    private val TAG = Regex("<[^<>\\n]*>")
    private val QUOTES = Regex("「[^」\\n]*」|『[^』\\n]*』|“[^”\\n]*”|\"[^\"\\n]*\"|《[^》\\n]*》")
    /** Only match the innermost pair of brackets, and remove them repeatedly until there are no more; half-width and full-width brackets can be mixed. */
    private val PARENS = Regex("[(（][^()（）\\n]*[)）]")
}
