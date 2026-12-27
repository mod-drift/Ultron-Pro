package com.wangzan101.ultronpro.core.trigger

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Who created the plan: user manual, model (schedule_task), external script (broadcast); It only affects the display; incidents can be traced. */
@Serializable
enum class TriggerSource { User, Model, External }

@Serializable
data class TriggerDefinition(
    val id: String,
    val threadId: String,
    val goal: String,
    val nextAtMs: Long,
    /** null means one-time; Interval triggers merge backlog slots and only make up one run. */
    val intervalMs: Long? = null,
    /** First, check in the sandbox/webpage; Run only after the check is confirmed [goal]. */
    val conditionGoal: String? = null,
    val enabled: Boolean = true,
    /** Upon arrival, it only runs when there is no foreground task; When busy, the watchdog will check again later. */
    val idleOnly: Boolean = false,
    /** Whether the last valid check met the conditions (skipped during the cooldown period does not count); Used to perform actions only when the state changes. */
    val lastConditionMet: Boolean? = null,
    /** Fixed reminder original text; Non-empty time delivery to point is delivered directly, without starting the model. */
    val reminderText: String? = null,
    /** Repeat local hours in specified time zones; Null means using fixed millisecond intervals or running only once. */
    val calendarTime: String? = null,
    val calendarZone: String? = null,
    val calendarDays: List<Int> = emptyList(),
    /** When conditional: executes only when the condition is first met (default), or executes every time the check is met. */
    val notifyWhen: ConditionNotify = ConditionNotify.BecomesMet,
    /** At least this long interval between two distribution actions; Items satisfied during the cooldown period are deferred until after the cooldown ends. */
    val cooldownMs: Long? = null,
    /** Key values recorded during the most recent valid check. */
    val lastValue: String? = null,
    /** Benchmark: The value at the time of the last action assignment; Never distributed, the first time you check the value. */
    val baselineValue: String? = null,
    val baselineAtMs: Long? = null,
    /** The planned time for the last check that triggered an action when conditions were met is calculated from here. */
    val lastFiredAtMs: Long? = null,
    /** Multi-hour schedule; Single-hour nodes still use only calendarTime, the main file is compatible with older versions, and the full list is stored by the host in extended state. */
    val calendarTimes: List<String> = emptyList(),
    /** Who created the plan: user manual / model / external script, only affecting display and traceability. */
    val source: TriggerSource = TriggerSource.Model,
    /**
     * Users pre-agree in the plan editing to the unique number this plan will dial (standard notation, see [normalizedCallNumber]); When this plan runs, dial it and no longer confirm it one by one,
     * Dialing the other number still needs to be confirmed as usual. Only users can set it in the editing interface; If the model changes the planned goals or conditions, it is cleared (see ScheduleTask).
     */
    val preauthorizedCallNumber: String? = null,
    /** Local windows allowed for model tasks to be executed; Empty means to execute at any time. Pinned reminders and manual immediate execution are not subject to this limitation. */
    val executionWindowZone: String? = null,
    val executionWindows: List<ExecutionWindow> = emptyList(),
    /** Plans for the mini application data source (Design Draft §9.1): The ID of the associated mini application; The normal plan is null. */
    val miniappId: String? = null,
    /** Same as above: the ID of the data source. */
    val miniappFeed: String? = null,
    /** Plans built within the messaging channel: build its channel and owner; Each time the results and reminders arrive on point, they are sent back here. The phone is set to null. */
    val channelPeer: com.wangzan101.ultronpro.core.run.ChannelPeer? = null,
) {
    init {
        require(id.isNotBlank() && threadId.isNotBlank() && goal.isNotBlank())
        require(nextAtMs >= 0 && (intervalMs == null || intervalMs > 0))
        require(calendarTime == null || (intervalMs == null && calendarZone != null && calendarDays.all { it in 1..7 }))
        require(cooldownMs == null || cooldownMs > 0)
        require(calendarTimes.isEmpty() || (calendarTime == calendarTimes.first() &&
            calendarTimes == normalizedCalendarTimes(calendarTimes)))
        require(executionWindows.isEmpty() || (executionWindowZone != null &&
            runCatching { ZoneId.of(executionWindowZone) }.isSuccess && executionWindows.all(::isValidExecutionWindow)))
        require(executionWindows.isNotEmpty() || executionWindowZone == null)
    }

    fun calendarClocks(): List<String> = calendarTimes.ifEmpty { listOfNotNull(calendarTime) }

    /** The actual executable time after the deadline; Reminders do not consume models, and low-price windows do not delay them. */
    fun executionAtOrAfter(atMs: Long): Long =
        if (executionWindows.isEmpty() || reminderText != null) atMs
        else nextExecutionWindowAt(executionWindows, executionWindowZone!!, atMs)
}

/** Compare the editor's normalized hours, time zones, and days of the week. */
internal fun TriggerDefinition.matchesCalendarRule(clocks: List<String>, zone: String, days: List<Int>): Boolean =
    calendarTime != null && calendarDays.distinct().sorted() == days && runCatching {
        ZoneId.of(calendarZone).id == zone && normalizedCalendarTimes(calendarClocks()) == clocks
    }.getOrDefault(false)

@Serializable
enum class TriggerWindowState { Claimed, Dispatched, ActionDispatched, Delivered, Skipped, Failed, Unknown }

@Serializable
data class TriggerWindow(
    val triggerId: String,
    val dueAtMs: Long,
    val claimedAtMs: Long,
    val missedIntervals: Long = 0,
    val state: TriggerWindowState = TriggerWindowState.Claimed,
    val reason: String? = null,
) {
    val key get() = "$triggerId:$dueAtMs"
}

/**
 * This plan had already failed several times before [currentKey]: counting failures from the immediately next one and stopping when the result was delivered or the result was unclear;
 * Skipping without meeting conditions or not yet yielding results does not count or interrupt. Returns 0 when [currentKey] is not recognized.
 */
fun failureStreakBefore(windows: List<TriggerWindow>, currentKey: String): Int {
    val current = windows.firstOrNull { it.key == currentKey } ?: return 0
    var streak = 0
    for (w in windows.filter { it.triggerId == current.triggerId && it.dueAtMs < current.dueAtMs }.sortedByDescending { it.dueAtMs }) {
        when (w.state) {
            TriggerWindowState.Failed -> streak++
            TriggerWindowState.Delivered, TriggerWindowState.Unknown -> return streak
            else -> Unit
        }
    }
    return streak
}

/** claimDue must be written together with the pending ledger for the next time, and only after returning it can it be dispatched. */
interface TriggerStore {
    fun upsert(trigger: TriggerDefinition)
    fun get(id: String): TriggerDefinition?
    fun all(): List<TriggerDefinition>
    fun windows(): List<TriggerWindow>
    fun claimDue(nowMs: Long, eligible: (TriggerDefinition) -> Boolean = { true }): List<TriggerWindow>
    /** Perform manually once without changing the original next scheduled time. */
    fun claimNow(id: String, nowMs: Long): TriggerWindow?
    fun mark(key: String, state: TriggerWindowState, reason: String? = null): Boolean
    /** One-time tasks are only deleted after the results are confirmed and delivered. */
    fun retireDeliveredOneShots()
    fun remove(id: String)
}

@Serializable
data class TriggerSnapshot(val triggers: List<TriggerDefinition>, val windows: List<TriggerWindow>) {
    fun recentWindows(triggerId: String, limit: Int): List<TriggerWindow> = windows.asSequence()
        .filter { it.triggerId == triggerId }
        .sortedWith(compareByDescending<TriggerWindow> { it.claimedAtMs }.thenByDescending { it.dueAtMs })
        .take(limit)
        .toList()
}

/** Pure memory implementation, file implementation retains the same state transitions. */
class MemoryTriggerStore(initial: TriggerSnapshot = TriggerSnapshot(emptyList(), emptyList())) : TriggerStore {
    private val triggers = linkedMapOf<String, TriggerDefinition>()
    private val ledger = linkedMapOf<String, TriggerWindow>()

    init {
        initial.triggers.forEach { triggers[it.id] = it }
        initial.windows.forEach { ledger[it.key] = it }
    }

    @Synchronized fun snapshot() = TriggerSnapshot(triggers.values.toList(), ledger.values.toList())

    @Synchronized override fun upsert(trigger: TriggerDefinition) { triggers[trigger.id] = trigger.storable() }

    /** Save edits and terminate the eligibility to distribute old condition checks; The action that had already begun continued to wrap up. */
    @Synchronized fun edit(trigger: TriggerDefinition, original: TriggerDefinition? = null): Boolean {
        val previous = triggers[trigger.id] ?: return false
        val updated = if (original != null) trigger.withLatestSchedule(original, previous) else trigger
        if (previous.conditionGoal != null) {
            ledger.values.filter { it.triggerId == trigger.id &&
                (it.state == TriggerWindowState.Claimed || it.state == TriggerWindowState.Dispatched) }
                .forEach { mark(it.key, TriggerWindowState.Skipped, CONDITION_PLAN_EDITED) }
        }
        triggers[trigger.id] = updated.storable().withConditionHistoryFrom(previous)
        return true
    }

    @Synchronized override fun remove(id: String) {
        triggers.remove(id)
        ledger.entries.removeAll { it.value.triggerId == id }
    }
    @Synchronized override fun get(id: String) = triggers[id]
    @Synchronized override fun all() = triggers.values.toList()
    @Synchronized override fun windows() = ledger.values.toList()

    @Synchronized override fun claimDue(nowMs: Long, eligible: (TriggerDefinition) -> Boolean): List<TriggerWindow> {
        val active = ledger.values.filter { it.state == TriggerWindowState.Claimed ||
            it.state == TriggerWindowState.Dispatched || it.state == TriggerWindowState.ActionDispatched }
            .map { it.triggerId }.toSet()
        val due = triggers.values.filter { it.enabled && it.id !in active && it.nextAtMs <= nowMs &&
            ledger["${it.id}:${it.nextAtMs}"] == null && eligible(it) } // Consistent with TriggerDefinition.slotTaken
        return due.map { t ->
            val interval = t.intervalMs
            val missed = if (interval == null) 0 else (nowMs - t.nextAtMs) / interval
            val window = TriggerWindow(t.id, t.nextAtMs, nowMs, missed)
            ledger[window.key] = window
            triggers[t.id] = when {
                t.calendarTime != null -> t.copy(nextAtMs = nextCalendarAt(t.calendarClocks(), t.calendarZone!!,
                    t.calendarDays, nowMs))
                interval != null -> t.copy(nextAtMs = t.nextAtMs + (missed + 1) * interval)
                else -> t.copy(enabled = false)
            }
            window
        }
    }

    @Synchronized override fun claimNow(id: String, nowMs: Long): TriggerWindow? {
        if (triggers[id] == null || ledger.values.any { it.triggerId == id && it.state in setOf(
                TriggerWindowState.Claimed, TriggerWindowState.Dispatched, TriggerWindowState.ActionDispatched) }) return null
        val at = generateSequence(nowMs) { it + 1 }.first { "$id:$it" !in ledger }
        return TriggerWindow(id, at, nowMs).also { ledger[it.key] = it }
    }

    @Synchronized override fun mark(key: String, state: TriggerWindowState, reason: String?): Boolean {
        val old = ledger[key] ?: return false
        if (old.state == TriggerWindowState.Delivered || old.state == TriggerWindowState.Skipped || old.state == TriggerWindowState.Failed) return false
        ledger[key] = old.copy(state = state, reason = reason)
        if (state == TriggerWindowState.Delivered || state == TriggerWindowState.Skipped ||
            state == TriggerWindowState.Failed || state == TriggerWindowState.Unknown)
            pruneCompleted(old.triggerId)
        return true
    }

    private fun pruneCompleted(id: String) {
        ledger.values.filter { it.triggerId == id && it.state in setOf(
            TriggerWindowState.Delivered, TriggerWindowState.Skipped, TriggerWindowState.Failed,
            TriggerWindowState.Unknown) }
            .sortedByDescending { it.dueAtMs }.drop(100).forEach { ledger.remove(it.key) }
    }

    @Synchronized override fun retireDeliveredOneShots() {
        val retired = triggers.values.filter { it.intervalMs == null && it.calendarTime == null && ledger.values.any { w ->
            w.triggerId == it.id && w.dueAtMs == it.nextAtMs && w.state == TriggerWindowState.Delivered } }
            .map { it.id }
        retired.forEach { id -> triggers.remove(id); ledger.entries.removeAll { it.value.triggerId == id } }
    }
}

private fun TriggerDefinition.withLatestSchedule(original: TriggerDefinition, previous: TriggerDefinition): TriggerDefinition {
    // Fixed intervals may have been triggered during editor opening; If the schedule has not changed, the next time already advanced in the ledger will be used.
    if (intervalMs != null && intervalMs == original.intervalMs && intervalMs == previous.intervalMs &&
        nextAtMs == original.nextAtMs
    ) return copy(nextAtMs = previous.nextAtMs)

    // Calendar scheduling may also have been advanced or rescheduled via chat. If the form has not changed the rule, the updated schedule in storage is retained.
    val zone = calendarZone ?: return this
    val clocks = calendarClocks()
    if (!original.matchesCalendarRule(clocks, zone, calendarDays)) return this
    if (previous.nextAtMs == original.nextAtMs && previous.matchesCalendarRule(clocks, zone, calendarDays)) return this
    return copy(
        nextAtMs = previous.nextAtMs,
        intervalMs = previous.intervalMs,
        calendarTime = previous.calendarTime,
        calendarTimes = previous.calendarTimes,
        calendarZone = previous.calendarZone,
        calendarDays = previous.calendarDays,
    )
}

/**
 * This plan has already been recorded (claimed, run, or currently running): [TriggerStore.claimDue] will not be claimed again, and both sides must be the same.
 * After claiming a one-time plan, the next time doesn't move forward—that's it; When the cycle of plan claims is made, it moves to the next time slot.
 */
fun TriggerDefinition.slotTaken(windows: List<TriggerWindow>): Boolean =
    windows.any { it.triggerId == id && it.dueAtMs == nextAtMs }

/**
 * Can the switch on the schedule page be toggled: always pause when enabled; For those that have been disabled, check if you have run this time slot; it matches [TriggerEngine.setEnabled].
 * Once-time plan: once you finish this time slot, you can't run again (if you want to run again, you must change the time or execute immediately); Manual operation is only recorded during other time periods and does not count as occupation.
 */
fun TriggerDefinition.canToggle(windows: List<TriggerWindow>): Boolean = enabled || !slotTaken(windows)

/** Progress progressively according to the local calendar, maintaining the same hour across daylight saving time; Non-existent clocks use the system's forward adjustment rules. */
fun nextCalendarAt(time: String, zone: String, days: List<Int>, afterMs: Long): Long =
    nextCalendarAt(listOf(time), zone, days, afterMs)

/** Multiple moments on the same day are uniformly chosen for the next time; Daylight saving time jumps cause two clocks to be distributed only once when they fall at the same moment. */
fun nextCalendarAt(times: List<String>, zone: String, days: List<Int>, afterMs: Long): Long {
    require(times.isNotEmpty())
    val localTimes = times.map(LocalTime::parse)
    val zoneId = ZoneId.of(zone)
    var date = Instant.ofEpochMilli(afterMs).atZone(zoneId).toLocalDate()
    repeat(9) {
        if (days.isEmpty() || date.dayOfWeek.value in days) {
            val candidate = localTimes.map { date.atTime(it).atZone(zoneId).toInstant().toEpochMilli() }
                .filter { it > afterMs }.minOrNull()
            if (candidate != null) return candidate
        }
        date = date.plusDays(1)
    }
    error("calendar schedule has no matching day")
}

private val CALENDAR_CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)

/** Minute clock validation, deduplication, and sorting shared by UI and model. */
fun normalizedCalendarTimes(times: List<String>): List<String> {
    require(times.isNotEmpty())
    return times.map { raw ->
        val time = LocalTime.parse(raw.trim())
        require(time.second == 0 && time.nano == 0)
        CALENDAR_CLOCK.format(time)
    }.distinct().sorted()
}

/**
 * When changing the next time, the calendar planner will replace the moved hour (the time corresponding to the current next time) with the new time, keeping the other hours;
 * If no clock matches any time, replace it if there is only one; keep multiple and add new ones. Save and preview must share this transformation.
 * Toggle: After the user pauses the plan, it is paused or restored, and if it wants to run again, it must resume ([TriggerEngine.setEnabled]); A one-time plan that automatically closes after being claimed
 * (This time slot has already been recorded, see [slotTaken], users cannot close this plan, see [canToggle]) Changing the time means you have to try again and reopen it.
 * [windows] is the execution ledger, used to distinguish between these two types of "closed."
 */
fun TriggerDefinition.rescheduledTo(nextAtMs: Long, windows: List<TriggerWindow>): TriggerDefinition {
    val local = calendarZone?.let { zone ->
        CALENDAR_CLOCK.format(Instant.ofEpochMilli(nextAtMs).atZone(ZoneId.of(zone)))
    }
    val clocks = calendarClocks()
    // Compare the local date of the next time to the instant, and recognize the postponed hours during daylight saving time skips; The hour only reaches minutes; next time, the time will be cut to minutes before comparing
    val minute = this.nextAtMs - Math.floorMod(this.nextAtMs, 60_000L)
    val moved = calendarZone?.let { zone ->
        val zoneId = ZoneId.of(zone)
        val day = Instant.ofEpochMilli(minute).atZone(zoneId).toLocalDate()
        clocks.firstOrNull { day.atTime(LocalTime.parse(it)).atZone(zoneId).toInstant().toEpochMilli() == minute }
    } ?: clocks.singleOrNull()
    val times = if (calendarTime == null) emptyList()
        else normalizedCalendarTimes(listOfNotNull(local) + (clocks - setOfNotNull(moved)))
    return copy(nextAtMs = nextAtMs, enabled = enabled || slotTaken(windows), calendarTime = times.firstOrNull(), calendarTimes = times)
}

/**
 * The switch after modifying the model edit follows the same rule as [rescheduledTo]: edit itself does not toggle the switch (on/off only uses pause / resume),
 * Still pause when the user is paused; The one-time plan that automatically closes when claimed ([original] has been recorded this time slot) reopened after changing the time.
 */
fun TriggerDefinition.reopenedIfRanAndMoved(original: TriggerDefinition, windows: List<TriggerWindow>): TriggerDefinition =
    if (!enabled && nextAtMs != original.nextAtMs && original.slotTaken(windows)) copy(enabled = true) else this

/** Preview when editing/creating: The first trigger not earlier than [afterMs] is also counted, then progressively according to the plan's own time zone and repeat rules. */
fun upcoming(def: TriggerDefinition, afterMs: Long, count: Int): List<Long> {
    if (count <= 0) return emptyList()
    val out = ArrayList<Long>(count)
    val constrained = def.executionWindows.isNotEmpty() && def.reminderText == null
    when {
        def.calendarTime != null -> {
            var at = if (!constrained && def.nextAtMs < afterMs)
                nextCalendarAt(def.calendarClocks(), def.calendarZone!!, def.calendarDays, afterMs)
            else def.nextAtMs
            repeat(count) {
                val earliest = if (out.isEmpty()) maxOf(at, afterMs) else at
                val runAt = def.executionAtOrAfter(earliest)
                out += runAt
                at = nextCalendarAt(def.calendarClocks(), def.calendarZone!!, def.calendarDays, runAt)
            }
        }
        def.intervalMs != null && def.intervalMs > 0 -> {
            val interval = def.intervalMs
            var scheduled = def.nextAtMs
            if (!constrained && scheduled < afterMs) scheduled += ((afterMs - scheduled - 1) / interval + 1) * interval
            repeat(count) {
                val earliest = if (out.isEmpty()) maxOf(scheduled, afterMs) else scheduled
                val runAt = def.executionAtOrAfter(earliest)
                out += runAt
                scheduled += ((runAt - scheduled) / interval + 1) * interval
            }
        }
        else -> out += def.executionAtOrAfter(if (constrained) maxOf(def.nextAtMs, afterMs) else def.nextAtMs)
    }
    return out
}

/** Scheduling is performed by the host; The core is responsible for recording before distributing; during abnormal restarts, the claimed time period will not be repeated. */
class TriggerEngine(private val store: TriggerStore, private val scheduleAlarm: (Long?) -> Unit,
    private val isIdle: () -> Boolean = { true }, private val idleRetryMs: Long = 60_000L,
    private val dispatch: (TriggerDefinition, TriggerWindow) -> Unit) {
    fun rearm(nowMs: Long) {
        store.windows().filter { it.state == TriggerWindowState.Claimed }
            .forEach { store.mark(it.key, TriggerWindowState.Unknown, "process restarted before dispatch confirmation") }
        val idle = isIdle()
        val windows = store.windows()
        val active = windows.filter { it.state == TriggerWindowState.Claimed ||
            it.state == TriggerWindowState.Dispatched || it.state == TriggerWindowState.ActionDispatched }
            .map { it.triggerId }.toSet()
        // Plans that have already been posted: claimDue will not be claimed, no alarm will be set for it: if you schedule by the due date, it will "ring immediately"; if it rings, it cannot be claimed and will just run idly
        scheduleAlarm(store.all().filter { it.enabled && (it.id in active || !it.slotTaken(windows)) }.minOfOrNull {
            if (it.id in active) nowMs + idleRetryMs
            else {
                val earliest = maxOf(if (it.idleOnly && !idle) nowMs + idleRetryMs else nowMs, it.nextAtMs)
                it.executionAtOrAfter(earliest)
            }
        })
    }

    /**
     * Pause or resume [id]; If there is no plan for this or the plan to be restored, the time period has already been recorded ([slotTaken], a claimed one-time plan), but not changed, returning false:
     * Once restored, it will not run again; if you want to run again, you can change the time (it will reopen, see [rescheduledTo]) or execute immediately (the plan page does not toggle this type of plan).
     */
    fun setEnabled(id: String, enabled: Boolean, nowMs: Long): Boolean {
        val trigger = store.get(id) ?: return false
        if (enabled && trigger.slotTaken(store.windows())) return false
        // When pausing a conditional plan, the action will no longer be issued during the period when the review or waiting for results is being performed (just like editing); The running action was wrapped up as usual
        if (!enabled && trigger.conditionGoal != null) {
            store.windows().filter { it.triggerId == id &&
                (it.state == TriggerWindowState.Claimed || it.state == TriggerWindowState.Dispatched) }
                .forEach { store.mark(it.key, TriggerWindowState.Skipped, CONDITION_PLAN_DISABLED) }
        }
        store.upsert(trigger.copy(enabled = enabled))
        rearm(nowMs)
        return true
    }

    /** After time zone changes, it follows the device's old time zone local time and custom windows to recalculate to the new time zone; Clearly pinning other time zones (such as the UTC price window) to immobility. */
    fun rezone(nowMs: Long, fromZone: String, toZone: ZoneId) {
        if (fromZone == toZone.id) return
        store.all().filter { (it.enabled && it.calendarTime != null && it.calendarZone == fromZone) ||
            it.executionWindowZone == fromZone }
            .forEach { t ->
                val moveCalendar = t.enabled && t.calendarTime != null && t.calendarZone == fromZone
                val moveExecution = t.executionWindowZone == fromZone &&
                    !(t.executionWindowZone == DEEPSEEK_OFF_PEAK_ZONE && t.executionWindows == DEEPSEEK_OFF_PEAK_WINDOWS)
                store.upsert(
                    t.copy(
                        calendarZone = if (moveCalendar) toZone.id else t.calendarZone,
                        nextAtMs = if (moveCalendar) nextCalendarAt(t.calendarClocks(), toZone.id, t.calendarDays, nowMs) else t.nextAtMs,
                        executionWindowZone = if (moveExecution) toZone.id else t.executionWindowZone,
                    )
                )
            }
        rearm(nowMs)
    }

    fun fire(nowMs: Long) {
        val idle = isIdle()
        store.claimDue(nowMs) { (!it.idleOnly || idle) && it.executionAtOrAfter(nowMs) == nowMs }.forEach { window ->
            val trigger = store.get(window.triggerId) ?: return@forEach
            try {
                dispatch(trigger, window)
                store.mark(window.key, TriggerWindowState.Dispatched)
            } catch (e: Exception) {
                store.mark(window.key, TriggerWindowState.Unknown, e::class.simpleName)
            }
        }
        rearm(nowMs)
    }
}

/** The plan will always be kept and used every time it arrives: the channel only records who it is, not the reply location to the plan creation message (see [com.wangzan101.ultronpro.core.run.ChannelPeer.replyReference]). */
private fun TriggerDefinition.storable(): TriggerDefinition =
    if (channelPeer?.replyReference == null) this else copy(channelPeer = channelPeer.withoutReplyReference())
