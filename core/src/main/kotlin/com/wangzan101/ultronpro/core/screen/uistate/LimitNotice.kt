package com.wangzan101.ultronpro.core.screen.uistate

/**
 * The new "to the ceiling" post-action: today's number is run out, too often, and tomorrow's.
 * Only recognize short text that appears after the action (prompt bar, pop-up window, page pop-up box): text that is on the screen before the action (explanatory text, help page) is not counted.
 * Long paragraphs do not count. Don’t recognize it by website or app, only by the method.
 */
object LimitNotice {
    /** Remove whitespace and case-insensitive when comparing. */
    val WORDS = listOf(
        "The number of times has been used up", "The number of times has been used up", "The opportunity has been used up", "The quota has been used up", "The upper limit has been reached", "The upper limit has been reached", "The upper limit has been reached", "The upper limit has been exceeded", "The upper limit has been exceeded",
        "Come again tomorrow", "Come again tomorrow", "Try again tomorrow", "Try again tomorrow", "Operation too frequent", "Operation too frequent", "Operation too frequent", "Request too frequent", "Access too frequent",
        "limitreached", "reachedthelimit", "reachedyourlimit", "reachedthedailylimit", "reachedyourdailylimit", "dailylimit",
        "tryagaintomorrow", "comebacktomorrow", "toomanyrequests", "doingthattoooften",
    )

    /** The phrase "over the daily delivery limit" is a few words in the middle. */
    private val REACHED = Regex("[ Laughing ] ,!")

    /** The upper limit of "short text" (net of blank words): hints, a sentence or two in a bullet window. */
    private const val MAX_CHARS = 120

    /** [before] is the screen before the action (if it cannot be read, it is null, and everything on the screen is considered new); returns the newly appeared sentence, if it is not, it is null. */
    fun find(before: ScreenSnapshot?, after: ScreenSnapshot?): String? {
        after ?: return null
        val earlier = before?.let(::texts).orEmpty().map(::compact).toSet()
        return texts(after).firstOrNull { t ->
            val c = compact(t)
            c.length <= MAX_CHARS && c !in earlier && (WORDS.any { it in c } || REACHED.containsMatchIn(c))
        }?.trim()
    }

    private fun texts(s: ScreenSnapshot): List<String> =
        s.elements.filter { !it.editable && !it.hint && it.name.isNotBlank() }.map { it.name } + listOfNotNull(s.web?.dialog?.message)

    private fun compact(t: String) = t.filterNot(Char::isWhitespace).lowercase()
}
