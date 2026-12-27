package com.wangzan101.ultronpro.core.trigger

import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale

/** Duplicate methods shared by manual editors and model editing. */
enum class PlanRepeat { Once, Interval, Daily, Weekly }

enum class PlanExecutionWindow { Anytime, DeepSeekOffPeak, Custom }

enum class PlanValidation {
    MissingContent,
    ContentTooLong,
    ConditionTooLong,
    ReminderWithCondition,
    InvalidFirstTime,
    TimeNotFuture,
    InvalidInterval,
    InvalidClock,
    InvalidZone,
    InvalidWeekdays,
    InvalidCooldown,
    InvalidExecutionWindow,
    InvalidCallNumber,
}

private val CALL_NUMBER_SEPARATORS = Regex("[ ().-]")
private val CALL_NUMBER = Regex("\\+?[0-9]{7,15}")

/** Standard pre-authorization number format: after removing spaces, parentheses, dots, and dashes, the number is 7–15 digits (may be followed by a starting +); Null when not a number. */
fun normalizedCallNumber(value: String): String? =
    value.trim().replace(CALL_NUMBER_SEPARATORS, "").takeIf(CALL_NUMBER::matches)

class PlanValidationException(val reason: PlanValidation) : IllegalArgumentException(reason.name)

/** The original input on the page is concentrated here; preview and final save must follow the same conversion rule. */
data class PlanDraft(
    val content: String,
    val reminder: Boolean = false,
    val condition: String = "",
    val repeat: PlanRepeat = PlanRepeat.Once,
    val firstAt: String,
    val intervalMinutes: String = "60",
    val clock: String = "09:00",
    val zone: String,
    val executionZone: String = zone,
    val weekdays: Set<Int> = emptySet(),
    val whenIdle: Boolean = false,
    val enabled: Boolean = true,
    val notifyWhen: ConditionNotify = ConditionNotify.BecomesMet,
    val cooldownMinutes: String = "",
    val executionWindow: PlanExecutionWindow = PlanExecutionWindow.Anytime,
    val windowStart: String = "22:00",
    val windowEnd: String = "02:00",
    val preauthorizedCallNumber: String = "",
    /** If the first execution of replication happens to be the repeating clock after callback, keep its offset; If the text and time zone of the timeframe haven't been changed, just save it according to this exact moment, regardless of the repetition method. */
    val copiedFirstAt: ZonedDateTime? = null,
)

private val EDIT_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm")
    .withResolverStyle(ResolverStyle.STRICT)

fun formatPlanEditorTime(atMs: Long, zone: String): String =
    EDIT_TIME.format(Instant.ofEpochMilli(atMs).atZone(ZoneId.of(zone)))

fun formatPlanEditorTime(at: LocalDateTime): String = EDIT_TIME.format(at)

/** The "First Execution" option in the edit box is changed to the local date and time; The model also recognizes the ISO time written by the model, but it cannot parse and returns null. */
fun parsePlanEditorTime(text: String, zone: String): LocalDateTime? {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return null
    val zoneId = runCatching { ZoneId.of(zone.trim()) }.getOrNull() ?: return null
    runCatching { Instant.parse(trimmed) }.getOrNull()?.let { return it.atZone(zoneId).toLocalDateTime() }
    return runCatching { LocalDateTime.parse(trimmed, EDIT_TIME) }.getOrNull()
}

private val PLAN_CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)

/** Local moments in the edit box; If any error is made, it returns null, and the page continues to ask users to update the original text. */
fun planClockEntries(text: String): List<LocalTime>? = runCatching {
    normalizedCalendarTimes(text.split(',', '\uff0c', '\u3001', ';', '\uff1b', '\u060c', '\n')).map(LocalTime::parse)
}.getOrNull()

fun formatPlanClock(time: LocalTime): String = PLAN_CLOCK.format(time)

/** Time selector writes back to the edit box: zero filling, deduplication, sorting, consistent with the hourly rules when saving. */
fun normalizedClockText(times: List<LocalTime>): String =
    times.map(::formatPlanClock).distinct().sorted().joinToString(", ")

fun newPlanDraft(nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): PlanDraft {
    val first = Instant.ofEpochMilli(nowMs).atZone(zone).plusHours(1).withSecond(0).withNano(0)
    return PlanDraft(
        content = "",
        firstAt = EDIT_TIME.format(first),
        zone = zone.id,
        weekdays = setOf(first.dayOfWeek.value),
    )
}

fun TriggerDefinition.toPlanDraft(): PlanDraft {
    val executionWindow = when {
        reminderText != null || executionWindows.isEmpty() -> PlanExecutionWindow.Anytime
        executionWindowZone == DEEPSEEK_OFF_PEAK_ZONE && executionWindows == DEEPSEEK_OFF_PEAK_WINDOWS -> PlanExecutionWindow.DeepSeekOffPeak
        else -> PlanExecutionWindow.Custom
    }
    val zone = calendarZone ?: executionWindowZone.takeIf { executionWindow == PlanExecutionWindow.Custom }
        ?: ZoneId.systemDefault().id
    val custom = executionWindows.firstOrNull().takeIf { executionWindow == PlanExecutionWindow.Custom }
    return PlanDraft(
        content = reminderText ?: goal,
        reminder = reminderText != null,
        condition = conditionGoal.orEmpty(),
        repeat = when {
            calendarTime != null && calendarDays.isEmpty() -> PlanRepeat.Daily
            calendarTime != null -> PlanRepeat.Weekly
            intervalMs != null -> PlanRepeat.Interval
            else -> PlanRepeat.Once
        },
        firstAt = formatPlanEditorTime(nextAtMs, zone),
        intervalMinutes = intervalMs?.let { (it / 60_000).toString() } ?: "60",
        clock = calendarClocks().takeIf { it.isNotEmpty() }?.joinToString(", ") ?: "09:00",
        zone = zone,
        executionZone = executionWindowZone.takeIf { executionWindow == PlanExecutionWindow.Custom } ?: zone,
        weekdays = calendarDays.toSet(),
        whenIdle = idleOnly,
        enabled = enabled,
        notifyWhen = notifyWhen,
        cooldownMinutes = cooldownMs?.let { (it / 60_000).toString() }.orEmpty(),
        executionWindow = executionWindow,
        windowStart = custom?.let { formatExecutionWindowMinute(it.startMinute) } ?: "22:00",
        windowEnd = custom?.let { formatExecutionWindowMinute(it.endMinute) } ?: "02:00",
        preauthorizedCallNumber = preauthorizedCallNumber.orEmpty(),
    )
}

fun TriggerDefinition.toCopyPlanDraft(nowMs: Long): PlanDraft {
    // The edit page does not have a toggle enabled: the copied new task is still open just like the newly created one
    val draft = toPlanDraft().copy(enabled = true)
    return when {
        draft.repeat == PlanRepeat.Daily || draft.repeat == PlanRepeat.Weekly -> draft
        nextAtMs > nowMs -> draft.withCopiedFirstAt(nextAtMs)
        intervalMs != null -> {
            // The initial time progressively follows the original schedule, and the execution window only takes effect when the actual execution time is calculated.
            val schedule = copy(executionWindowZone = null, executionWindows = emptyList())
            draft.withCopiedFirstAt(upcoming(schedule, nowMs + 1, 1).single())
        }
        else -> draft.copy(firstAt = newPlanDraft(nowMs, ZoneId.of(draft.zone)).firstAt)
    }
}

/**
 * During copying, the "first execution" with seconds is rounded up to the next minute,
 * To avoid falling before the current moment after the seconds are cut, which would be marked as "time is not in the future" when saved.
 */
private fun roundedCopyFirstAt(atMs: Long, zone: String): ZonedDateTime {
    val time = Instant.ofEpochMilli(atMs).atZone(ZoneId.of(zone))
    return if (time.second == 0 && time.nano == 0) time else time.withSecond(0).withNano(0).plusMinutes(1)
}

/**
 * The first execution moment of replication: the next time is in the future (one-time and fixed intervals), and the next shift after the interval all proceed from here.
 * The page only lists the local hour; It happens to be the repeat clock after callback (that clock appears twice on that day), and the clock parse will fall to the earlier one,
 * The earlier one has already passed and cannot be saved, so note its offset ([PlanDraft.copiedFirstAt]) and restore it according to this when saving.
 */
private fun PlanDraft.withCopiedFirstAt(atMs: Long): PlanDraft {
    val firstAt = roundedCopyFirstAt(atMs, zone)
    val local = firstAt.toLocalDateTime()
    return copy(
        firstAt = formatPlanEditorTime(local),
        copiedFirstAt = firstAt.takeIf { it.offset != local.atZone(it.zone).offset },
    )
}

/**
 * Turn forms into a persistent plan. When editing, only the fields responsible for the form are replaced, retaining IDs, conversations, and execution ledgers;
 * After the condition's semantics change, the old value can no longer serve as the baseline for comparing the new condition.
 */
fun editedTrigger(
    draft: PlanDraft,
    original: TriggerDefinition?,
    newId: String,
    newThreadId: String,
    nowMs: Long,
    source: TriggerSource = TriggerSource.User,
    preserveFutureCalendarStart: Boolean = true,
): TriggerDefinition {
    val content = draft.content.trim()
    if (content.isEmpty()) invalid(PlanValidation.MissingContent)
    if (content.length > if (draft.reminder) 2_000 else 4_000) invalid(PlanValidation.ContentTooLong)
    val condition = draft.condition.trim().ifEmpty { null }
    if ((condition?.length ?: 0) > 2_000) invalid(PlanValidation.ConditionTooLong)
    if (draft.reminder && condition != null) invalid(PlanValidation.ReminderWithCondition)
    val zone = try { ZoneId.of(draft.zone.trim()) } catch (e: Exception) {
        invalid(PlanValidation.InvalidZone)
    }
    val execution = when {
        draft.reminder || draft.executionWindow == PlanExecutionWindow.Anytime -> null
        draft.executionWindow == PlanExecutionWindow.DeepSeekOffPeak ->
            DEEPSEEK_OFF_PEAK_ZONE to DEEPSEEK_OFF_PEAK_WINDOWS
        else -> try {
            ZoneId.of(draft.executionZone.trim()).id to listOf(customExecutionWindow(draft.windowStart, draft.windowEnd))
        } catch (e: Exception) {
            invalid(PlanValidation.InvalidExecutionWindow)
        }
    }
    val nextAt: Long
    var intervalMs: Long? = null
    var calendarTime: String? = null
    var calendarTimes: List<String> = emptyList()
    var calendarZone: String? = null
    var calendarDays: List<Int> = emptyList()
    when (draft.repeat) {
        PlanRepeat.Once, PlanRepeat.Interval -> {
            val firstAt = draft.firstAt.trim()
            // The form is only displayed for minutes; When local time and time zones are not modified, the originally planned seconds and milliseconds are retained.
            val originalTime = original?.takeIf {
                it.calendarTime == null && zone.id == it.toPlanDraft().zone &&
                    firstAt == formatPlanEditorTime(it.nextAtMs, zone.id)
            }?.nextAtMs
            val copiedTime = draft.copiedFirstAt?.takeIf {
                it.zone == zone && firstAt == formatPlanEditorTime(it.toLocalDateTime())
            }?.toInstant()?.toEpochMilli()
            nextAt = originalTime ?: copiedTime ?: try {
                // The model retains ISO time to preserve seconds and offsets; The page continues to use the local yyyy-MM-dd HH:mm.
                runCatching { Instant.parse(firstAt).toEpochMilli() }.getOrElse {
                    LocalDateTime.parse(firstAt, EDIT_TIME).atZone(zone).toInstant().toEpochMilli()
                }
            } catch (e: Exception) {
                invalid(PlanValidation.InvalidFirstTime)
            }
            if (draft.repeat == PlanRepeat.Interval) {
                val minutes = draft.intervalMinutes.trim().toLongOrNull()
                if (minutes == null || minutes !in 1..525_600) invalid(PlanValidation.InvalidInterval)
                intervalMs = minutes * 60_000
            }
            val unchangedTime = original != null && original.calendarTime == null &&
                original.nextAtMs == nextAt && original.intervalMs == intervalMs &&
                (!draft.enabled || original.enabled)
            if (nextAt <= nowMs && !unchangedTime) invalid(PlanValidation.TimeNotFuture)
        }
        PlanRepeat.Daily, PlanRepeat.Weekly -> {
            val days = if (draft.repeat == PlanRepeat.Weekly) draft.weekdays.sorted() else emptyList()
            if (draft.repeat == PlanRepeat.Weekly && (days.isEmpty() || days.any { it !in 1..7 })) {
                invalid(PlanValidation.InvalidWeekdays)
            }
            val clocks = try {
                normalizedCalendarTimes(draft.clock.split(',', '\uff0c', '\u3001', ';', '\uff1b', '\u060c', '\n'))
            } catch (e: Exception) {
                invalid(PlanValidation.InvalidClock)
            }
            // Scheduling is only advanced when the calendar plan is claimed. When free time may pass through the execution window, the original hours must still be retained for this execution to be recorded.
            val originalStart = original?.takeIf {
                preserveFutureCalendarStart && it.matchesCalendarRule(clocks, zone.id, days)
            }?.takeIf {
                // The time slots remain unchanged (both sides of "at any time" are empty slots), and they are waiting for something that hasn't been claimed: there is an execution period, or any time but only when idle
                it.nextAtMs > nowMs || (it.enabled && draft.enabled &&
                    it.executionWindowZone == execution?.first && it.executionWindows == execution?.second.orEmpty() &&
                    (execution != null || (it.idleOnly && draft.whenIdle)))
            }?.nextAtMs
            nextAt = originalStart ?: nextCalendarAt(clocks, zone.id, days, nowMs)
            calendarTime = clocks.first()
            calendarTimes = clocks.takeIf { it.size > 1 }.orEmpty()
            calendarZone = zone.id
            calendarDays = days
        }
    }
    val cooldownMs = if (condition != null && draft.cooldownMinutes.isNotBlank()) {
        val minutes = draft.cooldownMinutes.trim().toLongOrNull()
        if (minutes == null || minutes !in 1..525_600) invalid(PlanValidation.InvalidCooldown)
        minutes * 60_000
    } else null
    val reminderText = content.takeIf { draft.reminder }
    val preauthorizedCallNumber = if (draft.reminder) null else draft.preauthorizedCallNumber.trim().ifEmpty { null }
        ?.let { normalizedCallNumber(it) ?: invalid(PlanValidation.InvalidCallNumber) }
    val base = original ?: TriggerDefinition(newId, newThreadId, content, nextAt, source = source)
    val updated = base.copy(
        goal = content,
        nextAtMs = nextAt,
        intervalMs = intervalMs,
        conditionGoal = condition,
        enabled = draft.enabled,
        idleOnly = draft.whenIdle,
        reminderText = reminderText,
        calendarTime = calendarTime,
        calendarZone = calendarZone,
        calendarDays = calendarDays,
        calendarTimes = calendarTimes,
        notifyWhen = draft.notifyWhen,
        cooldownMs = cooldownMs,
        executionWindowZone = execution?.first,
        executionWindows = execution?.second.orEmpty(),
        preauthorizedCallNumber = preauthorizedCallNumber,
    )
    return if (original == null) updated else updated.withConditionHistoryFrom(original)
}

private fun invalid(reason: PlanValidation): Nothing = throw PlanValidationException(reason)
