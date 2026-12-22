package com.wangzan101.ultronpro.core.learn.memory

import com.wangzan101.ultronpro.core.miniapp.PageValues
import java.text.Normalizer

/**
 * Uniformization of numbers,Memory verification and skills dissensitization:Half an angle.,3 Word by word of more than one Chinese numeral
 * (Take away the 10 thousand.:Same conversion for both sides,It's all right to compare.),Space between numbers、Hyphenation、Points、Comma off.
 * (「138 0013 8000」「1,234」「One, eight, eight, one, three, eight, zero.」It's all a series of numbers.)。
 * The decimal number in all languages is equal to one. ASCII,Arabic、The numbers on the Persian interface are the same as Latin.。
 */
internal object NumberText {
    private val CN_DIGIT = mapOf('\u96f6' to '0', '\u3007' to '0', '\u4e00' to '1', '\u4e8c' to '2', '\u4e09' to '3', '\u56db' to '4',
        '\u4e94' to '5', '\u516d' to '6', '\u4e03' to '7', '\u516b' to '8', '\u4e5d' to '9')
    val CN_RUN = Regex("[\u96f6\u3007\u4e00\u4e8c\u4e09\u56db\u4e94\u516d\u4e03\u516b\u4e5d\u5341\u767e\u5343]{3,}")
    private val SEPARATED = Regex("\\d(?:[\\s\\-.,]*\\d)+")
    private const val MIN_SEPARATED = 3

    /**
     * Tags for small application page values（See [PageValues]）No more numbers.：- I'm looking for the original.、In the marked word.，The change of words is also to be given to the model, and the page values are also marked.
     * （NFKC Do not move the two formatting characters）。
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

    /** NFKC Just the whole angle.;Arab-India、Persia's waiting for another decimal number.(Nd)I'm going to fall. ASCII,Otherwise... [SEPARATED] It's... \d I don't recognize them.。 */
    private fun asciiDigits(s: String): String = buildString(s.length) {
        for (c in s) {
            append(if (Character.getType(c) == Character.DECIMAL_DIGIT_NUMBER.toInt()) '0' + Character.digit(c, 10) else c)
        }
    }
}
