package com.wangzan101.ultronpro.core.proactive

/**
 * When the user clicks the alert, ULTRON-PRO writes the message in the conversation: listing several notifications deemed worthy of reminders. Pure function, untuned model; A fixed few sentences ([Copy]) are given by the app according to the interface language.
 *
 * This message will be displayed in Markdown (both on the dialog page and in the floating window). The text in the notice was written by someone else: always cleaned and truncated first ([NoticeFilter.clean]),
 * Then the meaningful symbols in Markdown are escaped ([plain]), and placed in quotation marks (not at the beginning of the line: links, images, titles, and lists written in notifications) are just words,
 * You can't click or set up the board. How it is treated when handed over to the model is not a matter of concern here (see [com.wangzan101.ultronpro.core.agent.NoticeTurn]).
 */
object NoticeTalk {
    /** How many items can be listed in a single message (newest first); The extra ones only mention a few more. */
    const val ITEMS_MAX = 6
    const val APP_MAX = 40
    const val TITLE_MAX = 60
    const val TEXT_MAX = 200
    const val REASON_MAX = 80

    /**
     * [app] is the app name read from the system by package name, [time] is the time the app is ordered; [title] (Conversation name), [text] (That sentence, who said it in the group)
     * From the notification, [reason] is the reason the model writes.
     */
    data class Item(val app: String, val time: String, val title: String, val text: String, val reason: String)

    /** Fixed sentences: beginning ([intro], parameter is the number of items listed), reason line ([[reason], parameter is reason), unlisted ([more], parameter is the number of items), end. */
    class Copy(val intro: (Int) -> String, val reason: (String) -> String, val more: (Int) -> String, val outro: String)

    /**
     * The message you wrote and the number of messages actually listed inside ([shown]: the first few of those submitted). Only those listed can be counted as viewed:
     * Keep the ones you haven't listed; next time you open it, you can list them again. The number of messages is given by the person writing the message; those who refuse to use it will have to calculate it again.
     */
    class Composed(val text: String, val shown: Int)

    /** [items] New first, listing the previous [ITEMS_MAX] entries; Returns null when empty (nothing to say). */
    fun compose(items: List<Item>, copy: Copy): Composed? {
        if (items.isEmpty()) return null
        val shown = items.take(ITEMS_MAX)
        val text = buildString {
            append(copy.intro(shown.size))
            shown.forEachIndexed { i, it ->
                append("\n\n")
                // First line: Which app, which session (notification title: People, Group, or "Inbound Notification"), and the time
                val title = field(it.title, TITLE_MAX)
                append("**").append(i + 1).append(". ").append(field(it.app, APP_MAX))
                if (title.isNotEmpty()) append(" · ").append(title)
                if (it.time.isNotBlank()) append(" · ").append(field(it.time, APP_MAX))
                append("**")
                // Line 2: That sentence (who said it in the group chat)
                val text = field(it.text, TEXT_MAX)
                if (text.isNotEmpty()) append('\n').append('\u201c').append(text).append('\u201d')
                val reason = field(it.reason, REASON_MAX)
                if (reason.isNotEmpty()) append('\n').append(copy.reason(reason))
            }
            if (items.size > shown.size) append("\n\n").append(copy.more(items.size - shown.size))
            append("\n\n").append(copy.outro)
        }
        return Composed(text, shown.size)
    }

    private fun field(s: String, max: Int): String = plain(NoticeFilter.clean(s, max))

    // Symbols that work in Markdown (CommonMark plus table, strikethrough): adding a backslash before it is just text
    private const val SPECIAL = "\\`*_[]<>&~#|"

    /** Escape meaningful Markdown symbols from [s]; [s] should already be a line (cleaned). */
    fun plain(s: String): String = buildString(s.length + 8) {
        for (ch in s) {
            if (ch in SPECIAL) append('\\')
            append(ch)
        }
    }
}
