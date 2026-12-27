package com.wangzan101.ultronpro.core.prompt

import com.wangzan101.ultronpro.core.model.TokenEstimate

/**
 * Personality Prompt Layer: Fixed sentences ([PersonaStyle]) corresponding to interface options, plus a user-written main text, placed after identity, guidelines, general rules, and before each skill description.
 * Fixed beginning and end at `prompts/persona/layer.md`: It indicates what the personality can and cannot change, and clearly states that the personality is not the user's message.
 * No actions can be authorized. The text resembling the label in the body will be escaped, and control characters and bidi control characters will be removed. The length is capped by the token.
 * Zero-width connectors are kept (used for Persian writing and combined expressions), so when recognizing tags, invisible characters like these are allowed between letters.
 *
 * If no personality is selected, or if all options in the personality are default and the body is empty, [layer] returns null. The system prompt is the same byte as if this feature is not available.
 */
object PersonaPrompt {
    const val MAX_NAME = 40
    /** Assistant's default self-designation. */
    const val DEFAULT_NICKNAME = "ULTRON-PRO"
    /** The most words used for address are this many words (by code point). */
    const val MAX_NICKNAME = 16
    const val MAX_PROMPT_CHARS = 4_000
    /** The main text is hard limit for prompt words; The storage layer is limited again by character, which is used to prevent bypass. */
    const val MAX_PROMPT_TOKENS = 3_000

    private val NEWLINES = Regex("[\\r\\n]+")
    /** `persona` Seven letters, with two adjacent characters allowed to be sandwiched (zero-width space, zero-width connector, soft hyphen, ......). */
    private const val SPLIT_WORD = """p\p{Cf}*e\p{Cf}*r\p{Cf}*s\p{Cf}*o\p{Cf}*n\p{Cf}*a"""
    /** Text on the label appearance: half-width or full-width angle brackets, slashes can have spaces before and after them, words can be broken down by invisible characters. */
    private val TAG_LIKE = Regex("""(?i)[<\uFF1C]\s*/?[\s\p{Cf}]*$SPLIT_WORD(?![\p{L}\p{N}_])[^>\uFF1E]*[>\uFF1E]""")
    /** Controls for changing display direction: ALM, LRM, RLM, embed/overlay (U+202A–202E), isolation (U+2066–2069). */
    private val BIDI = Regex("[\\u061C\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069]")

    /** Fixed sentence of the option: key → original text (`prompts/persona/style.md`, same format as feedback file). */
    private val styleText: Map<String, String> by lazy { Feedback.parse(Prompts.read("persona/style.md")).toMap() }

    /**
     * The layer that was assembled. The sentence in the option is placed first (one line per item, with a "-" added in front), the main text written by the user comes after, and a blank line in the middle;
     * Only the body is the same byte as before adding options. If all options are default and the body is empty, no sapping options are available, return null.
     */
    fun layer(
        name: String, body: String, style: PersonaStyle = PersonaStyle.DEFAULT, assistant: String = DEFAULT_NICKNAME,
    ): String? {
        val n = escapeName(name)
        val own = content(body, style)
        if (own.isBlank()) return null
        return Prompts.fill(Prompts.read("persona/layer.md"), mapOf("name" to n, "body" to own, "assistant" to nickname(assistant)))
    }

    /**
     * The section in the personality block that belongs to this set of personalities: the sentence in the options plus the user-written (cleaned) text matches exactly the one inserted in [layer].
     * Use it to color this segment separately from the fixed head and tail during interface preview. If neither is missing, it is an empty thread.
     */
    fun content(body: String, style: PersonaStyle = PersonaStyle.DEFAULT): String =
        listOf(styleLines(style), cleanBody(body)).filter { it.isNotBlank() }.joinToString("\n\n")

    /**
     * Salutation: The assistant's self-designation, followed by a fixed identity sentence (outside the personality block's fence), so only the characters that should be in the name are retained:
     * Letters, numbers, combination marks, spaces, as well as hyphens, spaces, and the zero-width unhyphens used in Persian; Remove everything else.
     * Consecutive blanks merged into one space, up to [MAX_NICKNAME] characters; If the cleaning is empty, use [DEFAULT_NICKNAME].
     */
    fun nickname(raw: String?): String {
        val kept = StringBuilder()
        var i = 0
        val text = raw.orEmpty()
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            when {
                Character.isLetterOrDigit(cp) || cp in NICKNAME_MARKS -> kept.appendCodePoint(cp)
                Character.getType(cp).toByte() in COMBINING -> kept.appendCodePoint(cp)
                Character.isWhitespace(cp) -> kept.append(' ')
            }
        }
        val collapsed = kept.toString().replace(Regex(" +"), " ").trim()
        val clipped = if (collapsed.codePointCount(0, collapsed.length) <= MAX_NICKNAME) collapsed
        else collapsed.substring(0, collapsed.offsetByCodePoints(0, MAX_NICKNAME)).trim()
        return clipped.ifEmpty { DEFAULT_NICKNAME }
    }

    /** Can the user-entered address be used as is: leaving blanks is allowed (the default); otherwise, the cleaning before and after must be the same (no words removed or truncated). The interface prompts accordingly. */
    fun nicknameAccepted(raw: String): Boolean = raw.isBlank() || nickname(raw) == raw.trim().replace(Regex("\\s+"), " ")

    private val NICKNAME_MARKS = setOf('-'.code, '\u00b7'.code, '\u30fb'.code, 0x200C)
    private val COMBINING = setOf(Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK)

    /** The rows corresponding to the options; All default strings are empty. The sentences are the code itself and are not cleaned. */
    internal fun styleLines(style: PersonaStyle): String =
        style.keys().joinToString("\n") { key -> "- " + checkNotNull(styleText[key]) { "missing persona style $key" } }

    /** All keys in style.md (check for testing: each option has a value line, no redundancies). */
    internal val styleKeys: Set<String> get() = styleText.keys

    /** Name with `name="…"` attribute: first remove line breaks, control characters, and bidi control characters, limit length, then escape to prevent truncated entities from remaining in the attribute. */
    internal fun escapeName(name: String): String = name.trim()
        .replace(NEWLINES, " ")
        .filterNot { it.isISOControl() }
        .replace(BIDI, "")
        .take(MAX_NAME)
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

    /** Main text: Remove control characters and bidi control characters, escape tag-like text, then safely truncate with token. */
    internal fun cleanBody(body: String): String {
        val text = body.trim()
            .filterNot { it.isISOControl() && it != '\n' && it != '\t' }
            .replace(BIDI, "")
            .replace(TAG_LIKE) { m -> m.value.replace(Regex("[<\uFF1C]"), "&lt;").replace(Regex("[>\uFF1E]"), "&gt;") }
        return TokenEstimate.clip(text, MAX_PROMPT_TOKENS)
    }
}
