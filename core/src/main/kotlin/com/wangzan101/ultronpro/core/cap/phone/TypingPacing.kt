package com.wangzan101.ultronpro.core.cap.phone

import com.wangzan101.ultronpro.core.screen.uistate.Pace
import com.wangzan101.ultronpro.core.screen.uistate.TextField
import kotlinx.coroutines.delay
import kotlin.math.ceil
import kotlin.math.roundToLong
import kotlin.random.Random

/**
 * Typing rhythm into the input box (purely logical, no touching the input box): People type character by character, Chinese, Japanese, and Korean characters appear on the screen one word at a time through the input method,
 * The speed between words varies, and after punctuation and spaces, pauses occasionally. [plan] Arrange a paragraph into a string of longer and longer prefixes and specify how long to wait before each paragraph;
 * The last paragraph is always the full text.
 *
 * - A randomly selected segment from Latin letters, numbers, punctuation marks, and each character [Limits.latinMs]; Each character in Chinese, Japanese, and Korean scripts, etc. [Limits.cjkMs],
 *   Several connected ([Limits.cjkGroup]) appear on screen together;
 * - After each paragraph, there is an opportunity to pause multiple times ([Limits.pauseChance], with punctuation and spaces doubled);
 * - When there are many characters, several characters are combined into a paragraph, up to [Limits.maxSteps] segments; If the total duration exceeds [Limits.maxTotalMs], each segment is proportionally shortened, and long messages will not last a few minutes.
 * - Do not split a character: proxy pairs, combination diacritics, variant selectors, and zero-width connection emoticon sequences all count as one character in the preceding one.
 *
 * [Instant] Write the entire text at once, without waiting ("fast," testing, or for callers who do not require rhythm).
 */
class TypingPacing(private val random: Random?, val limits: Limits = Limits()) {
    /** Duration: milliseconds. */
    data class Limits(
        val latinMs: LongRange = 60L..170L,
        val cjkMs: LongRange = 160L..380L,
        val cjkGroup: IntRange = 1..3,
        val pauseChance: Double = 0.05,
        val pauseMs: LongRange = 300L..900L,
        val maxSteps: Int = 40,
        val maxTotalMs: Long = 6_000L,
    ) {
        companion object {
            /** Apps that limit browsing speed (and all apps when "human"): type slower, pause more, and long messages up to 12 seconds. */
            val CAREFUL = Limits(
                latinMs = 90L..230L, cjkMs = 220L..520L, pauseChance = 0.1, pauseMs = 500L..1_400L, maxSteps = 60, maxTotalMs = 12_000L,
            )
        }
    }

    /** Paragraph: After [delayMs], the input box will show the first [end] UTF-16 units of the entire text. */
    data class Step(val end: Int, val delayMs: Long)

    /** Rhythmic (not [Instant]). */
    val paced: Boolean get() = random != null

    /** Arrange [text] into segments; [Instant], and when empty, there is only one paragraph (full text, unequal). */
    fun plan(text: String): List<Step> {
        val r = random ?: return listOf(Step(text.length, 0))
        val units = units(text)
        if (units.size <= 1) return listOf(Step(text.length, Pace.pick(r, limits.latinMs)))
        val per = ceil(units.size.toDouble() / limits.maxSteps).toInt().coerceAtLeast(1)
        val steps = mutableListOf<Step>()
        var i = 0
        while (i < units.size) {
            // Chinese, Japanese, and Korean characters are displayed one word at a time by input method (several connected characters do not cross into other characters); If there are many words, at least per word paragraph
            val group = if (isCjk(text, units[i])) {
                val want = Pace.pick(r, limits.cjkGroup)
                var k = 1
                while (k < want && i + k < units.size && isCjk(text, units[i + k])) k++
                k
            } else 1
            val upto = minOf(i + maxOf(group, per), units.size)
            var wait = 0L
            for (j in i until upto) wait += Pace.pick(r, if (isCjk(text, units[j])) limits.cjkMs else limits.latinMs)
            val end = if (upto == units.size) text.length else units[upto]
            val last = text.codePointBefore(end)
            val boundary = Character.isWhitespace(last) || isPunctuation(last)
            if (r.nextDouble() < limits.pauseChance * (if (boundary) 2 else 1)) wait += Pace.pick(r, limits.pauseMs)
            steps += Step(end, wait)
            i = upto
        }
        val total = steps.sumOf { it.delayMs }
        if (total <= limits.maxTotalMs) return steps
        val scale = limits.maxTotalMs.toDouble() / total
        return steps.map { it.copy(delayMs = (it.delayMs * scale).roundToLong()) }
    }

    /**
     * The rhythm used for this input box: password box ([secret]) without paragraphs (cannot read back the original text, cannot verify half a passage); You need to paste to receive the input web page box ([web])
     * No segmentation (the app cannot receive the text you write). These two types are written at once as usual ([Instant]], and the rest follow this rhythm.
     */
    fun forField(web: Boolean, secret: Boolean): TypingPacing = if (web || secret) Instant else this

    /**
     * Write the [1] prefix into [field] one by one, leaving the entire paragraph for the caller (write the whole paragraph and read back for verification). After the pause in the last paragraph, return.
     * After writing the first paragraph, read back to verify: If the box does not accept half-sections (read back incorrectly, cannot be read) or cannot be written, it immediately stops and returns false. The caller writes the entire text at once as usual.
     * Returns true after writing all prefixes; If not segmented ([Instant], only one character), nothing is written and returns false.
     */
    suspend fun leadIn(field: TextField, text: String, sleep: suspend (Long) -> Unit = { delay(it) }): Boolean {
        val steps = plan(text)
        if (steps.size < 2) return false
        for ((k, s) in steps.dropLast(1).withIndex()) {
            sleep(s.delayMs)
            val prefix = text.substring(0, s.end)
            if (!field.write(prefix)) return false
            if (k == 0) {
                val back = field.read() ?: return false
                if (back.filterNot { it.isWhitespace() } != prefix.filterNot { it.isWhitespace() }) return false
            }
        }
        sleep(steps.last().delayMs)
        return true
    }

    companion object {
        /** Write the entire text at once. */
        val Instant = TypingPacing(null)

        /** The rhythm of a person typing; [random] Can be replaced with fixed seeds (testing). */
        fun human(random: Random = Random.Default, limits: Limits = Limits()) = TypingPacing(random, limits)

        /** The starting point of each word in [text] (UTF-16 subscript): proxy pair, diacritic, variant selector, zero-width join sequence, and the preceding word count as one. */
        internal fun units(text: String): List<Int> {
            val out = mutableListOf<Int>()
            var i = 0
            var joinNext = false
            while (i < text.length) {
                val cp = text.codePointAt(i)
                val attach = out.isNotEmpty() && (joinNext || attaches(cp))
                if (!attach) out += i
                joinNext = cp == ZWJ
                i += Character.charCount(cp)
            }
            return out
        }

        private const val ZWJ = 0x200D

        private fun attaches(cp: Int): Boolean = when (Character.getType(cp)) {
            Character.NON_SPACING_MARK.toInt(), Character.ENCLOSING_MARK.toInt(), Character.COMBINING_SPACING_MARK.toInt() -> true
            else -> cp == ZWJ || cp in 0xFE00..0xFE0F || cp in 0x1F3FB..0x1F3FF
        }

        private fun isCjk(text: String, at: Int): Boolean = when (Character.UnicodeScript.of(text.codePointAt(at))) {
            Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA, Character.UnicodeScript.HANGUL -> true
            else -> false
        }

        private fun isPunctuation(cp: Int): Boolean = when (Character.getType(cp)) {
            Character.CONNECTOR_PUNCTUATION.toInt(), Character.DASH_PUNCTUATION.toInt(), Character.START_PUNCTUATION.toInt(),
            Character.END_PUNCTUATION.toInt(), Character.INITIAL_QUOTE_PUNCTUATION.toInt(), Character.FINAL_QUOTE_PUNCTUATION.toInt(),
            Character.OTHER_PUNCTUATION.toInt() -> true
            else -> false
        }
    }
}
