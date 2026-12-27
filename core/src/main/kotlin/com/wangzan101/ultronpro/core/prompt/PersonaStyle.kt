package com.wangzan101.ultronpro.core.prompt

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The part of the personality determined by interface options. Each option that is not the default corresponds to a fixed text sentence in `prompts/persona/style.md`,
 * Placed in personality blocks and before instructions written by the user; If all are default values, no sentences are added.
 *
 * Intentionally fewer options: a basic style sets the tone, with three three-level options managing the three most frequently asked changes (emojis, answer length, and the detail of progress notes).
 * The rest write instructions. They only fall within the scope of personality changes allowed by fixed headers: tone, response length, progress note writing, and formatting preferences.
 * "Ask me less" and "skip verification" are authorization and evidence rules and should not be made options.
 */
@Serializable
data class PersonaStyle(
    /** Basic style and tone. */
    val base: Base = Base.Default,
    /** Emojis. */
    val emoji: Level = Level.Default,
    /** Length of response. */
    val length: Level = Level.Default,
    /** Details of progress explanations during procedures. */
    val progress: Level = Level.Default,
) {
    /** [wire] is the way it is written in the save and configuration files, and it is also the latter half of the key in style.md. */
    @Serializable
    enum class Base(val wire: String) {
        @SerialName("default") Default("default"),
        @SerialName("crisp") Crisp("crisp"),
        @SerialName("warm") Warm("warm"),
        @SerialName("playful") Playful("playful"),
    }

    @Serializable
    enum class Level(val wire: String) {
        @SerialName("less") Less("less"),
        @SerialName("default") Default("default"),
        @SerialName("more") More("more"),
    }

    val isDefault: Boolean get() = this == DEFAULT

    /** The selected items are in the style.md key, with a fixed order (the text from the same set of options is identical byte-by-byte). */
    internal fun keys(): List<String> = buildList {
        if (base != Base.Default) add("base.${base.wire}")
        for ((name, level) in levels()) if (level != Level.Default) add("$name.${level.wire}")
    }

    /** Three-tier options: Name → Values in the order shown on the interface. */
    fun levels(): List<Pair<String, Level>> = listOf("emoji" to emoji, "length" to length, "progress" to progress)

    companion object {
        val DEFAULT = PersonaStyle()
    }
}
