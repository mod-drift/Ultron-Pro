package com.wangzan101.ultronpro.selfcheck

import java.util.Locale

/**
 * The comparison method used to recognize the text on the self-check page. The text displayed by the screen reader may not match exactly what is written on the page: buttons are displayed in all caps by default by the system theme,
 * The screen reader reads uppercase; Spaces may be one more or one less, or replaced with continuous spaces. So first arrange both sides and compare again:
 * Remove the front and back spaces, merge the middle spaces into a single regular space, case insensitive.
 */
internal object SelfCheckText {
    private val SPACES = Regex("[\\s\\p{Z}]+")

    /**
     * Standardize any decimal numeral variant into ASCII numbers: Arabic-Indian numerals (٠-٩), extended Arab-Indian numerals (۰-۹), full-width numbers, etc.
     * In languages like Arabic, the text provided by the screen will be reported locally according to the numbers, while page templates and other codes are counted as ASCII numbers. If they are not consistent, they won't be recognized.
     */
    fun digitsToAscii(s: String): String = buildString(s.length) {
        for (c in s) {
            val d = Character.digit(c, 10)
            append(if (d >= 0) ('0' + d) else c)
        }
    }

    fun normalize(s: String): String = digitsToAscii(s).replace(SPACES, " ").trim().uppercase(Locale.ROOT).lowercase(Locale.ROOT)

    fun same(a: String, b: String): Boolean = normalize(a) == normalize(b)

    fun contains(text: String, part: String): Boolean = normalize(text).contains(normalize(part))

    /**
     * Text with a number ("clicked %d times", "Timed %d", "Line [[[[2]]"). [template] is the whole sentence after replacing the number with [sentinel];
     * When recognizing numbers, compare the two segments before and after using the method above, and only the numbers in the middle can be used.
     */
    class Numbered(template: String, sentinel: String) {
        private val parts = normalize(template).split(normalize(sentinel))

        fun matches(s: String): Boolean {
            if (parts.size != 2) return false
            val (head, tail) = parts
            val n = normalize(s)
            if (n.length <= head.length + tail.length || !n.startsWith(head) || !n.endsWith(tail)) return false
            return n.substring(head.length, n.length - tail.length).all(Char::isDigit)
        }
    }
}
