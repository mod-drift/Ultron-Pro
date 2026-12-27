package com.wangzan101.ultronpro.core.proactive

import com.wangzan101.ultronpro.core.learn.memory.SensitiveFilter
import java.text.Normalizer

/**
 * Summarize the common processing of the text to be processed (sentences, topic names, contact display names). The website, tracking number, and phone number remain as they are:
 * These are exactly what users will be looking for in the future; Only login credentials are blocked ([sensitive]).
 */
internal object LearnText {
    fun nfkc(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFKC)

    /**
     * The summarizing text to be processed (sentences, topic names, contact display names) can not pass the sensitive information threshold: beyond the main program's [SensitiveFilter],
     * Then check the login credential format it does not recognize ([authCode]). Miss the whole hit. [full] is the cleaned, untruncated entire segment.
     */
    fun sensitive(full: String): Boolean = SensitiveFilter.hit(full) != null || authCode(nfkc(full))

    // Character sets do not start with colons (in Android's regular engine, "[:"" may be read as the beginning of named character classes); colons are placed later
    /**
     * A summary summarized in one sentence before placing the trade: clean into a row; If you can't pass the sensitive information threshold, don't make the whole sentence (return null); Cut to the maximum length
     * (Mainly [LearnTuning.BRIEF_MAX_CJK] for Chinese, Japanese, and Korean characters, and other [LearnTuning.BRIEF_MAX]). Empty is null.
     */
    fun brief(raw: String): String? {
        val full = NoticeFilter.clean(raw, 1_000)
        if (full.isEmpty() || sensitive(full)) return null
        val max = if (mostlyCjk(full)) LearnTuning.BRIEF_MAX_CJK else LearnTuning.BRIEF_MAX
        // By number of characters (code points), not UTF-16: fifty Chinese characters equals fifty
        val end = if (full.codePointCount(0, full.length) <= max) full.length else full.offsetByCodePoints(0, max)
        return full.substring(0, end).trim().ifEmpty { null }
    }

    /** More than 30% of the script is Chinese, Japanese, or Korean characters (Chinese characters, kana, Hangul). */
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

    // All numbers should be written as \p{Nd} (decimal numbers for various texts; the JVM on computer means the same as on Android), not \d; Spaces only recognize spaces and tabs
    // (The text was already cleaned into a single line before it came in). Ignore case if not enabled (JVM defaults only to ASCII): first convert the entire paragraph to lowercase, and write all vocabulary entries in lowercase.
    private const val CODE = "(?:[a-z]{1,3}-)?\\p{Nd}{4,}|\\p{Nd}{3}[ -]\\p{Nd}{3,4}"
    private const val GAP = "[ \t:\uff1a=,\uff0c\u662f\u4e3a\u70ba\u53eb(\uff08\\[\u3010\u300c\u300e\u300a\u201c\"]{0,4}(?:(?:is|was|are|es|\u00e9)[ \t]*[\uff1a:]?[ \t]*)?"
    // Passwords can be followed by a mix of letters and numbers ("Password abc12345"), but it must include numbers; otherwise, any word following Latin letters will count
    private const val SECRET = "(?=[a-z0-9]*\\p{Nd})[a-z0-9]{4,}"

    // [SensitiveFilter] The term for a code used for login and identity verification is not recognized. Only this category is accepted: pickup codes, redemption codes, invitation codes, postal codes—these are not credentials and are not here.
    private const val AUTH_WORDS =
        "\u767b\u5f55\u7801|\u767b\u9646\u7801|\u767b\u5165\u7801|\u786e\u8ba4\u7801|\u8ba4\u8bc1\u7801|\u6388\u6743\u7801|\u77ed\u4fe1\u7801|\u968f\u673a\u7801|\u6ce8\u518c\u7801|\u7ed1\u5b9a\u7801|\u6838\u9a8c\u7801|\u4ea4\u6613\u7801|\u63d0\u73b0\u7801|" +
            "\u9a57\u8b49\u78bc|\u6821\u9a57\u78bc|\u52d5\u614b\u78bc|\u5b89\u5168\u78bc|\u767b\u9304\u78bc|\u767b\u5165\u78bc|\u78ba\u8a8d\u78bc|\u8a8d\u8b49\u78bc|\u6388\u6b0a\u78bc|\u7c21\u8a0a\u78bc|\u96a8\u6a5f\u78bc|\u8a3b\u518a\u78bc|\u7d81\u5b9a\u78bc|" +
            "\u8a8d\u8a3c\u30b3\u30fc\u30c9|\u78ba\u8a8d\u30b3\u30fc\u30c9|\u8a8d\u8a3c\u756a\u53f7|\u6697\u8a3c\u756a\u53f7|\u30bb\u30ad\u30e5\u30ea\u30c6\u30a3\u30b3\u30fc\u30c9|" +
            "인증번호|인증 ?코드|보안 ?코드|확인 ?코드|" +
            "c[o\u00f3]digo de (?:verificaci[o\u00f3]n|verifica\u00e7\u00e3o|seguridad|seguran\u00e7a|confirmaci[o\u00f3]n|confirma\u00e7\u00e3o|acceso|acesso)|" +
            "\u043a\u043e\u0434 (?:\u043f\u043e\u0434\u0442\u0432\u0435\u0440\u0436\u0434\u0435\u043d\u0438\u044f|\u043f\u0440\u043e\u0432\u0435\u0440\u043a\u0438|\u0434\u043e\u0441\u0442\u0443\u043f\u0430|\u0430\u0432\u0442\u043e\u0440\u0438\u0437\u0430\u0446\u0438\u0438|\u0434\u043b\u044f \u0432\u0445\u043e\u0434\u0430)|\u043f\u0440\u043e\u0432\u0435\u0440\u043e\u0447\u043d\u044b\u0439 \u043a\u043e\u0434|" +
            "kode (?:verifikasi|otp|keamanan|konfirmasi|login|masuk)|" +
            "رمز التحقق|رمز التأكيد|رمز الدخول|کد تایید|کد تأیید|کد ورود"
    // The term "password" is used in [SensitiveFilter] to be recognized in writing and language
    private const val PASSWORD_WORDS =
        "\u5bc6\u78bc|\u30ef\u30f3\u30bf\u30a4\u30e0\u30d1\u30b9\u30ef\u30fc\u30c9|\u30d1\u30b9\u30ef\u30fc\u30c9|\u30d1\u30b9\u30b3\u30fc\u30c9|\ube44\ubc00\ubc88\ud638|contrase\u00f1a|senha|\u043f\u0430\u0440\u043e\u043b\u044c|kata sandi|\u0643\u0644\u0645\u0629 \u0627\u0644\u0645\u0631\u0648\u0631|\u0631\u0645\u0632 \u0639\u0628\u0648\u0631"
    private val AUTH_THEN_CODE = Regex("(?:$AUTH_WORDS)$GAP(?:$CODE)")
    private val PASSWORD_THEN_SECRET = Regex("(?:$PASSWORD_WORDS)$GAP$SECRET")
    private val CODE_THEN_AUTH =
        Regex("(?<!\\p{Nd})\\p{Nd}{4,}[ \t]*(?:\u5c31\u662f|\u662f|\u4e3a|\u70ba)(?:\u4f60\u7684|\u60a8\u7684|\u6211\u7684)?[ \t]*(?:$AUTH_WORDS|$PASSWORD_WORDS)")
    private val SPACES = Regex("[ \t]+")

    // In English, just say a code: the preceding word indicates it is not a credential (zip code, error code, etc.) No, it doesn't count. If there is a colon, equals, or is in the middle, 4 digits count;
    // Spaces should be at least 5 digits apart—4 digits are mostly years ("..." of Code 2026」)
    private val ENGLISH_CODE = Regex(
        "(?<![a-z])codes?(?![a-z])(?:[ \t]*(?:[\uff1a:=]|(?:is|was)(?![a-z])[ \t]*[\uff1a:]?)[ \t]*(?:$CODE)" +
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
     * Isn't it like carrying a login credential: "Login Code 482913," "482913 is Your Login Code," "Your Code is 482913," and so on—credentials are called right next to each other
     * A code of 4 or more characters (only short connections allowed in between). [nfkc] is a unified half-width text. It's just a portion that can be checked on the surface, not a guarantee.
     */
    fun authCode(nfkc: String): Boolean {
        val t = nfkc.lowercase()
        if (AUTH_THEN_CODE.containsMatchIn(t) || PASSWORD_THEN_SECRET.containsMatchIn(t) || CODE_THEN_AUTH.containsMatchIn(t)) return true
        // For codes with spaces in the middle ("login code 4 8 2 9 1 3"): remove the spaces and check again. Only for the term 'Code': the password followed by letters and numbers,
        // Removing the space merges the entire sentence into one word ("senha alterada em 12 de ..."); For English code, you need to look at the previous word and cannot be merged
        val compact = SPACES.replace(t, "")
        if (AUTH_THEN_CODE.containsMatchIn(compact)) return true
        if (ENGLISH_CODE.findAll(t).any { wordBefore(t, it.range.first) !in NOT_AUTH }) return true
        return CODE_IS_YOUR.findAll(t).any { m ->
            val at = m.value.lastIndexOf("code")
            wordBefore(t, m.range.first + at) !in NOT_AUTH
        }
    }

    /** [index] The English word immediately following it (separated by spaces or hyphens) is not an empty string. */
    private fun wordBefore(s: String, index: Int): String {
        var end = index
        while (end > 0 && (s[end - 1] == ' ' || s[end - 1] == '-' || s[end - 1] == '\t')) end--
        var start = end
        while (start > 0 && s[start - 1] in 'a'..'z') start--
        return s.substring(start, end)
    }
}
