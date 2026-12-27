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
 * In a task, press [PagePacing] to stay: Look at the page address ([[seen]) and recognize a new page; as you scroll down, the page pulls in another batch of content ([loadedMore])
 * Also counts as a page; Before the page change action, [before] makes up for the time that the page has not paused, and the pause is passed on to [onWait] (recorded as waiting for this call).
 * [pace] Provides site knowledge by hostname and describes how fast the site is browsed.
 * If you give [idle] and the action does not follow the screen coordinates (after handing over the port), pause and gently scroll the page a few times ([WebPort.idleScroll]) according to its arrangement, then hand over to [onIdleScroll].
 * If the page in this task on the same website reaches the limit, [before] will not wait any longer, throw [PageLimitReached]: the caller does not perform this action;
 * Limit browsing: Ongoing external actions (send, submit, between [outwardStart] and [[outwardEnd]) are not blocked,
 * After completing external actions on this website, there is no longer a cap.
 * While dwelling, the user interjects ([waitOrSteer]), [before] no longer waiting, throws [DwellInterrupted]: the caller also does not perform this action;
 * The parts left unpaused on this page are not paused; they will be supplemented before the next page changes.
 */
internal class PageDwell(
    private val pacing: PagePacing,
    private val pace: (String) -> PlacePace = { PlacePace.NORMAL },
    private val idle: IdleScroll? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
) {
    /** Called after pause (parameter is how many milliseconds the pause has been held). */
    var onWait: (Long) -> Unit = {}

    /** Scroll the page slightly while staying in the room and call it (the parameter is a few scrolls). */
    var onIdleScroll: (Int) -> Unit = {}

    /** Scroll gently across the page while staying in the room and call it before performing an action (rewatch how it looks before the action to avoid counting scrolling as an action). */
    var afterIdle: suspend () -> Unit = {}

    private var lastUrl: String? = null

    private val paces = HashMap<String, PlacePace>()

    val paced: Boolean get() = pacing.paced

    /** Seeing the current address of the page (screen read, opening the page): different from the last time (excluding #), means a new page has arrived. */
    @Synchronized
    fun seen(url: String?) {
        val u = url?.substringBefore('#')?.takeIf { it.startsWith("http://") || it.startsWith("https://") } ?: return
        if (u == lastUrl) return
        lastUrl = u
        pacing.noteLoad(u, clock(), paceOf(u))
    }

    /** The address hasn't changed, but the page itself pulls in another batch of content (scroll down to load more). */
    @Synchronized
    fun loadedMore() {
        lastUrl?.let { pacing.noteLoad(it, clock(), paceOf(it)) }
    }

    /** User answered: The number of pages on each website is recalculated. */
    fun userAnswered() = pacing.userAnswered()

    /** The website where the external action is being performed (domain name can be registered); Not null. */
    @Volatile private var outwardNow: String? = null

    /** On [site] (website hostname), perform an external action: this time it is not blocked by the page limit. */
    fun outwardStart(site: String) { outwardNow = siteKey(site) }

    /** Finish the external movement; [done] (Once completed), the website no longer has a page limit. */
    fun outwardEnd(site: String, done: Boolean) {
        outwardNow = null
        if (done) pacing.outwardDone(site)
    }

    /**
     * Before changing pages: if this page isn't enough, make up for it; [target] is the URL to open (when opening a webpage), not the current page that is clicked. How long the return stopped.
     * [port] When (actions are not based on screen coordinates), you can gently scroll through the page a few times while staying. [gate] first check the page limit, then discard [PageLimitReached].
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

    /** Stop [ms] milliseconds; Once the user interrupts, it will not stop and will be tossed [DwellInterrupted]. */
    private suspend fun pause(ms: Long) {
        waitOrSteer { sleep(ms) } ?: throw DwellInterrupted()
    }

    /**
     * Pause for [wait] milliseconds, and gently roll a few times according to the arrangement of [plan]; The port said it's not convenient to scroll now (pop-up or input box holding focus, etc.), so it stopped scrolling and still stopped as usual.
     * When the user interrupts and the stay is interrupted, the few scroll clicks still report out, and the screen in the model's hand is still marked as outdated.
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

    /** Before scrolling down, note the responses received on the page; After rolling, using [afterScroll] means there is new batch data loaded. */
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

    /** Responses to a batch of list data: successfully received, JSON or text, not too small (small responses like statistics or heartbeat do not count). */
    private fun batch(c: CapturedResponse): Boolean {
        if (c.state != CapturedResponse.State.DONE || c.status !in 200..299) return false
        val mime = c.mime?.lowercase().orEmpty()
        if ("json" !in mime && !mime.startsWith("text/")) return false
        return (c.size ?: 0) >= MORE_MIN_BYTES
    }

    private companion object {
        /** At least this much is the response that counts as "another batch of content." */
        const val MORE_MIN_BYTES = 2_048L
    }
}
