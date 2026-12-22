package com.wangzan101.ultronpro.core.model.usage

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * Depends on which time period. [Last24Hours] is the rolling last 24 hours (including the current hour), divided into hours;
 * [LastDays] is the last few local calendar days including today, [Custom] is the local date [from]..[to] (both ends included), both are based on days,
 * Hours exceeding [UsageQuery.MAX_DAILY_BARS] days are divided into weeks.
 */
sealed interface UsageRange {
    data object Last24Hours : UsageRange
    data class LastDays(val days: Int) : UsageRange
    data class Custom(val from: LocalDate, val to: LocalDate) : UsageRange
}

/** How long is a bar in the trend chart. */
enum class UsageStep { Hour, Day, Week }

/** Total over a period of time. [tokens] is input plus output (cache hits are counted in the input, not added). */
data class UsageTotals(
    val input: Long = 0,
    val output: Long = 0,
    val cached: Long = 0,
    val calls: Long = 0,
    val callsWithoutUsage: Long = 0,
) {
    val tokens: Long get() = input + output

    operator fun plus(n: UsageCounts) =
        UsageTotals(input + n.input, output + n.output, cached + n.cached, calls + n.calls, callsWithoutUsage + n.callsWithoutUsage)
}

/**
 * One of the trends is that [start] is the local time of the beginning of this cell (hourly, hourly, day by day, week by day, day by week, zero)
 * [lastDay] is the last day of this cell in a weekly basis (inclusive; the last cell may be less than 7 days), and the rest are null.
 * [byProvider] is the token of each service provider in this box (those without usage are not listed).
 */
data class UsageBucket(
    val start: LocalDateTime,
    val tokens: Long,
    val byProvider: Map<String, Long> = emptyMap(),
    val lastDay: LocalDate? = null,
)

/** The usage of a certain purpose in a model; [share] is the proportion of this model (0..1). It is only used for one dimension of statistics and is not differentiated on the interface. */
data class PurposeUsage(val purpose: UsagePurpose, val totals: UsageTotals, val share: Double)

/** The usage of the next model of a service provider; [share] is the proportion of this service provider. */
data class ModelUsage(val model: String, val totals: UsageTotals, val share: Double, val purposes: List<PurposeUsage>)

/**
 * The usage of a service provider; [share] is the proportion of the total. [name] is the current name. When the service provider has deleted it ([deleted]), it is the name left during accounting.
 * [order] is the fixed order of this service provider (connected ones are in the order of connection, deleted ones are in the back, according to the earliest accounting time), and the color matching is determined according to it.
 * The time range does not change.
 */
data class ProviderUsage(
    val id: String,
    val name: String,
    val deleted: Boolean,
    val totals: UsageTotals,
    val share: Double,
    val models: List<ModelUsage>,
    val order: Int = 0,
)

/** Statistics for a period of time: total, trend chart ([step] is as long as one grid), breakdown by service provider › model › purpose, each layer is ordered from most to least by token. */
data class UsageReport(
    val range: UsageRange,
    val step: UsageStep,
    val totals: UsageTotals,
    val series: List<UsageBucket>,
    val providers: List<ProviderUsage>,
) {
    val hourly: Boolean get() = step == UsageStep.Hour

    fun provider(id: String): ProviderUsage? = providers.firstOrNull { it.id == id }
}

/**
 * Calculate statistics from the contents of the ledger. The ledger is saved on the hour in UTC. Change to local time and do this here: a bucket on the hour falls on the local day based on the time it starts.
 * (The date boundary uses the rules of [LocalDate.atStartOfDay], and the 23rd or 25th hour of daylight saving time is also correct);
 * Where the time zone differs from UTC by half an hour, the hour across local zero is counted to the day it starts.
 */
object UsageQuery {
    private const val HOUR_MS = UsageLedger.HOUR_MS

    /** The maximum number of sticks can be divided by day; then the long press can be divided by week (one stick every 7 days from the first day). */
    const val MAX_DAILY_BARS = 45

    /**
     * [live] is the service provider that is still connected (id → name), arranged in order of connection (the iteration order is the order);
     * Those that are not included have been deleted, and the names are left in the ledger.
     */
    fun report(snapshot: UsageSnapshot, range: UsageRange, now: Instant, zone: ZoneId, live: Map<String, String>): UsageReport {
        val nowHour = Math.floorDiv(now.toEpochMilli(), HOUR_MS)
        val today = now.atZone(zone).toLocalDate()
        // Rows to the first columns; not in range null
        val slot: (Long) -> Int?
        val starts: List<LocalDateTime>
        val lastDays: List<LocalDate?>
        val step: UsageStep
        when (range) {
            UsageRange.Last24Hours -> {
                val first = nowHour - 23
                step = UsageStep.Hour
                starts = (0 until 24).map { i -> LocalDateTime.ofInstant(Instant.ofEpochMilli((first + i) * HOUR_MS), zone) }
                lastDays = starts.map { null }
                slot = { h -> (h - first).takeIf { it in 0..23 }?.toInt() }
            }
            is UsageRange.LastDays, is UsageRange.Custom -> {
                val (from, to) = days(range, today)
                val count = ChronoUnit.DAYS.between(from, to).toInt() + 1
                val days = if (count > MAX_DAILY_BARS) 7 else 1
                step = if (days == 7) UsageStep.Week else UsageStep.Day
                val bars = (count + days - 1) / days
                starts = (0 until bars).map { from.plusDays(it.toLong() * days).atStartOfDay() }
                lastDays = (0 until bars).map { i -> if (days == 1) null else minOf(from.plusDays(i * 7L + 6), to) }
                slot = { h ->
                    val d = Instant.ofEpochMilli(h * HOUR_MS).atZone(zone).toLocalDate()
                    if (d < from || d > to) null else ChronoUnit.DAYS.between(from, d).toInt() / days
                }
            }
        }

        val bars = LongArray(starts.size)
        val perBar = List(starts.size) { HashMap<String, Long>() }
        val byKey = HashMap<UsageKey, UsageTotals>()
        val firstSeen = HashMap<String, Long>()
        var total = UsageTotals()
        for (row in snapshot.rows) {
            firstSeen.merge(row.key.providerId, row.hour, ::minOf)
            val i = slot(row.hour) ?: continue
            val t = row.counts.input + row.counts.output
            bars[i] += t
            if (t > 0) perBar[i].merge(row.key.providerId, t, Long::plus)
            byKey[row.key] = (byKey[row.key] ?: UsageTotals()) + row.counts
            total += row.counts
        }

        // Fixed order: consecutive sequences of connections, deleted lines of rear, as early as possible
        val liveOrder = live.keys.withIndex().associate { (i, id) -> id to i }
        val goneOrder = firstSeen.keys.filter { it !in live }.sortedWith(compareBy<String> { firstSeen.getValue(it) }.thenBy { it })
            .withIndex().associate { (i, id) -> id to live.size + i }

        val providers = byKey.entries.groupBy { it.key.providerId }.map { (pid, entries) ->
            val models = entries.groupBy { it.key.model }.map { (model, es) ->
                val mTotal = es.fold(UsageTotals()) { a, e -> a.add(e.value) }
                val purposes = es.groupBy { it.key.purpose }.map { (p, ps) -> p to ps.fold(UsageTotals()) { a, e -> a.add(e.value) } }
                    .sortedWith(compareByDescending<Pair<UsagePurpose, UsageTotals>> { it.second.tokens }
                        .thenByDescending { it.second.calls }.thenBy { it.first.ordinal })
                    .map { (p, t) -> PurposeUsage(p, t, share(t, mTotal)) }
                Triple(model, mTotal, purposes)
            }
            val pTotal = models.fold(UsageTotals()) { a, m -> a.add(m.second) }
            val sortedModels = models.sortedWith(compareByDescending<Triple<String, UsageTotals, List<PurposeUsage>>> { it.second.tokens }
                .thenByDescending { it.second.calls }.thenBy { it.first })
                .map { (m, t, ps) -> ModelUsage(m, t, share(t, pTotal), ps) }
            val name = live[pid] ?: snapshot.providerNames[pid] ?: pid
            ProviderUsage(
                pid, name, deleted = pid !in live, totals = pTotal, share = share(pTotal, total), models = sortedModels,
                order = liveOrder[pid] ?: goneOrder.getValue(pid),
            )
        }.sortedWith(compareByDescending<ProviderUsage> { it.totals.tokens }.thenByDescending { it.totals.calls }.thenBy { it.order })

        return UsageReport(
            range, step, totals = total,
            series = starts.indices.map { i -> UsageBucket(starts[i], bars[i], perBar[i], lastDays[i]) },
            providers = providers,
        )
    }

    /** The number of days in the daily range (including both ends); if the custom ends are written backwards, they will be reversed. */
    fun days(range: UsageRange, today: LocalDate): Pair<LocalDate, LocalDate> = when (range) {
        is UsageRange.LastDays -> today.minusDays(range.days.coerceAtLeast(1) - 1L) to today
        is UsageRange.Custom -> if (range.from <= range.to) range.from to range.to else range.to to range.from
        UsageRange.Last24Hours -> today.minusDays(1) to today
    }

    private fun UsageTotals.add(o: UsageTotals) =
        UsageTotals(input + o.input, output + o.output, cached + o.cached, calls + o.calls, callsWithoutUsage + o.callsWithoutUsage)

    private fun share(part: UsageTotals, whole: UsageTotals): Double =
        if (whole.tokens <= 0) 0.0 else part.tokens.toDouble() / whole.tokens
}
