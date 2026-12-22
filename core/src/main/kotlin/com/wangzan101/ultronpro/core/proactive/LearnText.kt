package com.wangzan101.ultronpro.core.proactive

import com.wangzan101.ultronpro.core.learn.memory.SensitiveFilter
import java.text.Normalizer

/**
 * Summarize several common treatments for the text to be placed (sentences, topic names, contact display names). Keep the website address, tracking number, and phone number as they are:
 * This is exactly what the user will be looking for in the future; only the login credentials ([sensitive]) are blocked.
 */
internal object LearnText {
    fun nfkc(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFKC)

    /**
     * The summarized text (sentences, topic names, contact display names) cannot pass the level of sensitive information: outside of the [SensitiveFilter] of the main program,
     * Then check the writing method of the login credentials ([authCode]) that it does not recognize. The whole hit is not required. [full] is the entire paragraph that has been cleaned and not truncated.
     */
    fun sensitive(full: String): Boolean = SensitiveFilter.hit(full) != null || authCode(nfkc(full))

    // Character set does not start with a colon ("[:"may read into a character class in the regular engine of Andre) and the colon is placed behind it
    /**
     * A summary of one sentence before placing the order: clean it into one line; do not pass the entire sentence that cannot pass the sensitive information level (return null); cut to the upper limit of length
     * (Mainly [LearnTuning.BRIEF_MAX_CJK] for Chinese, Japanese and Korean characters, others [LearnTuning.BRIEF_MAX]). Empty is null.
     */
    fun brief(raw: String): String? {
        val full = NoticeFilter.clean(raw, 1_000)
        if (full.isEmpty() || sensitive(full)) return null
        val max = if (mostlyCjk(full)) LearnTuning.BRIEF_MAX_CJK else LearnTuning.BRIEF_MAX
        // Number of words (code points), not UTF-16 units: 50 Hs. 50
        val end = if (full.codePointCount(0, full.length) <= max) full.length else full.offsetByCodePoints(0, max)
        return full.substring(0, end).trim().ifEmpty { null }
    }

    /** Chinese, Japanese and Korean characters (kanji, kana, proverbs) account for more than 30% of the text. */
    private fun mostlyCjk(s: String): Boolean {
        var cjk = 0
        var total = 0
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            if (!Character.isWhitespace(cp)) {
                total++
                val script = Character.UnicodeScript.of(cp)
                if (script == Character.UnicodeScript.HAN || script == Character.UnicodeScript.HIRAGANA ||
                    script == Character.UnicodeScript.KATAKANA || script == Character.UnicodeScript.HANGUL) cjk++
            }
            i += Character.charCount(cp)
        }
        return total > 0 && cjk * 10 >= total * 3
    }

    // \p{Nd} (decimal numbers for all text, as JVM on computer and as Anjo) with no \d; empty spaces and tabs only
    // (The text has been cleaned into one line before it comes in). Disable Ignore case (only ASCII is ignored by default on the JVM): first convert the entire paragraph to lowercase, and use all lowercase words in the vocabulary.
    private const val CODE = "(?:[a-z]{1,3}-)?\\p{Nd}{4,}|\\p{Nd}{3}[ -]\\p{Nd}{3,4}"
    private const val GAP = "[ \t:：=,It's for the call.(（\\[【「『《“\"]{0,4}(?:(?:is|was|are|es|é)[ \t]*[：:]?[ \t]*)?"
    // The code can be followed by letters mixed with numbers, but with numbers: otherwise, any word behind the Latin script is counted
    private const val SECRET = "(?=[a-z0-9]*\\p{Nd})[a-z0-9]{4,}"

    // The only type of "code used to log in, identify." This is not a document, but rather a document.
    private const val AUTH_WORDS =
        "Login code|Login code|Login code|Confirmation code|Authentication code|Authorization code|SMS code|Random code|Registration code|Binding code|Verification code|Transaction code|Withdrawal code|" +
            "Verification code|Verification code|Dynamic code|Security code|Login code|Login code|Confirmation code|Authentication code|Authorization code|SMS code|Random code|Registration code|Binding code|" +
            "Authentication code|Confirmation code|Authentication number|PIN number|Security code|" +
            "인증번호|인증 ?코드|보안 ?코드|확인 ?코드|" +
            "c[oó]digo de (?:verificaci[oó]n|verificação|seguridad|segurança|confirmaci[oó]n|confirmação|acceso|acesso)|" +
            "код (?:подтверждения|проверки|доступа|авторизации|для входа)|проверочный код|" +
            "kode (?:verifikasi|otp|keamanan|konfirmasi|login|masuk)|" +
            "رمز التحقق|رمز التأكيد|رمز الدخول|کد تایید|کد تأیید|کد ورود"
    // The password is in writing and language that [SensitiveFilter] doesn't recognize
    private const val PASSWORD_WORDS =
        "The code is in the contraseña|senha|пTوkata4KT|TوRوRاRاRاRاRاRاRاRاRاRاRاRاRاRاRاRاRاRاRاRاRTRTRاRاRاRاRاRاRاRاRاRاRTRاRاRاRاRTRاRاRاRاRاRاRاRاRاRاRاRاR|R|Rا"
    private val AUTH_THEN_CODE = Regex("(?:$AUTH_WORDS)$GAP(?:$CODE)")
    private val PASSWORD_THEN_SECRET = Regex("(?:$PASSWORD_WORDS)$GAP$SECRET")
    private val CODE_THEN_AUTH =
        Regex("(? ? ? \\p(Nd} \\K4KT{Nd}[4] *(?: is | ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ?")
    private val SPACES = Regex("[ \t]+")

    // The word in English before a code: says it's not based (zip2KT, error code...). The colon, equal, is is counted as a 4;
    // Only in the space. 5 Above -4 Mostly years.(「… of Code 2026」)
    private val ENGLISH_CODE = Regex(
        "(?<![a-z])codes?(?![a-z])(?:[ \t]*(?:[：:=]|(?:is|was)(?![a-z])[ \t]*[：:]?)[ \t]*(?:$CODE)" +
            "|[ \t]{1,2}(?:(?:[a-z]{1,3}-)?\\p{Nd}{5,}|\\p{Nd}{3}[ -]\\p{Nd}{3,4}))",
    )
    private val CODE_IS_YOUR = Regex("(?<!\\p{Nd})\\p{Nd}{4,} is (?:your|the) (?:[a-z-]+ ){0,3}?code(?![a-z])")
    private val NOT_AUTH = setOf(
        "zip", "postal", "post", "area", "country", "dial", "error", "status", "exit", "return", "response", "http",
        "promo", "promotion", "coupon", "discount", "voucher", "invite", "invitation", "referral",
        "pickup", "collection", "tracking", "booking", "reservation", "order", "product", "item", "model",
        "qr", "bar", "source", "color", "colour", "dress", "course", "class", "room", "gate", "door",
    )

    /**
     * Does it look like you're carrying a login certificate?:"Loging code" 482913」「482913 It's your login number."Your code is 482913"and this kind of-- the evidence is right next to it.
     * A code of more than 4 digits (only a short connection is allowed in the middle). [nfkc] is a text that is unified over half-width. This is just a part of the text that can be checked, not a guarantee.
     */
    fun authCode(nfkc: String): Boolean {
        val t = nfkc.lowercase()
        if (AUTH_THEN_CODE.containsMatchIn(t) || PASSWORD_THEN_SECRET.containsMatchIn(t) || CODE_THEN_AUTH.containsMatchIn(t)) return true
        // The one with the space in the middle.("Loging code" 4 8 2 9 1 3」):Take off the blanks and check again. Just the code.:The code says the letters.,
        // Taking the blanks off would make the whole phrase in the back.(「senha alterada em 12 de …」);English code It depends on the previous word.,And not at all.
        val compact = SPACES.replace(t, "")
        if (AUTH_THEN_CODE.containsMatchIn(compact)) return true
        if (ENGLISH_CODE.findAll(t).any { wordBefore(t, it.range.first) !in NOT_AUTH }) return true
        return CODE_IS_YOUR.findAll(t).any { m ->
            val at = m.value.lastIndexOf("code")
            wordBefore(t, m.range.first + at) !in NOT_AUTH
        }
    }

    /** [index] The English word immediately preceding it (separated by a space or hyphen) is not an empty string. */
    private fun wordBefore(s: String, index: Int): String {
        var end = index
        while (end > 0 && (s[end - 1] == ' ' || s[end - 1] == '-' || s[end - 1] == '\t')) end--
        var start = end
        while (start > 0 && s[start - 1] in 'a'..'z') start--
        return s.substring(start, end)
    }
}
