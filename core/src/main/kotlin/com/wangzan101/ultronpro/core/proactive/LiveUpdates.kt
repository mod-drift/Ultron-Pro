package com.wangzan101.ultronpro.core.proactive

/**
 * Recognize "status display": the same notification is repeatedly sent by the app, changing a few words each time—navigation "turn right after 300 meters," how many stops are left for delivery, score, countdown.
 * They are not individual matters; if you accept one item every time you change characters, within minutes there are hundreds of useless items, all of which are judgments, summaries, and notifications in the original text.
 *
 * Resident, front-end service, non-purgable, and categories labeled as navigation or progress, [NoticeFilter] are no longer accepted. This section deals with those with nothing marked:
 * On the real device, the navigation announcement from a map app is just a regular clearable notification, no categories, silent, and resent every two or three seconds.
 * The only thing you can recognize is "how frequently you repost," so you only look at that, not which app or what the title says:
 * - Silent notification ([NoticeRecord.silent]): Resent to [SILENT_POSTS] within one minute;
 * - Notifications that speak out: resend to [LOUD_POSTS] times per minute (messages can't be sent this frequently).
 * After recognizing it, I didn't take back the keys until it went quiet [QUIET_MS].
 *
 * Chats don't count: a session notification is basically an update with a single sentence. Conversation-styled messages, emails, social categories, and broken down according to chat style
 * ([NoticeRecord.group] Not for emptiness) I don't look at all. Chat apps without these markers and untested require a button for a minute to be displayed as status bars
 * (Its notifications are set by the user to be silent as [[[0]])
 *
 * Only in memory, no trade; Press the notification key to recognize, with a maximum of [capacity] keys. Not thread-safe: used on the ProactiveRuntime serial coroutine.
 */
class LiveUpdates(private val capacity: Int = 200) {
    enum class Verdict {
        /** Collect as usual. */
        Normal,
        /** This repost caused it to be recognized as showing status: this one is not accepted, and the previous ones it just collected should also be removed. */
        BecameLive,
        /** It has already been recognized as a status display: Not accepted. */
        Live,
    }

    private class Track(var lastPostedAtMs: Long = Long.MIN_VALUE, val posts: ArrayDeque<Long> = ArrayDeque(), var liveUntilMs: Long = Long.MIN_VALUE)

    private val tracks = object : LinkedHashMap<String, Track>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Track>) = size > capacity
    }

    /** [record] is cleaned and disassembled. If you send it the same time (same time as the sender), watch it again, and don't count it as an extra time. */
    fun observe(record: NoticeRecord): Verdict {
        if (conversation(record)) return Verdict.Normal
        val at = record.postedAtMs
        val t = tracks.getOrPut(record.key) { Track() }
        // The clock was turned back many times: the old memories couldn't compare, so I started over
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
     * The user clicks and crosses out the notification on this key: this entry ends here, and the next entry on the same key is counted from the beginning (those previously recognized as status displays are also recognized).
     * Otherwise: many apps share a notification button for all push notifications, and several unrelated notifications handled by users will be counted as "reposting the same notification."
     * Apps that revert and repost themselves don't count (most likely reposts); only users who do so do the same. If the real status shows are crossed out and then reposted, counting to the number of times it will still be recognized.
     */
    fun ended(key: String) {
        tracks.remove(key)
    }

    fun clear() = tracks.clear()

    companion object {
        /** Window for counting reposts. */
        const val WINDOW_MS = 60_000L
        /** Silent notifications: The number of times the notification is resent in the window counts as the status is displayed. */
        const val SILENT_POSTS = 4
        /** Notifications that will be spoken: How many times the window reposts counts. */
        const val LOUD_POSTS = 12
        /** After recognizing the status display, it was quiet for so long before returning to the usual collection. */
        const val QUIET_MS = 5 * 60_000L

        private val CONVERSATION_CATEGORIES = setOf("msg", "email", "social")

        /** This is a session notification (with a single phrase to update it as it is). */
        internal fun conversation(r: NoticeRecord): Boolean =
            r.conversation || r.messages.isNotEmpty() || r.group != null || r.category in CONVERSATION_CATEGORIES
    }
}
