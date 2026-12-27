package com.wangzan101.ultronpro.core.proactive

/**
 * All adjustable numbers "summarized from notifications" are concentrated here. All are tentative: first install the real device to see if the accumulated items look decent before making adjustments.
 */
object LearnTuning {
    // ---- Collect and Send ----
    /** How many events can be stored in memory at most (if full, discard the oldest summarized event first). */
    const val BUFFER_CAP = 200
    /** A batch can have at most a few items (only one app, the oldest one first). */
    const val BATCH_MAX = 12
    /** If an app has so many unsummarized posts, it's time to post them. */
    const val DUE_COUNT = 12
    /** Or perhaps the oldest unsummarized article has already been so long ago (only read when something happens, not at fixed times). */
    const val DUE_AGE_MS = 30 * 60_000L
    /** How long can you wait at most for a request? */
    const val TIMEOUT_MS = 30_000L
    /**
     * If a batch is not summarized, pause for a certain length before sending the next: the number of consecutive failures is extended step by step, and the rest are the final level (using the same set of durations as the judgment).
     * Irregular time: After the time is reached, you have to wait for the next event to watch.
     */
    val FAILURE_HOLD_MS: List<Long> = listOf(2 * 60_000L, 5 * 60_000L, 15 * 60_000L, 30 * 60_000L)

    /** How long to stop after the [failures] consecutive failure (starting from 1). */
    fun failureHoldMs(failures: Int): Long = FAILURE_HOLD_MS[(failures - 1).coerceIn(0, FAILURE_HOLD_MS.lastIndex)]

    /** The length of the notification sent to the model is the length of the subject and body text of each section. */
    const val TITLE_MAX = 120
    const val TEXT_MAX = 200
    /**
     * The same notification (same key) and the same text—if it appears again after such a long silence, it's considered a new time. The chat app reposts the same notification every time it sends a sentence,
     * That's not new; But the next day, the same message (daily greetings and regular service reminders) is a new one, and the topic and contacts need to be saved for "how many days they've been around."
     * Half a day: much longer than the interval when a notification is repeatedly resent and shorter than "once a day." Inductive buffers count from the most recent occurrence (those that have been reissued continuously are not counted);
     * The original notice text counts from the last time (there is no place to record "most recent appearance").
     */
    const val REPEAT_WINDOW_MS = 12 * 3_600_000L
    /** In a single notification message list, the most you can summarize are a few items you just saw this time (new ones take priority). */
    const val NEW_LINES_MAX = 5

    // ---- Reply Validation ----
    /** The maximum number of existing topics shown to the model in a single request (retained by intensity × from highest to lowest). */
    const val EXISTING_MAX = 30
    /** You can recognize a maximum of several replies at a time. */
    const val SIGNALS_MAX = 8
    /** Maximum length of topic name (UTF-16 units). */
    const val LABEL_MAX = 24

    // ---- Topic Pool ----
    /** How many different days can be recorded under each app (only the most recent ones). */
    const val DAYS_PER_APP = 60
    /** A topic can record evidence of how many apps you can use (if you add one, lose the app that hasn't appeared for the longest). */
    const val APPS_PER_TOPIC = 20
    /** Users have clicked once to see how much intensity they increased. */
    const val OPENED_BONUS = 0.5
    /** If the user crosses it off once, how much does the intensity decrease (not less than 0). */
    const val DISMISSED_PENALTY = 0.25
    /** Time scale for forgetting: S = so many days × (1 + intensity); The more often it is confirmed, the slower it is forgotten (Ebbinghaus / MemoryBank's idea). */
    const val STABILITY_DAYS = 7.0
    /** Keep exp(-Δt / S) below this value and discard it during the next round. */
    const val FORGET_BELOW = 0.1
    /** How many topics can be kept in the pool; If you have too many, drop the strength first × keep the lowest retention. */
    const val POOL_CAP = 300
    /** Only if it appears on several different days can it be considered 'established.' */
    const val ESTABLISHED_DAYS = 2

    // ---- Contacts and Relationships ----
    /**
     * How to calculate contact identity (see [ContactIdentity]): Only look at the session name. Verified on the actual device, the notification button is not a single session — some chat apps have notification IDs
     * It is added upward, changing keys every so often within the same group; If you count with keys, every time you change a key in the same group, you get another contact, and no one can save enough days.
     */
    val CONTACT_ID = ContactIdStrategy.Title
    /** You can recognize up to several contacts per reply. */
    const val CONTACTS_MAX = 6
    /** Maximum display name length (UTF-16 units). */
    const val CONTACT_NAME_MAX = 40
    /** Each contact can record the maximum number of different days (keep only the most recent ones; Tickets for each type and relationship are also kept according to the Tianji, and only this many are retained). */
    const val CONTACT_DAYS = 60
    /** Each contact can have up to several topics (if there are more, the earliest link is lost). */
    const val CONTACT_TOPICS = 12
    /** Only contacts who have appeared on several different days are considered "established." */
    const val CONTACT_ESTABLISHED_DAYS = 3
    /** Show the guessing relationship, and at least have been cast on several different days. */
    const val RELATION_MIN_DAYS = 2
    /** How many contacts can you keep at most; If you have more, first discard the strength × retain the lowest (don't lose those that have set relationships with the user). */
    const val CONTACT_CAP = 300
    /** After deletion, what is the maximum number of topic titles for 'No More Record' (if you add more, you lose the earliest one). */
    const val TOPIC_BLOCKED_CAP = 500
    /** What is the maximum number of topics to be merged and deleted (if you add more, you can discard the earliest ones; See [TopicPool.merge]). */
    const val TOPIC_MERGED_CAP = 500
    /** How many IDs can be recorded for "No Longer Recorded" (if you add more, the earliest one will be lost). */
    const val CONTACT_BLOCKED_CAP = 500

    // ---- Summary of Daily News: Level 1, Segment Summary ----
    /** A batch can have up to a few original notification paragraphs (only one app, oldest sent first). Bigger than a batch summarizing topics: just a few sentences here. */
    const val NOTES_BATCH_MAX = 20
    /** If an app accumulates so many paragraphs that haven't been summarized, it's time to post them. */
    const val NOTES_DUE_COUNT = 20
    /** Or perhaps its oldest section has been this long ago (only read when something happens, at random times). */
    const val NOTES_DUE_AGE_MS = 2 * 3_600_000L
    /** At most, you can reply a few sentences at a time. */
    const val NOTES_MAX = 10
    /** Maximum length per sentence (UTF-16 units). On real machines, 120 is too short: a group discussion is just "chatting about so-and-so," so you have to leave room for who said what and what the conclusion was. */
    const val NOTE_MAX = 240
    /** How many days should be reserved for segmental summarization (used before the weekly summary is completed). */
    const val NOTES_KEEP_DAYS = 8L

    // ---- Summary of Daily Information: Level 2, Summary of the Day ----
    /** The maximum number of sentences for a single request is a paragraph summary (if there are more, only the latest ones are included). */
    const val DAY_NOTES_MAX = 60
    /** The maximum summaries of the day are the maximum number of lines, and the maximum length of each sentence. */
    const val DAY_LINES_MAX = 15
    const val DAY_LINE_MAX = 300
    /**
     * A summary of the day, week, and month is the maximum length in a sentence: Mainly, for Chinese, Japanese, and Korean characters, each word occupies several letters,
     * Relax to [BRIEF_MAX]. If you exceed the limit, intercept it.
     */
    const val BRIEF_MAX_CJK = 50
    const val BRIEF_MAX = 120
    /** How many days should be kept for the day's summary (weekly and monthly summaries should be used). */
    const val DAYS_KEEP = 35L
    /**
     * If the day is not finished today, when will the daily summary of "up to now" be automatically done (users do not need to click): at least the sentences written after the previous one will be added
     * [TODAY_AUTO_MIN_NOTES] sentences, and either there already exists [TODAY_AUTO_READY_NOTES] sentences, or the earliest sentence among them
     * [TODAY_AUTO_WAIT_MS]; At least [TODAY_AUTO_INTERVAL_MS] from the previous one (do it three or four times a day, don't spend the budget on rewriting repeatedly).
     * Like others, it only glances at things when something happens, with no timer.
     */
    const val TODAY_AUTO_MIN_NOTES = 2
    const val TODAY_AUTO_READY_NOTES = 5
    const val TODAY_AUTO_WAIT_MS = 2 * 3_600_000L
    const val TODAY_AUTO_INTERVAL_MS = 4 * 3_600_000L
    /** On the same day, summarize the number of times you can try within a process at most (don't keep trying if you don't understand the reply). */
    const val DAY_TRIES_MAX = 3

    // ---- Summary of daily news: Level 3 (weekly), Level 4 (monthly) ----
    /** What is the maximum sum of sentences from the next level in a single request? If you exceed the limit, take turns taking each portion, keeping the one at the front of the line. */
    const val SPAN_INPUT_CHARS = 16_000
    /** Weekly and monthly summaries up to a maximum number of lines, and how long each sentence can be. */
    const val SPAN_LINES_MAX = 20
    const val SPAN_LINE_MAX = 300
    /** How long does weekly and monthly summation requests take: The input is much longer than other batches, and 30 seconds is not enough to finish reading a slightly slower model. */
    const val SPAN_TIMEOUT_MS = 90_000L
    /** Weekly induction shows how many days are left (26 weeks). */
    const val WEEKS_KEEP_DAYS = 182L
    /** Calculate how many days are left in the month (two years). */
    const val MONTHS_KEEP_DAYS = 730L
    /** Summarizing within the same week (or month) can be attempted at most several times within a process. */
    const val SPAN_TRIES_MAX = 3

    const val DAY_MS = 86_400_000L
}
