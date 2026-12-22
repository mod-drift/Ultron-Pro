package com.wangzan101.ultronpro.core.screen.user

/**
 * What does the user say when he's on his screen?:Alone. `[[screen:<Numbering>]]`,The rest of the lines are by-laws.(You can't.)。
 * This sentence is stored in conversations, tasks, as interruptions or responses as usual; dialogue pages and cards are drawn as screenshot bubbles accordingly, and are converted into instructions when given to models (see [UserScreenPrompt]).
 */
object UserScreenMessage {
    private val LINE = Regex("^\\[\\[screen:([A-Za-z0-9_-]{1,64})]]$")

    /** One sentence is broken down: [screens] is the screen number contained in it (in order of appearance), [words] is the postscript (remove the leading and trailing blanks, and if there is no empty string). */
    data class Parsed(val screens: List<String>, val words: String) {
        val hasScreen: Boolean get() = screens.isNotEmpty()
    }

    fun line(id: String): String {
        require(LINE.matches("[[screen:$id]]")) { "bad screen id" }
        return "[[screen:$id]]"
    }

    /** The line on the screen is in front, and the postscript is in the back; when the postscript is empty, there is only that line. */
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
