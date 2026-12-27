package com.wangzan101.ultronpro.core.agent

import java.lang.Character.UnicodeScript

/**
 * Does the final language answer follow the user: based on the number of Unicode characters assigned to each letter, without looking at models or word lists. Pure function.
 *
 * Characters belong to the idiomatic language family: kanji and kana are counted together. If there are enough kana (at least [KANA_SHARE]) it counts as Japanese; otherwise, it counts as Chinese; Hangul is Korean;
 * Latin, Cyrillic, Arabic, and other scripts each belong to their own families. Numbers, punctuation, spaces, and markdown symbols are not counted as letters.
 *
 * Fairness across texts: Chinese and Japanese do not use space segmentation; each kanji (kana) is roughly one word, measured by the number of characters; The rest of the text is segmented by word count by space
 * (Letters of the same character count as one word), not by number of letters; otherwise, a single English word would count as several Chinese characters. Latin and Cyrillic words do not have lowercase letters
 * (GB, OS, model abbreviations) are mostly units and abbreviations, not counted.
 *
 * Parts not counted in the answer: various quotation marks (""『』"《》), parentheses (() and ()), codes in backquotes, URLs, and bracketed labels.
 * These are mostly copied or annotated original texts and should have been preserved. Additionally, a single line (or a cell separated by |, , ) contains only a string of words from the same language family,
 * And if it does not exceed [NAME_UNITS] units, it is treated as a name or tag (such as the App name in the list, a cell in a table), and it does not count: an answer listing only the foreign language name will not be considered a language change.
 *
 * When switching languages, the following conditions must be met: the user's sentence must have at least [MIN_USER_UNITS] units, and the remaining body text of the response must have at least [[MIN_ANSWER_UNITS] units.
 * The language families with the most in the answer account for at least [MISMATCH_SHARE], and not the language families in the user's sentence.
 */
internal object ReplyLanguage {
    const val MIN_USER_UNITS = 3
    const val MIN_ANSWER_UNITS = 20
    const val MISMATCH_SHARE = 0.6
    const val NAME_UNITS = 6
    const val KANA_SHARE = 0.1

    /** Language family; [display] is a statement written for the model. */
    data class Family(val display: String)

    val CHINESE = Family("Chinese")
    val JAPANESE = Family("Japanese")
    val KOREAN = Family("Korean")

    /** The language family that answers [answer] and the language family that the user sentence [[user] is. */
    data class Mismatch(val answer: Family, val user: Family)

    /** If the main text of the response is clearly not in the user's language, return both language families; Otherwise (or too few characters to judge) is null. */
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

    /** The number of units of each language family in the text [text] (see category explanation); [skipNames] does not count as a line or cell with only a single short character. */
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

    /** Remove the content inside quotes, parentheses, and backquotes from your answer, as well as URLs and tags (parentheses can be wrapped in, but remove both inside and out). */
    fun stripQuoted(text: String): String {
        var s = FENCE.replace(text, " ")
        for (r in listOf(INLINE_CODE, URL, TAG, QUOTES)) s = r.replace(s, " ")
        while (true) {
            val next = PARENS.replace(s, " ")
            if (next == s) return s
            s = next
        }
    }

    /** A character of the same character connected in a sequence: [key] is the character (recorded separately before merging kanji and kana), [units] is the unit number. */
    private data class Run(val key: String, var units: Int)

    /**
     * Cutting a grid into a string: when the letters of the same character are separated only by spaces, hyphens, apostrophes, or combinations (or letters not belonging to any script), it counts as the same string.
     * One unit for each character of Chinese characters and kana; Other scripts have one unit per word; Latin and Cyrillic words without lowercase letters are excluded.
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
            // Letters that do not belong to any script (such as the long vowel "ー") followed by the following characters do not count themselves
            if (Character.isLetter(cp) && UnicodeScript.of(cp).let { it == UnicodeScript.COMMON || it == UnicodeScript.INHERITED }) continue
            if (Character.isLetter(cp)) {
                val key = keyOf(cp)
                if (current?.key != key) { endWord(); current = Run(key, 0).also { out += it } }
                if (key == HAN || key == KANA) current!!.units++ else word.appendCodePoint(cp)
            } else if (cp == ' '.code || cp == '-'.code || cp == '\''.code || cp == '\u2019'.code) {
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

    /** Row, table grid, and parallel entries separated by comma marks each form a single cell. */
    private val CELL = Regex("[\\n|\u3001]")
    private val FENCE = Regex("```[\\s\\S]*?```")
    private val INLINE_CODE = Regex("`[^`\\n]*`")
    private val URL = Regex("(?i)\\b(?:https?://|www\\.)\\S+")
    private val TAG = Regex("<[^<>\\n]*>")
    private val QUOTES = Regex("\u300c[^\u300d\\n]*\u300d|\u300e[^\u300f\\n]*\u300f|\u201c[^\u201d\\n]*\u201d|\"[^\"\\n]*\"|\u300a[^\u300b\\n]*\u300b")
    /** Only the innermost pair of brackets is used, repeatedly removed until none remain; Half-width and full-width brackets can be mixed together. */
    private val PARENS = Regex("[(\uff08][^()\uff08\uff09\\n]*[)\uff09]")
}
