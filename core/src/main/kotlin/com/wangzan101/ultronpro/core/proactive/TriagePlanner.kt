package com.wangzan101.ultronpro.core.proactive

import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId

/**
 * A notification (key) determines the result at a certain issuance time. If the key issuance time changes (notification updates), it no longer counts; Keys that have been judged will have a cooldown period after updating
 * (See [TriagePlanner.cooldownMs]), and when the point is reached, the interface will continue to display the old result.
 */
sealed interface TriageMark {
    val postedAtMs: Long

    data class Done(override val postedAtMs: Long, val verdict: TriageVerdict) : TriageMark
    /** That batch of requests failed; It does not automatically retry; wait for the user to click "Try again." */
    data class Failed(override val postedAtMs: Long) : TriageMark
}

/** Should we issue a batch now? */
sealed interface TriagePlan {
    data class Send(val packageName: String) : TriagePlan
    /** If there are any issues to be decided, wait for the app to compile them, or notifications that have been judged are on cooldown or have new content; Go to [atMs] (the earliest one) and then look again. */
    data class WaitUntil(val atMs: Long) : TriagePlan
    data class Idle(val why: Why) : TriagePlan

    enum class Why { Locked, Nothing, BudgetUsedUp, Busy, InFlight }
}

/** Pending judgment for an app: the time and number of messages you first saw pending judgment. */
data class PendingApp(val firstAtMs: Long, val count: Int)

/** Several numbers on the interface: pending judgment (excluding those currently being published), judged, failed, publishing, cooled (new content will appear after judgment, not yet time to judge again). */
data class TriageCounts(val pending: Int = 0, val judged: Int = 0, val failed: Int = 0, val sending: Int = 0, val cooling: Int = 0)

/**
 * Status of judgment: which notifications are pending, batch by app, daily "remind" session limits per app, results of each item, "retry failed ones." Pure logic,
 * Do not touch anything outside of time; Each time the caller (the serial coroutine in the app) changes, first [sync] inbox, then asks [plan].
 * The result is only in memory, following the inbox: keys missing in the inbox are also lost. The notification text must only be submitted via [begin] and will not be saved here.
 *
 * Only one batch is being issued at a time; When the screen is locked or closed, the caller cancels the request and [abort]; this batch remains pending judgment and is not considered a failure.
 *
 * Cooldown: Chat apps resend the same notification (same key) every time they come in. After a key is checked, the update doesn't wait for immediate confirmation; it waits until the cooldown ends
 * (Counting from this judgment; The duration depends only on our own judgment and the number of attempts, see [cooldownMs]; If it is deemed worthy of reminders or updated during the request period, you can ignore or record it,
 * See [finish]), and only when new content is available do I wait for judgment and proceed with the usual approval. Each request brings along the text accumulated during this period. Cooling is not timed: the arrival point is given by [plan].
 * [TriagePlan.WaitUntil], the caller only times when unlocked.
 * Once the user handles this (the inbox no longer has this key: open, cross off, stop checking this app, clear it), they forget about its cooldown and count, and count the same key again from now on.
 *
 * If you fail, pause for a while: failed requests still count toward the daily request count, and if the model is broken, plus chats that keep talking, it will be sent every 20 seconds.
 * After a batch of failures, the number of consecutive failed times per key is paused for 2, 5, 15, or 30 minutes ([[BACKOFF_MS]), and updates during the pause period are not subject to judgment (the interface still shows "Failure Judgment",
 * Counting the failed numbers); Only when new content is available do they proceed with the usual review and re-evaluation; without new content, it is always a failure and no automatic retry. If you succeed once, the failure count is reset to zero.
 * "Try again" means sending it immediately regardless of whether the pause is finished; If you fail again, you will stop again from the number of times you add one.
 * New keys (other keys in this app are idle) are sent as usual: when the model fails, each new session still sends a request, which is acceptable and has a daily request cap as a backup.
 */
class TriagePlanner(
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val windowMs: Long = WINDOW_MS,
    private val batchMax: Int = NoticeTriage.MAX_BATCH,
    /** Each app can remind you of up to several different sessions per day; Default [SURFACE_CAP_PER_APP]. */
    private val surfaceCap: Int = SURFACE_CAP_PER_APP,
) {

    private val marks = HashMap<String, TriageMark>()
    /** The cooldown of keys that have passed or failed (pause for failure), and keep them separate from [marks]; Throw away any missing keys in your inbox. */
    private val cools = HashMap<String, Cool>()
    /** The most recent time [sync] / [[plan] is counted by clicking the point where the cooldown has not reached the limit. */
    private var nowMs = Long.MIN_VALUE
    private val firstAt = HashMap<String, Long>()
    private var records: List<NoticeRecord> = emptyList()
    private var history: Map<String, List<NoticeLine>> = emptyMap()
    /** The batch being sent: (key, sending time), and its app. */
    private var inFlight: List<Pair<String, Long>>? = null
    private var inFlightPackage: String? = null
    /**
     * Today, apps have been identified as "worth notifying" notification buttons (only the key's fingerprint is stored in memory); Counted by session, the same key is again judged as worth reminding and no longer occupies the slot.
     * Separate the record from [marks], resulting in the keys being cleared, keys disappearing from the inbox and then returning, without resetting the limit.
     */
    private val surfaced = HashMap<String, HashSet<Long>>()
    private var surfacedDay = Long.MIN_VALUE
    /** Discover proactive capabilities when requesting the day the budget runs out; No more that day. */
    private var budgetOutDay: Long? = null

    /** What the inbox looks like now; Remove results and cooldowns that are no longer in the inbox, note the time when the cooldown key first contains new content, and the earliest time each app has to be determined. */
    fun sync(snapshot: NoticeInbox.Snapshot, nowMs: Long) {
        records = snapshot.records
        history = snapshot.history
        val keys = records.mapTo(HashSet()) { it.key }
        marks.keys.retainAll(keys)
        cools.keys.retainAll(keys)
        // Keys processed by the user during the request are not recorded as results (the same key is replaced by a new one and should not be cooled down).
        inFlight = inFlight?.filter { it.first in keys }
        for (r in records) {
            val c = cools[r.key] ?: continue
            if (c.newerAtMs == null && mark(r) == null && !sending(r)) cools[r.key] = c.copy(newerAtMs = nowMs)
        }
        refresh(nowMs)
    }

    /** The result of this record (this issuance time); If there is none, or even earlier, it is null. */
    fun mark(record: NoticeRecord): TriageMark? = marks[record.key]?.takeIf { it.postedAtMs == record.postedAtMs }

    /** For a copy of the existing result, give it to the interface as: [TriageMark.postedAtMs] The result recorded above is the current result, and the result from the previous time when the new content is recorded before the previous record. */
    fun marks(): Map<String, TriageMark> = HashMap(marks)

    /** Pending judgment: This issuance time has not yet resulted, is not being sent, and is not cooling down. */
    fun pending(): List<NoticeRecord> = records.filter { unjudged(it) && !cooling(it) }

    /** Cooling: After a judgment, new content will be added, but it's not time to judge again. */
    fun cooling(): List<NoticeRecord> = records.filter { unjudged(it) && cooling(it) }

    fun pendingApps(): Map<String, PendingApp> = pending().groupBy { it.packageName }
        .mapValues { (pkg, list) -> PendingApp(firstAt[pkg] ?: Long.MAX_VALUE, list.size) }

    fun counts(): TriageCounts {
        var judged = 0
        var failed = 0
        for (r in records) when (mark(r)) {
            is TriageMark.Done -> judged++
            is TriageMark.Failed -> failed++
            null -> {}
        }
        // If the game stops after a failed judgment and new content appears, the interface still fails, counting as failures
        val (heldFailed, cooling) = cooling().partition { marks[it.key] is TriageMark.Failed }
        return TriageCounts(pending().size, judged, failed + heldFailed.size, inFlight?.size ?: 0, cooling.size)
    }

    val inFlightNow: Boolean get() = inFlight != null

    /** Which app is the batch being released; No issue is null. */
    val inFlightApp: String? get() = inFlightPackage

    /** What to do now. [budgetLeft] Is there enough in the ledger; The day you find out when you request it ([budgetExhausted]) is also considered insufficient. */
    fun plan(unlocked: Boolean, busy: Boolean, budgetLeft: Boolean, nowMs: Long): TriagePlan {
        refresh(nowMs)
        if (unlocked && inFlight != null) return TriagePlan.Idle(TriagePlan.Why.InFlight)
        val left = budgetLeft && budgetOutDay != dayOf(nowMs)
        val wake = cooling().mapNotNull { cools[it.key]?.untilMs }.minOrNull()
        return decide(unlocked, busy, left, pendingApps(), nowMs, windowMs, batchMax, wake)
    }

    /** A batch of [packageName] is being issued: its earliest at most [batchMax] entries to be determined, along with their respective sequences. */
    fun begin(packageName: String): List<TriageItem> {
        check(inFlight == null) { "one batch at a time" }
        val batch = pending().filter { it.packageName == packageName }.sortedBy { it.postedAtMs }.take(batchMax)
        if (batch.isEmpty()) return emptyList()
        inFlight = batch.map { it.key to it.postedAtMs }
        inFlightPackage = packageName
        // This time, the new content has been handed over; Subsequent new content counts as a separate starting point
        batch.forEach { r -> cools[r.key]?.let { cools[r.key] = it.copy(newerAtMs = null) } }
        return batch.map { TriageItem(it, history[it.key].orEmpty()) }
    }

    /**
     * This critique ends: only remember what's still in the inbox; This app classifies sessions as worthy of reminders (different keys) on the same day. When the limit is reached, new keys are again marked as worthy of reminders
     * Ignore notes (built-in instructions); The keys already calculated today are still reminded as before. The result was recorded in the one I sent
     * In terms of dispatch time; If the request period is updated, the cooldown will still start now (otherwise, chats that keep talking will have to start over each batch). New content will be judged only when the cooldown is up.
     * At this point, it is judged as worthy of reminder, but the new release time does not match, and the reminder does not come out ([NoticeHints] only recognizes the correct time. The cooldown is ignored and recorded as the timeframe for each level.
     * Do not click [SURFACE_COOLDOWN_MS] for "already marked".
     * First, [sync] once before the inbox changes during the request period count.
     */
    fun finish(verdicts: Map<String, TriageVerdict>, nowMs: Long) {
        val batch = takeBatch() ?: return
        val pkg = inFlightPackage.also { inFlightPackage = null } ?: return
        rollDay(nowMs)
        for ((key, posted) in batch) {
            val record = records.firstOrNull { it.key == key } ?: continue
            var v = verdicts[key] ?: TriageVerdict(TriageDecision.Ignore, note = TriageNote.NoVerdict)
            if (v.decision == TriageDecision.Surface) {
                val seen = surfaced.getOrPut(pkg) { HashSet() }
                val h = fingerprint(key)
                if (h !in seen) {
                    if (seen.size >= surfaceCap) v = TriageVerdict(TriageDecision.Ignore, note = TriageNote.SurfaceCapped)
                    else seen += h
                }
            }
            marks[key] = TriageMark.Done(posted, v)
            val n = (cools[key]?.verdicts ?: 0) + 1
            val updated = record.postedAtMs != posted
            val wait = if (updated && v.decision == TriageDecision.Surface) cooldownMs(TriageDecision.Ignore, n)
                else cooldownMs(v.decision, n)
            // Confirmed successful: Failure count clears to zero
            cools[key] = Cool(nowMs + wait, n, newerAtMs = nowMs.takeIf { updated })
        }
    }

    /**
     * This batch of requests failed ([nowMs] is the failure time): those still in the inbox are marked as failed (recorded on the sending time) and will no longer be sent automatically;
     * Each key is pressed for consecutive failures and pauses for a period ([failureHoldMs]), and updates during the pause period are not subject to judgment. The number of checks remains unchanged.
     */
    fun fail(nowMs: Long) {
        val batch = takeBatch() ?: return
        inFlightPackage = null
        for ((key, posted) in batch) {
            val record = records.firstOrNull { it.key == key } ?: continue
            marks[key] = TriageMark.Failed(posted)
            val c = cools[key]
            val f = (c?.failures ?: 0) + 1
            cools[key] = Cool(nowMs + failureHoldMs(f), c?.verdicts ?: 0, nowMs.takeIf { record.postedAtMs != posted }, f)
        }
    }

    /** If this batch is not issued (locked screen, canceled after closing, or budget exhausted): it remains as usual and is not considered a failure. */
    fun abort() {
        inFlight = null
        inFlightPackage = null
    }

    /** When requesting, it was found that the budget was exhausted: this batch remained pending judgment and would not be issued that day. */
    fun budgetExhausted(nowMs: Long) {
        abort()
        budgetOutDay = dayOf(nowMs)
    }

    /** The user changed the budget: no longer counting "used up today," recalculating according to the ledger. */
    fun clearBudgetLatch() {
        budgetOutDay = null
    }

    fun budgetLatched(nowMs: Long): Boolean = budgetOutDay == dayOf(nowMs)

    /**
     * "Retry if the judgment fails": Failed (including those that are paused or with new content) are re-judged, no need to wait for approval, and regardless of whether the pause is finished after failure;
     * Each time you click, you only try once more (if you fail again, it fails again, and you stop again from the number of failures plus one). Return a few.
     */
    fun retryFailed(nowMs: Long): Int {
        val failed = records.filter { marks[it.key] is TriageMark.Failed }
        failed.forEach { r ->
            marks.remove(r.key)
            cools[r.key]?.let { cools[r.key] = it.copy(untilMs = minOf(it.untilMs, nowMs)) }
        }
        failed.map { it.packageName }.toSet().forEach { pkg ->
            firstAt[pkg] = minOf(firstAt[pkg] ?: Long.MAX_VALUE, nowMs - windowMs)
        }
        return failed.size
    }

    /** When functions or judgments are disabled: all results, cooldowns, and timing start points are left unchanged; Keep the daily limit count (turn off on the same day and reactivate without resetting). */
    fun clear() {
        marks.clear()
        cools.clear()
        firstAt.clear()
        records = emptyList()
        history = emptyMap()
        abort()
    }

    /**
     * Press [now] to update the starting point of each app's batch (the key for cooldown to point also becomes pending judgment here, and it also counts when [plan]). There is a key to new content during cooldown,
     * The starting point is the one that ends the cooldown and the first time you see new content: the one locked at the right time, and after unlocking, you don't have to wait anymore; Updates that come after cooling down are still waiting for the usual patches.
     */
    private fun refresh(now: Long) {
        nowMs = now
        val pending = pending()
        // The starting point of the app being released is also kept: after this batch is canceled (locked), it remains pending judgment, and after unlocking, no need to wait again
        val apps = pending.mapTo(HashSet()) { it.packageName } + listOfNotNull(inFlightPackage)
        firstAt.keys.retainAll(apps)
        for (r in pending) {
            val start = cools[r.key]?.let { c -> maxOf(c.untilMs, c.newerAtMs ?: now) } ?: now
            firstAt[r.packageName] = minOf(firstAt[r.packageName] ?: Long.MAX_VALUE, start)
        }
        inFlightPackage?.let { firstAt.putIfAbsent(it, now) }
    }

    /** The timing of this release hasn't been decided yet, and it's not being sent again. */
    private fun unjudged(r: NoticeRecord) = mark(r) == null && !sending(r)

    private fun cooling(r: NoticeRecord) = (cools[r.key]?.untilMs ?: Long.MIN_VALUE) > nowMs

    private fun takeBatch(): List<Pair<String, Long>>? = inFlight.also { inFlight = null }

    private fun sending(r: NoticeRecord) = inFlight?.any { it.first == r.key && it.second == r.postedAtMs } == true

    private fun dayOf(ms: Long): Long = Instant.ofEpochMilli(ms).atZone(zone()).toLocalDate().toEpochDay()

    /** Fingerprint of the notification key (the first 8 bytes of SHA-256): the key itself is not included in the count. */
    private fun fingerprint(key: String): Long {
        val d = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        var h = 0L
        for (i in 0 until 8) h = (h shl 8) or (d[i].toLong() and 0xFF)
        return h
    }

    private fun rollDay(nowMs: Long) {
        val d = dayOf(nowMs)
        if (d != surfacedDay) { surfacedDay = d; surfaced.clear() }
    }

    /**
     * Cooling of a key: [untilMs] to the point (counted as the most recent check or failure); [verdicts] The number of times the user has successfully judged it while it hasn't been handled;
     * [newerAtMs] is the time when new content is first seen during cooldown (no new content is null); [failures] This is how many consecutive failures have occurred since the last successful verdict.
     */
    private data class Cool(val untilMs: Long, val verdicts: Int, val newerAtMs: Long? = null, val failures: Int = 0)

    companion object {
        /** An app has its first clause, and after deciding, how long does it take to gather a batch? */
        const val WINDOW_MS = 20_000L
        /** Each app can be marked as "worth reminding" for up to several sessions per day (different notification keys). */
        const val SURFACE_CAP_PER_APP = 20

        private const val MINUTE_MS = 60_000L
        /** Cooldown after being marked as "worth reminding": Already marked, the latest text can be seen by users themselves. */
        const val SURFACE_COOLDOWN_MS = 30 * MINUTE_MS
        /** The cooldown after being marked as ignored or noted, is extended step by step according to the number of times the user has not processed it, and after that, it is always the final level. */
        val BACKOFF_MS: List<Long> = listOf(2 * MINUTE_MS, 5 * MINUTE_MS, 15 * MINUTE_MS, 30 * MINUTE_MS)

        /** After a key hits [verdicts] (starting from 1) as [decision], how long must it be cooled down before it is judged again? We only look at our own judgments and the number of times, not the notification content. */
        fun cooldownMs(decision: TriageDecision, verdicts: Int): Long =
            if (decision == TriageDecision.Surface) SURFACE_COOLDOWN_MS
            else BACKOFF_MS[(verdicts - 1).coerceIn(0, BACKOFF_MS.lastIndex)]

        /** How long to stop after a key fails for the [failures] consecutive time (starting from 1): use the same set of durations as Ignore and Record. */
        fun failureHoldMs(failures: Int): Long = BACKOFF_MS[(failures - 1).coerceIn(0, BACKOFF_MS.lastIndex)]

        /**
         * Should I post a batch: pure functions. Lock in doing nothing (and don't keep track of time); No issues to be determined, budgets exhausted, or tasks in progress;
         * Otherwise, if you have enough [batchMax] bars or wait for the earliest app to fill [[windowMs]; None of them arrived, so they waited for the earliest arrival.
         * [coolingUntilMs] is the earliest time in the cooldown for new content (if not null, it must be later than [nowMs]); if only it exists, you have to wait until then to check it.
         * When gathering the pie, wait for the first to arrive.
         */
        fun decide(
            unlocked: Boolean, busy: Boolean, budgetLeft: Boolean, pending: Map<String, PendingApp>, nowMs: Long,
            windowMs: Long = WINDOW_MS, batchMax: Int = NoticeTriage.MAX_BATCH, coolingUntilMs: Long? = null,
        ): TriagePlan {
            if (!unlocked) return TriagePlan.Idle(TriagePlan.Why.Locked)
            if (pending.isEmpty() && coolingUntilMs == null) return TriagePlan.Idle(TriagePlan.Why.Nothing)
            if (!budgetLeft) return TriagePlan.Idle(TriagePlan.Why.BudgetUsedUp)
            if (busy) return TriagePlan.Idle(TriagePlan.Why.Busy)
            val ready = pending.filter { (_, p) -> p.count >= batchMax || nowMs - p.firstAtMs >= windowMs }
            ready.minByOrNull { it.value.firstAtMs }?.let { return TriagePlan.Send(it.key) }
            val windowEnd = pending.values.minOfOrNull { it.firstAtMs + windowMs }
            return TriagePlan.WaitUntil(listOfNotNull(windowEnd, coolingUntilMs).min())
        }
    }
}
