package com.wangzan101.ultronpro.core.cap.phone

import com.wangzan101.ultronpro.core.screen.uistate.ScreenPort
import com.wangzan101.ultronpro.core.screen.uistate.SkipNode
import com.wangzan101.ultronpro.core.screen.uistate.SkipScan
import com.wangzan101.ultronpro.core.screen.uistate.SplashMemory
import com.wangzan101.ultronpro.core.screen.uistate.VisibleTextLine
import com.wangzan101.ultronpro.core.screen.uistate.screenAttempt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Open screen ad: App just opened the Skip button on the screen for a few seconds. When App is opened, local recognition is given to light it off before it is handed over to the model
 * Saves the time for a single-step model calling and advertising countdown. It is only during the period just opened that the "jumping" elsewhere (directive page, video header) does not fall under its control.
 *
 * Search method (general to Android, regardless of brand): Do not read the entire tree, let the system perform a directed search by word and control id ([ScreenPort.skipScan]), and only get back a few hit controls.
 * Recognition:Text or description is "jumping" 3」「3s SkipSkip Ad"Close ads" and so on.;Or not text.id Inner belt. skip # Little buttons.
 * The buttons must be small (less than half the screen width and one-eighth of the screen height), and there are not many elements on the entire page (only a few on the opening page).
 * When the control tree cannot be read (the advertisement is painted on the canvas or on the web page) and there is almost nothing on the entire page, use native literacy to find the same word and click on the location.
 */
object SplashAd {
    /** A key "jumping":Pixels,[how] It's the way to recognize.(tree / ocr)。 */
    data class Target(val x: Int, val y: Int, val label: String, val how: String)

    private val SKIP_WORD = "(Skip|Skip|skip)"
    private val COUNT = "(\\d{1,2}(s|sec|sec)?)"
    private val AD_WORD = "(advertisement ads ads?"
    private val SKIP_TEXT = Regex("^$COUNT?$SKIP_WORD$AD_WORD?$COUNT?$", RegexOption.IGNORE_CASE)
    private val CLOSE_AD_TEXT = Regex("^$COUNT? ^$AD_WORD$COUNT?$^$COUNT (Close ^close) ^$", RegexOption.IGNORE_CASE)
    private val PUNCT = Regex("[\\s|｜/()（）\\[\\]【】<>《》·•:：,，.。>»›-]+")
    private val SKIP_ID = Regex("skip|splash_?close|ad_?close|close_?ad", RegexOption.IGNORE_CASE)

    /** Only when there are no more than this number of meaningful elements on the entire page can the text be read (the control tree is basically unreadable). */
    const val OCR_PAGE_ELEMENTS = 10

    fun isSkipText(raw: String): Boolean {
        val t = raw.replace(PUNCT, "").lowercase()
        if (t.isEmpty() || t.length > 12) return false
        return SKIP_TEXT.matches(t) || CLOSE_AD_TEXT.matches(t)
    }

    /**
     * Pick out the result of the orientation search; [pkg] is just opened, it's not on the screen. It's not all right. Not to look at the whole page: some ads are on the loaded front page
     * The "Back" and "Back" buttons are small to prevent errors.
     */
    fun pick(scan: SkipScan, pkg: String): SkipNode? {
        if (scan.packageName != pkg) return null
        return scan.nodes.firstOrNull { n ->
            small(n.bounds) && (isSkipText(n.text) || (n.text.isBlank() && n.id?.substringAfterLast('/')?.let(SKIP_ID::containsMatchIn) == true))
        }
    }

    /** Find by literacy results; the boundary of [lines] is 0–999, converted to pixels. */
    fun findInText(lines: List<VisibleTextLine>, width: Int, height: Int): Target? =
        lines.firstOrNull { isSkipText(it.text) && it.bounds.size == 4 && small(it.bounds) }?.let { l ->
            Target(px((l.bounds[0] + l.bounds[2]) / 2, width), px((l.bounds[1] + l.bounds[3]) / 2, height), l.text, "ocr")
        }

    /** bounds normalized to 0–999. */
    private fun small(b: List<Int>): Boolean =
        b.size == 4 && (b[2] - b[0]) in 1..500 && (b[3] - b[1]) in 1..125

    private fun px(n: Int, size: Int) = if (size <= 1) 0 else (n * (size - 1) / 999.0).toInt()
}

/**
 * [pkg] is opened and ran once: the interface is changed once (cheap, not read the whole tree; every [POLL_MS] is checked when it's not changed), and then "jumping" is done, and then there's a second point
 * It is already a normal page, or it will stop after waiting enough. Ports without directed search are returned directly.
 * Put the word recognition (more than one second) aside and run it, not blocking the search and click; errors in word recognition are treated as not recognized, and it does not count as a failure to open.
 */
object SplashAdSkipper {
    /** Before the interface changes, check it once every so long at most (when the App first starts with a white screen, almost no events are sent, and it only takes a few milliseconds to check). */
    const val POLL_MS = 100L
    /** The interval between two searches is at least this long: events come one after another during startup, and each search will occupy the main thread of the App. */
    const val MIN_GAP_MS = 40L
    /** After opening (or after clicking), the page will be released if there are no ads for a long time; the page will be released as soon as it is full (normal page), so it will only wait until it is full when the screen is still empty. */
    const val APPEAR_MS = 4_000L
    const val AFTER_TAP_MS = 1_200L
    /** Maximum number of clicks to open at one time. */
    const val MAX_TAPS = 3
    /** Normal page: There are so many meaningful controls, just pretend there are no ads. */
    const val LOADED_ELEMENTS = 25
    /** The maximum time it takes to open once is this long. */
    const val MAX_MS = 5_000L
    /** Look at it for so long after seeing the normal page. */
    const val LINGER_MS = 600L
    /**
     * The whole page controls are waiting for this period at most, and the pages are too large (normal pages). When you do not check "jumping": putting them next to them and searching for the main route of the App robbery, the main line of the App is not the same as the one you have in the last few years
     * The search time drags from tens of milliseconds to more than one second (tried on a real machine), so I would rather stop here briefly.
     */
    const val COUNT_BUDGET_MS = 250L
    /** Check all words and control ids every few rounds, and only check the most common ones in the remaining rounds. */
    const val THOROUGH_EVERY = 3
    /** After clicking, wait for the interface to respond for up to this time; if the same point is still there, use gestures to click again. */
    const val TAP_SETTLE_MS = 500L

    /** It takes more than a second to read a word at a time: the maximum number of times it can be read once it is opened, and the page can be read for so long and there is almost nothing to read. */
    const val MAX_OCR = 2
    const val OCR_AFTER_SPARSE_MS = 1_000L
    const val OCR_TIMEOUT_MS = 1_500L

    data class Result(val tapped: List<SplashAd.Target>)

    /** Staring in the background for so long after handing over the screen (some ads wait until the home page comes out, such as four or five seconds after opening). */
    const val WATCH_MS = 6_000L
    const val WATCH_POLL_MS = 200L
    const val WATCH_TAPS = 2

    /** The TVK0KT screen and the user's own screen have one each. */
    interface Port {
        suspend fun skipScan(thorough: Boolean, ids: List<String>): SkipScan?
        val memory: SplashMemory
        suspend fun clickSkip(key: Int): Boolean
        suspend fun tap(x: Int, y: Int)
        suspend fun settle(ms: Long)
        /** Signal that the interface has changed. */
        fun changes(): Flow<Unit>
    }

    /**
     * When it is time to check next time: wake up as soon as the interface changes (make up when [MIN_GAP_MS] cannot be found last time), if it has not changed, wait until [maxMs].
     * Listen to it since it is built, and changes during the search will not be missed.
     */
    class Waker(scope: CoroutineScope, changes: Flow<Unit>) {
        private val ch = Channel<Unit>(Channel.CONFLATED)
        private val job = scope.launch(start = CoroutineStart.UNDISPATCHED) { changes.collect { ch.trySend(Unit) } }
        private val clock = kotlin.time.TimeSource.Monotonic
        private var last = clock.markNow()

        suspend fun next(maxMs: Long) {
            withTimeoutOrNull(maxMs) { ch.receive() }
            val since = last.elapsedNow().inWholeMilliseconds
            if (since < MIN_GAP_MS) delay(MIN_GAP_MS - since)
            last = clock.markNow()
        }

        fun close() = job.cancel()
    }

    /**
     * Remember the button you clicked: take out the remembered ID of the App when it is opened and give it to each round of search; after clicking the button with the ID, the next search will still be in the same App.
     * The id is gone, even if it's lit. Write it down. Just skip it and go to another App.
     */
    internal class Recall(private val memory: SplashMemory, private val pkg: String) {
        private val known = memory.ids(pkg)
        private var pending: String? = null

        /** The IDs to be checked first in this round: the ones you remember, plus the one you just clicked and haven’t verified yet (you can’t tell if it’s still there if you don’t check it). */
        fun ids(): List<String> = pending?.let { (known + it).distinct() } ?: known

        fun tapped(node: SkipNode?) { pending = node?.id?.takeIf { it.contains(":id/") } }

        fun seen(scan: SkipScan) {
            val id = pending ?: return
            pending = null
            if (scan.packageName == pkg && scan.nodes.none { it.id == id }) memory.remember(pkg, id)
        }
    }

    fun port(screen: ScreenPort) = object : Port {
        override suspend fun skipScan(thorough: Boolean, ids: List<String>) = screen.skipScan(thorough, ids)
        override val memory get() = screen.splashMemory
        override suspend fun clickSkip(key: Int) = screen.clickSkip(key)
        override suspend fun tap(x: Int, y: Int) { screen.tapSkip(x, y) }
        override suspend fun settle(ms: Long) { screen.awaitChange(ms) }
        override fun changes() = screen.uiChanges()
    }

    fun watch(scope: CoroutineScope, screen: ScreenPort, pkg: String, onTap: (SplashAd.Target) -> Unit = {}): Job =
        watch(scope, port(screen), pkg, WATCH_MS, onTap)

    /**
     * Yes. [scope] Insight. [ms]:The interface changes and it's a cheap orientation search.,I'm just gonna skip.,I'm on the phone. [onTap]。
     * It will stop when switching to another App, the screen is gone, the click is enough, or there is a port error when searching or clicking (for example, the front desk is changed to an App disabled by the user). The model may also be operating when it is on the ULTRON-PRO screen. If the advertisement is covered on the page, it cannot be clicked elsewhere.
     */
    fun watch(scope: CoroutineScope, port: Port, pkg: String, ms: Long, onTap: (SplashAd.Target) -> Unit = {}): Job = scope.launch {
        val clock = kotlin.time.TimeSource.Monotonic.markNow()
        var round = 0
        val tapped = mutableListOf<SplashAd.Target>()
        val wake = Waker(this, port.changes())
        val recall = Recall(port.memory, pkg)
        try { while (clock.elapsedNow().inWholeMilliseconds < ms && tapped.size < WATCH_TAPS) {
            val scan = port.skipScan(thorough = round++ % THOROUGH_EVERY == 0, ids = recall.ids()) ?: break
            recall.seen(scan)
            if (scan.packageName != null && scan.packageName != pkg) break
            val node = SplashAd.pick(scan, pkg)
            if (node == null) { wake.next(WATCH_POLL_MS); continue }
            val t = SplashAd.Target(node.centerX, node.centerY, node.text.ifBlank { node.id.orEmpty() }, "watch")
            // First walk-in, second move to real gestures
            if (tapped.none { it.x == t.x && it.y == t.y }) {
                if (!port.clickSkip(node.key)) port.tap(t.x, t.y)
            } else port.tap(t.x, t.y)
            recall.tapped(node)
            tapped += t
            onTap(t)
            port.settle(TAP_SETTLE_MS)
        } } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            // The backstage error was not called: stop like App, not over-the-counter
        } finally { wake.close() }
    }

    suspend fun run(screen: ScreenPort, pkg: String, log: ((String) -> Unit)? = null): Result {
        // The next reading is not following this call: cancel it and wait until it's finished, so it doesn't hold it back
        val side = CoroutineScope(currentCoroutineContext().minusKey(Job) + SupervisorJob())
        try {
            return skip(screen, pkg, side, log)
        } finally {
            side.cancel()
        }
    }

    private suspend fun skip(screen: ScreenPort, pkg: String, side: CoroutineScope, log: ((String) -> Unit)?): Result {
        val tapped = mutableListOf<SplashAd.Target>()
        val clock = kotlin.time.TimeSource.Monotonic.markNow()
        fun now() = clock.elapsedNow().inWholeMilliseconds
        //The number of full page controls counted in the previous round; not yet counted is -1
        var n = -1
        var ocr: Deferred<List<VisibleTextLine>?>? = null
        var ocrLeft = MAX_OCR
        var waitUntil = APPEAR_MS
        var sparseSince: Long? = null
        var round = 0
        var loadedAt: Long? = null
        val wake = Waker(side, screen.uiChanges())
        val recall = Recall(screen.splashMemory, pkg)
        while (tapped.size < MAX_TAPS && now() < MAX_MS && now() < waitUntil) {
            val at = now()
            val scan = screen.skipScan(thorough = round++ % THOROUGH_EVERY == 0, ids = recall.ids()) ?: return Result(tapped)
            recall.seen(scan)
            log?.invoke("t=$at scanMs=${now() - at} pkg=${scan.packageName} n=$n ids=${recall.ids().size} hits=${scan.nodes.map { it.text + "#" + it.id?.substringAfterLast('/') }}")
            val sameApp = scan.packageName == null || scan.packageName == pkg
            // I'm not looking at it anymore
            if (!sameApp && tapped.isNotEmpty()) break
            val node = SplashAd.pick(scan, pkg)
            var target = node?.let { SplashAd.Target(it.centerX, it.centerY, it.text.ifBlank { it.id.orEmpty() }, "a11y") }
            if (target == null) {
                // The whole page control (rechecking, not searching for the main line of the App robbery) is full of normal pages. The tree size of the page is small, and it's all counted at once
                // It's a slow-counting of pages, and it's a normal page
                if (loadedAt == null) {
                    val counting = side.async { screen.pageContent(LOADED_ELEMENTS) }
                    n = withTimeoutOrNull(COUNT_BUDGET_MS) { counting.await() ?: -1 } ?: LOADED_ELEMENTS.also { log?.invoke("count slow at ${now()}") }
                    // Normal page came out: a little bit of cheap search, some ads were covered on the front page
                    if (sameApp && n >= LOADED_ELEMENTS) loadedAt = now()
                }
                if (loadedAt != null && now() - loadedAt >= LINGER_MS) break
                // The window can read but almost nothing. (The ad is in a canvas or web page, the control tree cannot read): Read one word next to the window. The window is mostly white screen, not familiar
                sparseSince = if (scan.packageName == pkg && n in 0..SplashAd.OCR_PAGE_ELEMENTS) sparseSince ?: at else null
                val pending = ocr
                if (pending != null && pending.isCompleted) {
                    ocr = null
                    target = pending.await()?.let { SplashAd.findInText(it, scan.width, scan.height) }
                    log?.invoke("ocr done at ${now()} -> $target")
                } else if (pending == null && ocrLeft > 0 && sparseSince != null && at - sparseSince >= OCR_AFTER_SPARSE_MS) {
                    ocrLeft--
                    sparseSince = null
                    log?.invoke("ocr at $at")
                    // Literacy is about to wait for the images to be quiet, and the screen can wait for dozens of seconds when moving: give up at point; and fail to recognize the error
                    ocr = side.async { withTimeoutOrNull(OCR_TIMEOUT_MS) { screenAttempt { screen.readVisibleText() } } }
                }
                if (target == null) { wake.next(POLL_MS); continue }
            }
            val t = target ?: continue
            val before = tapped.count { it.x == t.x && it.y == t.y }
            // Two no-responses at the same place (buttons won't click, only countdown) no more
            if (before >= 2) break
            // First walk-in with barrier-free hits (fast) and second move from the same location to real gestures
            if (node != null && before == 0) {
                if (!screen.clickSkip(node.key)) screen.tapSkip(t.x, t.y)
            } else screen.tapSkip(t.x, t.y)
            recall.tapped(node)
            tapped += t
            log?.invoke("tap $t at ${now()}")
            ocr?.cancel()
            ocr = null
            n = -1
            loadedAt = null
            screen.awaitChange(TAP_SETTLE_MS)
            waitUntil = now() + AFTER_TAP_MS
            sparseSince = null
        }
        return Result(tapped)
    }
}
