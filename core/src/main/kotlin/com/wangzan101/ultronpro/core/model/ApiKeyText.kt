package com.wangzan101.ultronpro.core.model

import okhttp3.Request

/**
 * How to collect the pasted API Key.
 *
 * `Headers.checkValue` only accepts tabs and U+0020. . U+007E. `\n`, `\r`, and other control characters less than 0x20
 * and any characters greater than 0x7E (Chinese, emoji, full-width symbols) will throw [IllegalArgumentException] when constructing Request,
 * And before the request was made, the caller's network, try/catch, was not covered.
 *
 * Invisible characters such as zero-width/BOM are removed directly, and the remaining characters can be used as ordinary keys. Newlines (`\n`, `\r`) and other characters that cannot be placed in the request header
 * Leave it as is, marked [Notice.IllegalCharacters] from [Accepted.notice], the caller should not use it to send requests or save it.
 */
object ApiKeyText {
    enum class Notice {
        /** Nothing is removed, and all characters can be put into the request header. */
        None,
        /** Only invisible characters such as zero-width and BOM are removed; the rest are available Keys. */
        InvisibleRemoved,
        /** Also contains characters (including newlines) that cannot be placed in the request header. These characters have not been changed. */
        IllegalCharacters,
    }

    data class Accepted(val text: String, val notice: Notice)

    /**
     * Press once to enter (paste or change word by word) to receive Key: remove the invisible zero-width/BOM, and do not change the remaining characters.
     * `\n` and `\r` are left in the original text and cannot be included in the request header like Chinese and emoji.
     * Keep the leading and trailing blanks, which will be processed by `trim()` when saving; keep the ordinary spaces in the middle, and ask the service provider as usual.
     */
    fun accept(raw: String): Accepted {
        var removedInvisible = false
        val kept = StringBuilder(raw.length)
        for (c in raw) {
            if (isInvisible(c)) removedInvisible = true else kept.append(c)
        }
        val text = kept.toString()
        val notice = when {
            !isHeaderLegal(text) -> Notice.IllegalCharacters
            removedInvisible -> Notice.InvisibleRemoved
            else -> Notice.None
        }
        return Accepted(text, notice)
    }

    /**
     * [value] The entire paragraph can be put into the header value of OkHttp. Empty strings are OK; tabs and U+0020..U+007E are OK;
     * The rest of the control characters and non-ASCIIs are not working. Checks are the whole section (including the `Bearer ` prefix) that will be placed in the head.
     */
    fun isHeaderLegal(value: String): Boolean = value.all { c -> c == '\t' || c.code in 0x20..0x7E }

    /** Zero-width, BOM, and format characters that change text direction. These pastes are brought in from time to time and are not themselves part of the key. */
    private fun isInvisible(c: Char): Boolean = when (c) {
        '\u061C', // ARABIC LETTER MARK
        '\u180E', // MONGOLIAN VOWEL SEPARATOR
        '\uFEFF', // BOM / ZERO WIDTH NO-BREAK SPACE
        -> true
        in '\u200B'..'\u200F', // ZWSP、ZWNJ、ZWJ、LRM、RLM
        in '\u202A'..'\u202E', // Double-Direct Embedded / Overwrite
        in '\u2060'..'\u2069', // Word connectors, invisible operators, two-way isolation
        -> true
        else -> false
    }
}

/**
 * Put [value] into the header named [name]. When it is illegal, [ModelError.IllegalHeader] is thrown and OkHttp is not called.
 * (The original text with the header in the [IllegalArgumentException] message it throws will record the Key in the log).
 */
fun Request.Builder.headerOrReject(name: String, value: String): Request.Builder {
    if (!ApiKeyText.isHeaderLegal(value)) throw ModelError.IllegalHeader(name)
    return header(name, value)
}
