package com.wangzan101.ultronpro.core.trigger

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Who built the plan: manual user, model (schedule_task), external script (broadcast); only affects the display, and can be traced if anything goes wrong. */
@Serializable
enum class TriggerSource { User, Model, External }

@Serializable
data class TriggerDefinition(
    val id: String,
    val threadId: String,
    val goal: String,
    val nextAtMs: Long,
    /** null is one-time; interval triggering will merge the backlog period, and only make up one time. */
    val intervalMs: Long? = null,
    /** Check in the sandbox/webpage first; run [goal] only after the check is established. */
    val conditionGoal: String? = null,
    val enabled: Boolean = true,
    /** After reaching the point, it will only be executed when there is no foreground task; the busy watchdog will check again later. */
    val idleOnly: Boolean = false,
    /** The last valid check is whether the conditions are met (the one skipped during the cooling period does not count); used to only perform actions when the status changes. */
    val lastConditionMet: Boolean? = null,
    /** Fixed reminder original text; when it is not empty, it will be delivered directly to the point without starting the model. */
    val reminderText: String? = null,
    /** Repeats at the local clock in the specified time zone; empty means to use a fixed millisecond interval or to run only once. */
    val calendarTime: String? = null,
    val calendarZone: String? = null,
    val calendarDays: List<Int> = emptyList(),
    /** When conditional: only execute when the condition is first met (default), or execute every time the check is met. */
    val notifyWhen: ConditionNotify = ConditionNotify.BecomesMet,
    /** There must be at least this long between two dispatching actions; any satisfaction within the cooling period will be postponed until the end of the cooling period. */
    val cooldownMs: Long? = null,
    /** The key value recorded in the last valid check. */
    val lastValue: String? = null,
    /** Baseline: the value when the action was last dispatched; the value when it was never dispatched is the first time it was checked. */
    val baselineValue: String? = null,
    val baselineAtMs: Long? = null,
    /** The planned time of the last check when the action was dispatched because the conditions were met, and the cooldown is calculated from here. */
    val lastFiredAtMs: Long? = null,
    /** Multi-hour schedule; single clock still only uses calendarTime, the main file is compatible with older versions, and the complete list is stored in the extended state by the host. */
    val calendarTimes: List<String> = emptyList(),
    /** Who built the plan: Manual user/model/external script, only affects display and traceability. */
    val source: TriggerSource = TriggerSource.Model,
    /**
     * The user agrees in advance in the plan editor to the unique number to be called by this plan (for standardized writing, see [normalizedCallNumber]); when this plan is run, dialing it does not require confirmation one after another.
     *Confirmation is required for dialing other numbers as usual. Only the user can set it in the editing interface; if the model changes the target or condition of the plan, it will be cleared (see ScheduleTask).
     */
    val preauthorizedCallNumber: String? = null,
    /** The local window in which model tasks are allowed to be executed; empty means execution at any time. Fixed reminders and manual immediate execution are not subject to this restriction. */
    val executionWindowZone: String? = null,
    val executionWindows: List<ExecutionWindow> = emptyList(),
    /** The plan listed on the data source of the mini application (design draft §9.1): the id of the mini application to which it belongs; the normal plan is null. */
    val miniappId: String? = null,
    /** Same as above: the id of the data source. */
    val miniappFeed: String? = null,
    /** The plan built in the message channel: the channel and owner of it; the results and reminders of each arrival point are sent back here. The one built on the mobile phone is null. */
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

    /** The actual executable time after the point is reached; the reminder does not consume the model and is not postponed by the low-price window. */
    fun executionAtOrAfter(atMs: Long): Long =
        if (executionWindows.isEmpty() || reminderText != null) atMs
        else nextExecutionWindowAt(executionWindows, executionWindowZone!!, atMs)
}

/** Check the hour, time zone and day of the week normalized against the editor. */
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
 * This plan has failed several times in succession before [currentKey] this time: counting the failures from the last time immediately, and stopping when it encounters the ones that are delivered or the results are unknown;
 * Those skipped because the conditions are not met and those that have not yet produced results will not count and will not be interrupted. 0 when [currentKey] is not recognized.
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

/** claimDue must write the next time together with the pending ledger, and it can be distributed only after returning. */
interface TriggerStore {
    fun upsert(trigger: TriggerDefinition)
    fun get(id: String): TriggerDefinition?
    fun all(): List<TriggerDefinition>
    fun windows(): List<TriggerWindow>
    fun claimDue(nowMs: Long, eligible: (TriggerDefinition) -> Boolean = { true }): List<TriggerWindow>
    /** Manually execute once without changing the original next planned time. */
    fun claimNow(id: String, nowMs: Long): TriggerWindow?
    fun mark(key: String, state: TriggerWindowState, reason: String? = null): Boolean
    /** One-time tasks are only deleted after the results are confirmed to be delivered. */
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

/** Pure memory implementation, file implementation follows the same state transition. */
class MemoryTriggerStore(initial: TriggerSnapshot = TriggerSnapshot(emptyList(), emptyList())) : TriggerStore {
    private val triggers = linkedMapOf<String, TriggerDefinition>()
    private val ledger = linkedMapOf<String, TriggerWindow>()

    init {
        initial.triggers.forEach { triggers[it.id] = it }
        initial.windows.forEach { ledger[it.key] = it }
    }

    @Synchronized fun snapshot() = TriggerSnapshot(triggers.values.toList(), ledger.values.toList())

    @Synchronized override fun upsert(trigger: TriggerDefinition) { triggers[trigger.id] = trigger.storable() }

    /** Save the edit and terminate the distribution qualification of the old condition check; the action that has been started continues to be completed. */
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
            ledger["${it.id}:${it.nextAtMs}"] == null && eligible(it) } // Same as TriggerDefinition.slotTaken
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
    // The fixed interval during which the editor opens may have been triggered; the next time the book is advanced is used when the schedule is not changed.
    if (intervalMs != null && intervalMs == original.intervalMs && intervalMs == previous.intervalMs &&
        nextAtMs == original.nextAtMs
    ) return copy(nextAtMs = previous.nextAtMs)

    // Calendar scheduling may also be advanced or rescheduled by chat.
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
 * The current period of this plan has been posted (claimed, ran or is running): [TriggerStore.claimDue] will not claim it again, and the conditions on both sides must be consistent.
 * The next time a one-time plan is claimed, this is the case; the next time the plan is recycled, the next time it is claimed.
 */
fun TriggerDefinition.slotTaken(windows: List<TriggerWindow>): Boolean =
    windows.any { it.triggerId == id && it.dueAtMs == nextAtMs }

/**
 * Whether the switch on the plan page can be toggled: the enabled one can always be paused; the disabled one depends on whether the time period has passed, which is consistent with [TriggerEngine.setEnabled].
 * A one-time plan cannot be started again after this time period has been run (if you want to run it again, you have to change the time or execute it immediately); manual operation is only recorded in other time periods and does not count as occupied.
 */
fun TriggerDefinition.canToggle(windows: List<TriggerWindow>): Boolean = enabled || !slotTaken(windows)

/** The same hour is maintained for the summer break as the local calendar; the forward adjustment rules for the non-existent clock usage system are not in place. */
fun nextCalendarAt(time: String, zone: String, days: List<Int>, afterMs: Long): Long =
    nextCalendarAt(listOf(time), zone, days, afterMs)

/** Multiple times on the same day are selected once; the daylight saving time jump causes the two clocks to fall at the same moment and are only dispatched once. */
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

/** Minute-to-minute verification, deduplication and sorting shared by UI and model. */
fun normalizedCalendarTimes(times: List<String>): List<String> {
    require(times.isNotEmpty())
    return times.map { raw ->
        val time = LocalTime.parse(raw.trim())
        require(time.second == 0 && time.nano == 0)
        CALENDAR_CLOCK.format(time)
    }.distinct().sorted()
}

/**
 * When modifying the next time, the calendar plan will replace the moved hour (the hour corresponding to the current next time) with the new hour, and keep the other hours;
 * If it does not match any hour, replace it if there is only one hour. If there are multiple hours, keep them all and add new ones. Saving and previewing must share this transformation.
 * Switches: Re-engineered or suspended user-suspended plan, with a further recovery ([TriggerEngine.setEnabled]); one-time plan automatically shut down when accepted
 * (This time period has been posted, see [slotTaken], the user cannot turn off this plan, see [canToggle]) If you change the time, you have to do it again and reopen it.
 * [windows] is an executive book that distinguishes between the two "silent."
 */
fun TriggerDefinition.rescheduledTo(nextAtMs: Long, windows: List<TriggerWindow>): TriggerDefinition {
    val local = calendarZone?.let { zone ->
        CALENDAR_CLOCK.format(Instant.ofEpochMilli(nextAtMs).atZone(ZoneId.of(zone)))
    }
    val clocks = calendarClocks()
    // The clock that is passed during summer jumps is recognized by the local date of the next time, and the clock is only for minutes, and the next time is to be stopped for minutes and then compared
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
 * The switch after the model edit is changed has the same rule as [rescheduledTo]: edit itself does not toggle the switch (on/off only pause/resume),
 * What the user pauses is still paused; a one-time plan that is automatically closed when it is claimed after running ([original] this time period has been posted) will be reopened if the time is changed.
 */
fun TriggerDefinition.reopenedIfRanAndMoved(original: TriggerDefinition, windows: List<TriggerWindow>): TriggerDefinition =
    if (!enabled && nextAtMs != original.nextAtMs && original.slotTaken(windows)) copy(enabled = true) else this

/** Edit / creation preview: The first trigger not earlier than [afterMs] is also included, and the schedule itself moves forward with the time zone and the repetition rule. */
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

/** Scheduling is implemented by the host; the core is responsible for accounting first and then dispatching, and the claimed time period will not be repeated when an abnormal restart occurs. */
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
        // The plan for the time period already recorded, claimDue, does not claim, does not line alarm clocks for it: by the time it's due, it's "scrambles," it's not
        scheduleAlarm(store.all().filter { it.enabled && (it.id in active || !it.slotTaken(windows)) }.minOfOrNull {
            if (it.id in active) nowMs + idleRetryMs
            else {
                val earliest = maxOf(if (it.idleOnly && !idle) nowMs + idleRetryMs else nowMs, it.nextAtMs)
                it.executionAtOrAfter(earliest)
            }
        })
    }

    /**
     * Pause or resume [id]; if there is no such plan, or the time period of the plan to be resumed has been posted ([slotTaken], claimed one-time plan), it will not be changed, and returns false:
     * It will not run again after it is restored. If you want to run it again, you need to change the time (it will reopen, see [rescheduledTo]) or execute it immediately (the plan page does not provide a switch for this kind of plan).
     */
    fun setEnabled(id: String, enabled: Boolean, nowMs: Long): Boolean {
        val trigger = store.get(id) ?: return false
        if (enabled && trigger.slotTaken(store.windows())) return false
        // No more work (like the editor) at the time of the suspension of the condition plan; and no more running operations as they are already running
        if (!enabled && trigger.conditionGoal != null) {
            store.windows().filter { it.triggerId == id &&
                (it.state == TriggerWindowState.Claimed || it.state == TriggerWindowState.Dispatched) }
                .forEach { store.mark(it.key, TriggerWindowState.Skipped, CONDITION_PLAN_DISABLED) }
        }
        store.upsert(trigger.copy(enabled = enabled))
        rearm(nowMs)
        return true
    }

    /** After time zone changes, local time and custom window are recalculated to the new time zone following the old time zone of the device; the visible nailing of other time zones (e.g. UTC price window). */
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

/** The plan will always be kept and used every time: only who is on the channel side is remembered, not the reply position of the message that created the plan (see [com.wangzan101.ultronpro.core.run.ChannelPeer.replyReference]). */
private fun TriggerDefinition.storable(): TriggerDefinition =
    if (channelPeer?.replyReference == null) this else copy(channelPeer = channelPeer.withoutReplyReference())
