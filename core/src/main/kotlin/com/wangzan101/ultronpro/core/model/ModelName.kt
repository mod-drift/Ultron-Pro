package com.wangzan101.ultronpro.core.model

import java.lang.Character.UnicodeScript

/**
 * The name given by the model (conversation title, assigned task name, personal assistant task name, ......) Everyone gets through this hurdle: if you don't accept a name, you won't accept it, and never cut a segment to fill in the numbers.
 *
 * The model occasionally doesn't mention names, but instead responds, explains, or declines the phrase ("Sorry, I can't directly open the settings on your device......"); Capture these replies to the maximum limit and save them,
 * The name became a half-sentence answer, still hanging on lists and cards. So: take the first line with words, remove the quotation marks at both ends, the "Title:" prefix, and the closing punctuation,
 * Anything exceeding the limit is not accepted (names aren't that long; if they look like this, it means they haven't been named anymore). If not accepted, the caller will return it: start the title and switch to the next model; if none work, forget it
 * (The interface uses the first sentence); Task names are returned to the user's original words.
 */
object ModelName {
    /** Dialogue title: 16 characters in Chinese, Japanese, and Korean, with the remaining 40 characters (if any Chinese, Japanese, or Korean characters are counted as 16). */
    val Title = Limit(16, 40)

    /** The name of one thing to be sent out: card, report the previous line can be set down. */
    val Task = Limit(24, 60)

    data class Limit(val cjk: Int, val alphabetic: Int) {
        fun of(name: String): Int = if (hasCjk(name)) cjk else alphabetic
    }

    private val PREFIX = Regex("^(\u6807\u9898|\u540d\u79f0|\u4efb\u52a1\u540d|title|name)\\s*[:\uff1a]\\s*", RegexOption.IGNORE_CASE)
    private val WRAP = "\"'“”‘’「」『』《》`*#".toSet()
    private val TAIL = "\u3002.!\uff01?\uff1f,\uff0c;\uff1b:\uff1a\u3001 ".toSet()

    /** Accept [raw] as a name; Empty or more than [limit] is null. */
    fun accept(raw: String?, limit: Limit): String? {
        var t = raw?.lineSequence()?.map { it.trim() }?.firstOrNull { it.isNotEmpty() } ?: return null
        t = t.replace(PREFIX, "")
        t = t.trim { it in WRAP || it.isWhitespace() }.trimEnd { it in TAIL }.trim { it in WRAP || it.isWhitespace() }
        if (t.isBlank() || t.length > limit.of(t)) return null
        return t
    }

    /** Recognize script systems by code point, including compatible Chinese characters and characters outside the basic multilingual plane. */
    private fun hasCjk(text: String): Boolean {
        var index = 0
        while (index < text.length) {
            val codePoint = Character.codePointAt(text, index)
            when (UnicodeScript.of(codePoint)) {
                UnicodeScript.HAN, UnicodeScript.HIRAGANA, UnicodeScript.KATAKANA, UnicodeScript.HANGUL -> return true
                else -> Unit
            }
            index += Character.charCount(codePoint)
        }
        return false
    }
}
