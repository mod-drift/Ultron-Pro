package com.wangzan101.ultronpro.core.prompt

import com.wangzan101.ultronpro.core.model.TokenEstimate

/**
 * Personal Phrasing Layer:Fixed sentence for interface options([PersonaStyle])Add a text written by the user,Scramble it in identity.、Guidelines、After the general rule,Before the competency statements。
 * Fixed End in `prompts/persona/layer.md`:It means what can be changed.、Can't change what?,And it's clear that personality is not a user's message.、
 * No action authorized.。The text of the label in the text will be transposed.,Control Characters and bidi The controller will be removed.,Length Press token With ceiling。
 * Keep the zero-wide connector.(The Persian language and the combination of expression.),So when you identify a label, you allow the letters to be wrapped in such invisible characters.。
 *
 * Unselect Personality、or the Mangrey option is all default and the text is empty [layer] Back null,The system hint is consistent with the byte when this feature is not available。
 */
object PersonaPrompt {
    const val MAX_NAME = 40
    /** Assistant default self-proclaimed。 */
    const val DEFAULT_NICKNAME = "UltronPro"
    /** You can call me that many words.(Press the number point.)。 */
    const val MAX_NICKNAME = 16
    const val MAX_PROMPT_CHARS = 4_000
    /** Hard limit for text to spell in the hint;Relimited the memory by character,It's a perimeter.。 */
    const val MAX_PROMPT_TOKENS = 3_000

    private val NEWLINES = Regex("[\\r\\n]+")
    /** `persona` Seven letters.,Allows the character to be formatted between the adjacent two(Zero wide spaces、Zero-wide connectors、Soft hyphen……)。 */
    private const val SPLIT_WORD = """p\p{Cf}*e\p{Cf}*r\p{Cf}*s\p{Cf}*o\p{Cf}*n\p{Cf}*a"""
    /** Text of label:Half-angle or full-angle pointer brackets,There's a blank in the slash.,Words can be removed by invisible characters。 */
    private val TAG_LIKE = Regex("""(?i)[<\uFF1C]\s*/?[\s\p{Cf}]*$SPLIT_WORD(?![\p{L}\p{N}_])[^>\uFF1E]*[>\uFF1E]""")
    /** Change the control for displaying direction:ALM、LRM、RLM、Embedded/Overwrite(U+202A–202E)、Segregation(U+2066–2069)。 */
    private val BIDI = Regex("[\\u061C\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069]")

    /** Fixed sentence for option:Keys → Original(`prompts/persona/style.md`,Format Same feedback Documentation)。 */
    private val styleText: Map<String, String> by lazy { Feedback.parse(Prompts.read("persona/style.md")).toMap() }

    /**
     * The one that's been worked out.。The option sentence is in front(Every line,- Let's go.「- 」),The user wrote the body behind,Empty Line in the Middle;
     * Only the text is the same as the byte before the addition of the option.。Options are all default and there is no peg to spell when the text is empty,Back null。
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
     * The part of the personality block that belongs to this group of people.:option with the text written by the user(I've cleaned it.),and [layer] It's got a whole lot of words in it.。
     * Use this to separate this section from the fixed end when the interface preview is available。Neither is always empty.。
     */
    fun content(body: String, style: PersonaStyle = PersonaStyle.DEFAULT): String =
        listOf(styleLines(style), cleanBody(body)).filter { it.isNotBlank() }.joinToString("\n\n")

    /**
     * Name:The assistant's self-proclaimed.,Enter a fixed identity sentence(Outside the wall of the personality block.),So leave only the characters that are in the name.:
     * Letters of various words、Numbers、Group Mark、Space,hyphens、Zero width and no hyphenation for interval and Persian;I'll take everything else off.。
     * Unsequent blank and in one space,Most [MAX_NICKNAME] One word.;It's empty after cleaning. [DEFAULT_NICKNAME]。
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

    /** Could user input name be used as it is?:Leave it.(It's the default.),Otherwise, the cleaning must be the same.(No words that were removed or intercepted.)。Interfaces with this hint。 */
    fun nicknameAccepted(raw: String): Boolean = raw.isBlank() || nickname(raw) == raw.trim().replace(Regex("\\s+"), " ")

    private val NICKNAME_MARKS = setOf('-'.code, '\u00b7'.code, '\u30fb'.code, 0x200C)
    private val COMBINING = setOf(Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK)

    /** The lines for the options;Empty string at all default。The sentence is coded.,No cleaning.。 */
    internal fun styleLines(style: PersonaStyle): String =
        style.keys().joinToString("\n") { key -> "- " + checkNotNull(styleText[key]) { "missing persona style $key" } }

    /** style.md All keys in(Check the tests.:Each option has a single sentence.,There's no need for that.)。 */
    internal val styleKeys: Set<String> get() = styleText.keys

    /** Name In `name="…"` Properties:Let's change the line.、Control Characters and bidi Controls,Long,And then change.,The entity that can't be cut is left in the attribute.。 */
    internal fun escapeName(name: String): String = name.trim()
        .replace(NEWLINES, " ")
        .filterNot { it.isISOControl() }
        .replace(BIDI, "")
        .take(MAX_NAME)
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

    /** Text:Remove Control Characters and bidi Controls,Text in the shape of a transposer label,Press again. token Security cut.。 */
    internal fun cleanBody(body: String): String {
        val text = body.trim()
            .filterNot { it.isISOControl() && it != '\n' && it != '\t' }
            .replace(BIDI, "")
            .replace(TAG_LIKE) { m -> m.value.replace(Regex("[<\uFF1C]"), "&lt;").replace(Regex("[>\uFF1E]"), "&gt;") }
        return TokenEstimate.clip(text, MAX_PROMPT_TOKENS)
    }
}
