package com.wangzan101.ultronpro.core.proactive

/**
 * Recognized as "state display": the same notification was reissued over and over again by App, with several words each time -- navigational "300 back right" -- and distributions with several stations, points, countdowns.
 * They are not one thing at a time. If you collect one sentence every time you change a word, there will be hundreds of useless things in a few minutes. Judgment, summary and notification are all in the original text.
 *
 * For permanent, front-end service, non-clearable, and categories with navigation or progress, [NoticeFilter] is no longer accepted. What’s in charge here are those that don’t have anything marked:
 * The navigation report of a map app seen on the real device is an ordinary clearable notification, has no category, is silent, and is resent every two or three seconds.
 * It's the only thing that can be said about it, "how dense it is." So look at it, not the App, what it says in the title:
 * - Silent notification ([NoticeRecord.silent]): Resent to [SILENT_POSTS] times in one minute;
 * - Audible notification: Resent to [LOUD_POSTS] times in one minute (human messages cannot be sent so densely).
 * After recognition, this key will not be accepted until it becomes quiet [QUIET_MS].
 *
 * Chat does not count: the notification of a conversation is originally updated once. With conversational style, the category is message/email/social, and has been split according to the chat writing method
 * ([NoticeRecord.group] is not empty) Do not look at it. For chat apps that do not have these marks and have not been tested, it will take [LOUD_POSTS] one keystroke per minute to be displayed as a status.
 * (Its notifications are [SILENT_POSTS] when the user sets them to silent).
 *
 * Only in the memory, not saved to disk; press the notification key to confirm, up to [capacity] keys will be remembered. Not thread-safe: Use it on the ProactiveRuntime serial coroutine.
 */
class LiveUpdates(private val capacity: Int = 200) {
    enum class Verdict {
        /** Collect as usual. */
        Normal,
        /** This resending made it recognized as a status display: this one is not accepted, and the ones just received before it should also be removed. */
        BecameLive,
        /** The recognized status is displayed: not accepted. */
        Live,
    }

    private class Track(var lastPostedAtMs: Long = Long.MIN_VALUE, val posts: ArrayDeque<Long> = ArrayDeque(), var liveUntilMs: Long = Long.MIN_VALUE)

    private val tracks = object : LinkedHashMap<String, Track>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Track>) = size > capacity
    }

    /** [record] is cleaned and disassembled. It will not be counted as more than once if you read it again if it is sent at the same time (same time of sending). */
    fun observe(record: NoticeRecord): Verdict {
        if (conversation(record)) return Verdict.Normal
        val at = record.postedAtMs
        val t = tracks.getOrPut(record.key) { Track() }
        // The clocks are being called back a lot: they were never compared
        if (at < t.lastPostedAtMs - WINDOW_MS) { t.posts.clear(); t.liveUntilMs = Long.MIN_VALUE; t.lastPostedAtMs = Long.MIN_VALUE }
        val live = at <= t.liveUntilMs
        if (at != t.lastPostedAtMs) {
            t.lastPostedAtMs = maxOf(t.lastPostedAtMs, at)
            t.posts.addLast(at)
            while (t.posts.isNotEmpty() && t.posts.first() < at - WINDOW_MS) t.posts.removeFirst()
            while (t.posts.size > LOUD_POSTS) t.posts.removeFirst()
        }
        if (live) {
            t.liveUntilMs = maxOf(t.liveUntilMs, at + QUIET_MS)
            return Verdict.Live
        }
        if (t.posts.size >= if (record.silent) SILENT_POSTS else LOUD_POSTS) {
            t.liveUntilMs = at + QUIET_MS
            return Verdict.BecameLive
        }
        return Verdict.Normal
    }

    /**
     * The user clicks on or crosses out the notification on this key: this one ends here, and the next one for the same key is counted from the beginning (the ones that were originally recognized as status display are also recognized again).
     * If not: many Apps are all sent with a single notice key, and several irrelevant notifications that the user has processed in one piece are counted as "same article re-is re-issued".
     * App does not count for its own withdrawal (mostly re-run), but only if the user moves it. The real state shows it's cut off and then focused on it, and then it's recognized again for the first few times.
     */
    fun ended(key: String) {
        tracks.remove(key)
    }

    fun clear() = tracks.clear()

    companion object {
        /** Window for counting the number of retransmissions. */
        const val WINDOW_MS = 60_000L
        /** Silent notification: The status will be displayed in the window after the number of resends. */
        const val SILENT_POSTS = 4
        /** Audible notification: The number of times the message is resent in the window counts. */
        const val LOUD_POSTS = 12
        /** After the recognition status is displayed, it takes a long time for it to be closed again as usual. */
        const val QUIET_MS = 5 * 60_000L

        private val CONVERSATION_CATEGORIES = setOf("msg", "email", "social")

        /** This is a session notification (update once is what it looks like). */
        internal fun conversation(r: NoticeRecord): Boolean =
            r.conversation || r.messages.isNotEmpty() || r.group != null || r.category in CONVERSATION_CATEGORIES
    }
}
