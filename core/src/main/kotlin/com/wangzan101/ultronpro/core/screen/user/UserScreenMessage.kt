package com.wangzan101.ultronpro.core.screen.user

/**
 * How to write a user's sentence containing their current screen: a single line '[[screen:<Number>]]', with the rest of the lines as a postscript (optional).
 * This sentence is normally saved in conversations, assigned tasks, used as interjections or answers; Dialogue pages and cards are drawn as screenshot bubbles accordingly, and when given to models, they are replaced with explanations (see [UserScreenPrompt]).
 */
object UserScreenMessage {
    private val LINE = Regex("^\\[\\[screen:([A-Za-z0-9_-]{1,64})]]$")

    /** In one sentence: [screens] is the screen number included (in order of appearance), [words] is the postscript (remove the first and last spaces, no empty strings). */
    data class Parsed(val screens: List<String>, val words: String) {
        val hasScreen: Boolean get() = screens.isNotEmpty()
    }

    fun line(id: String): String {
        require(LINE.matches("[[screen:$id]]")) { "bad screen id" }
        return "[[screen:$id]]"
    }

    /** The line on the screen is in front, with a postscript behind; When the postscript is empty, only that line appears. */
    fun compose(id: String, words: String): String = listOf(line(id), words.trim()).filter(String::isNotEmpty).joinToString("\n")

    fun parse(text: String): Parsed {
        val screens = mutableListOf<String>()
        val rest = mutableListOf<String>()
        for (l in text.lines()) {
            val m = LINE.matchEntire(l.trim())
            if (m != null) screens += m.groupValues[1] else rest += l
        }
        return Parsed(screens, if (screens.isEmpty()) text.trim() else rest.joinToString("\n").trim())
    }

    fun has(text: String): Boolean = text.lineSequence().any { LINE.matches(it.trim()) }
}
