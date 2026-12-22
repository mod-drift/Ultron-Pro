package com.wangzan101.ultronpro.core.proactive

import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId

/**
 * The judgment result of a notification (key press) at a certain time. If the key issuance time changes (the notification is updated), it will no longer count; the key that has been judged will be cooled down for a while after being updated.
 * (See [TriagePlanner.cooldownMs]), it will be judged after reaching the point, and the interface will still display the old result during the cooling period.
 */
sealed interface TriageMark {
    val postedAtMs: Long

    data class Done(override val postedAtMs: Long, val verdict: TriageVerdict) : TriageMark
    /** The requests failed; they were not automatically retried, and the user point was "tried again". */
    data class Failed(override val postedAtMs: Long) : TriageMark
}

/** Should I send a batch now? */
sealed interface TriagePlan {
    data class Send(val packageName: String) : TriagePlan
    /** Those that have yet to be judged are waiting for the App to be compiled, or the notifications that have been judged are cooling down and have new content; go to [atMs] (the earliest one) to check again. */
    data class WaitUntil(val atMs: Long) : TriagePlan
    data class Idle(val why: Why) : TriagePlan

    enum class Why { Locked, Nothing, BudgetUsedUp, Busy, InFlight }
}

/** A certain app’s pending determination: the earliest time and number of items that it is pending for determination. */
data class PendingApp(val firstAtMs: Long, val count: Int)

/** Several numbers on the interface: to be judged (excluding what is being sent), judged, failed, being sent, cooling down (there is new content after the judgment, and it is not yet time to judge again). */
data class TriageCounts(val pending: Int = 0, val judged: Int = 0, val failed: Int = 0, val sending: Int = 0, val cooling: Int = 0)

/**
 * The status of the decision: which notifications are pending, which are divided according to App, the maximum number of sessions per App per day "recallable", the results of the articles, and "failures again"
 * Do not touch anything other than time; the caller (serial coroutine in the App) first [sync] the inbox every time there is a change, and then ask [plan].
 * The results are only in the memory and follow the inbox: if the key is missing from the inbox, the results will also be lost. The notification text is only handed over through [begin] and is not saved here.
 *
 * Only one batch is being sent at a time; when the screen is locked or turned off, the caller cancels the request and [abort], this batch is still pending and is not considered a failure.
 *
 * Cooling down: Chat apps will resend the same notification (same key) every time a sentence is spoken. After a key is judged, its update is not pending immediately, but waits until the cooldown ends.
 * (Counted from this judgment; the duration only depends on our own judgment and number of times, see [cooldownMs]; if it is judged to be worthy of reminder and updated during the request, press ignore and note it down,
 * See [finish]). When there is new content, it will be judged and approved as usual. The text saved during this period will be included in one request. The cooldown is not timed: the end point is given by [plan]
 * [TriagePlan.WaitUntil], the caller only times when unlocking.
 * After the user handles this item (the key is no longer in the inbox: click on it, cross it out, uncheck the app, clear it), the user will forget its cooling time and times, and the same key will be counted from the beginning in the future.
 *
 * There will be a pause even if it fails: failed requests will also be counted into the number of requests per day. A broken model plus a chat that has been talking will be sent every 20 seconds.
 * After a series of failures, each of these keys stopped the number of times they had failed in consecutive times, 2, 5, 15, 30 minutes ([BACKOFF_MS]), and updates during the stop were not subject to a decision (the interface is still a "failure to determine")
 * Counting the number of failures); when there is new content, it will be reviewed as usual. If there is no new content, it will always fail and will not be automatically retried. Once the judgment is successful, the number of failures will be reset to zero.
 * "Try again" is sent after "stop" and then again, and then again, again, again, again, again, again, again.
 * Brand new keys (other keys in this app are parked) will be sent in batches as usual: when the model is broken, one request will still be sent for each new session, which is acceptable, and there is a daily request limit.
 */
class TriagePlanner(
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val windowMs: Long = WINDOW_MS,
    private val batchMax: Int = NoticeTriage.MAX_BATCH,
    /** Each App can remind at most several different sessions per day; default [SURFACE_CAP_PER_APP]. */
    private val surfaceCap: Int = SURFACE_CAP_PER_APP,
) {

    private val marks = HashMap<String, TriageMark>()
    /** The cool down of keys that have been judged or failed (stop for a period if failed), and recorded separately from [marks]; keys that are no longer in the inbox are discarded together. */
    private val cools = HashMap<String, Cool>()
    /** The time of the latest [sync] / [plan]: Click it until the cooldown time is reached. */
    private var nowMs = Long.MIN_VALUE
    private val firstAt = HashMap<String, Long>()
    private var records: List<NoticeRecord> = emptyList()
    private var history: Map<String, List<NoticeLine>> = emptyMap()
    /** The batch being sent: (key, sending time), and its App. */
    private var inFlight: List<Pair<String, Long>>? = null
    private var inFlightPackage: String? = null
    /**
     * Today, each App has been given a "noticeable" key (prints only in memory); by session, the same key is no longer available.
     * and [marks] are recorded separately. The upper limit will not be reset if the result is cleared or the key disappears and comes back from the inbox.
     */
    private val surfaced = HashMap<String, HashSet<Long>>()
    private var surfacedDay = Long.MIN_VALUE
    /** The request was made on the day when the active capacity budget was exhausted; it was not issued that day. */
    private var budgetOutDay: Long? = null

    /** What the inbox looks like now; remove the results and cooldowns that are no longer in the inbox, note the first time the cooldown key has new content, and the earliest time each app needs to be judged. */
    fun sync(snapshot: NoticeInbox.Snapshot, nowMs: Long) {
        records = snapshot.records
        history = snapshot.history
        val keys = records.mapTo(HashSet()) { it.key }
        marks.keys.retainAll(keys)
        cools.keys.retainAll(keys)
        // The key that was disposed of by the user during the request is no longer recorded (and then the same key is a new one, and should not be cooled)
        inFlight = inFlight?.filter { it.first in keys }
        for (r in records) {
            val c = cools[r.key] ?: continue
            if (c.newerAtMs == null && mark(r) == null && !sending(r)) cools[r.key] = c.copy(newerAtMs = nowMs)
        }
        refresh(nowMs)
    }

    /** The result of this record (this issue time); if there is no one, or if it is an earlier time, it is null. */
    fun mark(record: NoticeRecord): TriageMark? = marks[record.key]?.takeIf { it.postedAtMs == record.postedAtMs }

    /** A copy of the existing results, used for the interface: [TriageMark.postedAtMs] The upper record is the result this time, and the older record is the result before there is new content. */
    fun marks(): Map<String, TriageMark> = HashMap(marks)

    /** To be determined: There is no result yet at this sending time, it is not being sent, and it is not cooling down. */
    fun pending(): List<NoticeRecord> = records.filter { unjudged(it) && !cooling(it) }

    /** Cooling down: After judging, there is new content, and it is not time to judge again. */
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
        // The number of people who stop after a trial, have new content, and fail on the interface is a failure
        val (heldFailed, cooling) = cooling().partition { marks[it.key] is TriageMark.Failed }
        return TriageCounts(pending().size, judged, failed + heldFailed.size, inFlight?.size ?: 0, cooling.size)
    }

    val inFlightNow: Boolean get() = inFlight != null

    /** Which app is the batch being sent to? If not being sent, it is null. */
    val inFlightApp: String? get() = inFlightPackage

    /** What to do now. [budgetLeft] is whether the ledger is enough; the day when the request is found to be exhausted ([budgetExhausted]) is not enough. */
    fun plan(unlocked: Boolean, busy: Boolean, budgetLeft: Boolean, nowMs: Long): TriagePlan {
        refresh(nowMs)
        if (unlocked && inFlight != null) return TriagePlan.Idle(TriagePlan.Why.InFlight)
        val left = budgetLeft && budgetOutDay != dayOf(nowMs)
        val wake = cooling().mapNotNull { cools[it.key]?.untilMs }.minOrNull()
        return decide(unlocked, busy, left, pendingApps(), nowMs, windowMs, batchMax, wake)
    }

    /** Start sending a batch of [packageName]: its earliest items are at most [batchMax] to be determined, together with their respective texts. */
    fun begin(packageName: String): List<TriageItem> {
        check(inFlight == null) { "one batch at a time" }
        val batch = pending().filter { it.packageName == packageName }.sortedBy { it.postedAtMs }.take(batchMax)
        if (batch.isEmpty()) return emptyList()
        inFlight = batch.map { it.key to it.postedAtMs }
        inFlightPackage = packageName
        // This time, the new content is handed over; then the new content is taken as a starting point
        batch.forEach { r -> cools[r.key]?.let { cools[r.key] = it.copy(newerAtMs = null) } }
        return batch.map { TriageItem(it, history[it.key].orEmpty()) }
    }

    /**
     * This criticism is over: only remember the ones that are still in the inbox; after the conversations (different keys) that this app determines to be worthy of reminder that day reach the upper limit, new keys will be determined as worthy of reminder.
     * Press Ignore (built-in instructions); the keys that have been calculated today will still be reminded. The result is recorded in the one that was sent out.
     * In terms of issue time; if it is updated during the request, it will still start to cool down from now on (otherwise the chat that has been talking will be repeated in every batch), and new content will be judged after the cool down point.
     * At this time, it is judged as worthy of reminder. The result does not match the new issuance time, and the reminder cannot be issued ([NoticeHints] only recognizes the correct ones). The cooldown is calculated based on the ignored and recorded step-by-step duration.
     * The government has not yet been able to get the government to take the necessary steps to stop the government from doing so.
     * [sync] once first, changes to the inbox during the request are counted.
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
            // Success: zero failures
            cools[key] = Cool(nowMs + wait, n, newerAtMs = nowMs.takeIf { updated })
        }
    }

    /**
     * This batch of requests failed ([nowMs] is the time of failure): those still in the inbox are recorded as failures (recorded at the time when they were sent), and will no longer be sent automatically;
     * The number of consecutive failed key presses for each key is paused for a period of time ([failureHoldMs]), and updates during the pause period are not yet to be determined. The number of judgments remains unchanged.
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

    /** This batch was not sent (locked screen, closed and canceled, or budget ran out): it is still pending and is not considered a failure. */
    fun abort() {
        inFlight = null
        inFlightPackage = null
    }

    /** When requesting, it was found that the budget had been exhausted: this batch is still pending and will not be sent on the same day. */
    fun budgetExhausted(nowMs: Long) {
        abort()
        budgetOutDay = dayOf(nowMs)
    }

    /** The user changed the budget: no longer recognized as "used today" and recalculated as the account book. */
    fun clearBudgetLatch() {
        budgetOutDay = null
    }

    fun budgetLatched(nowMs: Long): Boolean = budgetOutDay == dayOf(nowMs)

    /**
     * "Try again to determine failure: the failure (including paused and new content) is re-decided, without waiting for approval, and after failure, without stopping."
     * Click once to try one more time (if it fails again, it will be another failure, and the number of failures will increase by one and then stop). Return a few.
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

    /** When the function or judgment is turned off: all results, cooling, and timing starting points are not retained; the daily upper limit count is retained (it will not be reset if it is turned off and on again in the same day). */
    fun clear() {
        marks.clear()
        cools.clear()
        firstAt.clear()
        records = emptyList()
        history = emptyMap()
        abort()
    }

    /**
     * Press [now] to update the starting point of batching of each App (the key to cool down the point also becomes undetermined here, and it also counts when [plan] is set). There is a key for new content in the cooldown,
     * The starting point is the later one between the end of the cooldown and the first time you see the new content: if it is locked, you don’t have to wait anymore after it is unlocked; updates that come after the cooldown will still wait for approval as usual.
     */
    private fun refresh(now: Long) {
        nowMs = now
        val pending = pending()
        // The start of the App that is being sent is still in place: this batch is canceled and the decision is made, and the lock is unopened and the decision is not to wait again
        val apps = pending.mapTo(HashSet()) { it.packageName } + listOfNotNull(inFlightPackage)
        firstAt.keys.retainAll(apps)
        for (r in pending) {
            val start = cools[r.key]?.let { c -> maxOf(c.untilMs, c.newerAtMs ?: now) } ?: now
            firstAt[r.packageName] = minOf(firstAt[r.packageName] ?: Long.MAX_VALUE, start)
        }
        inFlightPackage?.let { firstAt.putIfAbsent(it, now) }
    }

    /** There is no result yet for this sending time, and it is not being sent yet. */
    private fun unjudged(r: NoticeRecord) = mark(r) == null && !sending(r)

    private fun cooling(r: NoticeRecord) = (cools[r.key]?.untilMs ?: Long.MIN_VALUE) > nowMs

    private fun takeBatch(): List<Pair<String, Long>>? = inFlight.also { inFlight = null }

    private fun sending(r: NoticeRecord) = inFlight?.any { it.first == r.key && it.second == r.postedAtMs } == true

    private fun dayOf(ms: Long): Long = Instant.ofEpochMilli(ms).atZone(zone()).toLocalDate().toEpochDay()

    /** Notification key fingerprint (first 8 bytes of SHA-256): the key itself is not included in the count. */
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
     * Cooling down of a key: [untilMs] to the point (calculated according to the latest judgment or failure); [verdicts] is the number of successful judgments during the period when the user did not process it;
     * [newerAtMs] is the time when new content is first seen during cooling (null if there is no new content); [failures] is the number of consecutive failures since the last success.
     */
    private data class Cool(val untilMs: Long, val verdicts: Int, val newerAtMs: Long? = null, val failures: Int = 0)

    companion object {
        /** The maximum length of time an App can wait to gather a batch after it has its first pending decision. */
        const val WINDOW_MS = 20_000L
        /** Each App has been awarded a maximum of several sessions (different notice keys) per day as "remarkable reminder". */
        const val SURFACE_CAP_PER_APP = 20

        private const val MINUTE_MS = 60_000L
        /** The newest text users can see it. */
        const val SURFACE_COOLDOWN_MS = 30 * MINUTE_MS
        /** The cooldown after being judged as ignored and recorded will be extended step by step according to the number of times the user did not handle it, and will be the last level thereafter. */
        val BACKOFF_MS: List<Long> = listOf(2 * MINUTE_MS, 5 * MINUTE_MS, 15 * MINUTE_MS, 30 * MINUTE_MS)

        /** After a key is judged as [decision] for [verdicts] times (from 1), how long does it take to cool down before making another judgment. We only look at our own judgment and times, not the content of the notification. */
        fun cooldownMs(decision: TriageDecision, verdicts: Int): Long =
            if (decision == TriageDecision.Surface) SURFACE_COOLDOWN_MS
            else BACKOFF_MS[(verdicts - 1).coerceIn(0, BACKOFF_MS.lastIndex)]

        /** How long to wait after a key fails to judge for the [failures] consecutive times (starting from 1): use the same set of durations as ignore and write down. */
        fun failureHoldMs(failures: Int): Long = BACKOFF_MS[(failures - 1).coerceIn(0, BACKOFF_MS.lastIndex)]

        /**
         * Should I send a batch: pure function. If it is locked, nothing will be done (no timing); if there is nothing to be determined, the budget has been exhausted, or there are tasks running, it will not be sent;
         * Otherwise, collect enough [batchMax] bars or wait for the earliest one in the App that is full of [windowMs] to be sent; if it does not arrive, wait until the earliest one arrives.
         * [coolingUntilMs] is the earliest arrival time in the cooling with new content (if not null, it must be later than [nowMs]): even if it is the only one, you have to wait until then to read it.
         * Wait for the first one to arrive together with the batch.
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
