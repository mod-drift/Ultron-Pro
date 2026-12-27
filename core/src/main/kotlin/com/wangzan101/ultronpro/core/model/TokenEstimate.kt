package com.wangzan101.ultronpro.core.model

import kotlin.math.ceil

/**
 * Rough estimate of the non-tone word splitter: Non-Chinese characters / 4 + Chinese characters × 0.75; If you know the size of the image, set it to width × height/[PIXELS_PER_TOKEN]]; if not, count it as 1000.
 * It is only used to determine whether to compress and to truncate by token in the context budget.
 * Chinese, Japanese, and Korean punctuation, full-width characters, kana, Hangul, and Chinese characters are calculated as 0.75.
 */
object TokenEstimate {
    private const val IMAGE_TOKENS = 1000
    /** Common service providers' standards (about 28×28 pixels per token, with slight differences among providers). */
    const val PIXELS_PER_TOKEN = 750.0

    /** How many tokens are approximately in a graph of [width]×[[height]; If you don't know the size, press 1000. */
    fun image(width: Int, height: Int): Int = if (width > 0 && height > 0) ceil(width.toLong() * height / PIXELS_PER_TOKEN).toInt() else IMAGE_TOKENS

    fun of(messages: List<Message>): Int {
        var images = 0
        var text = 0.0
        for (m in messages) for (p in m.parts) when (p) {
            is Part.Image -> images += image(p.width, p.height)
            is Part.Text -> text += chars(p.text)
            is Part.Thinking -> text += chars(p.text)
            is Part.ToolCall -> text += chars(p.name) + chars(p.argsJson)
            is Part.ToolResult -> text += chars(p.content)
        }
        return images + ceil(text).toInt()
    }

    /**
     * Calibrate rough estimates with real usage: returns the new "True/Rough Estimate" ratio. [previous] is null, directly takes the ratio this time,
     * Otherwise, merge with the previous smooth process; The result is limited to [MIN_SCALE].. [MAX_SCALE], a single anomaly will not cause the estimate to deviate too much.
     */
    fun calibrated(previous: Double?, estimated: Int, actual: Int): Double {
        if (estimated <= 0 || actual <= 0) return previous ?: 1.0
        val ratio = actual.toDouble() / estimated
        val next = if (previous == null) ratio else previous * (1 - SMOOTHING) + ratio * SMOOTHING
        return next.coerceIn(MIN_SCALE, MAX_SCALE)
    }

    const val MIN_SCALE = 0.5
    const val MAX_SCALE = 3.0
    private const val SMOOTHING = 0.3

    /** Estimate a piece of text with the same caliber for fixed overhead not in the message (basic prompts, tool definitions). */
    fun of(text: String): Int = ceil(chars(text)).toInt()

    /**
     * Costs of the same caliber as [[[0]], but not rounded: add up line by line and then [ceil], and the result matches the entire segment [of].
     * This is used when a paragraph often changes to only one line (for example, a summary formed after cutting off the beginning of history), so you don't have to re-evaluate the entire paragraph each time.
     */
    internal fun cost(text: String): Double = chars(text)

    /** Cut the longest prefix of no more than [maxTokens] tokens, ending with [hint]; Used only in contextual budgeting. */
    fun clip(text: String, maxTokens: Int, hint: String = "…"): String {
        if (maxTokens <= 0 || text.isEmpty()) return ""
        if (of(text) <= maxTokens) return text
        val room = maxTokens - of(hint)
        if (room <= 0) return hint
        var lo = 0
        var hi = text.length
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (of(text.substring(0, mid)) <= room) lo = mid else hi = mid - 1
        }
        // Don't split a proxy pair in half
        if (lo in 1 until text.length && text[lo - 1].isHighSurrogate() && text[lo].isLowSurrogate()) lo--
        return text.substring(0, lo) + hint
    }

    private val WIDE_SCRIPTS = setOf(
        Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA, Character.UnicodeScript.HANGUL,
    )
    private val WIDE_BLOCKS = setOf(
        Character.UnicodeBlock.CJK_SYMBOLS_AND_PUNCTUATION, Character.UnicodeBlock.HALFWIDTH_AND_FULLWIDTH_FORMS,
    )

    private fun wide(cp: Int) = Character.UnicodeScript.of(cp) in WIDE_SCRIPTS || Character.UnicodeBlock.of(cp) in WIDE_BLOCKS

    private fun chars(s: String): Double {
        var han = 0
        var other = 0
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            if (wide(cp)) han++ else other++
            i += Character.charCount(cp)
        }
        return han * 0.75 + other / 4.0
    }
}
