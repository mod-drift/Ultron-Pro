package com.wangzan101.ultronpro.core.learn.memory

import com.wangzan101.ultronpro.core.run.record.Redactor
import java.text.Normalizer
import java.time.DateTimeException
import java.time.LocalDate

/**
 * Sensitive information level for draft memory and skills:It's gone.。
 * Cell phone number、Address、Birthday、Family name is not here.——They're the facts that are common to all the work.。
 */
object SensitiveFilter {
    private const val KEYWORDS =
        "Pay password|Password|Password|Authentication Code|Verify|Dynamic Code|Security code|Security|" +
            "(?<![A-Za-z])(?:password|passcode|passwd|cvv|cvc|verification code|security code|security question|one-time code)(?![A-Za-z])"
    // Those two words are too short.,Common in English(pinned、hotpot),Only when you're back there and you're numbering.
    private const val DIGIT_KEYWORDS = "(?<![A-Za-z])(?:pin|otp)(?![A-Za-z])"
    private const val GAP = "[\\s:：=,，It's for the call.]{0,4}(?:(?:is|was|are)\\s+)?"
    private const val OWNER = "\\s*(?:Yeah.|Yes.|Yes)(?:Mine.|I'm...|User's)?\\s*"
    // There's a quote between the keyword and the password.
    private const val OPEN_QUOTE = "[\"'“‘「『]"
    private const val CLOSE_QUOTE = "[\"'”’」』]"
    // The symbol in the password:ASCII Visible Characters,Letters are removed.、Numbers and quotation marks(The siding is an abbreviation. don't / can't Part of,Not really.)
    private const val SYMBOL = "[!#-&(-/:-@\\[-`{-~]"
    /**
     * A password with symbols:Letter or number beginning,With symbols.,Letters total at least 4 individual、At least. 1 Letter(P@ssw0rd、Abc@1234、my_pass123)。
     * Not starting with the letters.（`$DB_PASSWORD`、`<your-password>` It's a variable and placeholder.）;No letters.(「Password is 12-32 bit」)。
     * All things look forward.,The body only recognizes the first letter number.。
     */
    private const val SYMBOL_SECRET =
        "(?=(?:$SYMBOL*[A-Za-z0-9]){4})(?=[A-Za-z0-9$SYMBOL]*[A-Za-z])[A-Za-z0-9](?=[A-Za-z0-9]*$SYMBOL)"

    // Keywords and 4 Numbers above/Only a short connection between letters is allowed(「Yes.」「:」「 is 」),I'm not gonna get miscalculated in a Mandarin.
    private val KEYWORD_RULES = listOf(
        Regex("(?:$KEYWORDS)$GAP[A-Za-z0-9]{4,}", RegexOption.IGNORE_CASE),
        Regex("(?<![A-Za-z0-9])[A-Za-z0-9]{4,}$OWNER(?:$KEYWORDS)", RegexOption.IGNORE_CASE),
        Regex("$DIGIT_KEYWORDS$GAP[0-9]{4,}", RegexOption.IGNORE_CASE),
        Regex("(?<![A-Za-z0-9])[0-9]{4,}$OWNER$DIGIT_KEYWORDS", RegexOption.IGNORE_CASE),
        // It's wrapped in a quote.、Password with symbol:Two consecutive letters in front of you, just close to the keyword.,Both of these are missing.
        Regex("(?:$KEYWORDS)$GAP$OPEN_QUOTE[A-Za-z0-9]{4,}", RegexOption.IGNORE_CASE),
        Regex("(?<![A-Za-z0-9])[A-Za-z0-9]{4,}$CLOSE_QUOTE$OWNER(?:$KEYWORDS)", RegexOption.IGNORE_CASE),
        Regex("(?:$KEYWORDS)$GAP$OPEN_QUOTE?$SYMBOL_SECRET", RegexOption.IGNORE_CASE),
        Regex("(?<![A-Za-z0-9])(?=(?:$SYMBOL*[A-Za-z0-9]){4})(?=[A-Za-z0-9$SYMBOL]*[A-Za-z])[A-Za-z0-9](?:[A-Za-z0-9]*$SYMBOL)+[A-Za-z0-9$SYMBOL]*$CLOSE_QUOTE?$OWNER(?:$KEYWORDS)", RegexOption.IGNORE_CASE),
    )
    private val ID_NUMBER = Regex("(?<![0-9])[1-9][0-9]{16}[0-9Xx](?![0-9A-Za-z])")
    // Allow single spaces or hyphens between numbers(Cards often write in groups)
    private val CARD_LIKE = Regex("(?<![0-9])[0-9](?:[ -]?[0-9]){12,18}(?![0-9])")
    private val SPACES = Regex("\\s+")
    private val ID_WEIGHTS = intArrayOf(7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2)
    private const val ID_CHECK = "10X98765432"

    /** Name of the category in the order of the call(`api_key`|`id_number`|`card_number`|`password`);- I missed. null。 */
    fun hit(text: String): String? {
        // Full Angle Number Letter、Compatible character first;The keyword rule is to check the blank text again.(「Authentication Code 1 2 3 4」)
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

    /** The date of birth is the real date.,Last Match ISO 7064 MOD 11-2。 */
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
