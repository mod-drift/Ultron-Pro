package com.wangzan101.ultronpro.core.proactive

import java.time.ZoneId

/**
 * Sources for task reading notifications (read-only): the original text and segmented summary of the notifications of the past two days, as well as the saved summaries of each day, week, and month (retained longer than the original text, and the monthly summary is retained for two years). Given by App (see ProactiveRuntime): only available when active ability is on;
 * The tool for reading notifications does not appear when not given. Only the apps selected by the user are given.
 */
interface NoticeSource {
    val zone: ZoneId

    /** What time is it? (Today, yesterday, counting it and [zone]?) */
    fun now(): Long = System.currentTimeMillis()

    /** The name of the App (read from the system by package name, not from notifications). */
    fun appLabel(packageName: String): String

    /**
     * The original text and segmented summary of the notification between [fromMs] (inclusive) to [toMs] (exclusive).
     * The fact that null: cannot read (the mission was closed off while running, the one that was kept was not read at all, too long) is that null: cannot be considered as "not receiving anything during this time."
     */
    suspend fun read(fromMs: Long, toMs: Long): NoticeView?

    /**
     * Summarize the saved days (weeks, months), the new ones first; only the sentences based on the App are still selected. If it cannot be read, it is null (same as [read]).
     */
    suspend fun digests(level: DigestLevel): DigestsView?
}

/** Which level of summary: day, week, month. */
enum class DigestLevel { Day, Week, Month }

/**
 * A summary of reading for tasks: [start] to [end] are the days it manages (epoch day, both ends are counted); [partial] is true when it is done before that period of time has passed.
 * "[madeAtMs]" (when did it happen? ); KK1KT is a sentence that is given enough to come from, and which one comes from, App.
 * [leftOut]: How many next-level sentences I couldn’t put down and didn’t see when I was doing this part (greater than 0 means that I didn’t write them all in this part).
 */
class DigestView(val start: Long, val end: Long, val madeAtMs: Long, val partial: Boolean, val lines: List<DigestViewLine>, val leftOut: Int = 0)

class DigestViewLine(val text: String, val apps: List<String>)

/** [withheldLines]: How many sentences are not given because the based App is no longer selected (only the number is given). */
class DigestsView(val digests: List<DigestView>, val withheldLines: Int = 0)

/**
 * [sinceMs] is when the notification record is complete (there is no earlier, or part of it is squeezed out because there are too many); [entries] is the original text of the notification (from old to new),
 * [notes] is a segmented summary of this period (from old to new). The text is all written by other apps and others (the segmented summary is written according to the model).
 * [withheldApps]: How many apps were notified but not shown during this period (only the number is given).
 * [notesUnavailable]: The split is not read at this point - [notes] is empty, but it's "not known" and not "not "not."
 */
class NoticeView(
    val sinceMs: Long, val entries: List<NoticeEntry>, val notes: List<DigestNote>, val withheldApps: Int = 0,
    val notesUnavailable: Boolean = false,
)
