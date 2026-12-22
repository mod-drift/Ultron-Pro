package com.wangzan101.ultronpro.core.prompt

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * That part of the personality determined by interface options. Each option that is not the default value corresponds to a fixed text in `prompts/persona/style.md`,
 * In the personality block, in front of the instructions written by the user; when all are default values, do not add a word.
 *
 * Intentionally few options: one basic style sets the tone, three three-level options for the three most commonly asked things (emoticons, answer length, details of progress instructions),
 * The rest is written into the command. They only fall within the scope of personality changes allowed by the fixed head: tone, answer length, how to write progress instructions, format preferences.
 * "Don't ask me "but I'm not an option" or "jumping check" or "corroboration" or "coercing" or "coercing" or "coercing" or "coercing".
 */
@Serializable
data class PersonaStyle(
    /** Basic style and tone. */
    val base: Base = Base.Default,
    /** Emoticons. */
    val emoji: Level = Level.Default,
    /** Answer length. */
    val length: Level = Level.Default,
    /** Detailed description of progress during service. */
    val progress: Level = Level.Default,
) {
    /** [wire] is the way it is written in save and configuration files, and is also the second half of the key in style.md. */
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

    /** The keys of the selected items in style.md are in a fixed order (the text spelled out by the same set of options is the same byte by byte). */
    internal fun keys(): List<String> = buildList {
        if (base != Base.Default) add("base.${base.wire}")
        for ((name, level) in levels()) if (level != Level.Default) add("$name.${level.wire}")
    }

    /** Three options: name → value, in the order on the interface. */
    fun levels(): List<Pair<String, Level>> = listOf("emoji" to emoji, "length" to length, "progress" to progress)

    companion object {
        val DEFAULT = PersonaStyle()
    }
}
