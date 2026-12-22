package com.wangzan101.ultronpro.core.cap.web

import com.wangzan101.ultronpro.core.net.UrlHost
import com.wangzan101.ultronpro.core.run.waitOrSteer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import com.wangzan101.ultronpro.core.screen.uistate.DwellInterrupted
import com.wangzan101.ultronpro.core.screen.uistate.IdleScroll
import com.wangzan101.ultronpro.core.screen.uistate.PageLimitReached
import com.wangzan101.ultronpro.core.screen.uistate.PlacePace

/**
 * Press [PagePacing] to stay in a task: Looking at the address of the page ([seen]), I recognize a new page, and when scrolling down, the page itself pulls in a batch of content ([loadedMore])
 * Also counts as one page; before the page change action [before] makes up for the time that the page has not stopped, how long it has been stopped and handed over to [onWait] (recorded as the wait for this call).
 * [pace] gives a site-based view of the speed of the site's view by host name.
 * When [idle] is given and the action is not performed according to the screen coordinates (the port is handed over), the page will be gently scrolled a few times according to its arrangement during the stay ([WebPort.idleScroll]), and then handed over to [onIdleScroll] after a few scrolls.
 * When the number of pages from this task on the same website reaches the upper limit, [before] no longer waits and throws [PageLimitReached]: the caller does not perform this action;
 * The upper limit only applies to browsing: external actions (sending, submitting, between [outwardStart] and [outwardEnd]) are not blocked.
 * This task will no longer have an upper limit after completing external actions on this website.
 * The user interrupts during the stay ([waitOrSteer]), [before] no longer waits, throws [DwellInterrupted]: the caller also does not perform this action;
 * The part that is not paused on this page is not considered paused, and will be filled in before changing the page next time.
 */
internal class PageDwell(
    private val pacing: PagePacing,
    private val pace: (String) -> PlacePace = { PlacePace.NORMAL },
    private val idle: IdleScroll? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
) {
    /** Called after stopping (the parameter is the number of milliseconds to stop). */
    var onWait: (Long) -> Unit = {}

    /** Called after gently scrolling the page while staying (the parameter is the number of scrolls). */
    var onIdleScroll: (Int) -> Unit = {}

    /** Called after gently scrolling through the page while staying, and before taking action (revisit the appearance before the action to avoid counting scrolling as the effect of the action). */
    var afterIdle: suspend () -> Unit = {}

    private var lastUrl: String? = null

    private val paces = HashMap<String, PlacePace>()

    val paced: Boolean get() = pacing.paced

    /** I saw the address of the page at the moment (the result of reading the screen and opening the web page): it is different from the last time I saw it (not counting the # after), it is a new page. */
    @Synchronized
    fun seen(url: String?) {
        val u = url?.substringBefore('#')?.takeIf { it.startsWith("http://") || it.startsWith("https://") } ?: return
        if (u == lastUrl) return
        lastUrl = u
        pacing.noteLoad(u, clock(), paceOf(u))
    }

    /** The address has not changed, and the page itself has pulled in a batch of content (scroll down to load more). */
    @Synchronized
    fun loadedMore() {
        lastUrl?.let { pacing.noteLoad(it, clock(), paceOf(it)) }
    }

    /** The user replied: The number of pages on each website will be recalculated. */
    fun userAnswered() = pacing.userAnswered()

    /** The website where the external action is being performed (registerable domain name); if not, null. */
    @Volatile private var outwardNow: String? = null

    /** Make an external action on [site] (website host name): this time it is not restricted by the page limit. */
    fun outwardStart(site: String) { outwardNow = siteKey(site) }

    /** When the external action is completed; [done] (done), this website will no longer have a page limit. */
    fun outwardEnd(site: String, done: Boolean) {
        outwardNow = null
        if (done) pacing.outwardDone(site)
    }

    /**
     * Before changing the page: If the page is not stopped enough, make up for it; [target] is the URL to be opened (when opening the web page), not the website of this page at the moment. Returns how long it was paused.
     * When [port] is given (the action is not based on the screen coordinates), you can gently scroll the page a few times while staying. When [gate], first check the page limit, and then throw [PageLimitReached].
     */
    suspend fun before(target: String? = null, port: WebPort? = null, gate: Boolean = true): Long {
        val site = target ?: synchronized(this) { lastUrl } ?: return 0
        val p = paceOf(site)
        if (gate && siteKey(site) != outwardNow && pacing.capReached(site, p)) {
            throw PageLimitReached(hostOf(site), pacing.pagesOn(site), pacing.capFor(p) ?: 0, PageLimitReached.Scope.WEB_PAGES)
        }
        val wait = pacing.waitBefore(site, clock())
        if (wait <= 0) return 0
        if (port != null && idle != null) idleWait(port, idle, wait) else pause(wait)
        pacing.served(site)
        onWait(wait)
        return wait
    }

    /** Stop [ms] milliseconds; it will not stop after the user interrupts, throw [DwellInterrupted]. */
    private suspend fun pause(ms: Long) {
        waitOrSteer { sleep(ms) } ?: throw DwellInterrupted()
    }

    /**
     * Pause [wait] milliseconds, during which time scroll lightly a few times according to the arrangement of [plan]; if the port says it is not convenient to scroll at this time (pop-up box, input box holding the focus, etc.), it will stop scrolling, and it still stops enough.
     * When the user interpolates the stop, the rolling results are reported in the same way, and the screen sample in the model is marked as obsolete.
     */
    private suspend fun idleWait(port: WebPort, plan: IdleScroll, wait: Long) {
        val start = clock()
        var done = 0
        suspend fun scrolled() { if (done > 0) { onIdleScroll(done); afterIdle() } }
        try {
            for (step in plan.plan(wait)) {
                val left = step.atMs - (clock() - start)
                if (left > 0) pause(left)
                val ok = try { port.idleScroll(step.fraction) } catch (e: CancellationException) { throw e } catch (e: Exception) { false }
                if (!ok) break
                done++
            }
            val rest = wait - (clock() - start)
            if (rest > 0) pause(rest)
        } catch (e: DwellInterrupted) {
            scrolled()
            throw e
        }
        scrolled()
    }

    private fun paceOf(site: String): PlacePace {
        val host = hostOf(site)
        return synchronized(paces) { paces.getOrPut(host) { pace(host) } }
    }

    private fun siteKey(site: String): String { val h = hostOf(site); return UrlHost.registrable(h) ?: h }

    private fun hostOf(site: String): String = UrlHost.of(if ("://" in site) site else "https://$site") ?: site

    /** Before scrolling down, write down the response that the page has received; use [afterScroll] after scrolling. If there are new batches of data, more data has been loaded. */
    suspend fun scrollMark(port: WebPort): Set<String>? = if (!paced) null else try {
        port.captures(null, null, false).mapTo(HashSet()) { it.id }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    suspend fun afterScroll(port: WebPort, mark: Set<String>?) {
        mark ?: return
        val fresh = try { port.captures(null, null, false) } catch (e: CancellationException) { throw e } catch (e: Exception) { return }
        if (fresh.any { it.id !in mark && batch(it) }) loadedMore()
    }

    /** A response like a batch of list data: successfully received, JSON or text, not too small (small responses such as statistics and heartbeats are not counted). */
    private fun batch(c: CapturedResponse): Boolean {
        if (c.state != CapturedResponse.State.DONE || c.status !in 200..299) return false
        val mime = c.mime?.lowercase().orEmpty()
        if ("json" !in mime && !mime.startsWith("text/")) return false
        return (c.size ?: 0) >= MORE_MIN_BYTES
    }

    private companion object {
        /** The response is at least as big as "a new batch of content". */
        const val MORE_MIN_BYTES = 2_048L
    }
}
