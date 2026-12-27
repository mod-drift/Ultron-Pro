package com.wangzan101.ultronpro.core.learn.memory

import com.wangzan101.ultronpro.core.miniapp.PageValues
import java.text.Normalizer

/**
 * Unified number notation, shared by memory verification and skill desensitization: full-width to half-width, converting three or more consecutive Chinese numerals into Arabic numerals one by one
 * (Remove tens, hundreds, thousands: use the same conversion on both sides, and match when comparing), remove spaces, hyphens, dots, and commas between numbers
 * ("138 0013 8000", "1,234", "138001380000" all become a string of numbers).
 * Decimal digits in various languages are first unified into ASCII; only the numbers on the Arabic and Persian interfaces and Latin numerals are considered the same value.
 */
internal object NumberText {
    private val CN_DIGIT = mapOf('\u96f6' to '0', '\u3007' to '0', '\u4e00' to '1', '\u4e8c' to '2', '\u4e09' to '3', '\u56db' to '4',
        '\u4e94' to '5', '\u516d' to '6', '\u4e03' to '7', '\u516b' to '8', '\u4e5d' to '9')
    val CN_RUN = Regex("[\u96f6\u3007\u4e00\u4e8c\u4e09\u56db\u4e94\u516d\u4e03\u516b\u4e5d\u5341\u767e\u5343]{3,}")
    private val SEPARATED = Regex("\\d(?:[\\s\\-.,]*\\d)+")
    private const val MIN_SEPARATED = 3

    /**
     * The tags for page values in the mini app (see [PageValues]) do not block numbers: find by default, replace within the marked words, and when the replaced words are handed over to the model, the page value is still labeled
     * (NFKC does not move these two format characters).
     */
    fun collapse(s: String): String {
        val t = PageValues.replace(asciiDigits(Normalizer.normalize(s, Normalizer.Form.NFKC)), CN_RUN) { m ->
            m.value.mapNotNull { CN_DIGIT[it] }.joinToString("").ifEmpty { m.value }
        }
        return PageValues.replace(t, SEPARATED) { m ->
            val digits = m.value.filter(Char::isDigit)
            if (digits.length >= MIN_SEPARATED) digits else m.value
        }
    }

    /** NFKC only handles full-width; Decimal digits (Nd) for Arab-Indian, Persia, etc., also fall into ASCII; otherwise, \d in [SEPARATED] will not recognize them. */
    private fun asciiDigits(s: String): String = buildString(s.length) {
        for (c in s) {
            append(if (Character.getType(c) == Character.DECIMAL_DIGIT_NUMBER.toInt()) '0' + Character.digit(c, 10) else c)
        }
    }
}
