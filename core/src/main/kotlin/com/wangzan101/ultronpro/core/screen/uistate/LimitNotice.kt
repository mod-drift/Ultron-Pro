package com.wangzan101.ultronpro.core.screen.uistate

/**
 * After the action, new expressions like "limit reached" appeared on the interface: used up today's attempts, too frequent, and "try again tomorrow."
 * Short text that only appears after recognizing actions (such as prompt bars, pop-ups, or page pop-ups): Text on screen before the action (description text, help page) does not count.
 * Long paragraphs don't count. Not by websites or apps, but only by the legal statements.
 */
object LimitNotice {
    /** Remove spaces and case insensitivity during comparison. */
    val WORDS = listOf(
        "The number of attempts has been exhausted", "Run out of times", "The opportunity was exhausted", "The quota has been exhausted", "Limit reached", "Limit reached", "Reach the upper limit", "Exceeding the limit", "Exceeding the limit",
        "Come back tomorrow", "Come again tomorrow", "Try again tomorrow", "and will try again tomorrow", "Operations are too frequent", "Operations are too frequent", "Frequent operations", "Requests are too frequent", "Visits are too frequent",
        "limitreached", "reachedthelimit", "reachedyourlimit", "reachedthedailylimit", "reachedyourdailylimit", "dailylimit",
        "tryagaintomorrow", "comebacktomorrow", "toomanyrequests", "doingthattoooften",
    )

    /** Phrases like "communication limit reached" or "exceeding daily delivery limit" are inserted with a few words. */
    private val REACHED = Regex("(\u5df2\u8fbe|\u8fbe\u5230|\u8d85\u8fc7|\u8d85\u51fa)[^\uff0c,\u3002.!\uff01?\uff1f]{0,6}\u4e0a\u9650")

    /** Calculate the upper limit for "short text" (the number of characters after removing spaces): one or two sentences in the prompt bar or pop-up. */
    private const val MAX_CHARS = 120

    /** [before] is the screen before the action (if not read, it is null, and then all screens are considered new); Returns the newly appearing sentence, without null. */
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
