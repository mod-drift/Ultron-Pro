package com.wangzan101.ultronpro.core.model

import okhttp3.Request

/**
 * How to collect the API key you pasted in.
 *
 * OkHttp 4.12's `Headers.checkValue` only accepts tabs and U+0020..U+007E. `\n`, [`\r`, and other control characters less than 0x20,
 * and any character greater than 0x7E (Chinese, emoji, full-width symbols) will be tossed [IllegalArgumentException] when constructing the Request,
 * Moreover, before the request is made, the caller's network try/catch cannot be covered.
 *
 * Zero-width and BOM invisible characters are removed directly, and the rest can be used as regular keys. Line breaks (`\n`, [`\r`) and other characters that cannot fit in the request header
 * Keep it as is, marked by [Accepted.notice] as [Notice.IllegalCharacters]; the caller should not use it to send requests or save.
 */
object ApiKeyText {
    enum class Notice {
        /** Nothing was removed, and all the characters fit into the request header. */
        None,
        /** Only invisible characters like zero-width and BOM are removed; The remaining key is available. */
        InvisibleRemoved,
        /** Also contains characters that cannot fit into the request header (including line breaks). These characters have not been changed. */
        IllegalCharacters,
    }

    data class Accepted(val text: String, val notice: Notice)

    /**
     * Input in one go (paste or change word by word) Key: Remove invisible zero width / BOM, do not change the remaining characters.
     * `\n`, [`\r` remain in the original text, just like Chinese or emoji, which can't be placed in the request header.
     * Leave blank at the beginning and end and handle it with the `trim()` during saving; I also left the regular space in the middle and took it to the service provider as usual.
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
     * [value] The entire segment can fit into the OkHttp header value. Empty strings are allowed; Tabs and U+0020..U+007E are allowed;
     * Other control characters and non-ASCII characters are not allowed. The search is the entire paragraph to be inserted (including the `Bearer ` prefix).
     */
    fun isHeaderLegal(value: String): Boolean = value.all { c -> c == '\t' || c.code in 0x20..0x7E }

    /** Zero-width, BOM, and rewrite text direction formatting characters. These pastes are often brought in and are not part of the key themselves. */
    private fun isInvisible(c: Char): Boolean = when (c) {
        '\u061C', // ARABIC LETTER MARK
        '\u180E', // MONGOLIAN VOWEL SEPARATOR
        '\uFEFF', // BOM / ZERO WIDTH NO-BREAK SPACE
        -> true
        in '\u200B'..'\u200F', // ZWSP、ZWNJ、ZWJ、LRM、RLM
        in '\u202A'..'\u202E', // Bidirectional embedding/overlay
        in '\u2060'..'\u2069', // Word connectors, invisible operators, bidirectional isolation
        -> true
        else -> false
    }
}

/**
 * Place [value] into the header named [name]. Throws [ModelError.IllegalHeader] when illegal, does not call OkHttp
 * (The original text with a header in the [IllegalArgumentException] message it throws will type the Key into the log.)
 */
fun Request.Builder.headerOrReject(name: String, value: String): Request.Builder {
    if (!ApiKeyText.isHeaderLegal(value)) throw ModelError.IllegalHeader(name)
    return header(name, value)
}
