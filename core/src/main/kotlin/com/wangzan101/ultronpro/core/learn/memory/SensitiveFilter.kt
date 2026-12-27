package com.wangzan101.ultronpro.core.learn.memory

import com.wangzan101.ultronpro.core.run.record.Redactor
import java.text.Normalizer
import java.time.DateTimeException
import java.time.LocalDate

/**
 * Sensitive information level for memory and skill drafts: if hit, no survivors remain.
 * Phone numbers, addresses, birthdays, and family names are not included — these are commonly used facts in handling affairs.
 */
object SensitiveFilter {
    private const val KEYWORDS =
        "\u652f\u4ed8\u5bc6\u7801|\u5bc6\u7801|\u53e3\u4ee4|\u9a8c\u8bc1\u7801|\u6821\u9a8c\u7801|\u52a8\u6001\u7801|\u5b89\u5168\u7801|\u5b89\u5168\u95ee\u9898|" +
            "(?<![A-Za-z])(?:password|passcode|passwd|cvv|cvc|verification code|security code|security question|one-time code)(?![A-Za-z])"
    // These two words are too short and are commonly seen in ordinary English (pinned, hotpot), only counted when followed by numbers
    private const val DIGIT_KEYWORDS = "(?<![A-Za-z])(?:pin|otp)(?![A-Za-z])"
    private const val GAP = "[\\s:\uff1a=,\uff0c\u662f\u4e3a\u53eb]{0,4}(?:(?:is|was|are)\\s+)?"
    private const val OWNER = "\\s*(?:\u5c31\u662f|\u662f|\u4e3a)(?:\u6211\u7684|\u6211|\u7528\u6237\u7684)?\\s*"
    // There is a layer of quotation marks between the keyword and the password
    private const val OPEN_QUOTE = "[\"'“‘「『]"
    private const val CLOSE_QUOTE = "[\"'”’」』]"
    // Symbols in passwords: ASCII visible characters, excluding letters, numbers, and quotes (the apostrophe is part of the English abbreviation don't / can't count)
    private const val SYMBOL = "[!#-&(-/:-@\\[-`{-~]"
    /**
     * A symbolic password: starting with letters or numbers, with symbols between them, with at least 4 letters and at least 1 letter (P@ssw0rd, Abc@1234, my_pass123).
     * Items not starting with alphanumeric characters are not counted (`$DB_PASSWORD`, [`<your-password>` are variables and placeholders); Passwords without letters are not counted ("passwords are 12-32 digits").
     * Everything is viewed with a look-ahead, and the main body only recognizes the first letter and number.
     */
    private const val SYMBOL_SECRET =
        "(?=(?:$SYMBOL*[A-Za-z0-9]){4})(?=[A-Za-z0-9$SYMBOL]*[A-Za-z])[A-Za-z0-9](?=[A-Za-z0-9]*$SYMBOL)"

    // Only very short connections are allowed between keywords and strings of 4 or more digits/letters ("is", ":":", "is"), to avoid misinterpreting numbers in a Mandarin sentence
    private val KEYWORD_RULES = listOf(
        Regex("(?:$KEYWORDS)$GAP[A-Za-z0-9]{4,}", RegexOption.IGNORE_CASE),
        Regex("(?<![A-Za-z0-9])[A-Za-z0-9]{4,}$OWNER(?:$KEYWORDS)", RegexOption.IGNORE_CASE),
        Regex("$DIGIT_KEYWORDS$GAP[0-9]{4,}", RegexOption.IGNORE_CASE),
        Regex("(?<![A-Za-z0-9])[0-9]{4,}$OWNER$DIGIT_KEYWORDS", RegexOption.IGNORE_CASE),
        // Passwords enclosed in quotation marks with symbols: the first two codes above only recognize consecutive letters and numbers immediately following the keyword; these two types are omitted
        Regex("(?:$KEYWORDS)$GAP$OPEN_QUOTE[A-Za-z0-9]{4,}", RegexOption.IGNORE_CASE),
        Regex("(?<![A-Za-z0-9])[A-Za-z0-9]{4,}$CLOSE_QUOTE$OWNER(?:$KEYWORDS)", RegexOption.IGNORE_CASE),
        Regex("(?:$KEYWORDS)$GAP$OPEN_QUOTE?$SYMBOL_SECRET", RegexOption.IGNORE_CASE),
        Regex("(?<![A-Za-z0-9])(?=[A-Za-z0-9$SYMBOL]{4,64}$CLOSE_QUOTE?$OWNER(?:$KEYWORDS))(?=[A-Za-z0-9$SYMBOL]*$SYMBOL)(?=[A-Za-z0-9$SYMBOL]*[A-Za-z])[A-Za-z0-9][A-Za-z0-9$SYMBOL]{2,62}[A-Za-z0-9$SYMBOL]$CLOSE_QUOTE?$OWNER(?:$KEYWORDS)", RegexOption.IGNORE_CASE),
    )
    private val ID_NUMBER = Regex("(?<![0-9])[1-9][0-9]{16}[0-9Xx](?![0-9A-Za-z])")
    // Allow single spaces or hyphens between numbers (card numbers are often written in groups)
    private val CARD_LIKE = Regex("(?<![0-9])[0-9](?:[ -]?[0-9]){12,18}(?![0-9])")
    private val SPACES = Regex("\\s+")
    private val ID_WEIGHTS = intArrayOf(7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2)
    private const val ID_CHECK = "10X98765432"

    /** Hit category name (`api_key`|[ [[1]]]| `card_number`| `password`); Missed null. */
    fun hit(text: String): String? {
        // Standardize full-width numeric letters and compatible characters first; Keyword rules check the blank text again ("CAPTCHA 1 2 3 4")
        val t = Normalizer.normalize(text, Normalizer.Form.NFKC)
        val compact = SPACES.replace(t, "")
        return when {
            Redactor.text(t) != t -> "api_key"
            ID_NUMBER.findAll(t).any { validId(it.value) } -> "id_number"
            CARD_LIKE.findAll(t).any { luhn(it.value.filter(Char::isDigit)) } -> "card_number"
            KEYWORD_RULES.any { it.containsMatchIn(t) || it.containsMatchIn(compact) } -> "password"
            else -> null
        }
    }

    /** The birth date range is the actual date, with the last digit conforming to ISO 7064 MOD 11-2. */
    private fun validId(id: String): Boolean {
        val birth = try {
            LocalDate.of(id.substring(6, 10).toInt(), id.substring(10, 12).toInt(), id.substring(12, 14).toInt())
        } catch (e: DateTimeException) {
            return false
        }
        if (birth.year < 1900) return false
        val sum = (0 until 17).sumOf { (id[it] - '0') * ID_WEIGHTS[it] }
        return ID_CHECK[sum % 11] == id[17].uppercaseChar()
    }

    private fun luhn(digits: String): Boolean {
        if (digits.length !in 13..19) return false
        var sum = 0
        digits.reversed().forEachIndexed { i, c ->
            var d = c - '0'
            if (i % 2 == 1) { d *= 2; if (d > 9) d -= 9 }
            sum += d
        }
        return sum % 10 == 0
    }
}
