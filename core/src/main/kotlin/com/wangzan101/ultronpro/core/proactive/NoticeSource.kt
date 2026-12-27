package com.wangzan101.ultronpro.core.proactive

import java.time.ZoneId

/**
 * Source for reading the notice (read-only): the original text and paragraph summaries of the two days' notices, as well as summaries for each day, week, and month (keep them longer than the original, keep the monthly summaries for two years). Provided by the app (see ProactiveRuntime): only available when active ability is enabled;
 * Tools that do not provide time-reading notifications do not appear. Only the apps selected by the user are provided.
 */
interface NoticeSource {
    val zone: ZoneId

    /** What time is it now ("Today" and "Yesterday" count as it and [[[0]]). */
    fun now(): Long = System.currentTimeMillis()

    /** App name (read from the system by package name, not from notifications). */
    fun appLabel(packageName: String): String

    /**
     * [fromMs] (including) to [toMs] (not included) The original text and paragraph summary of the notice.
     * Cannot read (tasks were closed while running, stored copies temporarily cannot be read, waited too long) is null: cannot be interpreted as "Nothing received during this time."
     */
    suspend fun read(fromMs: Long, toMs: Long): NoticeView?

    /**
     * The summaries of the existing days (weeks, months), with the new coming first; Sentences that only the app has selected based on are still selected. It cannot be read as null (same as [read]).
     */
    suspend fun digests(level: DigestLevel): DigestsView?
}

/** Which level is summarized: day, week, month. */
enum class DigestLevel { Day, Week, Month }

/**
 * A summary read to the task: [start] to [end] are the days it governs (epoch days, both ends count); [partial] is set to true when that period is not yet over
 * "Up to now" ([madeAtMs] refers to how long it has been done); [lines] is the qualified sentence, along with which app (package name) each sentence comes from.
 * [leftOut]: How many sentences in the next level that you can't let go of or haven't seen while doing this one (greater than 0 means the whole sentence wasn't written exactly as it is).
 */
class DigestView(val start: Long, val end: Long, val madeAtMs: Long, val partial: Boolean, val lines: List<DigestViewLine>, val leftOut: Int = 0)

class DigestViewLine(val text: String, val apps: List<String>)

/** [withheldLines]: There are several sentences (only counts) that were not given because the app no longer selects them. */
class DigestsView(val digests: List<DigestView>, val withheldLines: Int = 0)

/**
 * [sinceMs] is when the notification record became complete (earlier records were not there, or some were squeezed out because there were too many); [entries] is the original text of the notice (from old to new),
 * [notes] is a segmental summary of this period (from old to new). The text is written by other apps or others (segmentation and summarization is done by the model).
 * [withheldApps]: How many apps have notified you during this period but haven't given them (only the number given).
 * [notesUnavailable]: The paragraph summary cannot be read at this moment—[notes] is empty, but that is "not knowing," not "none."
 */
class NoticeView(
    val sinceMs: Long, val entries: List<NoticeEntry>, val notes: List<DigestNote>, val withheldApps: Int = 0,
    val notesUnavailable: Boolean = false,
)
