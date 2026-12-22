package com.wangzan101.ultronpro.core.model

import java.lang.Character.UnicodeScript

/**
 * The model gives names (titles for dialogue, mission names sent, personal assistant missions ...) that pass this point: no name is taken, no one is taken.
 *
 * The model occasionally cannot use a name, but rather answers, explains or rejects it ( "I'm sorry I can't just open your device settings..."); and keeps the response to the ceiling
 * The name is a half answer, and it's always on the list, on the card. So, take the first line, and remove the quotations, the prefix, the end mark, and the "title:"
 * Those that exceed the upper limit will not be accepted (the name will not be so long, and it means it is not named). If not received, it will be returned by the caller: change the title to the next model, and if it does not work, it will not be remembered.
 * (Interface in first sentence); task name returned to user.
 */
object ModelName {
    /** Conversation title: 16 characters in Chinese, Japanese and Korean, and the remaining 40 characters (press 16 if it contains any Chinese, Japanese and Korean characters). */
    val Title = Limit(16, 40)

    /** The name of a thing sent out: the card and report can be placed on one line. */
    val Task = Limit(24, 60)

    data class Limit(val cjk: Int, val alphabetic: Int) {
        fun of(name: String): Int = if (hasCjk(name)) cjk else alphabetic
    }

    private val PREFIX = Regex("^ (title |title|name) \\s*[:] \\s*", RegexOption.IGNORE_CASE)
    private val WRAP = "\"'“”‘’「」『』《》`*#".toSet()
    private val TAIL = "。.!！?？,，;；:：、 ".toSet()

    /** Accept [raw] as name; if it is empty or exceeds [limit], it will be null. */
    fun accept(raw: String?, limit: Limit): String? {
        var t = raw?.lineSequence()?.map { it.trim() }?.firstOrNull { it.isNotEmpty() } ?: return null
        t = t.replace(PREFIX, "")
        t = t.trim { it in WRAP || it.isWhitespace() }.trimEnd { it in TAIL }.trim { it in WRAP || it.isWhitespace() }
        if (t.isBlank() || t.length > limit.of(t)) return null
        return t
    }

    /** Recognize the character system by code point, including compatible Chinese characters and Chinese characters other than the basic multi-language plane. */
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
