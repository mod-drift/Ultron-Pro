package com.wangzan101.ultronpro.core.cap.web

import com.wangzan101.ultronpro.core.net.UrlHost
import kotlin.random.Random
import com.wangzan101.ultronpro.core.screen.uistate.PlacePace

/**
 * The rhythm of scrolling down page by page (pure logic, without touching the clock or pages): When people open a page, they always have to look at it for a while before turning to the next page or clicking on the next.
 * Each new page ([noteLoad]: opens a new address, or when scrolling down, the page pulls a new batch of content) and determines how long to stay on that page based on how many pages the website has recently viewed;
 * Before switching pages (opening the same site, clicking, backing, scrolling down, pressing the key), ask [waitBefore]: If you haven't paused enough on this page, make up the remaining time.
 *
 * - The first page of a website keeps moving (the first action is normal when you first arrive);
 * - From the second page onward, the dwell duration is randomly selected in [Limits.firstDwellMs]; the more you look at the most recent [Limits.windowMs], the upper and lower limits are each added by one segment ([Limits.perPageMs]),
 *   None exceed [Limits.maxDwellMs];
 * - Stop from the moment the page arrives, including the time the model spends thinking and reading the page, only filling in the insufficient parts;
 * - Websites are recognized as registrable domains (www.example.com and m.example.com are the same); Go to another website, and there, count from the first page.
 * - Site knowledge says that when a website limits browsing speed ([PlacePace.CAREFUL]), pages of this website stay within the range of [[careful] (longer).
 * - When a page limit ([Limits.pageCap]) is set, the maximum number of pages per task from the same website can be this much. After that, [capReached] is true, and the caller stops changing pages;
 *   By default, it is not set (forcibly stopping to ask for instructions will cause tasks like reading or summarizing and tasks without anyone nearby to be completed, and the risk of being blocked is reduced by staying longer);
 *   After the user answers ([userAnswered]), count again. Limit to browsing: After performing external actions ([outwardDone], such as sending or submitting),
 *   This website will no longer have a limit for the rest of the task (batch contacts and deliveries must meet the website's own limits), and will remain as usual.
 *
 * [Off] Never waits, nor does it have a page limit (used for testing and callers who don't need rhythm).
 */
class PagePacing(private val random: Random?, val limits: Limits = Limits(), val careful: Limits = Limits.CAREFUL) {
    /** Duration: milliseconds. */
    data class Limits(
        /** The scope of the second page of a website. */
        val firstDwellMs: LongRange = 4_000L..7_000L,
        /** After that, for each additional page, increase the upper and lower limits by a certain amount (lower and upper limits). */
        val perPageMs: Pair<Long, Long> = 600L to 1_000L,
        /** Limit of staying: no matter how many pages you have, never exceed it. */
        val maxDwellMs: Long = 12_000L,
        /** Count the time window for 'how many pages have been viewed recently.' */
        val windowMs: Long = 10 * 60_000L,
        /** How many pages can the same website appear in a task (between user responses); null means no limit (default). */
        val pageCap: Int? = null,
    ) {
        companion object {
            /** Websites that limit browsing speed: pause longer on each page. */
            val CAREFUL = Limits(firstDwellMs = 10_000L..16_000L, perPageMs = 600L to 1_000L, maxDwellMs = 30_000L)
        }
    }

    private class Load(val site: String, val atMs: Long, var dwellMs: Long, val limits: Limits)

    private val loads = ArrayDeque<Load>()

    /** In this task (since the last user reply), how many pages have been posted on various websites? Does not clear with the time window. */
    private val pages = HashMap<String, Int>()

    /** Websites that have taken external actions in this task: page count limits no longer count toward them; The user's response was unclear. */
    private val outward = HashSet<String>()

    /** Rhythmic (not [Off]). */
    val paced: Boolean get() = random != null

    /**
     * A new page of content (hostname or URL) has appeared on [site]; Return to the length of stay set on this page.
     * [pace] is a term used by site knowledge to describe how quickly a website is browsed.
     */
    @Synchronized
    fun noteLoad(site: String, nowMs: Long, pace: PlacePace = PlacePace.NORMAL): Long {
        if (random == null) return 0
        val key = key(site) ?: return 0
        prune(nowMs)
        val l = limitsFor(pace)
        val seen = loads.count { it.site == key }
        val dwell = if (seen == 0) 0 else dwellFor(seen + 1, l)
        loads.addLast(Load(key, nowMs, dwell, l))
        pages[key] = (pages[key] ?: 0) + 1
        return dwell
    }

    /** In this task (since the last user reply), [site] has appeared several pages. */
    @Synchronized
    fun pagesOn(site: String): Int = key(site)?.let { pages[it] } ?: 0

    /** Limit the number of pages by [pace]; null means not set. */
    fun capFor(pace: PlacePace): Int? = limitsFor(pace).pageCap

    /** [site] The page you came on has reached its limit: you must stop before switching pages (user agrees to check later). Websites that have performed external actions ([[outwardDone]) and [[Off] are always false. */
    @Synchronized
    fun capReached(site: String, pace: PlacePace = PlacePace.NORMAL): Boolean =
        random != null && key(site)?.let { it in outward } != true && capFor(pace)?.let { pagesOn(site) >= it } == true

    /** This task performed an external action (send, submit) on [site]: the page limit will no longer be set for the remainder of the website. */
    @Synchronized
    fun outwardDone(site: String) {
        key(site)?.let(outward::add)
    }

    /** User has answered (answered follow-up questions, returned to takeover): The page counts for each website are recounted. */
    @Synchronized
    fun userAnswered() = pages.clear()

    /**
     * How long must you wait before performing a possible page break on [site]: The most recent page from this site is the remaining time; otherwise, 0.
     * [Off] is always 0.
     */
    @Synchronized
    fun waitBefore(site: String?, nowMs: Long): Long {
        if (random == null) return 0
        val key = site?.let(::key) ?: return 0
        val last = loads.lastOrNull() ?: return 0
        if (last.site != key) return 0
        return (last.dwellMs - (nowMs - last.atMs)).coerceIn(0, last.limits.maxDwellMs)
    }

    /** On [site], you have paused enough for the most recent page (caller waited): actions after this page will not wait. */
    @Synchronized
    fun served(site: String) {
        val key = key(site) ?: return
        loads.lastOrNull()?.takeIf { it.site == key }?.dwellMs = 0
    }

    private fun limitsFor(pace: PlacePace) = if (pace == PlacePace.CAREFUL) careful else limits

    /** Page [[n] (n ≥ 2) dwell duration according to [[l]. */
    private fun dwellFor(n: Int, l: Limits): Long {
        val r = random ?: return 0
        val extra = (n - 2).toLong()
        val lo = (l.firstDwellMs.first + extra * l.perPageMs.first).coerceAtMost(l.maxDwellMs)
        val hi = (l.firstDwellMs.last + extra * l.perPageMs.second).coerceAtMost(l.maxDwellMs)
        return if (lo >= hi) hi else r.nextLong(lo, hi + 1)
    }

    private fun prune(nowMs: Long) {
        while (loads.isNotEmpty() && nowMs - loads.first().atMs > limits.windowMs) loads.removeFirst()
    }

    private fun key(site: String): String? {
        val host = UrlHost.of(if ("://" in site) site else "https://$site") ?: return null
        return UrlHost.registrable(host) ?: host
    }

    companion object {
        /** Never wait. */
        val Off = PagePacing(null)

        /** Like the pace of a person browsing a webpage; [random] Can be replaced with fixed seeds (testing). */
        fun human(random: Random = Random.Default, limits: Limits = Limits(), careful: Limits = Limits.CAREFUL) =
            PagePacing(random, limits, careful)
    }
}
