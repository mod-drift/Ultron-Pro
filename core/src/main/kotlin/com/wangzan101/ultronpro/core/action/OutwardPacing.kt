package com.wangzan101.ultronpro.core.action

import com.wangzan101.ultronpro.core.net.UrlHost
import kotlin.random.Random

/**
 * Intervals between external actions (pure logic, not touching clock or interface): Irreversible determination of recognized send, submission (contact others, application), delete, order,
 * When working consecutively on the same website or app, there is a random interval between the two sessions, like a person processing them one by one, not a single second.
 * Regardless of whether there is a page break in between: pauses are managed by the rhythm of the webpage. The phone and the website are the same set, because the determination is the same.
 *
 * - The first time in a website (app) is not equal;
 * - After that, each time there is at least a randomly selected segment from [Limits.firstGapMs] from the previous window. The more you do in this window, the more segments you add each ([Limits.perActionMs]),
 *   None exceed [Limits.maxGapMs];
 * - Intervals count from the last finish, including time spent reading pages or thinking about the next step, only filling in the gaps;
 * - For web pages, use the registrable domain name (www.example.com and m.example.com are the same), for mobile phones, use the package name; Other websites and apps are each considered their own thing.
 *
 * - Only on websites or apps where the user has chosen a slower operation pace ([pacedAt] is true; The variation of "fast" is seen in [com.wangzan101.ultronpro.core.cap.phone.AppPacePlan.outwardPacing]).
 *
 * [Off] Never wait (test, use it for callers who don't need rhythm).
 */
class OutwardPacing(
    private val random: Random?,
    val limits: Limits = Limits(),
    /** Whether the website or app should be separated; By default, they all need to be used. */
    private val pacedAt: (String) -> Boolean = { true },
) {
    /** Duration: milliseconds. */
    data class Limits(
        /** The interval range between the second and the first. */
        val firstGapMs: LongRange = 8_000L..20_000L,
        /** After that, each time you do it, increase the upper and lower limits by a certain amount (lower limit, upper limit). */
        val perActionMs: Pair<Long, Long> = 500L to 1_000L,
        /** Upper limit of intervals. */
        val maxGapMs: Long = 30_000L,
        /** Calculate the time window for 'how many times you've done it recently.' */
        val windowMs: Long = 30 * 60_000L,
    )

    private class Done(val site: String, val atMs: Long, val gapMs: Long)

    private val done = ArrayDeque<Done>()

    /** Rhythmic (not [Off]). */
    val paced: Boolean get() = random != null

    /** How long must you wait before performing the next outward action on [site]: If there is still no gap after the last time, it is the remaining time; otherwise, it is 0. */
    @Synchronized
    fun waitBefore(site: String, nowMs: Long): Long {
        if (random == null || !pacedAt(site)) return 0
        prune(nowMs)
        val last = done.lastOrNull { it.site == site } ?: return 0
        return (last.gapMs - (nowMs - last.atMs)).coerceIn(0, limits.maxGapMs)
    }

    /** Performed an external action on [site]: Set the minimum interval between the next time based on how many times this window has been performed. */
    @Synchronized
    fun noteDone(site: String, nowMs: Long) {
        if (random == null || !pacedAt(site)) return
        prune(nowMs)
        val count = done.count { it.site == site } + 1
        done.addLast(Done(site, nowMs, gapAfter(count)))
    }

    /** The interval from [n] times (n ≥ 1) to the next one. */
    private fun gapAfter(n: Int): Long {
        val r = random ?: return 0
        val extra = (n - 1).toLong()
        val lo = (limits.firstGapMs.first + extra * limits.perActionMs.first).coerceAtMost(limits.maxGapMs)
        val hi = (limits.firstGapMs.last + extra * limits.perActionMs.second).coerceAtMost(limits.maxGapMs)
        return if (lo >= hi) hi else r.nextLong(lo, hi + 1)
    }

    private fun prune(nowMs: Long) {
        while (done.isNotEmpty() && nowMs - done.first().atMs > limits.windowMs) done.removeFirst()
    }

    companion object {
        /** Never wait. */
        val Off = OutwardPacing(null)

        /** Like the rhythm of people processing each piece; [random] Can be replaced with fixed seeds (testing). */
        fun human(random: Random = Random.Default, limits: Limits = Limits(), pacedAt: (String) -> Boolean = { true }) =
            OutwardPacing(random, limits, pacedAt)

        /** Which website or app does one screen belong to: Webpage ([web] is true) by the domain name that can be registered, and by the package name on the mobile phone. */
        fun siteOf(packageName: String?, web: Boolean): String? {
            val p = packageName?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
            return if (web) UrlHost.registrable(p) ?: p else p
        }
    }
}
