package com.wangzan101.ultronpro.core.proactive

/**
 * All the adjustable numbers from the circulars are here. They're provisional: something that comes out of the real thing first, and then it's changed.
 */
object LearnTuning {
    // ---- Collect and send ----
    /** The maximum number of events left in the memory (the oldest ones that have been summarized will be discarded first when it is full). */
    const val BUFFER_CAP = 200
    /** Maximum number of items in a batch (only one App, the oldest one is sent first). */
    const val BATCH_MAX = 12
    /** When an app has accumulated so many items that have not been summarized, it is time to publish them. */
    const val DUE_COUNT = 12
    /** Or the oldest one that has not been summarized has been so long (only read when something happens, not from time to time). */
    const val DUE_AGE_MS = 30 * 60_000L
    /** How long to wait for a request at most. */
    const val TIMEOUT_MS = 30_000L
    /**
     * After a batch is not summarized, how long will it take to wait before sending the next batch: it will be extended step by step according to the number of consecutive failures, and then it will be the last level (the same set of duration is used for judgment).
     * Irregular: Even after arriving at a certain time, you have to wait for the next thing to happen before watching.
     */
    val FAILURE_HOLD_MS: List<Long> = listOf(2 * 60_000L, 5 * 60_000L, 15 * 60_000L, 30 * 60_000L)

    /** How long to pause after [failures] consecutive failures (starting from 1). */
    fun failureHoldMs(failures: Int): Long = FAILURE_HOLD_MS[(failures - 1).coerceIn(0, FAILURE_HOLD_MS.lastIndex)]

    /** The length of the title and text of the notification sent to the model. */
    const val TITLE_MAX = 120
    const val TEXT_MAX = 200
    /**
     * The same notification (same key) and the same text, if it appears again after being quiet for so long, it will be considered a new one. The chat app will resend the same notification every time it comes.
     * That is not new; but the same sentence (day greetings, regular service alerts) sent the next day is new, and the subject and contact person are to be saved "for days."
     * Half-day: a much longer interval than when a notice is repeated, and a much shorter time than " once a day". The buffer sum-up is calculated from the last time it was reissued (which is not always included);
     * The original notice is counted from the last time (no place is written "last appearance").
     */
    const val REPEAT_WINDOW_MS = 12 * 3_600_000L
    /** In the message list of a notification, summarize the most recent ones (new ones first). */
    const val NEW_LINES_MAX = 5

    // ----Reply verification ----
    /** The maximum number of existing topics that can be shown to the model in one request (from high to low by intensity × retention). */
    const val EXISTING_MAX = 30
    /** Maximum number of replies can be recognized at one time. */
    const val SIGNALS_MAX = 8
    /** The longest topic name (UTF-16 unit). */
    const val LABEL_MAX = 24

    // ---- Topic pool ----
    /** Maximum number of different days recorded under each App (only the most recent ones are kept). */
    const val DAYS_PER_APP = 60
    /** The maximum number of Apps that can be remembered for a topic (excluding the App that has not appeared for the longest time). */
    const val APPS_PER_TOPIC = 20
    /** The user clicks it once, how much the intensity is increased. */
    const val OPENED_BONUS = 0.5
    /** If the user crosses it out once, the intensity is reduced by how much (the intensity is not less than 0). */
    const val DISMISSED_PENALTY = 0.25
    /** Time scale of forgetting: S = so many days × (1 + intensity); the more often something is proven, the slower it is forgotten (Ebbinghaus/MemoryBank’s idea). */
    const val STABILITY_DAYS = 7.0
    /** Save exp(-Δt / S) if it is lower than this number, it will be discarded during the next sorting. */
    const val FORGET_BELOW = 0.1
    /** The maximum number of topics that can be retained in the topic pool; if there are more, the one with the lowest strength × retention will be discarded first. */
    const val POOL_CAP = 300
    /** It's only "established" when it comes to at least a few different days. */
    const val ESTABLISHED_DAYS = 2

    // ----Contacts and relationships ----
    /**
     * How to calculate contact identity (see [ContactIdentity]): only look at the session name. It has been verified on the real machine that the notification button is not one for each session - the notification id of some chat apps
     * It is added upwards, and the same group will change its key every once in a while; if the key is included, each time the key is changed in the same group, there will be one more contact, and no one can save enough days.
     */
    val CONTACT_ID = ContactIdStrategy.Title
    /** The maximum number of contacts that can be recognized in one reply. */
    const val CONTACTS_MAX = 6
    /** The longest display name (UTF-16 unit). */
    const val CONTACT_NAME_MAX = 40
    /** How many different days can be recorded at most for each contact (only the most recent ones are retained; tickets of each type and relationship are also recorded on a day-by-day basis, and only this many are retained). */
    const val CONTACT_DAYS = 60
    /** Each contact can be connected to a maximum of several topics (if there are more, the earliest one will be lost). */
    const val CONTACT_TOPICS = 12
    /** It is only on a few different days that the "established" contact is present. */
    const val CONTACT_ESTABLISHED_DAYS = 3
    /** Displays the guessed relationship if at least several different days have been voted on it. */
    const val RELATION_MIN_DAYS = 2
    /** The maximum number of contacts to retain; if there are more, the ones with the lowest intensity × retention will be discarded first (those with relationships set by the user will not be discarded). */
    const val CONTACT_CAP = 300
    /** The most important of the topics that have been deleted are those that have been deleted (more than one lost). */
    const val TOPIC_BLOCKED_CAP = 500
    /** The maximum number of merged topic names to remember (the oldest one will be lost if there are more; see [TopicPool.merge]). */
    const val TOPIC_MERGED_CAP = 500
    /** id remembers how many (more than one lost) identities. */
    const val CONTACT_BLOCKED_CAP = 500

    // - Summary of the information on the day: 1 level, sub-total -
    /** Up to several paragraphs of original notification text in a batch (there is only one App, the oldest one is sent first). Bigger than a batch of summarizing topics: just a few sentences here. */
    const val NOTES_BATCH_MAX = 20
    /** When an app has accumulated so many paragraphs that have not been summarized before, it is time to publish it. */
    const val NOTES_DUE_COUNT = 20
    /** Or the oldest section has passed so long (only read when something happens, not from time to time). */
    const val NOTES_DUE_AGE_MS = 2 * 3_600_000L
    /** A maximum of a few sentences can be recognized in one reply. */
    const val NOTES_MAX = 10
    /** The maximum number of sentences (UTF-16 units). On the real machine, 120 is too short: there's only one group discussion that says "show something," and who will say what, what the conclusions are. */
    const val NOTE_MAX = 240
    /** How many days to keep for segmented summary (used before weekly summary is completed). */
    const val NOTES_KEEP_DAYS = 8L

    // ---- News summary of the day: Level 2, summary of the day ----
    /** The maximum number of sentences to be summarized in one request (if there are more, only the latest ones will be included). */
    const val DAY_NOTES_MAX = 60
    /** How many sentences are the most summarized on the day and how long is each sentence? */
    const val DAY_LINES_MAX = 15
    const val DAY_LINE_MAX = 300
    /**
     * What is the maximum length of a summary (day, week, month): mainly [BRIEF_MAX_CJK] characters in Chinese, Japanese and Korean characters, and one word in other characters takes up several letters.
     * Relaxed to [BRIEF_MAX]. If it exceeds the limit, it will be cut off.
     */
    const val BRIEF_MAX_CJK = 50
    const val BRIEF_MAX = 120
    /** How many days to keep for daily summary (used for weekly and monthly summary). */
    const val DAYS_KEEP = 35L
    /**
     * When does the "to date" wrap up automatically when it's not over? (Putting user not to go): At least the new sentence that was written after the last one
     * [TODAY_AUTO_MIN_NOTES] sentences, and either there are already [TODAY_AUTO_READY_NOTES] sentences, or the earliest one among them is waiting
     * [TODAY_AUTO_WAIT_MS];At least the last one. [TODAY_AUTO_INTERVAL_MS](It's only three or four times a day.,Don't spend it on rewriting.)。
     * Just like everything else, only glance when something happens, no timer.
     */
    const val TODAY_AUTO_MIN_NOTES = 2
    const val TODAY_AUTO_READY_NOTES = 5
    const val TODAY_AUTO_WAIT_MS = 2 * 3_600_000L
    const val TODAY_AUTO_INTERVAL_MS = 4 * 3_600_000L
    /** The maximum number of attempts to summarize the same day in one process (don’t keep trying if you can’t understand the reply). */
    const val DAY_TRIES_MAX = 3

    // - Summary of the current day ' s message: 3 level (week), 4 level (month) -
    /** The maximum number of words that can be added to the sentences at the next level in a request; if more words are exceeded, each copy will be taken in turn, and the top one will be retained for each copy. */
    const val SPAN_INPUT_CHARS = 16_000
    /** How many sentences can be summarized at most by week and month, and how long can each sentence be? */
    const val SPAN_LINES_MAX = 20
    const val SPAN_LINE_MAX = 300
    /** How long to wait for weekly and monthly summary requests: The input is much longer than other batches, and 30 seconds is not enough for slower models to read. */
    const val SPAN_TIMEOUT_MS = 90_000L
    /** How many days are left in the weekly summary (26 weeks). */
    const val WEEKS_KEEP_DAYS = 182L
    /** How many days are left in the month (two years). */
    const val MONTHS_KEEP_DAYS = 730L
    /** The maximum number of times the summary of the same week (same month) can be tried in one process. */
    const val SPAN_TRIES_MAX = 3

    const val DAY_MS = 86_400_000L
}
